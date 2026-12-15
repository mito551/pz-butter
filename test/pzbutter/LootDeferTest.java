package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** lootDefer (C-272): the queue logic with fake jobs (the game classes are only touched by LootDefer.GameJob). */
final class LootDeferTest {
    static void run() {
        try {
            farIsQueuedNearIsNot();
            rollsFromSpareTimeInOrder();
            nearComesCloseRollsAtOnce();
            staleIsDropped();
            replayDoesNotDeferAgain();
            queueCapRollsAtOnce();
            offDefersNothing();
        } finally { LootDefer.resetForTest(); }
        System.out.println("[test] LootDeferTest ok");
    }

    private static final class Fake implements LootDefer.Job {
        final String name; final List<String> log; boolean near, stale;
        Fake(String name, List<String> log, boolean near) { this.name = name; this.log = log; this.near = near; }
        @Override public boolean near(int tiles) { return near; }
        @Override public boolean stale() { return stale; }
        @Override public void run() { log.add(name); }
    }

    private static void on() { LootDefer.resetForTest(); LootDefer.guard.on = true; }

    private static void farIsQueuedNearIsNot() {
        on();
        List<String> log = new ArrayList<>();
        check(LootDefer.defer(new Fake("far", log, false), 40), "a far container is deferred");
        check(!LootDefer.defer(new Fake("near", log, true), 40), "a near container rolls at the join (the stock call runs)");
        check(LootDefer.queued() == 1 && log.isEmpty(), "one queued, nothing rolled yet");
    }

    private static void rollsFromSpareTimeInOrder() {
        on();
        List<String> log = new ArrayList<>();
        for (String n : List.of("a", "b", "c")) LootDefer.defer(new Fake(n, log, false), 40);
        long[] now = {0};
        LootDefer.tick(40, 1_000_000L, () -> now[0] += 400_000L);   // each clock read costs 0.4 ms: the budget fits two rolls, not three
        check(log.equals(List.of("a", "b")), "FIFO within the budget: " + log);
        check(LootDefer.queued() == 1, "the rest waits for the next frame");
        LootDefer.tick(40, 1_000_000L, () -> now[0] += 10_000L);
        check(log.equals(List.of("a", "b", "c")) && LootDefer.queued() == 0, "and rolls then: " + log);
    }

    private static void nearComesCloseRollsAtOnce() {
        on();
        List<String> log = new ArrayList<>();
        Fake x = new Fake("x", log, false);
        LootDefer.defer(new Fake("y", log, false), 40);
        LootDefer.defer(x, 40);
        x.near = true;   // a player walks up to x
        LootDefer.tick(40, 0L, () -> 0L);   // no spare time at all
        check(log.equals(List.of("x")), "only the near one rolled with no budget: " + log);
        check(LootDefer.queued() == 1, "y still waits");
    }

    private static void staleIsDropped() {
        on();
        List<String> log = new ArrayList<>();
        Fake gone = new Fake("gone", log, false);
        LootDefer.defer(gone, 40);
        gone.stale = true;   // its chunk unloaded
        LootDefer.tick(40, 1_000_000L, () -> 0L);
        check(log.isEmpty() && LootDefer.queued() == 0 && LootDefer.dropped == 1, "no roll into an unloaded chunk");
    }

    private static void replayDoesNotDeferAgain() {
        on();
        List<String> log = new ArrayList<>();
        boolean[] inner = {true};
        LootDefer.Job j = new LootDefer.Job() {
            @Override public boolean near(int t) { return false; }
            @Override public boolean stale() { return false; }
            @Override public void run() { inner[0] = LootDefer.defer(new Fake("again", log, false), 40); }
        };
        LootDefer.defer(j, 40);
        LootDefer.tick(40, 1_000_000L, () -> 0L);
        check(!inner[0], "the stock call made by the replay is not deferred again");
        check(LootDefer.queued() == 0, "queue empty after the replay");
    }

    private static void queueCapRollsAtOnce() {
        on();
        List<String> log = new ArrayList<>();
        for (int i = 0; i < LootDefer.MAX_QUEUE; i++) LootDefer.defer(new Fake("q", log, false), 40);
        check(!LootDefer.defer(new Fake("over", log, false), 40), "past the cap the stock call runs");
        check(LootDefer.overflow == 1 && LootDefer.queued() == LootDefer.MAX_QUEUE, "overflow counted, queue bounded");
    }

    private static void offDefersNothing() {
        LootDefer.resetForTest();   // guard off
        check(!LootDefer.defer(new Fake("x", new ArrayList<>(), false), 40), "key off: stock");
        check(LootDefer.queued() == 0, "nothing queued");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("lootDefer: " + what); }
}
