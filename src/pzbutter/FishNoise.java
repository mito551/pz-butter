package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import gnu.trove.map.hash.TLongIntHashMap;
import gnu.trove.map.hash.TLongObjectHashMap;
import zombie.iso.FishSchoolManager;

/**
 * worldSoundFast, the fish side (Plan 33 H7): FishSchoolManager.addSoundNoise. The no-fish rectangles that touch the sound's
 * square are picked once per call and the game's own isFishPoint tests each tile against those only; the disc test is integer
 * arithmetic (the game's float square root compared with an int radius says the same up to a radius of 4096; larger ones run the
 * game's walk); the chum map is asked only when it holds anything. The last 8 walks of the current game minute are remembered
 * and skipped when repeated; the memory is emptied whenever the chum or disabled-point maps, the zones or the seed change.
 */
@On(Threads.Kind.ANY)
public final class FishNoise {
    private FishNoise() {}

    static final int MAX_RADIUS = 4096, MEMO = 8;

    private static final int[] memoX = new int[MEMO], memoY = new int[MEMO], memoR = new int[MEMO];
    private static final long[] memoMinute = new long[MEMO];
    private static int memoUsed, memoNext;

    /** Rewritten fish code calls this when what a walk reads or writes has changed. */
    public static synchronized void changed() { memoUsed = 0; memoNext = 0; }

    /** True when this walk was made in this minute with nothing changed since; else remembers it. */
    static synchronized boolean seen(int x, int y, int r, long minute) {
        for (int i = 0; i < memoUsed; i++)
            if (memoX[i] == x && memoY[i] == y && memoR[i] == r && memoMinute[i] == minute) return true;
        memoX[memoNext] = x;
        memoY[memoNext] = y;
        memoR[memoNext] = r;
        memoMinute[memoNext] = minute;
        memoNext = (memoNext + 1) % MEMO;
        if (memoUsed < MEMO) memoUsed++;
        return false;
    }

    /** The rectangles (x1, y1, x2, y2, inclusive) that touch the square of side 2r around (x, y), in their order. */
    static void touching(ArrayList<int[]> zones, int x, int y, int r, ArrayList<int[]> out) {
        out.clear();
        for (int i = 0, n = zones.size(); i < n; i++) {
            int[] z = zones.get(i);
            if (z[0] <= x + r && z[2] >= x - r && z[1] <= y + r && z[3] >= y - r) out.add(z);
        }
    }

    static boolean inDisc(int dx, int dy, int r) { return (long) dx * dx + (long) dy * dy <= (long) r * r; }

    private static volatile boolean bound;   // due() reads it outside the class lock: the handles set before it are seen with it
    private static MethodHandle fishPoint, noFishAt, hash, clock;
    private static Field zonesField;
    private static TLongObjectHashMap<?> chum;
    private static TLongIntHashMap disabled;
    private static final ArrayList<int[]> near = new ArrayList<>();

    private static void bind() throws ReflectiveOperationException {
        if (bound) return;
        var in = Game.lookup(FishSchoolManager.class);
        fishPoint = in.findVirtual(FishSchoolManager.class, "isFishPoint", MethodType.methodType(boolean.class, int.class, int.class, ArrayList.class));
        noFishAt = in.findVirtual(FishSchoolManager.class, "isNoFishZone", MethodType.methodType(boolean.class, int.class, int.class));
        hash = in.findVirtual(FishSchoolManager.class, "coordsToHash", MethodType.methodType(long.class, int.class, int.class));
        clock = in.findVirtual(FishSchoolManager.class, "getCurrentGameTimeInMinutes", MethodType.methodType(int.class));
        zonesField = field("noFishZones");
        chum = (TLongObjectHashMap<?>) field("chumPoints").get(null);
        disabled = (TLongIntHashMap) field("noiseFishPointDisabler").get(null);
        bound = true;
        WorldExit.join("worldSoundFast", () -> { synchronized (FishNoise.class) { lastRun = Long.MIN_VALUE; } });
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field f = FishSchoolManager.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** Does what addSoundNoise(x, y, r) does. False: a radius this walk does not take; run the game's. */
    @SuppressWarnings("unchecked")
    static synchronized boolean walk(FishSchoolManager m, int x, int y, int r) throws Throwable {
        if (r > MAX_RADIUS) return false;
        if (r < 0) return true;   // the game's loops are empty
        bind();
        ArrayList<int[]> zones = (ArrayList<int[]>) zonesField.get(m);
        if (zones.isEmpty()) { boolean ignored = (boolean) noFishAt.invokeExact(m, x, y); }   // the game's lazy load from Lua
        int until = (int) clock.invokeExact(m) + 180;
        // without the rewrite nothing tells the memory about changes, so every walk is made
        if (FastTransform.applied.contains(SoundPatches.fishGuard.name + "|" + OWNER) && seen(x, y, r, until)) return true;
        touching(zones, x, y, r, near);
        boolean anyChum = !chum.isEmpty();
        for (int i = x - r; i <= x + r; i++)
            for (int j = y - r; j <= y + r; j++) {
                if (!inDisc(i - x, j - y, r)) continue;
                if ((boolean) fishPoint.invokeExact(m, i, j, near) || anyChum && chum.containsKey((long) hash.invokeExact(m, i, j)))
                    disabled.put((long) hash.invokeExact(m, i, j), until);
            }
        return true;
    }

    static final String OWNER = "zombie/iso/FishSchoolManager";
    private static final java.util.Set<String> CHANGES = java.util.Set.of("generateSeed", "updateSeed", "init", "addChum", "catchFish", "receiveFishingData", "load");

    /** The methods that change what a walk depends on tell {@link #changed}: at their start, or after each expiry in the update. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return pzbutter.Miss.because("FishNoise.rewrite: !m.thisClass().asInternalName().equals(OWNER)");
        if (m.methods().stream().filter(x -> CHANGES.contains(x.methodName().stringValue())).count() < CHANGES.size()) return pzbutter.Miss.because("FishNoise.rewrite: m.methods().stream().filter(x -> CHANGES.contains(x.methodName().stringValue())).count() <");
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("updateFishingData")
                && x.code().map(c -> c.elementList().stream().anyMatch(FishNoise::isExpiry)).orElse(false))) return pzbutter.Miss.because("FishNoise.rewrite: && x.code().map(c -> c.elementList().stream().anyMatch(FishNoise::isExpiry)).orElse(false)");
        if (m.methods().stream().flatMap(x -> x.code().stream()).flatMap(c -> c.elementList().stream())
                .anyMatch(e -> e instanceof InvokeInstruction i && i.name().equalsString("changed"))) return pzbutter.Miss.because("FishNoise.rewrite: .anyMatch(e -> e instanceof InvokeInstruction i && i.name().equalsString(\"changed\")))");
        ClassDesc self = ClassDesc.of("pzbutter.FishNoise");
        MethodTypeDesc none = MethodTypeDesc.of(ConstantDescs.CD_void);
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethods(
            x -> CHANGES.contains(x.methodName().stringValue()),
            (mb, me) -> {
                if (me instanceof java.lang.classfile.CodeModel code) mb.transformCode(code, new CodeTransform() {
                    @Override public void atStart(CodeBuilder cb) { cb.invokestatic(self, "changed", none); }
                    @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
                });
                else mb.with(me);
            }));
        return FastTransform.classFile(loader).transformClass(ClassFile.of().parse(out), ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateFishingData"), new CodeTransform() {
                // minute gate: every expiry in it is minute-granular, so a second run in the same minute removes nothing
                @Override public void atStart(CodeBuilder cb) {
                    cb.aload(0).invokestatic(self, "due", MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("zombie.iso.FishSchoolManager")))
                      .ifThen(java.lang.classfile.Opcode.IFEQ, b -> b.return_());
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) {
                    cb.with(e);
                    if (isExpiry(e)) cb.invokestatic(self, "changed", none);
                }
            }));
    }

    private static long lastRun = Long.MIN_VALUE;

    /** The minute of the last updateFishingData run that was let through; cleared at world exit. */
    static synchronized boolean newMinute(long now) {
        if (now == lastRun) return false;
        lastRun = now;
        return true;
    }

    /** updateFishingData entry (rewritten in): false when this game minute's run is already done. Any failure runs the game's. */
    public static boolean due(FishSchoolManager m) {
        if (gateBroken || !SoundPatches.fishGuard.on) return true;   // a tripped worldSoundFast runs the game's update every time, as stock
        try { bind(); return newMinute((int) clock.invokeExact(m)); }
        catch (Throwable t) { gateBroken = true; Log.say("worldSoundFast: fish update gate off: " + t); return true; }   // no reflective throw every frame
    }

    private static volatile boolean gateBroken;

    private static boolean isExpiry(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("remove") && i.owner().asInternalName().startsWith("gnu/trove/iterator/");
    }
}
