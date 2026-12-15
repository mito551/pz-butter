package pzbutter;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.function.LongSupplier;

/**
 * lootDefer (C-272, SPEC 6.5, simulation change, off): a joined chunk's container loot is rolled from the spare time of later frames for squares
 * far from every local player. {@code ItemPickerJava.fillContainer} is skipped at the join for a far container and the same call is made later
 * on the game thread (the rolls draw the shared RNG and fire OnFillContainer in Lua, so they stay on the game thread). Near containers, a
 * server and a multiplayer client roll at the join as stock. A deferred container that comes within {@code lootDeferNear} tiles of a local
 * player rolls at once, one that is no longer in a loaded chunk is dropped. Never throws; five failures switch the key off for the session.
 */
public final class LootDefer {
    private LootDefer() {}

    public static final Guard guard = new Guard("lootDefer");

    /** One deferred roll. {@link #near} and {@link #stale} are asked on the game thread. */
    interface Job {
        boolean near(int tiles);
        boolean stale();
        void run();
    }

    static final int MAX_QUEUE = 20_000, SCAN = 64;
    static final long BUDGET_NS = 1_000_000L;
    private static final ArrayDeque<Job> Q = new ArrayDeque<>();
    private static boolean replaying;
    static long deferred, rolledNear, rolledLater, dropped, overflow;

    private static boolean armed;

    /** The fillContainer advice (game thread): true = skip the stock call, the roll is queued. */
    public static boolean defer(Object container, Object player) {
        try {
            if (!armed) { armed = true; guard.arm(); }   // first chunk join: the settings are read by now
            if (!guard.on || replaying) return false;
            if (zombie.network.GameServer.server || zombie.network.GameClient.client) return false;
            if (!(container instanceof zombie.inventory.ItemContainer c) || (player != null && !(player instanceof zombie.characters.IsoPlayer))) return false;
            return defer(new GameJob(c, (zombie.characters.IsoPlayer) player), Settings.num("lootDeferNear"));
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** Testable core. */
    static boolean defer(Job j, int nearTiles) {
        if (!guard.on || replaying) return false;
        if (j.near(nearTiles) || Q.size() >= MAX_QUEUE) { if (Q.size() >= MAX_QUEUE) overflow++; return false; }
        Q.add(j);
        deferred++;
        return true;
    }

    /** Once per frame, game thread, after the step: rolls near jobs at once, then far ones for up to {@link #BUDGET_NS}. */
    public static void tick() {
        if (!guard.on || Q.isEmpty()) return;
        try {
            if (zombie.characters.IsoPlayer.getInstance() == null) { Q.clear(); return; }   // the world ended: nothing to roll into
            tick(Settings.num("lootDeferNear"), BUDGET_NS, System::nanoTime);
        } catch (Throwable t) { guard.fail(t); }
    }

    static void tick(int nearTiles, long budgetNs, LongSupplier clock) {
        int seen = 0;
        for (Iterator<Job> it = Q.iterator(); it.hasNext() && seen < SCAN; seen++) {   // the first SCAN entries: near or stale go now
            Job j = it.next();
            if (j.stale()) { it.remove(); dropped++; }
            else if (j.near(nearTiles)) { it.remove(); roll(j); rolledNear++; }
        }
        long end = clock.getAsLong() + budgetNs;
        while (!Q.isEmpty() && clock.getAsLong() < end) {
            Job j = Q.poll();
            if (j.stale()) { dropped++; continue; }
            roll(j);
            rolledLater++;
        }
    }

    private static void roll(Job j) {
        replaying = true;
        try { j.run(); } catch (Throwable t) { guard.fail(t); }
        finally { replaying = false; }
    }

    static int queued() { return Q.size(); }

    static String line() { return "lootDefer: " + deferred + " deferred, " + rolledNear + " rolled when a player came near, " + rolledLater + " rolled from spare time, " + dropped + " dropped (chunk gone), " + overflow + " over the queue cap, " + Q.size() + " still queued"; }

    /** Scene or world end: one summary line, then forget the queue. */
    static void report() {
        try { if (guard.on && (deferred > 0 || overflow > 0)) Log.say(line()); } catch (Throwable t) { /* summary only */ }
        Q.clear();
    }

    static void resetForTest() { Q.clear(); replaying = false; armed = false; deferred = rolledNear = rolledLater = dropped = overflow = 0; guard.on = false; guard.rearm(); }

    /** The real container: the square it sits in decides near and stale. */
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
            for (zombie.characters.IsoPlayer q : zombie.characters.IsoPlayer.players) {
                if (q == null) continue;
                if (Math.max(Math.abs(q.getX() - s.getX()), Math.abs(q.getY() - s.getY())) <= tiles) return true;
            }
            return false;
        }

        @Override public boolean stale() {
            zombie.iso.IsoGridSquare s = square();
            return s == null || s.getChunk() == null;
        }

        @Override public void run() { zombie.inventory.ItemPickerJava.fillContainer(c, p); }
    }
}
