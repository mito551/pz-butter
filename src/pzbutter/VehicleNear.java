package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.Iterator;

/**
 * vehicleCull, second half (Plan 33 B5): IsoZombie.isVehicleBetween walks only the vehicles that can reach this zombie's segment to
 * its target. Once per frame and target, every vehicle's "near distance" (target to bounding circle) is worked out and the vehicles
 * are put in that order; a zombie at distance d then walks the prefix with near distance at most d. A vehicle left out has no point
 * of its circle within d of the target, so it cannot touch the segment. Of that prefix, the walk also passes over every vehicle whose
 * bounding circle, seen from the target, does not cover the zombie's bearing: such a circle cannot be crossed by the segment. The
 * circle test and the game's exact box test still run on what is walked (only the box test can say a vehicle is in the way: the box
 * tilts), and the answer is a plain "any hit", so the order does not matter. Game thread; other threads get the game's walk.
 */
@On(Threads.Kind.ANY)
public final class VehicleNear {
    private VehicleNear() {}

    /** One target's vehicles, nearest bounding circle first. */
    static final class Sorted implements Iterator<Object> {
        float tx = Float.NaN, ty;
        long frame = Long.MIN_VALUE;
        Object cell;
        int n;
        private Object[] items = new Object[64], raw = new Object[64];
        private float[] near = new float[64], rawNear = new float[64];
        private long[] order = new long[64];
        /** The bearings (see {@link #bearing}) each circle covers: from lo round to hi, wrapping when lo > hi. */
        private float[] lo = new float[64], hi = new float[64], rawLo = new float[64], rawHi = new float[64];
        private int at, end;
        private float toward;

        /** Starts a refill with room for count vehicles. */
        void begin(int count) {
            if (items.length < count) {
                int len = Integer.highestOneBit(count) << 1;
                items = new Object[len]; raw = new Object[len];
                near = new float[len]; rawNear = new float[len];
                lo = new float[len]; hi = new float[len]; rawLo = new float[len]; rawHi = new float[len];
                order = new long[len];
            }
            Arrays.fill(items, null);
            n = 0;
        }

        /** A vehicle whose circle is (x, y, r); r NaN (no script) keeps it in every walk. */
        void add(Object v, float x, float y, float r) {
            float dx = x - tx, dy = y - ty;
            float d = (float) Math.sqrt(dx * dx + dy * dy) - r;
            raw[n] = v;
            rawNear[n] = d > 0f ? d : 0f;   // NaN too
            order[n] = (long) Float.floatToIntBits(rawNear[n]) << 32 | n;
            double dd = (double) dx * dx + (double) dy * dy, rr = (double) r * r;
            if (dd > rr && rr == rr) {   // outside the circle: it covers the angle between its two tangents
                double cos = Math.sqrt(dd - rr), sin = r;   // both times the distance, which a bearing does not care about
                rawLo[n] = bearing((float) (dx * cos + dy * sin), (float) (dy * cos - dx * sin)) - SLACK;
                rawHi[n] = bearing((float) (dx * cos - dy * sin), (float) (dy * cos + dx * sin)) + SLACK;
            } else {                     // the target inside it, or no script: every bearing
                rawLo[n] = -4f;
                rawHi[n] = 4f;
            }
            n++;
        }

        void sort() {
            Arrays.sort(order, 0, n);
            for (int i = 0; i < n; i++) {
                int from = (int) order[i];
                items[i] = raw[from];
                near[i] = rawNear[from];
                lo[i] = rawLo[from];
                hi[i] = rawHi[from];
            }
            Arrays.fill(raw, 0, n, null);
        }

        /** Restarts the walk for a segment from the target to (x, y). */
        Sorted walk(float x, float y) {
            float dx = x - tx, dy = y - ty;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            int low = 0, high = n;   // the first index with near > d
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (near[mid] > d) high = mid; else low = mid + 1;
            }
            at = 0;
            end = d == d ? low : n;
            toward = d > 0f ? bearing(dx, dy) : Float.NaN;   // a zero-length segment has no bearing: nothing is passed over
            return this;
        }

        @Override public boolean hasNext() {
            float b = toward;
            while (at < end) {
                float from = lo[at], to = hi[at];
                boolean covered = from <= to ? !(b < from || b > to) : !(b < from && b > to);
                if (covered) return true;
                at++;
            }
            return false;
        }
        @Override public Object next() { return items[at++]; }
    }

    /** Widens each interval against rounding; far below the one-tile margin already in the radius. */
    private static final float SLACK = 1e-4f;

    /** A stand-in for the angle of (x, y), in [-2, 2], growing with it: one division instead of an arctangent. */
    static float bearing(float x, float y) {
        float p = x / (Math.abs(x) + Math.abs(y));
        return y < 0 ? p - 1f : 1f - p;
    }

    /** One list per recent target: split screen and the few NPC targets; the walk is not re-entrant, so each is reused. */
    private static final Sorted[] targets = {new Sorted(), new Sorted(), new Sorted(), new Sorted()};

    static { WorldExit.join("vehicleCull", () -> Arrays.setAll(targets, i -> new Sorted())); }
    private static int oldest;

    /** Stands where isVehicleBetween called {@code cell.getVehicles().iterator()}: target (tx, ty), asking zombie at (zx, zy). */
    public static Iterator<?> iterator(zombie.iso.IsoCell cell, float tx, float ty, float zx, float zy) {
        if (ZombieMemo.vehicleGuard.on && Threads.main()) {
            try { return sorted(cell, tx, ty).walk(zx, zy); }
            catch (Throwable t) { ZombieMemo.vehicleGuard.fail(t); }
        }
        return cell.getVehicles().iterator();
    }

    private static Sorted sorted(zombie.iso.IsoCell cell, float tx, float ty) {
        long frame = zombie.MovingObjectUpdateScheduler.instance.getFrameCounter();
        var vehicles = cell.getVehicles();
        Sorted s = null;
        for (Sorted c : targets) if (c.tx == tx && c.ty == ty) { s = c; break; }
        if (s != null && s.frame == frame && s.cell == cell && s.n == vehicles.size()) return s;
        if (s == null) { s = targets[oldest]; oldest = (oldest + 1) % targets.length; }
        s.frame = Long.MIN_VALUE;   // not usable until the refill ends
        s.tx = tx;
        s.ty = ty;
        s.begin(vehicles.size());
        for (zombie.vehicles.BaseVehicle v : vehicles) {
            var sc = v.getScript();
            s.add(v, v.getX(), v.getY(), sc == null ? Float.NaN : ZombieMemo.vehicleRadius(sc.getExtents(), sc.getCenterOfMassOffset()));
        }
        s.sort();
        s.frame = frame;
        s.cell = cell;
        return s;
    }

    /** Null unless isVehicleBetween has exactly one {@code getVehicles().iterator()}. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        var m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZombieRewrites.ZOMBIE)) return pzbutter.Miss.because("VehicleNear.rewrite: !m.thisClass().asInternalName().equals(ZombieRewrites.ZOMBIE)");
        var method = Rewrites.method(m, "isVehicleBetween", "(FFF)Z");
        if (method == null || method.code().isEmpty()) return pzbutter.Miss.because("VehicleNear.rewrite: method == null || method.code().isEmpty()");
        var real = method.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
        int calls = 0;
        for (int i = 0; i + 1 < real.size(); i++)
            if (is(real.get(i), "zombie/iso/IsoCell", "getVehicles")) {
                if (!is(real.get(i + 1), "java/util/Set", "iterator")) return pzbutter.Miss.because("VehicleNear.rewrite: !is(real.get(i + 1), \"java/util/Set\", \"iterator\")");
                calls++;
            }
        if (calls != 1) return pzbutter.Miss.because("VehicleNear.rewrite: calls != 1");
        ClassDesc zom = ClassDesc.of("zombie.characters.IsoZombie"), flt = ConstantDescs.CD_float;
        CodeTransform ct = CodeTransform.ofStateful(() -> new CodeTransform() {
            boolean dropIterator;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                if (is(e, "zombie/iso/IsoCell", "getVehicles")) {
                    cb.fload(1).fload(2).aload(0).invokevirtual(zom, "getX", MethodTypeDesc.of(flt))
                      .aload(0).invokevirtual(zom, "getY", MethodTypeDesc.of(flt))
                      .invokestatic(ClassDesc.of("pzbutter.VehicleNear"), "iterator",
                          MethodTypeDesc.of(ClassDesc.of("java.util.Iterator"), ClassDesc.of("zombie.iso.IsoCell"), flt, flt, flt, flt));
                    dropIterator = true;
                } else if (dropIterator && is(e, "java/util/Set", "iterator")) dropIterator = false;
                else cb.with(e);
            }
        });
        return FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("isVehicleBetween") && x.methodType().equalsString("(FFF)Z"), ct));
    }

    private static boolean is(CodeElement e, String owner, String name) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals(owner) && i.name().equalsString(name);
    }
}
