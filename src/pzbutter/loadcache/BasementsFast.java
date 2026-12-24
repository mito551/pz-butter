package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * basementsFast (audit B-04), three changes to zombie.basements.Basements: (1) addBasementBuildingDefsToMetaGrid asks
 * metaGrid.buildings.contains(def) for every basement building against a list of every building; the answer comes from an
 * identity set that follows the list's own appends. (2) map_basements.bin is read and written through 64 KB buffers (the same
 * wrappers regionWorkerFast uses). (3) chunkHasBasement and onNewChunkLoaded walk every placement for every chunk that streams
 * in; they walk {@link #candidates}, the placements that overlap the chunk, in the same order (the loops still test each one).
 */
@On(Threads.Kind.ANY)
public final class BasementsFast {
    private BasementsFast() {}

    static final String CLS = "zombie/basements/Basements";
    public static final Guard guard = new Guard("basementsFast");

    // ---- (1) contains ----
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("basementsFast");
    private static ArrayList<?> setList;
    private static final IdentityHashMap<Object, Boolean> set = new IdentityHashMap<>();
    private static Object pending;
    private static int setSize = -1;

    /** Start of addBasementBuildingDefsToMetaGrid: nothing from an earlier call is trusted. */
    public static synchronized void resetContains() { setList = null; pending = null; setSize = -1; set.clear(); }

    /** list.contains(o) for a list that only grows by the appends this call is followed by (BuildingDef has identity equals). */
    public static synchronized boolean contains(ArrayList<?> list, Object o) {
        if (!guard.on) return list.contains(o);
        WORK.increment();
        int n = list.size();
        if (setList == list && pending != null && n == setSize + 1 && list.get(n - 1) == pending) { set.put(pending, Boolean.TRUE); setSize = n; }
        else if (setList != list || n != setSize) {
            set.clear();
            for (int i = 0; i < n; i++) set.put(list.get(i), Boolean.TRUE);
            setList = list; setSize = n;
        }
        pending = null;
        boolean has = set.containsKey(o);
        if (!has) pending = o;   // the caller appends it next; checked by identity at the next call
        return has;
    }

    // ---- (3) candidates ----
    private static volatile int epoch;
    private static int builtEpoch = -1, builtSize = -1;
    private static ArrayList<?> builtFor;
    private static final HashMap<Long, ArrayList<Object>> index = new HashMap<>();
    private static final ArrayList<Object> NONE = new ArrayList<>();
    private static VarHandle PLACEMENTS, PX, PY, PW, PH;
    private static Class<?> placement;
    private static int memoWx = Integer.MIN_VALUE, memoWy, memoEpoch = -1;
    private static ArrayList<Object> memo;

    /** Called after every list change inside Basements. */
    public static void changed() { epoch++; }

    @Guarded("guard")
    public static void init() {
        try {
            placement = Class.forName("zombie.basements.BasementPlacement");
            PLACEMENTS = Game.field(zombie.basements.Basements.class, "basementPlacements", ArrayList.class);
            PX = Game.field(placement, "x", int.class); PY = Game.field(placement, "y", int.class);
            PW = Game.field(placement, "w", int.class); PH = Game.field(placement, "h", int.class);
        } catch (ClassNotFoundException e) { return; }
        if (PLACEMENTS != null && PX != null && PY != null && PW != null && PH != null) { guard.arm(); WorldExit.join("basementsFast", BasementsFast::forgetWorld); }
    }

    /** World exit: drop every reference to the finished world's building and placement lists. */
    static synchronized void forgetWorld() {
        resetContains();
        builtFor = null; builtEpoch = -1; builtSize = -1;
        index.clear();
        memo = null; memoWx = Integer.MIN_VALUE; memoEpoch = -1;
        epoch++;
    }

    static long key(int wx, int wy) { return ((long) wx << 32) | (wy & 0xffffffffL); }

    /** Fills the index from the placements: each lands in every chunk (8 x 8 squares) it overlaps, in list order. */
    static void build(List<?> list, java.util.function.ToIntFunction<Object> x, java.util.function.ToIntFunction<Object> y,
                      java.util.function.ToIntFunction<Object> w, java.util.function.ToIntFunction<Object> h) {
        index.clear();
        for (Object p : list) {
            int x0 = x.applyAsInt(p), y0 = y.applyAsInt(p), x1 = x0 + w.applyAsInt(p) + 1, y1 = y0 + h.applyAsInt(p) + 1;   // as the loops: w + 1, h + 1
            for (int cx = Math.floorDiv(x0, 8); cx <= Math.floorDiv(x1 - 1, 8); cx++)
                for (int cy = Math.floorDiv(y0, 8); cy <= Math.floorDiv(y1 - 1, 8); cy++)
                    index.computeIfAbsent(key(cx, cy), k -> new ArrayList<>()).add(p);
        }
    }

    static ArrayList<Object> at(int wx, int wy) { var l = index.get(key(wx, wy)); return l == null ? NONE : l; }

    /** The placements overlapping the chunk, in list order. Whatever goes wrong, the full list. */
    @SuppressWarnings("unchecked")
    public static synchronized ArrayList<?> candidates(Object basements, Object chunk) {
        ArrayList<?> all = (ArrayList<?>) (PLACEMENTS != null ? PLACEMENTS.get(basements) : Game.peek(basements.getClass(), "basementPlacements", basements));
        if (!guard.on || PX == null) return all;
        try {
            var c = (zombie.iso.IsoChunk) chunk;
            if (memo != null && memoWx == c.wx && memoWy == c.wy && memoEpoch == epoch && builtFor == all && builtSize == all.size()) return memo;
            if (builtFor != all || builtEpoch != epoch || builtSize != all.size()) {
                build(all, p -> (int) PX.get(p), p -> (int) PY.get(p), p -> (int) PW.get(p), p -> (int) PH.get(p));
                builtFor = all; builtEpoch = epoch; builtSize = all.size();
            }
            memo = at(c.wx, c.wy); memoWx = c.wx; memoWy = c.wy; memoEpoch = epoch;
            return memo;
        } catch (Throwable t) { guard.fail(t); return all; }
    }

    // ---- the rewrite ----
    private static boolean is(CodeElement e, String owner, String... names) {
        if (!(e instanceof InvokeInstruction i) || !i.owner().asInternalName().equals(owner)) return false;
        for (String n : names) if (i.name().equalsString(n)) return true;
        return false;
    }

    private static boolean mutator(CodeElement e) { return is(e, "java/util/ArrayList", "add", "clear", "remove", "addAll", "set"); }
    private static boolean contains(CodeElement e) { return is(e, "java/util/ArrayList", "contains"); }
    private static boolean placements(CodeElement e) { return e instanceof FieldInstruction f && f.name().equalsString("basementPlacements") && f.opcode() == java.lang.classfile.Opcode.GETFIELD; }

    /** Null unless the class has exactly one contains call, and the two chunk methods one placements read each at least. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null || Rewrites.count(m, BasementsFast::contains) != 1 || Rewrites.count(m, RegionWorkerFast::isIn) < 1) return pzbutter.Miss.because("BasementsFast.rewrite: m == null || Rewrites.count(m, BasementsFast::contains) != 1 || Rewrites.count(m, RegionWo");
        for (var mm : m.methods()) if (mm.code().isPresent() && mm.code().get().elementList().stream().anyMatch(e -> is(e, "pzbutter/BasementsFast", "changed"))) return pzbutter.Miss.because("BasementsFast.rewrite: for (var mm : m.methods()) if (mm.code().isPresent() && mm.code().get().elementList().stre");
        for (String n : new String[] {"chunkHasBasement", "onNewChunkLoaded"}) {   // every method of that name (the transform matches by name) must be an instance method taking the chunk and read basementPlacements, or the rewrite's aload(1) is wrong
            int named = 0;
            for (var mm : m.methods()) {
                if (!mm.methodName().equalsString(n)) continue;
                named++;
                if (mm.flags().has(java.lang.reflect.AccessFlag.STATIC) || mm.methodTypeSymbol().parameterCount() != 1
                    || !mm.methodTypeSymbol().parameterType(0).descriptorString().equals("Lzombie/iso/IsoChunk;") || mm.code().isEmpty()
                    || mm.code().get().elementList().stream().noneMatch(BasementsFast::placements)) return pzbutter.Miss.because("BasementsFast.rewrite: || mm.code().get().elementList().stream().noneMatch(BasementsFast::placements))");
            }
            if (named == 0) return pzbutter.Miss.because("BasementsFast.rewrite: named == 0");
        }
        ClassDesc me = ClassDesc.of("pzbutter.BasementsFast");
        ClassDesc ins = ClassDesc.of("java.io.InputStream"), outs = ClassDesc.of("java.io.OutputStream"), al = ClassDesc.of("java.util.ArrayList");
        MethodTypeDesc none = MethodTypeDesc.of(ConstantDescs.CD_void);
        java.util.Set<String> special = java.util.Set.of("chunkHasBasement", "onNewChunkLoaded", "addBasementBuildingDefsToMetaGrid");
        ClassTransform all = ClassTransform.ACCEPT_ALL;
        for (String name : special) all = all.andThen(ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString(name), body(me, ins, outs, al, none, name)));
        all = all.andThen(ClassTransform.transformingMethodBodies(x -> !special.contains(x.methodName().stringValue()), body(me, ins, outs, al, none, "")));
        return FastTransform.classFile(loader).transformClass(m, all);
    }

    private static CodeTransform body(ClassDesc me, ClassDesc ins, ClassDesc outs, ClassDesc al, MethodTypeDesc none, String name) {
        boolean chunkLoop = name.equals("chunkHasBasement") || name.equals("onNewChunkLoaded");
        boolean addDefs = name.equals("addBasementBuildingDefsToMetaGrid");
        return new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { if (addDefs) cb.invokestatic(me, "resetContains", none); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (chunkLoop && placements(e)) { cb.aload(1).invokestatic(me, "candidates", MethodTypeDesc.of(al, ConstantDescs.CD_Object, ConstantDescs.CD_Object)); return; }
                if (addDefs && contains(e)) { cb.invokestatic(me, "contains", MethodTypeDesc.of(ConstantDescs.CD_boolean, al, ConstantDescs.CD_Object)); return; }
                if (RegionWorkerFast.isIn(e)) { cb.invokestatic(ClassDesc.of("pzbutter.RegionWorkerFast"), "bufIn", MethodTypeDesc.of(ins, ins)).with(e); return; }
                if (RegionWorkerFast.isOut(e)) { cb.invokestatic(ClassDesc.of("pzbutter.RegionWorkerFast"), "bufOut", MethodTypeDesc.of(outs, outs)).with(e); return; }
                cb.with(e);
                if (mutator(e)) cb.invokestatic(me, "changed", none);
            }
        };
    }
}
