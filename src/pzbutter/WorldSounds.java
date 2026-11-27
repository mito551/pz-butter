package pzbutter;

import java.util.HashSet;
import java.util.List;
import zombie.GameTime;
import zombie.WorldSoundManager;
import zombie.WorldSoundManager.ResultBiggestSound;
import zombie.WorldSoundManager.WorldSound;
import zombie.characters.IsoZombie;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.areas.IsoRoom;
import zombie.network.GameServer;

/**
 * Plan 4 world sounds: worldSoundCleanupFast (WorldSoundManager.update), hearingHoist (getBiggestSoundZomb) and the
 * worldSoundFast fish memo (FishSchoolManager.addSoundNoise). Main thread for update; the other two may run anywhere.
 */
public final class WorldSounds {
    private WorldSounds() {}

    // ---- the expiry ring (Plan 33 H5) ----

    /** A new sound's life: it reaches 0 on its 16th countdown, and the update after that sweeps it. */
    static final int LIFE = 16;
    @SuppressWarnings("unchecked")
    private static final java.util.ArrayList<java.util.ArrayList<WorldSound>>[] ring = new java.util.ArrayList[LIFE + 1];
    static {
        for (int i = 0; i < ring.length; i++) ring[i] = new java.util.ArrayList<>();
    }
    /** Updates finished since start. */
    private static long ticks;
    /** A sound reached a chunk list with another life: expiries no longer come in insert order, so every sweep is full again. */
    static boolean uneven;

    /** Stands where addSound called {@code chunk.soundList.add(sound)}: also notes the list for the update that will sweep it. */
    @SuppressWarnings("unchecked")
    public static boolean chunkAdd(java.util.ArrayList<?> list, Object sound) {
        boolean added = ((java.util.ArrayList<Object>) list).add(sound);
        if (SoundPatches.cleanupGuard.on) {
            try { note((java.util.ArrayList<WorldSound>) list, (WorldSound) sound); }
            catch (Throwable t) { SoundPatches.cleanupGuard.fail(t); }
        }
        return added;
    }

    static synchronized void note(java.util.ArrayList<WorldSound> list, WorldSound sound) {
        if (sound.life != LIFE) uneven = true;
        var slot = ring[(int) ((ticks + LIFE) % ring.length)];
        if (slot.isEmpty() || slot.get(slot.size() - 1) != list) slot.add(list);
    }

    /**
     * Start of an update: with trim, drops the dead sounds of every list whose sounds die now. Every list that took a sound is
     * visited exactly when that sound is due, and lives are equal, so a list's dead sounds are always its first ones.
     */
    static synchronized void expireDue(boolean trim) {
        var slot = ring[(int) (ticks % ring.length)];
        if (trim) for (var list : slot) trimDead(list);
        slot.clear();
    }

    static synchronized void tick() { ticks++; }

    /** Removes the leading null and expired entries, stopping at the first live one. */
    static void trimDead(java.util.ArrayList<WorldSound> list) {
        int n = list.size(), d = 0;
        while (d < n && (list.get(d) == null || list.get(d).life <= 0)) d++;
        if (d > 0) list.subList(0, d).clear();
    }

    static final String OWNER = "zombie/WorldSoundManager";

    /** Null unless addSound adds to a chunk's sound list in exactly one place. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        var m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return null;
        int sites = 0;
        for (var x : m.methods()) {
            if (!x.methodName().equalsString("addSound") || x.code().isEmpty()) continue;
            boolean chunkList = false;
            for (var e : x.code().get()) {
                if (isChunkList(e)) chunkList = true;
                else if (chunkList && isListAdd(e)) { sites++; chunkList = false; }
            }
        }
        if (sites != 1) return null;
        return WorkerTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("addSound"),
            java.lang.classfile.CodeTransform.ofStateful(() -> new java.lang.classfile.CodeTransform() {
                boolean chunkList;
                @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                    if (isChunkList(e)) chunkList = true;
                    if (chunkList && isListAdd(e)) {
                        chunkList = false;
                        cb.invokestatic(java.lang.constant.ClassDesc.of("pzbutter.WorldSounds"), "chunkAdd", java.lang.constant.MethodTypeDesc.of(
                            java.lang.constant.ConstantDescs.CD_boolean, java.lang.constant.ClassDesc.of("java.util.ArrayList"), java.lang.constant.ConstantDescs.CD_Object));
                    } else cb.with(e);
                }
            })));
    }

    private static boolean isChunkList(java.lang.classfile.CodeElement e) {
        return e instanceof java.lang.classfile.instruction.FieldInstruction f && f.owner().asInternalName().equals("zombie/iso/IsoChunk")
            && f.name().equalsString("soundList");
    }

    private static boolean isListAdd(java.lang.classfile.CodeElement e) {
        return e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("java/util/ArrayList")
            && i.name().equalsString("add") && i.type().equalsString("(Ljava/lang/Object;)Z");
    }

    /** Set by an expired sound's countdown; the next update sweeps the chunks before it releases that sound. */
    private static boolean sweepNeeded;

    private static final ThreadLocal<ResultBiggestSound> result = ThreadLocal.withInitial(ResultBiggestSound::new);

    private record FishKey(int x, int y, int r) {}
    private static final HashSet<FishKey> fishMemo = new HashSet<>();
    private static long fishMinute = Long.MIN_VALUE;

    static void init() {
        SoundPatches.cleanupGuard.arm();
        SoundPatches.hearingGuard.arm();
        SoundPatches.fishGuard.arm();
    }

    /** Test hook: a fresh state. */
    static void resetForTest() {
        sweepNeeded = false;
        uneven = false;
        ticks = 0;
        for (var slot : ring) slot.clear();
        synchronized (fishMemo) {
            fishMemo.clear();
            fishMinute = Long.MIN_VALUE;
        }
    }

    /** Does this frame's update sweep the chunks first? Only after a countdown left a sound at life 0. */
    static boolean needsChunkSweep() { return sweepNeeded; }

    /** Records whether the countdown just left a sound at life 0. */
    static void afterCountdown(boolean anyExpired) { sweepNeeded = anyExpired; }

    /**
     * WorldSoundManager.update, re-implemented: the chunk sweep runs only when the last countdown expired a sound (and
     * not on a dedicated server, as stock), then one countdown pass under the sound list's lock. Stock's releases and
     * their order are kept. Returns after the work; the caller skips the stock body.
     */
    static void update() {
        WorldSoundManager m = WorldSoundManager.instance;
        // the ring only knows the sounds that came through the rewritten addSound
        boolean ringed = FastTransform.applied.contains(SoundPatches.cleanupGuard.name + "|" + OWNER) && !uneven;
        synchronized (m.soundList) { expireDue(ringed && !GameServer.server); }
        if (!GameServer.server && !ringed && needsChunkSweep()) {
            int players = IsoPlayer.numPlayers;
            IsoCell cell = IsoWorld.instance.currentCell;
            synchronized (m.soundList) {   // the lock updateSounds takes per chunk, once for the sweep
                for (int p = 0; p < players; p++) {
                    IsoChunkMap map = cell.chunkMap[p];
                    if (map.ignore) continue;
                    int width = IsoChunkMap.chunkGridWidth;
                    for (int y = 0; y < width; y++) {
                        for (int x = 0; x < width; x++) {
                            IsoChunk c = map.getChunk(x, y);
                            if (c != null && !c.soundList.isEmpty()) dropDead(c.soundList);
                        }
                    }
                }
            }
        }
        boolean expired = false;
        List<WorldSound> list = m.soundList;
        synchronized (list) {
            int keep = 0;
            int n = list.size();
            for (int i = 0; i < n; i++) {
                WorldSound s = list.get(i);
                if (s == null || s.life <= 0) {
                    m.release(s);
                } else {
                    list.set(keep++, s);
                    s.life--;
                    if (s.life <= 0) expired = true;
                }
            }
            list.subList(keep, n).clear();
        }
        afterCountdown(expired);
        tick();
    }

    /** What IsoChunk.updateSounds leaves (it removes null and expired entries one by one), in one order-keeping pass. */
    static void dropDead(java.util.ArrayList<WorldSound> list) {
        int n = list.size(), keep = 0;
        for (int i = 0; i < n; i++) {
            WorldSound s = list.get(i);
            if (s == null || s.life <= 0) continue;
            if (keep != i) list.set(keep, s);
            keep++;
        }
        if (keep < n) list.subList(keep, n).clear();
    }

    /**
     * WorldSoundManager.getBiggestSoundZomb, re-implemented with the loop-invariant parts hoisted: the zombie's hearing
     * multiplier is read once per call, its square and its room once, the first time a sound passes the radius test (stock
     * looks them up per heard sound; an eager lookup cost more than it saved when no sound was in range, S6 +3.8 %).
     * Stock's constants and early returns are kept.
     */
    static ResultBiggestSound biggestSoundZomb(int x, int y, int z, boolean ignoreZombieSources, IsoZombie zombie) {
        WorldSoundManager m = WorldSoundManager.instance;
        ResultBiggestSound out = result.get();
        IsoChunk chunk = null;
        if (zombie != null) {
            IsoGridSquare zs = zombie.getCurrentSquare();
            if (zs == null) return out.init(null, 0f);
            chunk = zs.chunk;
        }
        List<WorldSound> list = (chunk == null || GameServer.server) ? m.soundList : chunk.soundList;
        WorldSound best = null;
        float max = -1000000f;
        if (!list.isEmpty()) {
            float hearing = m.getHearingMultiplier(zombie);
            IsoCell cell = null;
            IsoGridSquare zombieSquare = null;
            IsoRoom zombieRoom = null;
            for (int i = 0; i < list.size(); i++) {
                WorldSound s = list.get(i);
                if (s == null || !s.stressZombies || s.radius == 0 || cannotBeat(s.volume, max)) continue;
                float dsq = distanceToSquared(x, y, z * 3, s.x, s.y, s.z * 3);
                float rad = (float) s.radius * hearing;
                if (dsq > rad * rad) continue;
                if (dsq < s.zombieIgnoreDist * s.zombieIgnoreDist && z == s.z) continue;
                if (ignoreZombieSources && s.sourceIsZombie) continue;
                if (cell == null) {
                    cell = IsoWorld.instance.currentCell;
                    zombieSquare = cell.getGridSquare(x, y, z);
                    zombieRoom = zombieSquare == null ? null : zombieSquare.getRoom();
                }
                IsoGridSquare soundSquare = cell.getGridSquare(s.x, s.y, s.z);
                boolean squaresKnown = soundSquare != null && zombieSquare != null;
                IsoRoom soundRoom = squaresKnown ? soundSquare.getRoom() : null;
                boolean sameRoom = !squaresKnown || soundRoom == zombieRoom;
                boolean oneOutdoors = squaresKnown && (soundRoom == null || zombieRoom == null);
                float att = attenuation(x, y, z, s.x, s.y, s.z, rad, squaresKnown, sameRoom, oneOutdoors);
                if (att <= 0f) continue;
                float attract = (float) s.volume * att;
                if (attract > max) {
                    max = attract;
                    best = s;
                }
            }
        }
        return out.init(best, max);
    }

    /**
     * Branch and bound (Plan 33 H6): attenuation is at most 1, so a sound's pull is at most its volume, and only a strictly
     * greater pull replaces the best. A negative volume gives no such bound.
     */
    static boolean cannotBeat(int volume, float best) { return volume >= 0 && (float) volume <= best; }

    /**
     * The per-sound attenuation factor of stock: 1 - (squared distance / rad^2), with z counted three times, and the
     * ratio multiplied by 1.2 for two squares in different rooms and by 1.4 more when one of them is outdoors (no room).
     * Clamped to 1 above; a value at or below 0 means the sound is not heard.
     */
    static float attenuation(int zx, int zy, int zz, int sx, int sy, int sz, float rad, boolean squaresKnown,
                             boolean sameRoom, boolean oneOutdoors) {
        float att = distanceToSquared(zx, zy, zz * 3, sx, sy, sz * 3) / (rad * rad);
        if (squaresKnown && !sameRoom) {
            att *= 1.2f;
            if (oneOutdoors) att *= 1.4f;
        }
        float f = 1f - att;
        return f > 1f ? 1f : f;
    }

    /** Same arithmetic as IsoUtils.DistanceToSquared: float differences, squares summed in double, cast to float. */
    private static float distanceToSquared(float x1, float y1, float z1, float x2, float y2, float z2) {
        float dx = x2 - x1, dy = y2 - y1, dz = z2 - z1;
        return (float) ((double) dx * dx + (double) dy * dy + (double) dz * dz);
    }

    private static float distanceToSquared(int x1, int y1, int z1, int x2, int y2, int z2) {
        return distanceToSquared((float) x1, (float) y1, (float) z1, (float) x2, (float) y2, (float) z2);
    }

    /**
     * FishSchoolManager.addSoundNoise memo: true when the same (x, y, r) was already seen in this game minute, so the
     * fish walk can be skipped. The memo is cleared when the minute changes.
     */
    static boolean fishSeen(int x, int y, int r, long gameMinute) {
        synchronized (fishMemo) {
            if (gameMinute != fishMinute) {
                fishMemo.clear();
                fishMinute = gameMinute;
            }
            return !fishMemo.add(new FishKey(x, y, r));
        }
    }

    /** The current game minute, as the memo keys it. */
    // ---- worldSoundFast: addSound's chunk loop clamped to the loaded chunk maps (ZombieRewrites.soundClamp) ----

    public static int chunkMinX(int v) { return clamp(v, true, true); }
    public static int chunkEndX(int v) { return clamp(v, true, false); }
    public static int chunkMinY(int v) { return clamp(v, false, true); }
    public static int chunkEndY(int v) { return clamp(v, false, false); }

    /**
     * IsoCell.getChunk(x, y) asks each of the first IsoPlayer.numPlayers chunk maps that is not ignored for (x - worldMin, y - worldMin)
     * and every map answers null outside [0, chunkGridWidth). So a chunk outside the union of the maps' ranges is null for all of
     * them, and the loop may skip it. Server and any failure: the stock bound.
     */
    private static int clamp(int v, boolean xAxis, boolean lower) {
        if (!SoundPatches.fishGuard.on) return v;
        try {
            if (GameServer.server) return v;
            IsoWorld w = IsoWorld.instance;
            IsoCell cell = w == null ? null : w.currentCell;
            if (cell == null) return v;
            IsoChunkMap[] maps = cell.chunkMap;
            int lo = Integer.MAX_VALUE, end = Integer.MIN_VALUE, width = IsoChunkMap.chunkGridWidth;
            for (int i = 0; i < IsoPlayer.numPlayers && i < maps.length; i++) {
                IsoChunkMap map = maps[i];
                if (map == null || map.ignore) continue;
                int min = xAxis ? map.getWorldXMin() : map.getWorldYMin();
                lo = Math.min(lo, min);
                end = Math.max(end, min + width);
            }
            return bound(v, lower, lo, end);
        } catch (Throwable t) { SoundPatches.fishGuard.fail(t); return v; }
    }

    /** The lower bound raised to the maps' first chunk, the end bound lowered to their end; no map at all empties the loop. */
    static int bound(int v, boolean lower, int lo, int end) { return lower ? Math.max(v, lo) : Math.min(v, end); }

    static long gameMinute() {
        return GameTime.instance.getCalender().getTimeInMillis() / 60000L;
    }
}
