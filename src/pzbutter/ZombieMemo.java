package pzbutter;

import java.util.function.Function;

/** Plan 31 phase B: game-thread memos and cheaper checks for zombies. Plain-typed statics; game types stay in the holders and rewrites. */
public final class ZombieMemo {
    private ZombieMemo() {}

    static final Guard isLocalGuard = new Guard("isLocalFast");

    static void init() { lookupCheck = Settings.flag("devLookupMemoCheck"); lookupBad = lookupChecked = 0; ragdollBad = ragdollChecked = 0; isLocalGuard.arm(); paramGuard.arm(); propGuard.arm(); statsGuard.arm(); nearGuard.arm(); vehicleGuard.arm(); condGuard.arm(); edgeGuard.arm(); }

    // ---- actionGroupCache (B1) ----

    private static volatile Object zombieGroup, crawlerGroup;

    /** ActionGroup.getActionGroup(name) with the two zombie groups kept after the first non-null answer; any other name is stock. */
    public static Object actionGroup(String name) { return actionGroup(name, ZombieMemo::stockGroup); }

    private static Object stockGroup(String n) { return zombie.characters.action.ActionGroup.getActionGroup(n); }

    static Object actionGroup(String name, Function<String, Object> stock) {
        if ("zombie".equals(name)) { Object g = zombieGroup; if (g == null) { g = stock.apply(name); zombieGroup = g; } return g; }
        if ("zombie-crawler".equals(name)) { Object g = crawlerGroup; if (g == null) { g = stock.apply(name); crawlerGroup = g; } return g; }
        return stock.apply(name);
    }

    static void resetForTest() { zombieGroup = crawlerGroup = null; }

    // ---- isLocalFast (B2) ----

    /** 1 = answer true (single player: no NetworkComponent, the stock default is true), -1 = run stock. */
    public static int isLocalAnswer(boolean client, boolean server) { return client || server ? -1 : 1; }

    // ---- emitterParamSkip (B10) ----

    static final Guard paramGuard = new Guard("emitterParamSkip");

    /**
     * The sound parameters are recomputed when a sound waits to start, or when the emitter is not clear and the sound tick is due.
     * A character's parameters are all FMODLocalParameters: update() only writes the value into this emitter's running event
     * instances, and startEventInstance reads it when FMODSoundEmitter.tick (after updateEmitter's parameter update) starts a queued
     * sound. A clear emitter with nothing queued has no reader, so a silent character skips the whole walk.
     */
    static boolean paramsDue(boolean tickDue, boolean hasToStart, boolean emitterClear) { return hasToStart || (tickDue && !emitterClear); }

    // ---- renderLastFast (B15) ----

    static final Guard renderGuard = Guard.auto("renderLastFast");
    private static volatile Boolean renderSafe;

    private static final String[] UPDATERS = {"zombie/inventory/types/HandWeapon", "zombie/inventory/types/WeaponPart", "zombie/inventory/types/Radio",
        "zombie/inventory/types/DrainableComboItem"};
    private static final String[] SKIPPED_SUPERS = {"zombie/characters/IsoGameCharacter", "zombie/iso/IsoMovingObject"};

    /** Decided once: a character's items draw nothing after it (the vanilla updaters do not, and no Java mod hooks them or renderlast itself). */
    public static boolean renderLastSafe() {
        Boolean b = renderSafe;
        if (b == null) {
            boolean ok;
            try {
                ok = renderDecide(ModCompat.scanned() ? ModCompat.theirs() : null, ZbAccess.modSet(), ZombieMemo::renderlastEmpty);
            } catch (Throwable t) { ok = false; }
            renderSafe = b = ok;
            Log.say("renderLastFast: " + (ok ? "on" : "off (an updater item may draw, or a Java mod hooks renderlast)"));
        }
        return b;
    }

    /**
     * Safe when every vanilla updater's renderlast is empty and no other mod hooks it, or the super methods a skipped zombie does not
     * reach. Without a scan of the other mods (null) every ZombieBuddy mod must be PZ Butter's own; a null mod set is then unsafe.
     */
    static boolean renderDecide(java.util.List<ModCompat.Target> theirs, java.util.Set<String> mods, java.util.function.Predicate<String> bodyEmpty) {
        if (theirs == null) {
            if (mods == null) return false;
            for (String m : mods) if (!m.startsWith("PZButter") && !m.equalsIgnoreCase("ZombieBuddy")) return false;
        } else {
            for (String c : SKIPPED_SUPERS) if (ModCompat.hooks(theirs, c.replace('/', '.'), "renderlast")) return false;
            for (String c : UPDATERS) if (ModCompat.hooks(theirs, c.replace('/', '.'), "renderlast")) return false;
        }
        for (String c : UPDATERS) if (!bodyEmpty.test(c)) return false;
        return true;
    }

    /** Static-final VarHandles for IsoZombie.renderlast checks so C2 compiles field reads to single movs without polymorphic calls. */
    private static final class RenderLastF {
        static final java.lang.invoke.VarHandle OUTLINE = Game.field(zombie.iso.IsoObject.class, "isOutlineHighlight", byte.class);
        static final java.lang.invoke.VarHandle CHAT = Game.field(zombie.characters.IsoGameCharacter.class, "chatElement", zombie.chat.ChatElement.class);
        static final java.lang.invoke.VarHandle HAS_CHAT = Game.field(zombie.chat.ChatElement.class, "hasChatToDisplay", boolean.class);
        static final boolean OK = OUTLINE != null && CHAT != null && HAS_CHAT != null;
    }

    /**
     * IsoZombie.renderlast has nothing to draw: no outline to take back, no speech, no debug drawing (its options exist only in debug
     * mode); the name above the head belongs to players. The place on the screen it would store is stored here.
     */
    @Guarded(value = "renderGuard", orElse = "false", check = true)
    public static boolean nothingLast(Object self) {
        if (zombie.core.Core.debug) return false;
        Boolean safe = renderSafe;
        if (safe != Boolean.TRUE && !renderSafeSlow(safe)) return false;
        zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) self;
        if (RenderLastF.OK) {
            byte mask = (byte) RenderLastF.OUTLINE.get(z);
            if (mask != 0 && outlineActive(mask)) return false;
            var chat = (zombie.chat.ChatElement) RenderLastF.CHAT.get(z);
            if ((boolean) RenderLastF.HAS_CHAT.get(chat)) return false;
        } else {
            if (z.getChatElement().getHasChatToDisplay() || z.isOutlineHighlight(zombie.iso.IsoCamera.frameState.playerIndex)) return false;
        }
        if (z.sx == 0f) computeScreenPos(z);
        return true;
    }

    private static boolean renderSafeSlow(Boolean safe) { return safe == null && renderLastSafe(); }

    private static boolean outlineActive(byte mask) { return (mask & (1 << zombie.iso.IsoCamera.frameState.playerIndex)) != 0; }

    private static void computeScreenPos(zombie.characters.IsoZombie z) {
        var def = z.def;
        if (def == null) return;
        float x = z.getX() + def.offX, y = z.getY() + def.offY, h = z.getZ() + def.offZ;
        z.sx = zombie.iso.IsoUtils.XToScreen(x, y, h, 0) - (z.offsetX - 8f);
        z.sy = zombie.iso.IsoUtils.YToScreen(x, y, h, 0) - (z.offsetY - 60f);
    }

    /** True when the class (or its nearest superclass declaring it) has a renderlast()V that is just a return. A failure answers false. */
    static boolean renderlastEmpty(String internalName) {
        try {
            String n = internalName;
            while (n != null && !n.equals("java/lang/Object")) {
                byte[] b;
                try (var in = ClassLoader.getSystemResourceAsStream(n + ".class")) { if (in == null) return false; b = in.readAllBytes(); }
                var m = java.lang.classfile.ClassFile.of().parse(b);
                var mm = Rewrites.method(m, "renderlast", "()V");
                if (mm != null) {
                    var code = mm.code().orElse(null);
                    if (code == null) return false;
                    var ins = code.elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
                    return ins.size() == 1 && ((java.lang.classfile.Instruction) ins.get(0)).opcode() == java.lang.classfile.Opcode.RETURN;
                }
                n = m.superclass().map(x -> x.asInternalName()).orElse(null);
            }
            return false;
        } catch (Throwable t) { return false; }
    }

    // ---- stateParamMemo (B4) ----

    /** State.Param.get's computeIfAbsent without the per-read lambda: get, then the supplier on a miss, stored only when non-null. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object paramGet(java.util.Map m, Object key, java.util.function.Supplier<?> dflt) {
        Object v = m.get(key);
        if (v != null) return v;
        v = dflt.get();
        if (v != null) m.put(key, v);
        return v;
    }

    // ---- ragdollGate (B5) ----

    /** Animation players that currently hold a ragdoll controller (any thread). */
    static final java.util.concurrent.atomic.AtomicInteger RAGDOLL_LIVE = new java.util.concurrent.atomic.AtomicInteger();

    /** AnimationPlayer's two writes of ragdollController (call site rewritten): keeps the count in step with the field. */
    public static void ragdollChanged(Object next, Object old) {
        if ((next != null) != (old != null)) RAGDOLL_LIVE.addAndGet(next != null ? 1 : -1);
    }

    /** True when no animation player holds a ragdoll controller: the three ragdoll questions are all false. */
    public static boolean ragdollNone() { return ragdollWritesOk && RAGDOLL_LIVE.get() == 0; }

    /** Set once the AnimationPlayer half of ragdollGate is installed: without it the live count is not kept, so the gate stays inert. */
    static volatile boolean ragdollWritesOk;

    /**
     * devRagdollGateCheck: with the key on the gate does not answer; the stock body runs and each answer it returns is passed here. An answer
     * of true while no controller is held is a difference (the first 10 are logged).
     */
    public static void ragdollVerify(int answer) {
        ragdollChecked++;
        if (answer != 0 && ragdollNone() && ragdollBad++ < 10) Log.say("ragdollGate: a ragdoll question answered true while no controller is held");
    }

    static long ragdollBad, ragdollChecked;

    /** Scene end (C-024): one line per dev check that is on, so "0 differences in N checks" cannot be mistaken for "the check did not run". Never throws. */
    public static void report() {
        try {
            if (Settings.flag("devRagdollGateCheck")) Log.say("devRagdollGateCheck: " + ragdollBad + " differences in " + ragdollChecked + " checks");
            if (lookupCheck) Log.say("devLookupMemoCheck: " + lookupBad + " differences in " + lookupChecked + " checks");
        } catch (Throwable ignored) { /* a report must not break the scene end */ }
    }

    /** 0 = answer false, -1 = run stock. */
    static int ragdollAnswer(int live) { return live == 0 ? 0 : -1; }

    // ---- boneIndexCache (B7) ----

    /** Per AnimationPlayer memo of (bone name, index) for its current skinning bone map: eight pairs, identity then equals, misses not stored. */
    public static final class Bone {
        private java.util.HashMap<String, Integer> data;
        private final String[] names = new String[8];
        private final int[] idx = new int[8];
        private int n;

        /** The answer of AnimationPlayer.getSkinningBoneIndex(name, dflt) for this bone map (main thread only). */
        public int index(java.util.HashMap<String, Integer> map, String name, int dflt) {
            if (map == null || name == null) return stock(map, name, dflt);
            if (map != data) { data = map; n = 0; }
            for (int i = 0; i < n; i++) if (names[i] == name) return idx[i];
            for (int i = 0; i < n; i++) if (names[i].equals(name)) return idx[i];
            Integer v = map.get(name);
            if (v == null) return dflt;
            if (n < 8) { names[n] = name; idx[n++] = v; }
            return v;
        }

        private static int stock(java.util.HashMap<String, Integer> map, String name, int dflt) {
            return map != null && map.containsKey(name) ? map.get(name) : dflt;
        }
    }

    /** The memo is used on the main thread only; every other thread (the bone workers) runs stock. */
    public static boolean boneMain() { return Threads.main(); }

    // ---- propIdCache (B17) ----

    static final Guard propGuard = new Guard("propIdCache");
    /** Bumped when the alias map is regenerated (TilePropertyAliasMap.Generate exit): every cached id is dropped. */
    static volatile int propGen;

    private static final class PropIds {
        final int gen; final int[] v = new int[256];   // stored id + 2; 0 = not asked yet
        PropIds(int gen) { this.gen = gen; }
    }

    private static volatile PropIds propIds;
    static final int PROP_MISS = Integer.MIN_VALUE;

    static int propPeek(int ordinal, int gen) {
        PropIds h = propIds;
        if (h == null || h.gen != gen || ordinal < 0 || ordinal >= h.v.length) return PROP_MISS;
        int x = h.v[ordinal];
        return x == 0 ? PROP_MISS : x - 2;
    }

    static void propStore(int ordinal, int gen, int id) {
        PropIds h = propIds;
        if (h == null || h.gen != gen) propIds = h = new PropIds(gen);
        if (ordinal >= 0 && ordinal < h.v.length) h.v[ordinal] = id + 2;
    }

    /** The property id of an IsoPropertyType, from the cache while the alias map generation is unchanged. */
    static int propId(int ordinal, int gen, java.util.function.IntSupplier byName) {
        int c = propPeek(ordinal, gen);
        if (c != PROP_MISS) return c;
        int id = byName.getAsInt();
        propStore(ordinal, gen, id);
        return id;
    }

    /** Called from the rewritten PropertyContainer.get/has(IsoPropertyType). Never throws: a failure asks the alias map directly. */
    public static int propId(Object type) {
        zombie.core.properties.IsoPropertyType t = (zombie.core.properties.IsoPropertyType) type;
        try {
            if (propGuard.on) {
                int gen = propGen, c = propPeek(t.ordinal(), gen);
                if (c != PROP_MISS) return c;
                int id = zombie.core.TilePropertyAliasMap.instance.getIDFromPropertyName(t.getName());
                propStore(t.ordinal(), gen, id);
                return id;
            }
        } catch (Throwable e) { propGuard.fail(e); }
        return zombie.core.TilePropertyAliasMap.instance.getIDFromPropertyName(t.getName());
    }

    // ---- zombieStatsFold (B14) ----

    static final Guard statsGuard = new Guard("zombieStatsFold");

    static final String[] STAT_NAMES = {"Zombie's Distance Walked", "Zombie's Distance Ran", "Zombie's Distance Crawled"};

    /** Which of the three travel statistics a name is, or -1. */
    static int statWhich(String name) {
        for (int i = 0; i < 3; i++) if (STAT_NAMES[i].equals(name)) return i;
        return -1;
    }

    /**
     * The per-frame sums of the three travel statistics. add() works once start() gave the statistic's value (the stock increment of
     * the frame's first zombie); every add is the same float add the stock path would do, in the same order, so the sum is bitwise equal.
     */
    static final class Fold {
        boolean open;
        final float[] acc = new float[3];
        final boolean[] live = new boolean[3];
        final int[] extra = new int[3];   // adds folded since start()
        final Object[] stat = new Object[3];

        void begin() { open = true; for (int i = 0; i < 3; i++) { live[i] = false; extra[i] = 0; stat[i] = null; } }
        void start(int w, float current, Object st) { acc[w] = current; live[w] = true; extra[w] = 0; stat[w] = st; }
        // TODO: Variant rounds (V-005)
        boolean add(int w, float amount) {
            if (!open || w < 0 || !live[w]) return false;
            acc[w] += amount; extra[w]++;
            return true;
        }
        /** Closes the fold; the caller writes back every statistic with extra[w] > 0. */
        void end() { open = false; }
    }

    static final Fold FOLD = new Fold();

    // ---- nearVehicleGrid (B11) ----

    static final Guard nearGuard = new Guard("nearVehicleGrid");

    /** Window of chunk coordinates the stock getNearVehicle (r = 4) / isNearSirenVehicle (r = 5) walk: [x0, x1) x [y0, y1). */
    static int winLo(float p, int r) { return (floor(p) - r) / 8 - 1; }   // int division truncates toward zero, as the stock code does
    static int winHi(float p, int r) { return (int) Math.ceil((double) ((p + (float) r) / 8.0f)) + 1; }
    private static int floor(float f) { int i = (int) f; return f < i ? i - 1 : i; }

    /**
     * The chunks (by world chunk coordinate) that hold a vehicle, rebuilt once per frame: a dense grid over their bounding box with a
     * summed-area table, so "no vehicle in this window" is four reads and an empty chunk of a walked window is one.
     */
    static final class VehicleGrid {
        /** Larger boxes (split screen far apart) are not built: every query then goes to the game. */
        static final int MAX_CELLS = 1 << 16;
        long frame = Long.MIN_VALUE;
        Object cell;
        private int[] xs = new int[64], ys = new int[64];
        private Object[] chunks = new Object[64];
        private int n;
        private int x0, y0, w, h;
        private Object[] grid = new Object[0];
        private int[] sat = new int[1];   // (w+1) x (h+1): sat[y][x] = vehicle chunks in the rows below y and columns left of x
        private boolean dense;

        void clear() {
            java.util.Arrays.fill(chunks, 0, n, null);
            java.util.Arrays.fill(grid, 0, w * h, null);
            n = w = h = 0;
            dense = false;
        }

        /** The first chunk added for a coordinate wins, as the game's player-order chunk lookup does. */
        void add(int cx, int cy, Object chunk) {
            if (n == xs.length) {
                xs = java.util.Arrays.copyOf(xs, n * 2);
                ys = java.util.Arrays.copyOf(ys, n * 2);
                chunks = java.util.Arrays.copyOf(chunks, n * 2);
            }
            xs[n] = cx;
            ys[n] = cy;
            chunks[n++] = chunk;
        }

        void build() {
            if (n == 0) { dense = true; return; }
            int lx = xs[0], hx = xs[0], ly = ys[0], hy = ys[0];
            for (int i = 1; i < n; i++) {
                lx = Math.min(lx, xs[i]); hx = Math.max(hx, xs[i]);
                ly = Math.min(ly, ys[i]); hy = Math.max(hy, ys[i]);
            }
            long cells = (hx - (long) lx + 1) * (hy - (long) ly + 1);
            if (cells > MAX_CELLS) return;
            x0 = lx; y0 = ly; w = hx - lx + 1; h = hy - ly + 1;
            if (grid.length < w * h) grid = new Object[w * h];
            for (int i = 0; i < n; i++) {
                int at = (ys[i] - y0) * w + xs[i] - x0;
                if (grid[at] == null) grid[at] = chunks[i];
            }
            int row = w + 1;
            if (sat.length < row * (h + 1)) sat = new int[row * (h + 1)];
            java.util.Arrays.fill(sat, 0, row, 0);
            for (int y = 0; y < h; y++) {
                int sum = 0;
                sat[(y + 1) * row] = 0;
                for (int x = 0; x < w; x++) {
                    if (grid[y * w + x] != null) sum++;
                    sat[(y + 1) * row + x + 1] = sat[y * row + x + 1] + sum;
                }
            }
            dense = true;
        }

        /** False when the box was too large to build: ask the game. */
        boolean dense() { return dense; }

        /** The chunk at the coordinate when it holds a vehicle, else null. Only when dense. */
        Object chunk(int cx, int cy) {
            int x = cx - x0, y = cy - y0;
            return x >= 0 && x < w && y >= 0 && y < h ? grid[y * w + x] : null;
        }

        // TODO: Variant rounds (V-005)
        /** True when no chunk of [wx0, wx1) x [wy0, wy1) holds a vehicle: the stock loop would find nothing. */
        boolean emptyWindow(int wx0, int wy0, int wx1, int wy1) {
            if (n == 0) return true;
            if (!dense) return false;
            int ax = Math.max(wx0 - x0, 0), bx = Math.min(wx1 - x0, w), ay = Math.max(wy0 - y0, 0), by = Math.min(wy1 - y0, h);
            if (ax >= bx || ay >= by) return true;
            int row = w + 1;
            return sat[by * row + bx] - sat[ay * row + bx] - sat[by * row + ax] + sat[ay * row + ax] == 0;
        }
    }

    static final VehicleGrid VEHICLE_CHUNKS = new VehicleGrid();

    // ---- vehicleCull (B12) ----

    static final Guard vehicleGuard = new Guard("vehicleCull");

    /** Radius of the circle around a vehicle that holds its collision box: half the horizontal diagonal + the centre-of-mass offset + one tile. */
    static float vehicleRadius(org.joml.Vector3f extents, org.joml.Vector3f centreOfMass) {
        // all three axes: the game's box turns with the vehicle, so on a tipped one the height lies flat (one tile of margin)
        return 0.5f * extents.length() + centreOfMass.length() + 1f;
    }

    /**
     * True when the circle (cx, cy, r) does not reach the segment a-b, so nothing inside the circle can intersect it. R5 variant (circle-a):
     * a bounding-box reject first, then the closest point by region tests on the dot product (projection in double, the final distance in
     * float; the rounding is far below the one-tile margin in r).
     */
    static boolean circleMissesSegment(float cx, float cy, float r, float ax, float ay, float bx, float by) {
        if (cx < Math.min(ax, bx) - r || cx > Math.max(ax, bx) + r || cy < Math.min(ay, by) - r || cy > Math.max(ay, by) + r) return true;
        double dx = (double) bx - ax, dy = (double) by - ay, px = (double) cx - ax, py = (double) cy - ay;
        double dot = px * dx + py * dy;
        float qx, qy;
        if (dot <= 0) { qx = ax; qy = ay; }   // also a zero-length segment
        else {
            double l2 = dx * dx + dy * dy;
            if (dot >= l2) { qx = bx; qy = by; }
            else { double t = dot / l2; qx = (float) (ax + t * dx); qy = (float) (ay + t * dy); }
        }
        float ex = cx - qx, ey = cy - qy;
        return ex * ex + ey * ey > r * r;
    }

    // ---- lookupMemo (B8) ----

    /** Marks "the tree has no entry" in a memo (a null answer is not storable in a HashMap that uses null for "not asked yet"). */
    static final Object NONE = new Object();

    /** An exact-spelling memo in front of a case-insensitive tree. The tree is the only source of answers; clear() drops everything. */
    public static final class StringMemo {
        private final java.util.HashMap<String, Object> m = new java.util.HashMap<>();

        public String get(java.util.Map<String, String> tree, String k) {
            if (k == null) return tree.get(k);
            Object v = m.get(k);
            if (v != null) {
                String r = v == NONE ? null : (String) v;
                if (lookupCheck) verify(tree, k, r);
                return r;
            }
            String r = tree.get(k);
            m.put(k, r == null ? NONE : r);
            return r;
        }

        public void clear() { m.clear(); }
    }

    /** devLookupMemoCheck: a memo hit is compared with the tree's answer; the first 10 differences are logged. */
    static volatile boolean lookupCheck;
    static long lookupBad, lookupChecked;

    static void verify(java.util.Map<String, String> tree, String k, String had) {
        lookupChecked++;
        String now = tree.get(k);
        if (!java.util.Objects.equals(now, had) && lookupBad++ < 10) Log.say("lookupMemo: '" + k + "' remembered as " + had + " but the table says " + now);
    }

    /** One FileGuidTable's two memos; used on the game thread only (the rewrite sends other threads straight to the tree). */
    public static final class Guid {
        private final StringMemo path = new StringMemo(), guid = new StringMemo();
        public String toPath(java.util.Map<String, String> tree, String k) { return path.get(tree, k); }
        public String toGuid(java.util.Map<String, String> tree, String k) { return guid.get(tree, k); }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Object> HANDLES = new java.util.concurrent.ConcurrentHashMap<>();

    /** The animation variable handle the pool returned for exactly this name before, or null. The pool only grows, so it never goes stale. */
    public static Object handleGet(String name) { return name == null ? null : HANDLES.get(name); }

    public static void handleStore(Object handle, String name) { if (handle != null && name != null) HANDLES.putIfAbsent(name, handle); }

    // ---- separateEdgeCache (B16) ----

    static final Guard edgeGuard = new Guard("separateEdgeCache");

    /**
     * Direct-mapped table of square-to-square "blocked" answers. Game thread only; a slot is valid only for its two squares and its
     * stamp: the frame, or with separateEdgeBits EdgeBits' change counter.
     */
    static final class Edges {
        static final int SIZE = 4096;
        final Object[] a = new Object[SIZE], b = new Object[SIZE];
        final long[] stamp = new long[SIZE];
        final boolean[] blocked = new boolean[SIZE];
    }

    static final Edges EDGES = new Edges();

    static {
        WorldExit.join("zombieStatsFold", () -> { FOLD.begin(); FOLD.end(); });
        WorldExit.join("nearVehicleGrid", () -> { VEHICLE_CHUNKS.clear(); VEHICLE_CHUNKS.cell = null; VEHICLE_CHUNKS.frame = Long.MIN_VALUE; });
        WorldExit.join("separateEdgeCache", () -> { java.util.Arrays.fill(EDGES.a, null); java.util.Arrays.fill(EDGES.b, null); }).holds(() -> WorldExit.filled(EDGES.a, EDGES.b));
    }

    static int edgeSlot(int ax, int ay, int az, int bx, int by, int bz) {
        int h = ax * 73856093 ^ ay * 19349663 ^ az * 83492791 ^ bx * 2654435 ^ by * 40503 ^ bz * 7919;
        return (h ^ (h >>> 15)) & (Edges.SIZE - 1);
    }

    // ---- actionConditionFast (B20) ----

    static final Guard condGuard = new Guard("actionConditionFast");

    /**
     * The operand value the stock string-print-and-parse gives for a typed slot: kind 1 = boolean slot ("true"/"false" parse to a Boolean),
     * kind 2 = int slot (the parser drops the sign, so Math.abs, boxed like the parser's Integer.valueOf). Any other kind: null = stock path.
     */
    public static Object typedOperand(int kind, boolean b, int i) {
        return kind == 1 ? (Object) Boolean.valueOf(b) : kind == 2 ? (Object) Integer.valueOf(Math.abs(i)) : null;
    }

    // ---- ecsValuesCache (B9) ----

    /**
     * What IsoObject gains at its first definition. ECSEntity itself is loaded before premain and so cannot gain methods: its
     * rewritten bodies come through the two statics below instead.
     */
    public interface EcsCached {
        Object[] pzb$ecsValues();
        void pzb$ecsChanged();
    }

    /** The entity's cached values, or null (not an IsoObject we added to): the caller runs the stock loop. */
    public static Object[] ecsCached(Object entity) { return entity instanceof EcsCached c ? c.pzb$ecsValues() : null; }

    public static void ecsChanged(Object entity) { if (entity instanceof EcsCached c) c.pzb$ecsChanged(); }

    /** The map's values in iterator order, as an array (null map: null, so the caller runs the stock path). */
    public static Object[] ecsValues(java.util.Map<?, ?> m) { return m == null ? null : m.values().toArray(); }

    /** visitAllComponents(type, consumer) over the cached values: the stock loop's filter (Class.isInstance) and order. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void ecsVisit(Object[] values, Class<?> type, java.util.function.Consumer f) {
        for (Object o : values) if (type.isInstance(o)) f.accept(type.cast(o));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void ecsVisit2(Object[] values, Class<?> type, java.util.function.BiConsumer f, Object p1) {
        for (Object o : values) if (type.isInstance(o)) f.accept(type.cast(o), p1);
    }
}
