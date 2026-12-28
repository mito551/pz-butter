package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.WeakHashMap;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.fboRenderChunk.FBORenderCutaways;

/**
 * Plan 5a cutaway visit (Task 3): a re-implementation of FBORenderCutaways.doCutawayVisitSquares(int, ArrayList) that
 * follows stock's steps in order, with cutawayInvalidateChanged (redraw only chunks whose flags changed),
 * cutawayVisitPrefilter (drop walls that cannot cut) and cutawayRadius (walls only from chunks near the camera).
 * WorldPatches hooks it; with all three keys off, stock runs.
 */
final class Cutaways {
    private Cutaways() {}

    /** DIRTY_CUTAWAYS in stock: the dirty bit a changed chunk level takes. */
    static final long DIRTY_CUTAWAYS = 2048L;
    /** Squares per chunk side (stock's chunk map works in 8s). */
    static final int CHUNK = 8;
    /** Stock's north and west flag bits. */
    static final int NORTH = 1, WEST = 2;

    static boolean changedOnly, prefilter;
    private static final class Cfg { static final int RADIUS = Settings.num("cutawayRadius"); }
    private static boolean ready;

    // private game members, reached through handles (Game.java); null when one is missing
    private static Class<?> ppdClass, bcClass, cwClass, pirClass, poiClass;
    private static VarHandle perPlayer, pointsOfInterest, lastResults, resultsNorth, resultsWest, visitedNorth, visitedWest,
                             cutawayWalls, buildings, buildingList, poiX, poiY, poiZ;
    private static MethodHandle visitSquares, invalidateChunk, hasAnyWalls, isInRange, setVisited, shouldCut, partOf, isHorizontal;
    private static Object outOfRange;

    /** A step that may throw, run under withRestore. */
    interface Work { void run() throws Throwable; }

    static void init() {
        changedOnly = Settings.flag("cutawayInvalidateChanged");
        prefilter = Settings.flag("cutawayVisitPrefilter");
        WorldPatches.cutawayGuard.on = Settings.enabled && (changedOnly || prefilter || Settings.num("cutawayRadius") > 0) && resolveHandles();
        WorldPatches.fastGuard.arm();
    }

    /** Resolves every game member the visit reaches. False when one is missing, so stock runs. */
    static boolean resolveHandles() {
        try {
            ClassLoader cl = FBORenderCutaways.class.getClassLoader();
            String base = "zombie.iso.fboRenderChunk.FBORenderCutaways$";
            ppdClass = Class.forName(base + "PerPlayerData", false, cl);
            bcClass = Class.forName(base + "BuildingsToCollapse", false, cl);
            cwClass = Class.forName(base + "CutawayWall", false, cl);
            pirClass = Class.forName(base + "PlayerInRange", false, cl);
            poiClass = Class.forName(base + "PointOfInterest", false, cl);
            Class<?> cut = FBORenderCutaways.class;
            perPlayer = Game.field(cut, "perPlayerData", Array.newInstance(ppdClass, 0).getClass());
            pointsOfInterest = Game.field(cut, "pointOfInterest", ArrayList.class);
            lastResults = Game.field(ppdClass, "lastCutawayVisitorResults", ArrayList.class);
            resultsNorth = Game.field(ppdClass, "cutawayVisitorResultsNorth", HashSet.class);
            resultsWest = Game.field(ppdClass, "cutawayVisitorResultsWest", HashSet.class);
            visitedNorth = Game.field(ppdClass, "cutawayVisitorVisitedNorth", HashSet.class);
            visitedWest = Game.field(ppdClass, "cutawayVisitorVisitedWest", HashSet.class);
            cutawayWalls = Game.field(ppdClass, "cutawayWalls", ArrayList.class);
            buildings = Game.field(ppdClass, "buildingsToCollapse", bcClass);
            buildingList = Game.field(bcClass, "buildingsToCollapse", ArrayList.class);
            poiX = Game.field(poiClass, "x", int.class);
            poiY = Game.field(poiClass, "y", int.class);
            poiZ = Game.field(poiClass, "z", int.class);
            visitSquares = Game.method(cut, "doCutawayVisitSquares",
                MethodType.methodType(void.class, IsoGridSquare.class, long.class, ArrayList.class));
            if (visitSquares != null) visitSquares = visitSquares.asType(MethodType.methodType(void.class, Object.class, IsoGridSquare.class, long.class, ArrayList.class));
            invalidateChunk = Game.method(cut, "invalidateChunk",
                MethodType.methodType(void.class, int.class, IsoChunkMap.class, int.class, int.class, int.class));
            if (invalidateChunk != null) invalidateChunk = invalidateChunk.asType(MethodType.methodType(void.class, Object.class, int.class, IsoChunkMap.class, int.class, int.class, int.class));
            hasAnyWalls = Game.method(cut, "hasAnyCutawayWalls",
                MethodType.methodType(boolean.class, int.class, IsoChunk.class, int.class, byte.class, int.class, int.class, int.class, int.class));
            if (hasAnyWalls != null) hasAnyWalls = hasAnyWalls.asType(MethodType.methodType(boolean.class, Object.class, int.class, IsoChunk.class, int.class, byte.class, int.class, int.class, int.class, int.class));
            isInRange = Game.method(cwClass, "isPlayerInRange", MethodType.methodType(boolean.class, int.class, pirClass));
            if (isInRange != null) isInRange = isInRange.asType(MethodType.methodType(boolean.class, Object.class, int.class, Object.class));
            setVisited = Game.method(cwClass, "setVisitedSquares", MethodType.methodType(void.class, ppdClass));
            if (setVisited != null) setVisited = setVisited.asType(MethodType.methodType(void.class, Object.class, Object.class));
            shouldCut = Game.method(cwClass, "shouldCutawayBuilding", MethodType.methodType(boolean.class, int.class));
            if (shouldCut != null) shouldCut = shouldCut.asType(MethodType.methodType(boolean.class, Object.class, int.class));
            partOf = Game.method(cwClass, "isPartOfBuilding", MethodType.methodType(boolean.class, BuildingDef.class));
            if (partOf != null) partOf = partOf.asType(MethodType.methodType(boolean.class, Object.class, Object.class));
            isHorizontal = Game.method(cwClass, "isHorizontal", MethodType.methodType(boolean.class));
            if (isHorizontal != null) isHorizontal = isHorizontal.asType(MethodType.methodType(boolean.class, Object.class));
            outOfRange = Game.staticField(pirClass, "False", pirClass).get();
        } catch (Throwable t) {
            Log.say("cutaway members not found: " + t);
            return false;
        }
        ready = perPlayer != null && pointsOfInterest != null && lastResults != null && resultsNorth != null
            && resultsWest != null && visitedNorth != null && visitedWest != null && cutawayWalls != null
            && buildings != null && buildingList != null && poiX != null && poiY != null && poiZ != null
            && visitSquares != null && invalidateChunk != null && hasAnyWalls != null && isInRange != null
            && setVisited != null && shouldCut != null && partOf != null && isHorizontal != null && outOfRange != null;
        return ready;
    }

    /** Chunks where one of the n squares' flags differs between the start and the end of a visit. Entries with chunk -1 are skipped. */
    static void changedChunks(int n, int[] chunkOfSquare, int[] oldFlag, int[] newFlag, int chunkCount, boolean[] changed) {
        Arrays.fill(changed, 0, chunkCount, false);
        for (int i = 0; i < n; i++)
            if (chunkOfSquare[i] >= 0 && oldFlag[i] != newFlag[i]) changed[chunkOfSquare[i]] = true;
    }

    /**
     * Whether a wall may cut for this player. The check is a superset of stock's cut rules, so a wall it drops
     * could never cut: a wall in a collapsing building, a wall whose occluded rooms are seen, or any wall while peeking.
     */
    static boolean mayCut(boolean idsEmpty, boolean collapseHit, boolean shouldCutawayBuilding, boolean peeking) {
        return peeking || collapseHit || (!idsEmpty && shouldCutawayBuilding);
    }

    /** Chebyshev distance in chunks; r <= 0 means no limit. */
    static boolean inRadius(int camChunkX, int camChunkY, int wx, int wy, int r) {
        return r <= 0 || (Math.abs(wx - camChunkX) <= r && Math.abs(wy - camChunkY) <= r);
    }

    /** Runs work; when it throws, restore runs first and the throw goes on (to the guard, which falls back to stock). */
    static void withRestore(Work work, Runnable restore) throws Throwable {
        try {
            work.run();
        } catch (Throwable t) {
            try { restore.run(); }
            catch (Throwable r) { t.addSuppressed(r); }
            throw t;
        }
    }

    /** Puts a collection back to the saved elements. */
    static void restore(Collection<Object> target, List<Object> saved) {
        target.clear();
        target.addAll(saved);
    }

    /**
     * Marks the squares a wall's walk would visit, without any cut test. Stock's cutawayVisit marks a horizontal wall's
     * squares in visitedNorth (x in [x1, x2) on row y1, via the chunk map) and a vertical wall's in visitedWest (y in
     * [y1, y2) on column x1, via the cell). Same-orientation walls never share a square (wall runs are maximal and
     * disjoint in a chunk level, see the report), so marking a dropped wall in any order is the same as stock.
     */
    static void markWalk(Object wall, int z, IsoChunkMap map, IsoCell cell, HashSet<Object> visN, HashSet<Object> visW)
            throws Throwable {
        FBORenderCutaways.CutawayWall w = (FBORenderCutaways.CutawayWall) wall;
        if ((boolean) isHorizontal.invokeExact(wall)) {
            for (int x = w.x1; x < w.x2; x++) {
                IsoGridSquare sq = map.getGridSquare(x, w.y1, z);
                if (sq != null) visN.add(sq);
            }
        } else {
            for (int y = w.y1; y < w.y2; y++) {
                IsoGridSquare sq = cell.getGridSquare(w.x1, y, z);
                if (sq != null) visW.add(sq);
            }
        }
    }

    /**
     * The stock method for player p over the chunk list, in stock's order: save and clear the results; collect the
     * walls; visit the points of interest; old results go to flag 0; exterior walls; new north and west flags; then
     * the four edge booleans of every changed chunk. Returns false when the members are not ready (stock runs).
     * A throw restores the result and visited sets and the flags touched so far, then propagates.
     */
    // Reusable per-visit scratch collections (game thread only; eliminates ~15 per-frame allocations & Integer boxing in visit())
    private static final ArrayList<Object> S_SNAP_LAST = new ArrayList<>(), S_SNAP_N = new ArrayList<>(), S_SNAP_W = new ArrayList<>(),
        S_SNAP_VN = new ArrayList<>(), S_SNAP_VW = new ArrayList<>(), S_SQS = new ArrayList<>(), S_DROPPED = new ArrayList<>();
    private static final HashSet<Object> S_MASK_DONE = new HashSet<>();
    private static final IdentityHashMap<Object, Object> S_INDEX = new IdentityHashMap<>();
    private static final IdentityHashMap<Object, Integer> S_CHUNK_IDX = new IdentityHashMap<>();
    private static final ArrayList<IsoChunk> S_CHUNKS = new ArrayList<>();
    private static int[] S_STARTS = new int[256], S_CHUNK_OF = new int[256], S_BEFORE = new int[256], S_AFTER = new int[256];
    private static boolean[] S_CHANGED = new boolean[128], S_INVALIDATED = new boolean[128];

    @SuppressWarnings("unchecked")
    static boolean visit(Object cut, int p, ArrayList<?> chunks) throws Throwable {
        if (!ready) return false;
        FBORenderCutaways c = (FBORenderCutaways) cut;
        Object pd = ((Object[]) perPlayer.get(cut))[p];
        ArrayList<Object> last = (ArrayList<Object>) lastResults.get(pd);
        HashSet<Object> north = (HashSet<Object>) resultsNorth.get(pd), west = (HashSet<Object>) resultsWest.get(pd);
        HashSet<Object> visN = (HashSet<Object>) visitedNorth.get(pd), visW = (HashSet<Object>) visitedWest.get(pd);
        ArrayList<Object> walls = (ArrayList<Object>) cutawayWalls.get(pd);
        IsoChunkMap map = c.cell.chunkMap[p];
        long now = System.currentTimeMillis();
        ArrayList<Object> snapLast = S_SNAP_LAST, snapNorth = S_SNAP_N, snapWest = S_SNAP_W, snapVisN = S_SNAP_VN, snapVisW = S_SNAP_VW;
        snapLast.clear(); snapLast.addAll(last);
        snapNorth.clear(); snapNorth.addAll(north);
        snapWest.clear(); snapWest.addAll(west);
        snapVisN.clear(); snapVisN.addAll(visN);
        snapVisW.clear(); snapVisW.addAll(visW);
        ArrayList<Object> sqs = S_SQS; sqs.clear();
        IdentityHashMap<Object, Object> index = S_INDEX; index.clear();
        ArrayList<Object> dropped = S_DROPPED; dropped.clear();
        HashSet<Object> maskDone = S_MASK_DONE; maskDone.clear();
        IdentityHashMap<Object, Integer> chunkIndex = S_CHUNK_IDX; chunkIndex.clear();
        ArrayList<IsoChunk> chunkList = S_CHUNKS; chunkList.clear();

        try {
        withRestore(() -> {
            // stock 0-76: last results = north + west; the result and visited sets are cleared
            last.clear();
            last.addAll(north);
            last.addAll(west);
            north.clear();
            west.clear();
            visN.clear();
            visW.clear();
            int camZ = (int) Math.floor(IsoCamera.frameState.camCharacterZ);

            // stock 77-179: walls of every on-screen chunk level at camZ; radius limits which chunks count
            walls.clear();
            int camChunkX = Math.floorDiv((int) Math.floor(IsoCamera.frameState.camCharacterX), CHUNK);
            int camChunkY = Math.floorDiv((int) Math.floor(IsoCamera.frameState.camCharacterY), CHUNK);
            for (int ci = 0, cn = chunks.size(); ci < cn; ci++) {
                IsoChunk chunk = (IsoChunk) chunks.get(ci);
                if (camZ < chunk.minLevel || camZ > chunk.maxLevel) continue;
                if (!chunk.getRenderLevels(p).isOnScreen(camZ)) continue;
                if (!inRadius(camChunkX, camChunkY, chunk.wx, chunk.wy, Cfg.RADIUS)) continue;
                walls.addAll(chunk.getCutawayDataForLevel(camZ).allWalls);
            }

            // cutawayVisitPrefilter: O(W) in-place compaction; skipped completely while peeking (every wall may cut).
            if (prefilter) {
                boolean peeking = c.cell.playerWindowPeekingRoomId[p] != -1;
                if (!peeking) {
                    boolean idsEmpty = c.cell.tempPlayerCutawayRoomIds.get(p).isEmpty();
                    ArrayList<Object> collapsing = (ArrayList<Object>) buildingList.get(buildings.get(pd));
                    int bn = collapsing.size();
                    int wOut = 0;
                    for (int i = 0, wn = walls.size(); i < wn; i++) {
                        Object w = walls.get(i);
                        boolean collapseHit = false;
                        for (int b = 0; !collapseHit && b < bn; b++)
                            collapseHit = (boolean) partOf.invokeExact(w, collapsing.get(b));
                        boolean cutBuilding = !idsEmpty && !collapseHit && (boolean) shouldCut.invokeExact(w, p);
                        if (!mayCut(idsEmpty, collapseHit, cutBuilding, false)) {
                            dropped.add(w);
                        } else {
                            if (wOut != i) walls.set(wOut, w);
                            wOut++;
                        }
                    }
                    if (wOut < walls.size()) walls.subList(wOut, walls.size()).clear();
                }
            }

            // stock 198-309: each point of interest on camZ is visited unless its square is already in a visited set.
            // Stock's first walk marks every wall's squares; a dropped wall's marks are added right after that walk.
            boolean marked = false;
            for (Object o : (ArrayList<Object>) pointsOfInterest.get(cut)) {
                if ((int) poiZ.get(o) != camZ) continue;
                IsoGridSquare sq = map.getGridSquare((int) poiX.get(o), (int) poiY.get(o), camZ);
                if (sq == null || visN.contains(sq) || visW.contains(sq)) continue;
                visitSquares.invokeExact(cut, sq, now, chunks);
                if (!marked) {
                    marked = true;
                    IsoChunkMap walkMap = c.cell.chunkMap[IsoCamera.frameState.playerIndex];
                    if (walkMap != null && !walkMap.ignore)
                        for (int di = 0, dn = dropped.size(); di < dn; di++) markWalk(dropped.get(di), camZ, walkMap, c.cell, visN, visW);
                }
            }

            // stock 322-438: old results go to flag 0; off-screen chunks lose their seen-room mask (once per chunk)
            for (int li = 0, ln = last.size(); li < ln; li++) {
                IsoGridSquare sq = (IsoGridSquare) last.get(li);
                track(index, sqs, sq, p, now);
                sq.setPlayerCutawayFlag(p, 0, now);
                IsoChunk chunk = sq.getChunk();
                if (chunk != null && maskDone.add(chunk) && !chunk.IsOnScreen(false))
                    chunk.getCutawayData().invalidateOccludedSquaresMaskForSeenRooms(p, sq.z);
            }

            // stock 441-575: exterior walls of on-screen chunk levels set their squares visited when the player is not out of range
            for (int ci = 0, cn = chunks.size(); ci < cn; ci++) {
                IsoChunk chunk = (IsoChunk) chunks.get(ci);
                if (camZ < chunk.minLevel || camZ > chunk.maxLevel) continue;
                if (!chunk.getRenderLevels(p).isOnScreen(camZ)) continue;
                if (!inRadius(camChunkX, camChunkY, chunk.wx, chunk.wy, Cfg.RADIUS)) continue;
                var ext = chunk.getCutawayDataForLevel(camZ).exteriorWalls;
                for (int ei = 0, en = ext.size(); ei < en; ei++) {
                    Object w = ext.get(ei);
                    if (!(boolean) isInRange.invokeExact(w, p, outOfRange)) setVisited.invokeExact(w, pd);
                }
            }

            // stock 581-774: new north squares get flag 1, then new west squares get flag 2
            for (Object o : north) {
                IsoGridSquare sq = (IsoGridSquare) o;
                track(index, sqs, sq, p, now);
                sq.addPlayerCutawayFlag(p, NORTH, now);
            }
            for (Object o : west) {
                IsoGridSquare sq = (IsoGridSquare) o;
                track(index, sqs, sq, p, now);
                sq.addPlayerCutawayFlag(p, WEST, now);
            }

            // Chunk levels: only a chunk where a square's flag changed is invalidated (reuses scratch boolean[] arrays).
            int n = sqs.size();
            if (S_CHUNK_OF.length < n) { int m = Math.max(n, S_CHUNK_OF.length * 2); S_CHUNK_OF = new int[m]; S_BEFORE = new int[m]; S_AFTER = new int[m]; }
            int[] chunkOf = S_CHUNK_OF, before = S_BEFORE, after = S_AFTER;
            for (int i = 0; i < n; i++) {
                IsoGridSquare sq = (IsoGridSquare) sqs.get(i);
                IsoChunk chunk = sq.getChunk();
                if (chunk == null) {
                    chunkOf[i] = -1;
                } else {
                    Integer k = chunkIndex.get(chunk);
                    if (k == null) {
                        k = chunkList.size();
                        chunkIndex.put(chunk, k);
                        chunkList.add(chunk);
                    }
                    chunkOf[i] = k;
                }
                before[i] = S_STARTS[i];
                after[i] = sq.getPlayerCutawayFlag(p, now);
            }
            int cnList = chunkList.size();
            if (S_CHANGED.length < cnList) { int m = Math.max(cnList, S_CHANGED.length * 2); S_CHANGED = new boolean[m]; S_INVALIDATED = new boolean[m]; }
            boolean[] changed = S_CHANGED, invalidated = S_INVALIDATED;
            if (changedOnly) changedChunks(n, chunkOf, before, after, cnList, changed);
            else Arrays.fill(changed, 0, cnList, true);
            Arrays.fill(invalidated, 0, cnList, false);
            for (int i = 0; i < n; i++) {
                int k = chunkOf[i];
                if (k < 0 || !changed[k] || invalidated[k]) continue;
                invalidated[k] = true;
                chunkList.get(k).getRenderLevels(p).invalidateLevel(((IsoGridSquare) sqs.get(i)).z, DIRTY_CUTAWAYS);
            }

            // stock 777-1055: the four edge booleans of each changed chunk; a change invalidates the neighbour chunk
            for (int k = 0; k < cnList; k++) {
                if (!changed[k]) continue;
                IsoChunk chunk = chunkList.get(k);
                FBORenderCutaways.ChunkLevelData d = chunk.getCutawayData().getDataForLevel(camZ);
                if (d == null) continue;
                int wx = chunk.wx, wy = chunk.wy;
                boolean a = (boolean) hasAnyWalls.invokeExact(cut, p, chunk, camZ, (byte) NORTH, 0, 0, 0, 7);
                if (a != d.hasCutawayNorthWallsOnWestEdge) {
                    d.hasCutawayNorthWallsOnWestEdge = a;
                    invalidateChunk.invokeExact(cut, p, map, wx - 1, wy, camZ);
                }
                boolean b = (boolean) hasAnyWalls.invokeExact(cut, p, chunk, camZ, (byte) NORTH, 7, 0, 7, 7);
                if (b != d.hasCutawayNorthWallsOnEastEdge) {
                    d.hasCutawayNorthWallsOnEastEdge = b;
                    invalidateChunk.invokeExact(cut, p, map, wx + 1, wy, camZ);
                }
                boolean e = (boolean) hasAnyWalls.invokeExact(cut, p, chunk, camZ, (byte) WEST, 0, 0, 7, 0);
                if (e != d.hasCutawayWestWallsOnNorthEdge) {
                    d.hasCutawayWestWallsOnNorthEdge = e;
                    invalidateChunk.invokeExact(cut, p, map, wx, wy - 1, camZ);
                }
                // stock stores the north-edge value (local 13) here; the ruling stores the south-edge value
                boolean s = (boolean) hasAnyWalls.invokeExact(cut, p, chunk, camZ, (byte) WEST, 0, 7, 7, 7);
                if (s != d.hasCutawayWestWallsOnSouthEdge) {
                    d.hasCutawayWestWallsOnSouthEdge = s;
                    invalidateChunk.invokeExact(cut, p, map, wx, wy + 1, camZ);
                }
            }
        }, () -> {
            restore(last, snapLast);
            restore(north, snapNorth);
            restore(west, snapWest);
            restore(visN, snapVisN);
            restore(visW, snapVisW);
            for (int i = 0; i < sqs.size(); i++)
                ((IsoGridSquare) sqs.get(i)).setPlayerCutawayFlag(p, S_STARTS[i], now);
        });
        } finally {
            snapLast.clear(); snapNorth.clear(); snapWest.clear(); snapVisN.clear(); snapVisW.clear();
            sqs.clear(); index.clear(); dropped.clear(); maskDone.clear(); chunkIndex.clear(); chunkList.clear();
        }
        return true;
    }

    /** Records a square's flag before this visit first changes it; later sightings keep the first value (zero Integer boxing). */
    private static void track(IdentityHashMap<Object, Object> index, ArrayList<Object> sqs,
                              IsoGridSquare sq, int p, long now) {
        if (index.put(sq, Boolean.TRUE) != null) return;
        int i = sqs.size();
        sqs.add(sq);
        if (i >= S_STARTS.length) S_STARTS = Arrays.copyOf(S_STARTS, S_STARTS.length * 2);
        S_STARTS[i] = sq.getPlayerCutawayFlag(p, now);
    }

    /** Players the fast path keeps state for (PZ has four). */
    static final int MAX_PLAYERS = 4;

    /**
     * Per ChunkLevelData (cutawayFast): bit p of fresh is set while player p's mask is current. truth[p] is the 64-bit
     * occluder mask (bit i = square i) without the on-screen box; replay clips it to the box of that call. stored[p] is
     * the field value this key or stock last left, and wx/wy the chunk the mask was computed in: another value in the
     * field (removeFromWorld zeroes it) or another chunk means recompute. occludingSquares is lossy (see lossy), so the
     * replay reads truth, never the field.
     */
    static final class Fast {
        int fresh;
        final long[] truth = new long[MAX_PLAYERS], stored = new long[MAX_PLAYERS];
        final int[] wx = new int[MAX_PLAYERS], wy = new int[MAX_PLAYERS];
    }

    /** The field the cutawayFast rewrite adds to ChunkLevelData; null when the class lacks it (then the table). */
    private static java.lang.invoke.VarHandle field;
    private static boolean looked;

    /** Resolved from the first live level, so this class never loads ChunkLevelData ahead of the transformer. */
    private static java.lang.invoke.VarHandle field(Class<?> c) {
        if (!looked) {
            looked = true;
            try { field = Game.lookup(c).findVarHandle(c, "pzb$cut", Object.class); }
            catch (Throwable t) { field = null; }
        }
        return field;
    }

    /** Without the field. Identity-keyed and weak: ChunkLevelData does not override equals or hashCode. Game thread only. */
    static final WeakHashMap<Object, Fast> fastTable = new WeakHashMap<>();

    private static Fast fastOf(Object d) {
        java.lang.invoke.VarHandle h = field(d.getClass());
        return h != null ? (Fast) (Object) h.get(d) : fastTable.get(d);
    }

    private static void keep(Object d, Fast f) {
        java.lang.invoke.VarHandle h = field(d.getClass());
        if (h != null) h.set(d, (Object) f);
        else fastTable.put(d, f);
    }

    /**
     * The field stock stores for a true mask: each set bit i is shifted as an int (1 << i, so the shift count is i & 31)
     * and sign-extended into the long. Rows 4-7 alias rows 0-3, and square 31 fills bits 31..63. So: the two int halves
     * ORed, then widened.
     */
    static long lossy(long truth) {
        return (int) truth | (int) (truth >>> 32);
    }

    /**
     * Stock's per-square test for a finished compute, copied from calculateOccludingSquares in its order, without the box:
     * the square exists, shouldRenderSquare(p) (pure), and has a vision bit or no square below. Stock's loop does not
     * change the squares, so at its exit this gives, inside the box, the bits stock stored.
     */
    static long truthOf(FBORenderCutaways.ChunkLevelData d, int p) {
        IsoChunk chunk = d.levelsData.chunk;
        IsoGridSquare[] squares = chunk.getSquaresForLevel(d.level);
        IsoGridSquare[] below = (d.level > chunk.minLevel) ? chunk.getSquaresForLevel(d.level - 1) : null;
        long t = 0;
        for (int i = 0; i < CHUNK * CHUNK; i++) {
            IsoGridSquare sq = squares[i];
            if (sq == null || !d.shouldRenderSquare(p, sq)) continue;
            if (!sq.getVisionMatrix(0, 0, -1)) {
                IsoGridSquare bsq = (below != null && sq.z == d.level) ? below[i] : chunk.getGridSquare(i & 7, i >>> 3, sq.z - 1);
                if (bsq != null) continue;
            }
            t |= 1L << i;
        }
        return t;
    }

    /**
     * Stock's grid writes for a true occluder mask: each set bit i is the square (wx*8 + i%8, wy*8 + i/8) at level z,
     * passed through stock's box check and cell index (x - 3z - gx1, y - 3z - gy1, index dx + dy*w) and raised to z.
     * w is the grid width, gx2 - gx1 + 1.
     */
    static long replay(long mask, int wx, int wy, int z, int gx1, int gy1, int gx2, int gy2, int w, int[] grid) {
        if (mask == 0L) return 0L;
        int ox = (wx << 3) - 3 * z - gx1;
        int oy = (wy << 3) - 3 * z - gy1;
        int bw = gx2 - gx1, bh = gy2 - gy1;
        // Fast path: entire 8x8 chunk lies inside the box -> flat 2x-unrolled branchless bit loop (zero bounds checks).
        if (ox >= 0 && ox + 7 <= bw && oy >= 0 && oy + 7 <= bh) {
            return replayUnclipped(mask, ox + oy * w, w, z, grid);
        }
        // Completely outside the box: fast reject.
        if (ox + 7 < 0 || ox > bw || oy + 7 < 0 || oy > bh) return 0L;
        // Clipped path: pre-clip all 64 bits in O(1) via column & row bitmasks, then walk only surviving bits.
        int xLo = ox < 0 ? -ox : 0;
        int xHi = ox + 7 > bw ? bw - ox : 7;
        long colMask = (((1L << (xHi - xLo + 1)) - 1L) << xLo) * 0x0101010101010101L;
        int yLo = oy < 0 ? -oy : 0;
        int yHi = oy + 7 > bh ? bh - oy : 7;
        long rowSpan = (yHi - yLo == 7) ? -1L : (((1L << ((yHi - yLo + 1) << 3)) - 1L) << (yLo << 3));
        long in = mask & colMask & rowSpan;
        if (in == 0L) return 0L;
        return replayUnclipped(in, ox + oy * w, w, z, grid);
    }

    private static long replayUnclipped(long mask, int base, int w, int z, int[] grid) {
        long m = mask;
        while (m != 0L) {
            int i0 = Long.numberOfTrailingZeros(m);
            m &= m - 1;
            int k0 = base + (i0 & 7) + (i0 >>> 3) * w;
            grid[k0] = Math.max(grid[k0], z);
            if (m == 0L) break;
            int i1 = Long.numberOfTrailingZeros(m);
            m &= m - 1;
            int k1 = base + (i1 & 7) + (i1 >>> 3) * w;
            grid[k1] = Math.max(grid[k1], z);
        }
        return mask;
    }

    /** Stock is about to compute player p's mask: not current until endCompute. */
    static void beginCompute(Fast f, int p) {
        f.fresh &= ~(1 << p);
    }

    /** Stock finished its compute for player p without throwing, in chunk (wx, wy), leaving field in occludingSquares[p]. */
    static void endCompute(Fast f, int p, long truth, int wx, int wy, long field) {
        f.truth[p] = truth;
        f.wx[p] = wx;
        f.wy[p] = wy;
        f.stored[p] = field;
        f.fresh |= 1 << p;
    }

    /** A chunk level was prepared for player p: its stored mask may no longer match the squares. */
    static void markStale(Fast f, int p) {
        f.fresh &= ~(1 << p);
    }

    /**
     * A stock compute for this box, from the stored mask: writes the grid cells and field[p], and returns stock's answer
     * (whether the field changed). Null when player p's mask is not current: never computed, prepared since, the field no
     * longer holds what was left there, or the level now belongs to another chunk. Freshness is only what prepare marks:
     * the vertical vision bit and the square-below test read level z-1, which can change without preparing level z, so
     * a floorless square above a changing lower square lags until the next prepare. Accepted.
     */
    static Boolean replayInto(Fast f, int p, int wx, int wy, int z, int gx1, int gy1, int gx2, int gy2, int[] grid, long[] field) {
        if (f == null || (f.fresh & (1 << p)) == 0 || f.wx[p] != wx || f.wy[p] != wy || f.stored[p] != field[p]) return null;
        long now = lossy(replay(f.truth[p], wx, wy, z, gx1, gy1, gx2, gy2, gx2 - gx1 + 1, grid));
        boolean changed = now != field[p];
        field[p] = f.stored[p] = now;
        return changed;
    }

    /**
     * ChunkLevelData.calculateOccludingSquares entry: stock's answer when the stored mask was replayed (stock is
     * skipped); null runs stock, whose exit then records the mask.
     */
    static Boolean occludingEnter(Object level, int p, int gx1, int gy1, int gx2, int gy2, int[] grid) {
        if (p < 0 || p >= MAX_PLAYERS) return null;
        FBORenderCutaways.ChunkLevelData d = (FBORenderCutaways.ChunkLevelData) level;
        Fast f = fastOf(d);
        IsoChunk chunk = d.levelsData.chunk;
        Boolean r = replayInto(f, p, chunk.wx, chunk.wy, d.level, gx1, gy1, gx2, gy2, grid, d.occludingSquares);
        if (r != null) return r;
        if (f == null) keep(d, f = new Fast());
        beginCompute(f, p);
        return null;
    }

    /** ChunkLevelData.calculateOccludingSquares exit after a stock compute: the mask is taken and is current. */
    static void occludingExit(Object level, int p) {
        if (p < 0 || p >= MAX_PLAYERS) return;
        Fast f = fastOf(level);
        if (f == null) return;
        FBORenderCutaways.ChunkLevelData d = (FBORenderCutaways.ChunkLevelData) level;
        IsoChunk chunk = d.levelsData.chunk;
        endCompute(f, p, truthOf(d, p), chunk.wx, chunk.wy, d.occludingSquares[p]);
    }

    /** FBORenderCell.prepareChunkForUpdating exit: every level of the chunk is stale for player p, as stock rewrites its squares. */
    static void markChunkStale(int p, IsoChunk chunk) {
        if (p < 0 || p >= MAX_PLAYERS || field == null && fastTable.isEmpty()) return;
        FBORenderCutaways.ChunkLevelsData data = chunk.getCutawayData();
        if (data == null) return;
        for (int lv = chunk.minLevel; lv <= chunk.maxLevel; lv++) {
            // levelData is keyed by level + 32 (as getDataForLevel); get() reads it, while getCutawayDataForLevel would create it
            if (lv < -32 || lv > 31) continue;
            FBORenderCutaways.ChunkLevelData d = data.levelData.get(lv + 32);
            Fast f = d == null ? null : fastOf(d);
            if (f != null) markStale(f, p);
        }
    }
}
