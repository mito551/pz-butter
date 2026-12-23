package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.SpriteDetails.IsoFlagType;

/**
 * flatPairFast: loading an area asks for every pair of neighbouring squares whether something blocks the way, the path or the sight
 * between them (30 % of a server's main thread and nearly all of its RecalcAll thread, 2026-12-23). For two squares of one level
 * that both have a floor and none of {@link #NEVER}, no stairs and no slope, the answer is no; between diagonal squares the two
 * squares next to both have to be like that as well. That is decided at the start of CalculateCollide and CalculateVisionBlocked;
 * every other pair runs the game's code. What the game's code does besides answering is done here too: the squares between are
 * brought up to date and each square asked about remembers whether it has a floor.
 *
 * <p>devFlatPairCheck runs the game's code for each such pair as well and counts the answers that are not "no".
 */
@On(Threads.Kind.ANY)
public final class FlatPair {
    private FlatPair() {}

    public static final Guard guard = new Guard("flatPairFast");
    static final Guard check = new Guard("devFlatPairCheck");
    static final String CLS = "zombie/iso/IsoGridSquare";
    static final LongAdder checked = new LongAdder(), differ = new LongAdder();
    private static final LongAdder WORK = Work.counter("flatPairFast");

    /** Each flag CalculateCollide or CalculateVisionBlocked asks for, except those that only matter beside one of these. */
    static final IsoFlagType[] NEVER = {IsoFlagType.collideW, IsoFlagType.collideN, IsoFlagType.noStart, IsoFlagType.windowW, IsoFlagType.windowN, IsoFlagType.WindowW,
        IsoFlagType.WindowN, IsoFlagType.doorW, IsoFlagType.doorN, IsoFlagType.solid, IsoFlagType.solidtrans, IsoFlagType.trans, IsoFlagType.HoppableN, IsoFlagType.HoppableW,
        IsoFlagType.blocksight, IsoFlagType.water};
    private static final long FLOOR = 1L << IsoFlagType.solidfloor.index(), LOW = bits(0) | FLOOR, HIGH = bits(64);

    private static long bits(int from) {
        long b = 0;
        for (IsoFlagType f : NEVER) if (f.index() >= from && f.index() < from + 64) b |= 1L << f.index() - from;
        return b;
    }

    private static final class H {
        static final VarHandle FLAGS1 = Game.field(PropertyContainer.class, "spriteFlags1", long.class), FLAGS2 = Game.field(PropertyContainer.class, "spriteFlags2", long.class);
    }

    static void init() {
        guard.arm();
        check.on = Settings.enabled && Settings.flag("devFlatPairCheck");
    }

    /** A floor and nothing that could block; reads the properties as they are. */
    private static boolean flat(IsoGridSquare s) {
        PropertyContainer p = s.getProperties();
        return ((long) H.FLAGS1.get(p) & LOW) == FLOOR && ((long) H.FLAGS2.get(p) & HIGH) == 0 && !s.HasStairs() && p.getSlopedSurfaceDirection() == null;
    }

    private static final ThreadLocal<boolean[]> CHECKING = ThreadLocal.withInitial(() -> new boolean[1]);

    /** At the start of a.CalculateCollide(b, ..): true = nothing blocks. Public: the rewritten class calls it. */
    public static boolean open(IsoGridSquare a, IsoGridSquare b, boolean path, IsoGridSquare.GetSquare getter) {
        if (check.on) {
            boolean[] in = CHECKING.get();
            if (!in[0] && walk(a, b, getter)) { in[0] = true; try { compare(a.CalculateCollide(b, false, path, false, false, getter), a, b); } finally { in[0] = false; } }
            return false;
        }
        return guard.on && walk(a, b, getter);
    }

    /** At the start of a.CalculateVisionBlocked(b, ..): true = the sight is free. */
    public static boolean clear(IsoGridSquare a, IsoGridSquare b, IsoGridSquare.GetSquare getter) {
        if (check.on) {
            boolean[] in = CHECKING.get();
            if (!in[0] && see(a, b, getter)) { in[0] = true; try { compare(a.CalculateVisionBlocked(b, getter), a, b); } finally { in[0] = false; } }
            return false;
        }
        return guard.on && see(a, b, getter);
    }

    private static void compare(boolean blocked, IsoGridSquare a, IsoGridSquare b) {
        checked.increment();
        if (blocked) { differ.increment(); if (differ.sum() <= 10) Log.say("devFlatPairCheck: blocked between " + a.x + "," + a.y + "," + a.z + " and " + b.x + "," + b.y + "," + b.z); }
        if ((checked.sum() & 0xFFFFF) == 0) Log.say(line());
    }

    static String line() { return "devFlatPairCheck: " + checked.sum() + " answers checked, " + differ.sum() + " differ"; }

    private static boolean neighbours(IsoGridSquare a, IsoGridSquare b) {
        if (b == null || a.z != b.z) return false;
        int dx = b.x - a.x, dy = b.y - a.y;
        return dx >= -1 && dx <= 1 && dy >= -1 && dy <= 1 && (dx | dy) != 0;
    }

    static boolean walk(IsoGridSquare a, IsoGridSquare b, IsoGridSquare.GetSquare getter) {
        try {
            if (!neighbours(a, b) || !flat(a) || !flat(b)) return false;
            if (a.x != b.x && a.y != b.y) {
                IsoGridSquare p = getter.getGridSquare(a.x, b.y, a.z), q = getter.getGridSquare(b.x, a.y, a.z);
                if (p == null || q == null || !flat(p) || !flat(q)) return false;   // the wall test reads them before they are brought up to date
                p.RecalcPropertiesIfNeeded();
                q.RecalcPropertiesIfNeeded();
                if (!flat(p) || !flat(q) || !p.TreatAsSolidFloor() || !q.TreatAsSolidFloor()) return false;
            }
            if (!b.TreatAsSolidFloor()) return false;   // a kept answer may be older than the properties: then the game decides
            WORK.increment();
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    static boolean see(IsoGridSquare a, IsoGridSquare b, IsoGridSquare.GetSquare getter) {
        try {
            if (!neighbours(a, b) || !flat(a) || !flat(b)) return false;
            if (a.x != b.x && a.y != b.y) {
                IsoGridSquare p = getter.getGridSquare(a.x, b.y, a.z), q = getter.getGridSquare(b.x, a.y, a.z);
                if (p != null) p.RecalcPropertiesIfNeeded();
                if (q != null) q.RecalcPropertiesIfNeeded();
                if (p != null && !flat(p) || q != null && !flat(q)) return false;
            }
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    private static final String GETTER = "Lzombie/iso/IsoGridSquare$GetSquare;";
    static final String COLLIDE = "(Lzombie/iso/IsoGridSquare;ZZZZ" + GETTER + ")Z", SIGHT = "(Lzombie/iso/IsoGridSquare;" + GETTER + ")Z";

    /** Null unless both methods are there: each begins with "if the pair is flat, answer no". */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("FlatPair.rewrite: another class");
        ClassDesc me = ClassDesc.of("pzbutter.FlatPair"), square = ClassDesc.of("zombie.iso.IsoGridSquare"), getter = ClassDesc.ofDescriptor(GETTER);
        int[] n = new int[2];
        byte[] out = FastTransform.classFile(loader).transformClass(m, (cb, e) -> {
            boolean walk = e instanceof MethodModel x && x.methodName().equalsString("CalculateCollide") && x.methodType().equalsString(COLLIDE);
            boolean see = e instanceof MethodModel x && x.methodName().equalsString("CalculateVisionBlocked") && x.methodType().equalsString(SIGHT);
            if (!walk && !see) { cb.with(e); return; }
            n[walk ? 0 : 1]++;
            cb.transformMethod((MethodModel) e, (mb, el) -> {
                if (!(el instanceof CodeModel code)) { mb.with(el); return; }
                mb.transformCode(code, new CodeTransform() {
                    @Override public void atStart(CodeBuilder b) {
                        var on = b.newLabel();
                        b.aload(0).aload(b.parameterSlot(0));
                        if (walk) b.iload(b.parameterSlot(2)).aload(b.parameterSlot(5)).invokestatic(me, "open", MethodTypeDesc.of(ConstantDescs.CD_boolean, square, square, ConstantDescs.CD_boolean, getter));
                        else b.aload(b.parameterSlot(1)).invokestatic(me, "clear", MethodTypeDesc.of(ConstantDescs.CD_boolean, square, square, getter));
                        b.ifeq(on).iconst_0().ireturn().labelBinding(on);
                    }
                    @Override public void accept(CodeBuilder b, CodeElement ce) { b.with(ce); }
                });
            });
        });
        return n[0] == 1 && n[1] == 1 ? out : Miss.because("FlatPair.rewrite: " + n[0] + " and " + n[1] + " methods instead of 1 and 1");
    }
}
