package pzbutter;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LocalVariable;
import java.lang.classfile.instruction.LocalVariableType;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.sprite.IsoSprite;
import zombie.network.GameClient;

/** ViewpointPhysicsProps mod patch state: startup check, PZArrayList compat rewriter, and all item gates/memos. */
public final class VppState {
    private VppState() {}

    /** Entry point run once by Addons.refresh when ViewpointPhysicsProps becomes enabled. */
    public static void start() {
        Compat.install();   // first: the target's classes must not run before they are rewritten
        RemoteFloor.install();
        try {
            try { Addons.vppFound = String.valueOf(AddonGate.cls("vpp.Main").getField("VERSION").get(null)); } catch (Throwable ignored) { }
            Targets.check(VppState::bytes);
        } catch (Throwable t) {
            System.out.println("[PZ Butter VPP] target check failed: " + t);
        }
    }

    private static byte[] bytes(String cls) {
        String path = cls.replace('.', '/') + ".class";
        for (ClassLoader l : new ClassLoader[] {VppState.class.getClassLoader(), Thread.currentThread().getContextClassLoader(), ClassLoader.getSystemClassLoader()}) {
            if (l == null) continue;
            try (InputStream in = l.getResourceAsStream(path)) {
                if (in != null) return in.readAllBytes();
            } catch (java.io.IOException ignored) { }
        }
        return null;
    }

    /** Every method a VPP item hooks or borrows; a missing one switches only that item off. */
    public static final class Targets {
        public record Target(AddonGate gate, String cls, String method, String desc) {}

        public static final List<Target> ALL = List.of(
            new Target(Follow.gate, "vpp.Render", "follow", "(Lviewpoint/render/ModelDraws;ILjava/lang/Object;)V"),
            new Target(OldWorld.gate, "vpp.Render", "draw", "(Ljava/lang/Object;I)V"),
            new Target(Nums.gate, "vpp.Shape", "nums", "(Ljava/lang/String;I)[F"),
            new Target(ZombieGuard.gate, "vpp.RealCollision", "ignoreSquare", "(Lzombie/characters/IsoGameCharacter;Lzombie/iso/IsoGridSquare;Z)Z"),
            new Target(RemoteFloor.gate, "vpp.RealCollision", "applies", "(Lzombie/characters/IsoGameCharacter;)Z"),
            new Target(RemoteFloor.gate, "vpp.UnderStairs", "onFloor", "(Lzombie/characters/IsoGameCharacter;Lzombie/iso/IsoGridSquare;)Z"),
            new Target(StepMemo.gate, "vpp.Steps", "heightAboveFloor", "(Lzombie/characters/IsoGameCharacter;F)F"),
            new Target(StepMemo.gate, "vpp.Engine", "frameNo", "()I"),
            new Target(ScanRate.gate, "vpp.Posed", "scan", "(III)V"),
            new Target(Bake.gate, "vpp.Posed", "claim", "(Ljava/lang/Object;)Z"),
            new Target(Bake.gate, "vpp.Posed", "take", "(Lzombie/iso/IsoGridSquare;)V"),
            new Target(Bake.gate, "vpp.Posed", "registered", "(Lzombie/iso/IsoObject;)Z"),
            new Target(Bake.gate, "vpp.Engine", "hidden", "(Lzombie/iso/IsoObject;)Z"),
            new Target(Bake.gate, "vpp.Props", "kind", "(Lzombie/iso/IsoObject;)Lvpp/Props$Kind;"),
            new Target(Bake.gate, "vpp.Rides", "kindOf", "(Lzombie/iso/sprite/IsoSprite;)I"),
            new Target(KindMemo.gate, "vpp.Props", "kind", "(Lzombie/iso/sprite/IsoSprite;)Lvpp/Props$Kind;"),
            new Target(KindMemo.gate, "vpp.Props", "kind", "(Lzombie/iso/IsoObject;)Lvpp/Props$Kind;"),
            new Target(KindMemo.gate, "vpp.Rides", "kindOf", "(Lzombie/iso/sprite/IsoSprite;)I"));

        public static void check(Function<String, byte[]> classBytes) {
            for (Target t : ALL) {
                if (!t.gate().on) continue;
                try {
                    if (!has(classBytes.apply(t.cls()), t.method(), t.desc())) t.gate().off("missing " + t.cls() + "." + t.method() + t.desc());
                } catch (Throwable e) {
                    t.gate().off("cannot read " + t.cls() + ": " + e);
                }
            }
        }

        public static boolean has(byte[] cls, String method, String desc) {
            return cls != null && ClassFile.of().parse(cls).methods().stream()
                .anyMatch(m -> m.methodName().equalsString(method) && m.methodType().equalsString(desc));
        }

        private Targets() {}
    }

    /**
     * I-186: Viewpoint draws the next world behind the loading screen already, but vpp.World keeps the last world's cell until the mod's
     * first tick in the new one, and that cell has no chunk maps any more: one error per prop. The mod draws nothing until it has the new
     * cell. Its lists stay as they are: they can hold props of the new world by then, and nobody else draws those.
     */
    public static final class OldWorld {
        public static final AddonGate gate = new AddonGate(Addons.VPP, "oldWorld");
        private static VarHandle cell;

        public static boolean stale() throws ReflectiveOperationException {
            if (!gate.on) return false;
            if (cell == null) cell = AddonGate.staticField(AddonGate.cls("vpp.World"), "cell", IsoCell.class);
            return stale((IsoCell) cell.get(), IsoWorld.instance == null ? null : IsoWorld.instance.currentCell);
        }

        /** No cell at all is the mod's own case: it then asks for no square. */
        static boolean stale(Object known, Object current) { return known != null && known != current; }

        private OldWorld() {}
    }

    /** vpp.Shape.nums: the n numbers after a line's first word; missing ones are 0, more are left out, as {@code line.split("\\s+")} has it. */
    public static final class Nums {
        public static final AddonGate gate = new AddonGate(Addons.VPP, "shapeNums");
        private static final float[] POW10 = {1f, 1e1f, 1e2f, 1e3f, 1e4f, 1e5f, 1e6f, 1e7f, 1e8f, 1e9f, 1e10f};

        /** null: the original answers (switched off, or a number it would throw for). */
        public static float[] of(String line, int n) {
            if (!gate.on) return null;
            try {
                float[] out = new float[n];
                int at = 0, len = line.length();
                // skip word 0
                while (at < len && !space(line.charAt(at))) at++;
                while (at < len && space(line.charAt(at))) at++;
                for (int word = 0; word < n && at < len; word++) {
                    int from = at;
                    while (at < len && !space(line.charAt(at))) at++;
                    out[word] = parseFloatFast(line, from, at);
                    while (at < len && space(line.charAt(at))) at++;
                }
                return out;
            } catch (RuntimeException e) { return null; }
        }

        /** Zero-alloc exact IEEE-754 decimal float parser for <=7 significant digits and <=10 frac digits; falls back to Float.parseFloat otherwise. */
        private static float parseFloatFast(String s, int from, int to) {
            int i = from;
            boolean neg = false;
            char c = s.charAt(i);
            if (c == '-') { neg = true; i++; }
            else if (c == '+') i++;
            if (i >= to) return Float.parseFloat(s.substring(from, to));
            int mant = 0, sig = 0, frac = 0;
            boolean dot = false, any = false;
            for (; i < to; i++) {
                c = s.charAt(i);
                if (c >= '0' && c <= '9') {
                    any = true;
                    int d = c - '0';
                    if (mant != 0 || d != 0) {
                        if (++sig > 7) return Float.parseFloat(s.substring(from, to));
                        mant = mant * 10 + d;
                    }
                    if (dot) frac++;
                } else if (c == '.' && !dot) {
                    dot = true;
                } else {
                    return Float.parseFloat(s.substring(from, to));
                }
            }
            if (!any || frac > 10) return Float.parseFloat(s.substring(from, to));
            float v = frac == 0 ? (float) mant : (float) mant / POW10[frac];
            return neg ? -v : v;
        }

        private static boolean space(char c) { return c == ' ' || c >= '\t' && c <= '\r'; }

        private Nums() {}
    }

    /** P3: vpp.RealCollision.ignoreSquare can only change the game's answer for a local player, and with {@link RemoteFloor} for another player's copy. */
    public static final class ZombieGuard {
        public static final AddonGate gate = new AddonGate(Addons.VPP, "zombieGuard");
        public static final AddonCheck check = new AddonCheck(gate, 5000);
        public static boolean predicts(boolean isPlayer, boolean isLocal) { return !isPlayer || !isLocal; }
        private ZombieGuard() {}
    }

    /** P5: how often the target's safety sweep (vpp.Posed.scan) runs. */
    public static final class ScanRate {
        public static final AddonGate gate = AddonGate.held(Addons.VPP, "scanRate");
        public static int every = Math.max(1, Integer.getInteger("pzbutter.vpp.scanEvery", 4));
        private static int calls;

        public static boolean skip() {
            if (!gate.on) return false;
            calls = (calls + 1) % every;
            return calls != 0;
        }

        private ScanRate() {}
    }

    /** P2: the call vpp.Render.follow makes by reflection for every drawn body, through one MethodHandle. */
    public static final class Follow {
        public static final AddonGate gate = new AddonGate(Addons.VPP, "follow");

        private static final class H {
            static final MethodHandle HANDLE;
            static final Throwable ERR;
            static {
                MethodHandle h = null; Throwable err = null;
                try {
                    Class<?> motion = AddonGate.cls("viewpoint.models.ModelMotion"), draws = AddonGate.cls("viewpoint.render.ModelDraws");
                    h = MethodHandles.privateLookupIn(motion, MethodHandles.lookup())
                        .findStatic(motion, "follow", MethodType.methodType(void.class, draws, int.class, Object.class, int.class))
                        .asType(MethodType.methodType(void.class, Object.class, int.class, Object.class, int.class));
                } catch (Throwable t) { err = t; }
                HANDLE = h;
                ERR = err;
            }
        }

        public static boolean call(Object md, int n, Object key) {
            if (!gate.on) return false;
            if (H.HANDLE == null) {
                gate.off(String.valueOf(H.ERR));
                return false;
            }
            try {
                H.HANDLE.invokeExact(md, n, key, 0);
                return true;
            } catch (Throwable t) {
                gate.fail(t);
                return false;
            }
        }

        private Follow() {}
    }

    /** C-205b: direct-mapped per-sprite cache of vpp.Props.kind and vpp.Rides.kindOf (zero-alloc flat arrays). */
    public static final class KindMemo {
        public static final AddonGate gate = new AddonGate(Addons.VPP, "kindMemo");
        public static final AddonCheck check = new AddonCheck(gate, 5000);
        public static final Object MISS = new Object();
        public static final int RIDE_MISS = Integer.MIN_VALUE;

        private static final int SLOTS = 2048;
        private static final Object[] kSprite = new Object[SLOTS], kKind = new Object[SLOTS];
        private static final String[] kName = new String[SLOTS];
        private static final Object[] rSprite = new Object[SLOTS];
        private static final String[] rName = new String[SLOTS];
        private static final int[] rRide = new int[SLOTS];

        private static int slot(Object sprite) { return System.identityHashCode(sprite) & (SLOTS - 1); }

        public static Object kind(Object sprite, String name) {
            int i = slot(sprite);
            return kSprite[i] == sprite && kName[i] == name ? kKind[i] : MISS;
        }

        public static void putKind(Object sprite, String name, Object kind) {
            int i = slot(sprite);
            kSprite[i] = sprite; kName[i] = name; kKind[i] = kind;
        }

        public static int ride(Object sprite, String name) {
            int i = slot(sprite);
            return rSprite[i] == sprite && rName[i] == name ? rRide[i] : RIDE_MISS;
        }

        public static void putRide(Object sprite, String name, int ride) {
            int i = slot(sprite);
            rSprite[i] = sprite; rName[i] = name; rRide[i] = ride;
        }

        static void clear() {
            Arrays.fill(kSprite, null); Arrays.fill(kName, null); Arrays.fill(kKind, null);
            Arrays.fill(rSprite, null); Arrays.fill(rName, null);
        }

        private KindMemo() {}
    }

    /** P4: vpp.Steps.heightAboveFloor memo per character within one target frame (zero-alloc primitive cache). */
    public static final class StepMemo {
        public static final AddonGate gate = new AddonGate(Addons.VPP, "stepMemo");
        public static final AddonCheck check = new AddonCheck(gate, 5000);
        private static final IntSupplier DEFAULT_FRAME = new IntSupplier() {
            private MethodHandle h;
            @Override public int getAsInt() {
                try {
                    if (h == null) {
                        Class<?> engine = AddonGate.cls("vpp.Engine");
                        h = MethodHandles.privateLookupIn(engine, MethodHandles.lookup()).findStatic(engine, "frameNo", MethodType.methodType(int.class));
                    }
                    return (int) h.invokeExact();
                } catch (Throwable t) { throw new IllegalStateException("vpp.Engine.frameNo", t); }
            }
        };
        public static IntSupplier frame = DEFAULT_FRAME;

        // Local players are 1..4; open linear table grows only if >4 characters ever hit within one frame.
        private static Object[] chars = new Object[4];
        private static float[] xs = new float[4], ys = new float[4], zs = new float[4], vans = new float[4], ress = new float[4];
        private static int count;
        private static int memoFrame;
        static { WorldExit.join("modViewpointPhysicsProps", StepMemo::clear).off(() -> gate.off("world exit")).holds(() -> count); }

        private static void clear() {
            Arrays.fill(chars, 0, count, null);
            count = 0;
        }

        private static void roll() {
            int f = frame.getAsInt();
            if (f != memoFrame) {
                if (count > 0) { Arrays.fill(chars, 0, count, null); count = 0; }
                memoFrame = f;
            }
        }

        /** NaN: not known this frame. */
        public static float get(Object c, float x, float y, float z, float vanilla) {
            roll();
            for (int i = 0; i < count; i++) {
                if (chars[i] == c) return xs[i] == x && ys[i] == y && zs[i] == z && vans[i] == vanilla ? ress[i] : Float.NaN;
            }
            return Float.NaN;
        }

        public static void put(Object c, float x, float y, float z, float vanilla, float result) {
            roll();
            for (int i = 0; i < count; i++) {
                if (chars[i] == c) { xs[i] = x; ys[i] = y; zs[i] = z; vans[i] = vanilla; ress[i] = result; return; }
            }
            if (count == chars.length) {
                int n = chars.length * 2;
                chars = Arrays.copyOf(chars, n);
                xs = Arrays.copyOf(xs, n); ys = Arrays.copyOf(ys, n); zs = Arrays.copyOf(zs, n);
                vans = Arrays.copyOf(vans, n); ress = Arrays.copyOf(ress, n);
            }
            int i = count++;
            chars[i] = c; xs[i] = x; ys[i] = y; zs[i] = z; vans[i] = vanilla; ress[i] = result;
        }

        private StepMemo() {}
    }

    /** P6 (held): untouched upright props stay in Viewpoint's chunk mesh. */
    public static final class Bake {
        public static final AddonGate gate = AddonGate.held(Addons.VPP, "bake");

        public static boolean bake(boolean isProp, boolean hidden, boolean ride, boolean posed) {
            return isProp && !hidden && !ride && !posed;
        }

        public static <T> boolean skipTake(List<T> objs, Predicate<? super T> bakes, Predicate<? super T> needsTake) {
            boolean any = false;
            for (int i = 0, n = objs.size(); i < n; i++) {
                T o = objs.get(i);
                if (bakes.test(o)) any = true;
                else if (needsTake.test(o)) return false;
            }
            return any;
        }

        private static final Predicate<Object> BAKES = o -> bakeable((IsoObject) o);
        private static final Predicate<Object> NEEDS_TAKE = o -> {
            IsoObject i = (IsoObject) o;
            return i != null && isProp(i) && !hidden(i) && !registered(i);
        };

        public static boolean bakeable(IsoObject o) {
            if (o == null || !isProp(o)) return false;
            return bake(true, hidden(o), ride(o), o.hasModData() && o.getModData().rawget("vppPose") != null);
        }

        @SuppressWarnings("unchecked")
        public static boolean skipSquare(IsoGridSquare g) {
            return skipTake((List<Object>) objects(g), BAKES, NEEDS_TAKE);
        }

        private static List<?> objects(IsoGridSquare g) {
            try { return (List<?>) (Object) Handles.OBJECTS.invokeExact(g); } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        private static boolean isProp(IsoObject o) {
            try { return (Object) Handles.KIND.invokeExact(o) != null; } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        private static boolean hidden(IsoObject o) {
            try { return (boolean) Handles.HIDDEN.invokeExact(o); } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        private static boolean registered(IsoObject o) {
            try { return (boolean) Handles.REGISTERED.invokeExact(o); } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        private static boolean ride(IsoObject o) {
            try { return (int) Handles.RIDE.invokeExact(o.getSprite()) != 0; } catch (Throwable t) { throw new IllegalStateException(t); }
        }

        private static final class Handles {
            static final MethodHandle KIND, HIDDEN, REGISTERED, RIDE, OBJECTS;
            static {
                try {
                    OBJECTS = MethodHandles.lookup().unreflect(IsoGridSquare.class.getMethod("getObjects"))
                        .asType(MethodType.methodType(Object.class, IsoGridSquare.class));
                    Class<?> kind = AddonGate.cls("vpp.Props$Kind");
                    KIND = find("vpp.Props", "kind", kind, IsoObject.class).asType(MethodType.methodType(Object.class, IsoObject.class));
                    HIDDEN = find("vpp.Engine", "hidden", boolean.class, IsoObject.class);
                    REGISTERED = find("vpp.Posed", "registered", boolean.class, IsoObject.class);
                    RIDE = find("vpp.Rides", "kindOf", int.class, IsoSprite.class);
                } catch (Throwable t) { throw new IllegalStateException(t); }
            }

            private static MethodHandle find(String owner, String name, Class<?> ret, Class<?> arg) throws ReflectiveOperationException {
                Class<?> c = AddonGate.cls(owner);
                return MethodHandles.privateLookupIn(c, MethodHandles.lookup()).findStatic(c, name, MethodType.methodType(ret, arg));
            }
        }

        private Bake() {}
    }

    /**
     * C-506: in multiplayer the mod lets only the player at this PC step onto a square of measured furniture (or under stairs). Another
     * player's copy still ran into the whole square, was sent on a detour round it and jumped after its owner. The mod's own two checks
     * ask {@link #local} instead of IsoPlayer.isLocalPlayer(); every other rule in them stays the mod's.
     */
    public static final class RemoteFloor implements ClassFileTransformer {
        public static final AddonGate gate = new AddonGate(Addons.VPP, "remoteFloor");
        private static final ClassDesc PLAYER = ClassDesc.of("zombie.characters.IsoPlayer"), HERE = ClassDesc.of("pzbutter.VppState$RemoteFloor");
        private static final MethodTypeDesc ASK = MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_boolean, PLAYER);

        private RemoteFloor() {}

        /** The player at this PC, or on a server's client any other player. */
        public static boolean local(IsoPlayer p) { return p.isLocalPlayer() || gate.on && GameClient.client && !p.isAnimal(); }

        static void install() {
            try {
                if (gate.on) weave(new RemoteFloor(), RemoteFloor::target, gate);
            } catch (Throwable t) { gate.off("install: " + t); }
        }

        static boolean target(String internalName) { return internalName.equals("vpp/RealCollision") || internalName.equals("vpp/UnderStairs"); }

        @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
            if (className == null || !target(className)) return null;
            try { return swap(bytes, loader); } catch (Throwable t) { gate.fail(t); return null; }
        }

        /** The class with that one question swapped, or null when it does not ask it. */
        public static byte[] swap(byte[] bytes, ClassLoader loader) {
            ClassModel m = ClassFile.of().parse(bytes);
            if (!target(m.thisClass().asInternalName())) return null;
            int[] n = {0};
            CodeTransform body = (cb, e) -> {
                if (e instanceof InvokeInstruction i && i.name().equalsString("isLocalPlayer") && i.owner().asInternalName().equals("zombie/characters/IsoPlayer")) {
                    n[0]++;
                    cb.invokestatic(HERE, "local", ASK);
                } else cb.with(e);
            };
            byte[] out = classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString("applies") || x.methodName().equalsString("onFloor"), body));
            return n[0] == 0 ? null : out;
        }
    }

    /** Adds a rewriter for the target's classes and runs it over those already loaded. */
    private static void weave(ClassFileTransformer t, Predicate<String> target, AddonGate gate) throws Exception {
        Instrumentation inst = ZbAccess.instrumentation();
        if (inst == null) { gate.off("no instrumentation from ZombieBuddy"); return; }
        inst.addTransformer(t, true);
        var loaded = new ArrayList<Class<?>>();
        for (Class<?> c : inst.getAllLoadedClasses()) if (target.test(c.getName().replace('.', '/')) && inst.isModifiableClass(c)) loaded.add(c);
        if (!loaded.isEmpty()) inst.retransformClasses(loaded.toArray(new Class<?>[0]));
    }

    private static ClassFile classFile(ClassLoader loader) {
        ClassLoader l = loader != null ? loader : ClassLoader.getSystemClassLoader();
        return ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL,
            ClassFile.ClassHierarchyResolverOption.of(ClassHierarchyResolver.ofResourceParsing(l).orElse(ClassHierarchyResolver.defaultResolver())));
    }

    /** Build-42.16+ PZArrayList -> java.util.List bytecode remap for vpp.* classes. */
    public static final class Compat implements ClassFileTransformer {
        static final String OLD = "zombie/util/list/PZArrayList";
        static final ClassDesc LIST = ClassDesc.of("java.util.List");
        public static final AddonGate gate = new AddonGate(Addons.VPP, "gameBuildCompat");
        public static volatile int rewritten;

        private Compat() {}

        public static void install() {
            try {
                if (ClassLoader.getSystemResource(OLD + ".class") != null) { gate.on = false; return; }
                weave(new Compat(), Compat::target, gate);
            } catch (Throwable t) {
                gate.off("install: " + t);
            }
        }

        static boolean target(String internalName) { return internalName.startsWith("vpp/") && !internalName.startsWith("vpp/perf/"); }

        @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
            if (!gate.on || className == null || !target(className)) return null;
            try {
                byte[] out = remap(bytes, loader);
                if (out != null) rewritten++;
                return out;
            } catch (Throwable t) {
                gate.fail(t);
                return null;
            }
        }

        public static byte[] remap(byte[] bytes, ClassLoader loader) {
            ClassModel m = ClassFile.of().parse(bytes);
            if (!names(m)) return pzbutter.Miss.because("VppState.remap: !names(m)");
            for (var f : m.fields()) if (f.fieldType().stringValue().contains(OLD)) return pzbutter.Miss.because("VppState.remap: for (var f : m.fields()) if (f.fieldType().stringValue().contains(OLD))");
            for (var x : m.methods()) if (x.methodType().stringValue().contains(OLD)) return pzbutter.Miss.because("VppState.remap: for (var x : m.methods()) if (x.methodType().stringValue().contains(OLD))");
            CodeTransform body = (cb, e) -> {
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(OLD)) {
                    cb.invoke(Opcode.INVOKEINTERFACE, LIST, i.name().stringValue(), swap(i.typeSymbol()), true);
                } else if (e instanceof InvokeInstruction i && i.type().stringValue().contains(OLD)) {
                    cb.invoke(i.opcode(), i.owner().asSymbol(), i.name().stringValue(), swap(i.typeSymbol()), i.isInterface());
                } else if (e instanceof TypeCheckInstruction t && t.type().asInternalName().equals(OLD)) {
                    if (t.opcode() == Opcode.CHECKCAST) cb.checkcast(LIST); else cb.instanceOf(LIST);
                } else if (e instanceof LocalVariable v && v.type().stringValue().contains(OLD)) {
                    cb.localVariable(v.slot(), v.name().stringValue(), LIST, v.startScope(), v.endScope());
                } else if (!(e instanceof LocalVariableType v && v.signature().stringValue().contains(OLD))) {
                    cb.with(e);
                }
            };
            byte[] out = classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(body));
            return names(ClassFile.of().parse(out)) ? null : out;
        }

        private static boolean names(ClassModel m) {
            for (PoolEntry p : m.constantPool()) if (p instanceof Utf8Entry u && u.stringValue().contains(OLD)) return true;
            return false;
        }

        private static MethodTypeDesc swap(MethodTypeDesc t) {
            return MethodTypeDesc.ofDescriptor(t.descriptorString().replace("L" + OLD + ";", LIST.descriptorString()));
        }
    }
}
