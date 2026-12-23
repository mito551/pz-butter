package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * lootDefer (C-272, SPEC 6.5, simulation change, off): a joined chunk's container loot is rolled from the spare time of later frames for squares
 * far from every player. {@code ItemPickerJava.fillContainer} is skipped at the join for a far container and the same call is made later
 * on the game thread (the rolls draw the shared RNG and fire OnFillContainer in Lua, so they stay on the game thread). Near containers and a
 * multiplayer client roll at the join as stock; so does every call that is not part of a join (loot respawn, mods).
 *
 * <p>The game marks a container as searched right after the call we skip, so a container that is written out, or changed by a building story,
 * before its roll would stay empty or get normal loot on top. Waiting containers are therefore rolled before their chunk is written, for the
 * disk or for a player who downloads it, and before it leaves the map ({@link ChunkLeave}); before the game saves (OnSave); and before a story
 * or a stash changes their building. So on a server nobody ever receives a chunk with a waiting container. A container that comes within
 * {@code lootDeferNear} tiles of a player rolls at once. Never throws; five failures switch the key off for the session.
 */
public final class LootDefer {
    private LootDefer() {}

    public static final Guard guard = new Guard("lootDefer");

    /** One deferred roll. All of it is asked on the game thread. */
    interface Job {
        boolean near(int tiles);
        boolean stale();
        Object chunk();
        Object building();
        void run();
    }

    static final int MAX_QUEUE = 4_000, SCAN = 256;
    static final long BUDGET_NS = 1_000_000L;
    private static final ArrayList<Job> Q = new ArrayList<>();   // oldest first
    private static int cursor;                                   // where the next near check starts
    private static boolean replaying, joining, armed;
    static long deferred, rolledNear, rolledLater, rolledEarly, dropped, overflow;

    /** The thread the world runs on: a server has no frame clock, so its own main thread. */
    private static boolean gameThread() { return zombie.network.GameServer.server ? Thread.currentThread() == zombie.network.GameServer.mainThread : Threads.main(); }

    /** The chunk join's container pass runs (true) or ended (false): only its calls may wait. */
    @Guarded("guard")
    public static void joining(boolean on) { joining = on && gameThread(); }   // the first load of a world runs on another thread: all of it rolls there, as stock

    /** The fillContainer advice (game thread): true = skip the stock call, the roll is queued. */
    public static boolean defer(Object container, Object player) {
        try {
            if (!joining) return false;
            if (!armed) { armed = true; guard.arm(); }   // first chunk join: the settings are read by now
            if (!guard.on || replaying) return false;
            if (zombie.network.GameClient.client) return false;
            if (!(container instanceof zombie.inventory.ItemContainer c) || (player != null && !(player instanceof zombie.characters.IsoPlayer))) return false;
            return defer(new GameJob(c, (zombie.characters.IsoPlayer) player), Settings.num("lootDeferNear"));
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** Testable core. */
    static boolean defer(Job j, int nearTiles) {
        if (!guard.on || !joining || replaying) return false;
        if (Q.size() >= MAX_QUEUE) { overflow++; return false; }
        if (j.near(nearTiles)) return false;
        Q.add(j);
        deferred++;
        return true;
    }

    /** Once per frame or server tick, game thread, after the step: rolls near jobs at once, then the oldest ones for up to {@link #BUDGET_NS}. */
    public static void tick() {
        if (Q.isEmpty()) return;
        try {
            if (!zombie.network.GameServer.server && zombie.characters.IsoPlayer.getInstance() == null) { Q.clear(); return; }   // the world ended: nothing to roll into
            tick(Settings.num("lootDeferNear"), BUDGET_NS, System::nanoTime);
        } catch (Throwable t) { guard.fail(t); }
    }

    static void tick(int nearTiles, long budgetNs, LongSupplier clock) {
        if (!guard.on) { rollIf(j -> true); return; }   // switched off or tripped: what waits must not be lost
        for (int seen = 0; seen < SCAN && seen < Q.size(); seen++) {   // SCAN jobs a frame, all of them in turn: near or stale go now
            if (cursor >= Q.size()) cursor = 0;
            Job j = Q.get(cursor);
            if (j.stale()) { Q.remove(cursor); dropped++; }
            else if (j.near(nearTiles)) { Q.remove(cursor); roll(j); rolledNear++; }
            else cursor++;
        }
        long end = clock.getAsLong() + budgetNs;
        while (!Q.isEmpty() && clock.getAsLong() < end) {
            Job j = Q.remove(0);
            if (cursor > 0) cursor--;
            if (j.stale()) { dropped++; continue; }
            roll(j);
            rolledLater++;
        }
    }

    /** A chunk is about to leave the map or to be written, for the disk or for a player. */
    @Guarded("guard")
    public static void leaving(Object chunk) {
        if (Q.isEmpty() || chunk == null || !gameThread()) return;
        rollIf(j -> j.chunk() == chunk);
    }

    /** A building story is about to change this building's containers. */
    @Guarded("guard")
    public static void beforeStory(Object building) {
        if (Q.isEmpty() || building == null || !gameThread()) return;
        rollIf(j -> j.building() == building);
    }

    /** In place of the stash's {@code def.setAllExplored(b)}, its first change to the building. */
    public static void beforeStash(Object building, boolean explored) {
        beforeStory(building);
        ((zombie.iso.BuildingDef) building).setAllExplored(explored);
    }

    /** Lua event entry: OnSave fires before the game writes the world. */
    @Guarded("guard")
    public static void onEvent(String event) {
        if (Q.isEmpty() || !"OnSave".equals(event) || !gameThread()) return;
        rollIf(j -> true);
    }

    /** Takes the matching jobs out first: a roll runs Lua, which may load more squares. */
    private static void rollIf(Predicate<Job> which) {
        ArrayList<Job> now = new ArrayList<>();
        Q.removeIf(j -> { if (!which.test(j)) return false; now.add(j); return true; });
        cursor = 0;
        for (Job j : now) { roll(j); rolledEarly++; }
    }

    private static void roll(Job j) {
        boolean was = replaying;
        replaying = true;
        try { j.run(); } catch (Throwable t) { guard.fail(t); }
        finally { replaying = was; }
    }

    static int queued() { return Q.size(); }

    static String line() { return "lootDefer: " + deferred + " deferred, " + rolledNear + " rolled when a player came near, " + rolledLater + " rolled from spare time, " + rolledEarly + " rolled before a save, an unload or a building story, " + dropped + " dropped (container gone), " + overflow + " over the queue cap, " + Q.size() + " still queued"; }

    /** Scene end: one summary line. What waits stays queued; the world end clears it. */
    static void report() {
        try { if (guard.on && (deferred > 0 || overflow > 0)) Log.say(line()); } catch (Throwable t) { /* summary only */ }
    }

    static void resetForTest() { Q.clear(); cursor = 0; replaying = joining = armed = false; deferred = rolledNear = rolledLater = rolledEarly = dropped = overflow = 0; guard.on = false; guard.rearm(); }

    /** The real container: the square it sits in decides near, stale, chunk and building. */
    private static final class GameJob implements Job {
        private final zombie.inventory.ItemContainer c;
        private final zombie.characters.IsoPlayer p;

        GameJob(zombie.inventory.ItemContainer c, zombie.characters.IsoPlayer p) { this.c = c; this.p = p; }

        private zombie.iso.IsoGridSquare square() {
            zombie.iso.IsoGridSquare s = c.getSourceGrid();
            if (s == null) { zombie.iso.IsoObject o = c.getParent(); if (o != null) s = o.getSquare(); }
            return s;
        }

        @Override public boolean near(int tiles) {
            zombie.iso.IsoGridSquare s = square();
            if (s == null) return true;   // no square to judge by: roll now, as stock
            if (zombie.network.GameServer.server) {
                for (int i = 0; i < zombie.network.GameServer.Players.size(); i++) if (within(zombie.network.GameServer.Players.get(i), s, tiles)) return true;
                return false;
            }
            for (zombie.characters.IsoPlayer q : zombie.characters.IsoPlayer.players) if (within(q, s, tiles)) return true;
            return false;
        }

        private static boolean within(zombie.characters.IsoPlayer q, zombie.iso.IsoGridSquare s, int tiles) {
            return q != null && Math.max(Math.abs(q.getX() - s.getX()), Math.abs(q.getY() - s.getY())) <= tiles;
        }

        @Override public boolean stale() { return chunk() == null; }

        @Override public Object chunk() { zombie.iso.IsoGridSquare s = square(); return s == null ? null : s.getChunk(); }

        @Override public Object building() { zombie.iso.IsoGridSquare s = square(); return s == null ? null : s.getBuildingDef(); }

        /** The skipped call, then the shelf picture: the join looked at it while the container was still empty. */
        @Override public void run() {
            zombie.inventory.ItemPickerJava.fillContainer(c, p);
            zombie.iso.IsoObject o = c.getParent();
            if (o != null && !c.isEmpty()) zombie.inventory.ItemPickerJava.updateOverlaySprite(o);
        }
    }

    // ---- hooks ----

    @Patch(className = "zombie.LoadGridsquarePerformanceWorkaround", methodName = "LoadGridsquare")
    @Uses({"lootDefer"})
    @On(Threads.Kind.MAIN)
    public static class Join {
        @Patch.OnEnter
        public static void enter() { joining(true); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { joining(false); }
    }

    @Patch(className = "zombie.inventory.ItemPickerJava", methodName = "fillContainer")
    @Uses({"lootDefer", "lootDeferNear"})
    @On(Threads.Kind.ANY)   // mods and servers call it from anywhere; only a join on the main thread may queue
    public static class Fill {
        /** True = skip the stock roll: it is queued for a later frame. */
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object container, @Patch.Argument(1) Object player) { return defer(container, player); }
    }

    /** The server's tick end; on a client the frame end calls {@link #tick()} (DeliveryPatches). */
    @Patch(className = "zombie.worldMap.WorldMapVisitedServer", methodName = "update")
    @Uses({"lootDefer", "lootDeferNear"})
    @On(Threads.Kind.ANY)
    public static class ServerTickEnd {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { if (zombie.network.GameServer.server) tick(); }
    }

    static final String STORY = "zombie/randomizedWorld/randomizedBuilding/RandomizedBuildingBase", STASH = "zombie/core/stash/StashSystem";
    private static final ClassDesc SELF = ClassDesc.of("pzbutter.LootDefer");

    /** ChunkLoaded: every randomizeBuilding(def) call is announced with the same def. */
    static byte[] rewriteStory(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, STORY);
        if (m == null) return Miss.because("LootDefer.rewriteStory: not RandomizedBuildingBase");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("randomizeBuilding") && i.type().equalsString("(Lzombie/iso/BuildingDef;)V")) {
                hits[0]++;
                cb.dup().invokestatic(SELF, "beforeStory", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;)V"));
            }
            cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("ChunkLoaded"), ct);
        return hits[0] == 4 ? out : Miss.because("LootDefer.rewriteStory: expected 4 randomizeBuilding calls, found " + hits[0]);
    }

    /** doBuildingStash: setAllExplored is its first change to a building that holds a stash. */
    static byte[] rewriteStash(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, STASH);
        if (m == null) return Miss.because("LootDefer.rewriteStash: not StashSystem");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("setAllExplored") && i.owner().asInternalName().equals("zombie/iso/BuildingDef")) {
                hits[0]++;
                cb.invokestatic(SELF, "beforeStash", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;Z)V"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("doBuildingStash"), ct);
        return hits[0] == 1 ? out : Miss.because("LootDefer.rewriteStash: expected 1 setAllExplored call, found " + hits[0]);
    }
}
