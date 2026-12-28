package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

import zombie.characters.IsoGameCharacter;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.iso.objects.ShadowParams;

/**
 * Plan 34 Z-SHADOW, {@code shadowPrep}: right after a zombie's bones are rebuilt on a frame worker, the same worker runs the
 * game's own shadow calculation (its scratch vectors are per thread there). calculateShadowParams on the game thread then
 * answers from that result, but only in the same frame and while the player faces the same way. Needs animBonesParallel.
 */
@On(Threads.Kind.ANY)
public final class ShadowPrep {
    private ShadowPrep() {}

    static final Guard guard = new Guard("shadowPrep");
    static final LongAdder prepared = new LongAdder();
    static long served;

    private static final class Entry {
        final Object player;
        long frame;
        float angle, w, fm, bm;
        Entry(Object player) { this.player = player; }
    }

    /** One entry per pooled animation player; the pool bounds it. Written by the one worker that has the player, read after the join. */
    private static final ConcurrentHashMap<Object, Entry> entries = new ConcurrentHashMap<>();
    /** Lock-free direct-mapped front cache: avoids CHM hash/table traversal for pooled AnimationPlayers. */
    private static final int FAST_MASK = 2047;
    private static final Entry[] FAST = new Entry[2048];
    private static final ThreadLocal<ShadowParams> scratch = ThreadLocal.withInitial(() -> new ShadowParams(0f, 0f, 0f));

    private static Entry entryOf(Object player, boolean create) {
        int slot = System.identityHashCode(player) & FAST_MASK;
        Entry e = FAST[slot];
        if (e != null && e.player == player) return e;
        e = entries.get(player);
        if (e == null) {
            if (!create) return null;
            e = entries.computeIfAbsent(player, Entry::new);
        }
        FAST[slot] = e;
        return e;
    }

    /** AnimBatch worker job, after the bones of {@code player} were rebuilt. Any thread; never throws. */
    @Guarded(value = "guard", check = true)
    static void after(Object player) {
        AnimationPlayer p = (AnimationPlayer) player;
        float angle = p.getAngle();
        // zombies only reach the batch, and the game passes size 1 for everything but animals
        ShadowParams s = IsoGameCharacter.calculateShadowParams(p, 1f, false, scratch.get());
        store(p, angle, s.w, s.fm, s.bm);
        prepared.increment();
    }

    static void store(Object player, float angle, float w, float fm, float bm) {
        Entry e = entryOf(player, true);
        e.angle = angle;
        e.w = w;
        e.fm = fm;
        e.bm = bm;
        e.frame = AnimBatch.frame;
    }

    static boolean lookup(Object player, float angle, float[] into) {
        if (!guard.on) return false;
        Entry e = entryOf(player, false);
        if (e == null || e.frame != AnimBatch.frame || Float.floatToRawIntBits(angle) != Float.floatToRawIntBits(e.angle)) return false;
        into[0] = e.w;
        into[1] = e.fm;
        into[2] = e.bm;
        return true;
    }

    /** Head of calculateShadowParams(ShadowParams): true when {@code out} holds the answer. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean serve(IsoGameCharacter self, ShadowParams out) {
        if (!Threads.main() || !self.hasAnimationPlayer()) return false;
        AnimationPlayer p = self.getAnimationPlayer();   // the call the game's method makes, with the same effects
        Entry e = entryOf(p, false);
        if (e == null || e.frame != AnimBatch.frame || Float.floatToRawIntBits(p.getAngle()) != Float.floatToRawIntBits(e.angle)) return false;
        out.set(e.w, e.fm, e.bm);
        served++;
        return true;
    }

    static String status() { return "shadowPrep: " + prepared.sum() + " prepared, " + served + " served"; }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/characters/IsoGameCharacter")) return pzbutter.Miss.because("ShadowPrep.rewrite: !m.thisClass().asInternalName().equals(\"zombie/characters/IsoGameCharacter\")");
        ClassDesc params = ClassDesc.of("zombie.iso.objects.ShadowParams");
        MethodTypeDesc serve = MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("zombie.characters.IsoGameCharacter"), params);
        int[] seen = new int[1];
        CodeTransform head = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                seen[0]++;
                Label stock = cb.newLabel();
                cb.aload(0).aload(1).invokestatic(ClassDesc.of("pzbutter.ShadowPrep"), "serve", serve).ifeq(stock).aload(1).areturn().labelBinding(stock);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("calculateShadowParams")
                && x.methodType().equalsString("(Lzombie/iso/objects/ShadowParams;)Lzombie/iso/objects/ShadowParams;"), head));
        if (seen[0] != 1) return pzbutter.Miss.because("ShadowPrep.rewrite: seen[0] != 1");
        guard.arm();   // the rewrite runs only when the key is on
        return out;
    }
}
