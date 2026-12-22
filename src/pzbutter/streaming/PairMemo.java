package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;

// TODO: Variant rounds (V-019)
/**
 * Plan 33 E4 step 3: handoffPairMemo. While a map chunk joins, RecalcAllWithNeighbours runs from every square, so most neighbouring
 * pairs get their collide, path and vision bits computed from both sides. IsoGridSquare.ReCalculateAll skips the six calculations
 * when both directions it would compute were computed earlier in this window and no square of the pair's box (up to 2x2x2: the
 * diagonals read the squares between), nor the square below either end, recalculated its properties since. The bits are already in the squares' matrices, which only
 * those calculations write. A box with a stair or slope square is never remembered: their helpers read the squares' neighbour
 * lists, which the join rebuilds. setBlockedGridPointers still runs. Window thread only; no allocation per square.
 *
 * <p>devPairMemoCheck computes everything as stock does and reports any pair whose bits differ where the memo would have skipped;
 * it wins over handoffPairMemo.
 */
public final class PairMemo {
    private PairMemo() {}

    public static final Guard guard = new Guard("handoffPairMemo");
    public static final Guard check = new Guard("devPairMemoCheck");

    interface Squares {
        int x(Object square);
        int y(Object square);
        int z(Object square);
        boolean uneven(Object square);   // stairs or a sloped surface
        Object at(Object getter, int x, int y, int z);
        void bits(Object square, int[] out, int from);   // collide, path, vision matrix
    }

    static Squares squares = new GameSquares();
    static Boolean ready;   // null = not looked yet; tests set it

    // slot = a square's coordinates folded into 16 x 16 x 32; a join touches one chunk and its border, so slots rarely collide, and a
    // collision only forgets. recalcAt: when the slot's square last recalculated. knownAt[slot * 27 + direction]: when that direction
    // was computed. Both are one running number, so "since" is a comparison; a window starts by moving the floor.
    private static final int SLOTS = 16 * 16 * 32;
    private static final Object[] owners = new Object[SLOTS];
    private static final long[] recalcAt = new long[SLOTS], knownAt = new long[SLOTS * 27];
    private static long seq, floor, beganAt;
    private static Object windowGetter;
    private static final OwnerWindow WIN = new OwnerWindow() {
        @Override protected boolean admit() {
            if (!ready()) return false;
            floor = ++seq;
            windowGetter = null;
            comparing = false;
            return true;
        }
        @Override protected void close() {
            windowGetter = null;
            Arrays.fill(owners, null);   // drops the references to the squares
        }
    };

    private static boolean comparing;
    private static final int[] before = new int[6], after = new int[6];
    static long computed, skipped, checked, differ;
    private static int described;

    static void init() {
        check.on = Settings.enabled && Settings.flag("devPairMemoCheck");
        guard.on = !check.on && Settings.enabled && Settings.flag("handoffPairMemo");
    }

    private static boolean ready() {
        Boolean r = ready;
        if (r != null) return r;
        boolean ok = false;
        try {
            Class.forName("zombie.iso.IsoGridSquare", false, PairMemo.class.getClassLoader());   // loaded, so its rewrite has run
            ok = FastTransform.applied.contains("handoffPairMemo|" + SQUARE);
        } catch (Throwable t) { ok = false; }
        if (!ok) Log.say("handoffPairMemo: the square's hooks did not apply; every pair is computed");
        return ready = ok;
    }

    public static synchronized void enter() {
        if (!guard.on && !check.on) return;
        try { WIN.enterShared(); } catch (Throwable t) { guard.fail(t); }
    }

    public static synchronized void exit() { WIN.exitShared(); }

    /** At RecalcProperties' start: whatever was computed over this square before is out of date. */
    public static void recalculated(Object square) {
        if (WIN.owner == null || WIN.owner != Thread.currentThread()) return;
        try { recalcAt[slot(squares.x(square), squares.y(square), squares.z(square))] = ++seq; }
        catch (Throwable t) { fail(t); }
    }

    /** Before ReCalculateAll's first calculation: true skips all of them. {@code both}: it computes b towards a too. */
    public static boolean begin(Object a, Object b, Object getter, boolean both) {
        if (WIN.owner == null || WIN.owner != Thread.currentThread() || a == null || b == null) return false;
        try {
            if (getter != windowGetter) {   // another getter may answer with other squares: nothing known holds for it
                windowGetter = getter;
                floor = ++seq;
            }
            comparing = false;
            boolean known = known(a, b) && (!both || known(b, a));
            if (known && guard.on) { skipped++; return true; }
            if (known && check.on) {
                comparing = true;
                squares.bits(a, before, 0);
                squares.bits(b, before, 3);
            }
            beganAt = ++seq;   // a recalculation during the calculations makes their result out of date at once
            return false;
        } catch (Throwable t) { fail(t); return false; }
    }

    /** After the calculations (also when they were skipped, which records nothing). */
    public static void end(Object a, Object b, Object getter, boolean both) {
        if (WIN.owner == null || WIN.owner != Thread.currentThread() || a == null || b == null || beganAt == 0) return;
        long at = beganAt;
        beganAt = 0;
        try {
            computed++;
            if (comparing) {
                comparing = false;
                checked++;
                squares.bits(a, after, 0);
                squares.bits(b, after, 3);
                if (!Arrays.equals(before, after)) {
                    differ++;
                    if (described++ < 10) Log.say("devPairMemoCheck: bits differ for " + squares.x(a) + "," + squares.y(a) + "," + squares.z(a)
                            + " and " + squares.x(b) + "," + squares.y(b) + "," + squares.z(b) + " (collide path vision: " + Arrays.toString(before) + " now " + Arrays.toString(after) + ")");
                }
            }
            if (uneven(a, b, getter)) return;
            record(a, b, at);
            if (both) record(b, a, at);
        } catch (Throwable t) { fail(t); }
    }

    private static int slot(int x, int y, int z) { return (x & 15) | (y & 15) << 4 | (z & 31) << 8; }

    /** Index of the direction a to b in knownAt; -1 when they are not neighbours. */
    private static int index(int at, Object a, Object b) {
        int dx = squares.x(b) - squares.x(a), dy = squares.y(b) - squares.y(a), dz = squares.z(b) - squares.z(a);
        if (dx < -1 || dx > 1 || dy < -1 || dy > 1 || dz < -1 || dz > 1) return -1;
        return at * 27 + dx + 1 + 3 * (dy + 1) + 9 * (dz + 1);
    }

    private static boolean known(Object a, Object b) {
        int ax = squares.x(a), ay = squares.y(a), az = squares.z(a), bx = squares.x(b), by = squares.y(b), bz = squares.z(b);
        int sa = slot(ax, ay, az);
        if (owners[sa] != a) return false;
        int i = index(sa, a, b);
        if (i < 0) return false;
        long at = knownAt[i];
        if (at <= floor || owners[slot(bx, by, bz)] != b) return false;
        for (int c = 0; c < 8; c++)
            if (recalcAt[slot((c & 1) == 0 ? ax : bx, (c & 2) == 0 ? ay : by, (c & 4) == 0 ? az : bz)] > at) return false;
        return recalcAt[slot(ax, ay, az - 1)] <= at && recalcAt[slot(bx, by, bz - 1)] <= at;   // CalculateCollide reads those too
    }

    private static boolean uneven(Object a, Object b, Object getter) {
        int ax = squares.x(a), ay = squares.y(a), az = squares.z(a), bx = squares.x(b), by = squares.y(b), bz = squares.z(b);
        for (int c = 0; c < 8; c++) {
            if ((c & 1) != 0 && ax == bx || (c & 2) != 0 && ay == by || (c & 4) != 0 && az == bz) continue;   // that corner was seen
            Object s = squares.at(getter, (c & 1) == 0 ? ax : bx, (c & 2) == 0 ? ay : by, (c & 4) == 0 ? az : bz);
            if (s != null && squares.uneven(s)) return true;
        }
        Object belowA = squares.at(getter, ax, ay, az - 1), belowB = squares.at(getter, bx, by, bz - 1);
        if (belowA != null && squares.uneven(belowA) || belowB != null && squares.uneven(belowB)) return true;
        return squares.uneven(a) || squares.uneven(b);
    }

    /** The square takes its slot; a slot that changes hands forgets the old square's directions. */
    private static int claim(Object square) {
        int s = slot(squares.x(square), squares.y(square), squares.z(square));
        if (owners[s] != square) {
            owners[s] = square;
            Arrays.fill(knownAt, s * 27, s * 27 + 27, 0);
        }
        return s;
    }

    private static void record(Object a, Object b, long at) {
        int sa = claim(a);
        claim(b);
        int i = index(sa, a, b);
        if (i >= 0 && owners[sa] == a) knownAt[i] = at;
    }

    private static void fail(Throwable t) {
        (check.on ? check : guard).fail(t);
        floor = ++seq;   // nothing recorded so far is trusted
    }

    static String line() {
        return check.on ? "devPairMemoCheck: " + computed + " pairs computed, " + checked + " of them the memo would have skipped, " + differ + " of them differ"
                : "handoffPairMemo: " + computed + " pairs computed, " + skipped + " skipped";
    }

    static void reset() {
        WIN.owner = null;
        windowGetter = null;
        WIN.depth = 0;
        beganAt = 0;
        comparing = false;
        floor = ++seq;
        Arrays.fill(owners, null);
        computed = skipped = checked = differ = 0;
        described = 0;
    }

    // ---- the rewrite ----

    static final String SQUARE = "zombie/iso/IsoGridSquare";
    private static final ClassDesc SELF = ClassDesc.of("pzbutter.PairMemo"), GETTER = ClassDesc.of("zombie.iso.IsoGridSquare$GetSquare");
    private static final String PAIR = "(Lzombie/iso/IsoGridSquare;Lzombie/iso/IsoGridSquare$GetSquare;)V",
            PAIR_BOTH = "(ZLzombie/iso/IsoGridSquare;Lzombie/iso/IsoGridSquare$GetSquare;)V";

    /**
     * Both ReCalculateAll overloads: every ReCalculateCollide, ReCalculatePathFind and ReCalculateVisionBlocked call becomes "unless
     * begin() said skip"; begin() goes before the first of them and end() before the first setBlockedGridPointers. RecalcProperties
     * reports itself. Null unless all three methods were there with six calculations in each overload.
     */
    static byte[] rewrite(byte[] cf, ClassLoader loader) {
        var model = ClassFile.of().parse(cf);
        if (!model.thisClass().asInternalName().equals(SQUARE)) return pzbutter.Miss.because("PairMemo.rewrite: !model.thisClass().asInternalName().equals(SQUARE)");
        int[] done = new int[2];   // overloads rewritten whole; RecalcProperties hooked
        byte[] out = FastTransform.classFile(loader).transformClass(model, (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent()) {
                String type = mm.methodType().stringValue();
                boolean two = mm.methodName().equalsString("ReCalculateAll") && type.equals(PAIR);
                boolean three = mm.methodName().equalsString("ReCalculateAll") && type.equals(PAIR_BOTH);
                boolean props = mm.methodName().equalsString("RecalcProperties") && type.equals("()V");
                if (two || three || props) {
                    cb.transformMethod(mm, (mb, el) -> {
                        if (!(el instanceof CodeModel code)) { mb.with(el); return; }
                        if (props) {
                            done[1]++;
                            mb.transformCode(code, new CodeTransform() {
                                @Override public void atStart(CodeBuilder b) { b.aload(0).invokestatic(SELF, "recalculated", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object)); }
                                @Override public void accept(CodeBuilder b, CodeElement ce) { b.with(ce); }
                            });
                        } else mb.transformCode(code, new Skip(three, done));
                    });
                    return;
                }
            }
            cb.with(e);
        });
        return done[0] == 2 && done[1] == 1 ? out : null;
    }

    private static final class Skip implements CodeTransform {
        private final boolean flagged;   // the (boolean both, other, getter) overload
        private final int[] done;
        private int local = -1, calls, ends;

        Skip(boolean flagged, int[] done) { this.flagged = flagged; this.done = done; }

        private void arguments(CodeBuilder cb) {
            int first = flagged ? 1 : 0;
            cb.aload(0).aload(cb.parameterSlot(first)).aload(cb.parameterSlot(first + 1));
            if (flagged) cb.iload(cb.parameterSlot(0));
            else cb.iconst_1();
        }

        @Override public void accept(CodeBuilder cb, CodeElement e) {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(SQUARE)) {
                String name = i.name().stringValue();
                if (name.equals("ReCalculateCollide") || name.equals("ReCalculatePathFind") || name.equals("ReCalculateVisionBlocked")) {
                    if (local < 0) {   // on top of the first call's own arguments: the stack below stays
                        local = cb.allocateLocal(TypeKind.BOOLEAN);
                        arguments(cb);
                        cb.invokestatic(SELF, "begin", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_boolean));
                        cb.istore(local);
                    }
                    var skip = cb.newLabel();
                    var next = cb.newLabel();
                    cb.iload(local).ifne(skip).with(e);
                    cb.goto_(next).labelBinding(skip);
                    cb.pop().pop().pop();   // receiver, other square, getter
                    cb.labelBinding(next);
                    calls++;
                    return;
                }
                if (name.equals("setBlockedGridPointers") && local >= 0 && ends++ == 0) {
                    arguments(cb);
                    cb.invokestatic(SELF, "end", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_boolean));
                }
            }
            cb.with(e);
        }

        @Override public void atEnd(CodeBuilder cb) { if (calls == 6 && ends > 0) done[0]++; }
    }

    private static final class GameSquares implements Squares {
        private static final class H {
            static final java.lang.invoke.VarHandle COLLIDE = Game.field(zombie.iso.IsoGridSquare.class, "collideMatrix", int.class),
                    PATH = Game.field(zombie.iso.IsoGridSquare.class, "pathMatrix", int.class),
                    VISION = Game.field(zombie.iso.IsoGridSquare.class, "visionMatrix", int.class);
        }

        public int x(Object s) { return ((zombie.iso.IsoGridSquare) s).getX(); }
        public int y(Object s) { return ((zombie.iso.IsoGridSquare) s).getY(); }
        public int z(Object s) { return ((zombie.iso.IsoGridSquare) s).getZ(); }

        public boolean uneven(Object s) {
            var q = (zombie.iso.IsoGridSquare) s;
            return q.HasStairs() || q.hasSlopedSurface();
        }

        public Object at(Object getter, int x, int y, int z) { return ((zombie.iso.IsoGridSquare.GetSquare) getter).getGridSquare(x, y, z); }

        public void bits(Object s, int[] out, int from) {
            var q = (zombie.iso.IsoGridSquare) s;
            out[from] = (int) H.COLLIDE.get(q);
            out[from + 1] = (int) H.PATH.get(q);
            out[from + 2] = (int) H.VISION.get(q);
        }
    }
}
