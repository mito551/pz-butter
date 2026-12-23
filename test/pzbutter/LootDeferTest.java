package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** lootDefer (C-272): the queue logic with fake jobs (the game classes are only touched by LootDefer.GameJob). */
final class LootDeferTest {
    static void run() {
        Thread main = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();
        try {
            farIsQueuedNearIsNot();
            rollsFromSpareTimeInOrder();
            nearComesCloseRollsAtOnce();
            staleIsDropped();
            replayDoesNotDeferAgain();
            queueCapRollsAtOnce();
            offDefersNothing();
            leavingRollsItsChunkOnly();
            storyRollsItsBuildingOnly();
            saveRollsAll();
            outsideAJoinNothingIsDeferred();
            anotherThreadDefersNothing();
            nearIsFoundAnywhere();
            switchedOffRollsWhatWaits();
            rewritesTheGame();
        } finally { LootDefer.resetForTest(); FrameClock.mainThread = main; }
        System.out.println("[test] LootDeferTest ok");
    }

    private static final class Fake implements LootDefer.Job {
        final String name; final List<String> log; boolean near, stale; Object chunk, building;
        Fake(String name, List<String> log, boolean near) { this.name = name; this.log = log; this.near = near; }
        @Override public boolean near(int tiles) { return near; }
        @Override public boolean stale() { return stale; }
        @Override public Object chunk() { return chunk; }
        @Override public Object building() { return building; }
        @Override public void run() { log.add(name); }
    }

    private static void on() { LootDefer.resetForTest(); LootDefer.guard.on = true; LootDefer.joining(true); }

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
            @Override public Object chunk() { return null; }
            @Override public Object building() { return null; }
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
        LootDefer.joining(true);
        check(!LootDefer.defer(new Fake("x", new ArrayList<>(), false), 40), "key off: stock");
        check(LootDefer.queued() == 0, "nothing queued");
    }

    private static void leavingRollsItsChunkOnly() {
        on();
        List<String> log = new ArrayList<>();
        Object c1 = new Object(), c2 = new Object();
        Fake a = new Fake("a", log, false), b = new Fake("b", log, false);
        a.chunk = c1; b.chunk = c2;
        LootDefer.defer(a, 40); LootDefer.defer(b, 40);
        LootDefer.leaving(c1);
        check(log.equals(List.of("a")) && LootDefer.queued() == 1, "a container is filled before its chunk is stored: " + log);
    }

    private static void storyRollsItsBuildingOnly() {
        on();
        List<String> log = new ArrayList<>();
        Object h1 = new Object(), h2 = new Object();
        Fake a = new Fake("a", log, false), b = new Fake("b", log, false);
        a.building = h1; b.building = h2;
        LootDefer.defer(a, 40); LootDefer.defer(b, 40);
        LootDefer.beforeStory(h2);
        check(log.equals(List.of("b")) && LootDefer.queued() == 1, "a building is filled before its story changes it: " + log);
    }

    private static void saveRollsAll() {
        on();
        List<String> log = new ArrayList<>();
        for (String n : List.of("a", "b")) LootDefer.defer(new Fake(n, log, false), 40);
        LootDefer.onEvent("OnTick");
        check(log.isEmpty(), "other events roll nothing");
        LootDefer.onEvent("OnSave");
        check(log.equals(List.of("a", "b")) && LootDefer.queued() == 0, "all are filled before a save: " + log);
    }

    private static void outsideAJoinNothingIsDeferred() {
        on();
        LootDefer.joining(false);
        check(!LootDefer.defer(new Fake("respawn", new ArrayList<>(), false), 40), "loot respawn and mod calls run as stock");
    }

    private static void anotherThreadDefersNothing() {
        on();
        FrameClock.mainThread = null;
        try {
            LootDefer.joining(true);
            check(!LootDefer.defer(new Fake("load", new ArrayList<>(), false), 40), "the first load of a world, off the main thread, rolls as stock");
        } finally { FrameClock.mainThread = Thread.currentThread(); }
    }

    private static void nearIsFoundAnywhere() {
        on();
        List<String> log = new ArrayList<>();
        for (int i = 0; i < 999; i++) LootDefer.defer(new Fake("far", log, false), 40);
        Fake last = new Fake("last", log, false);
        LootDefer.defer(last, 40);
        last.near = true;
        for (int i = 0; i < 4; i++) LootDefer.tick(40, 0L, () -> 0L);
        check(log.equals(List.of("last")), "a near container far back in the queue is found within 4 frames: " + log);
    }

    private static void switchedOffRollsWhatWaits() {
        on();
        List<String> log = new ArrayList<>();
        LootDefer.defer(new Fake("a", log, false), 40);
        LootDefer.guard.on = false;
        LootDefer.tick(40, 0L, () -> 0L);
        check(log.equals(List.of("a")) && LootDefer.queued() == 0, "switching off loses nothing: " + log);
    }

    private static void rewritesTheGame() {
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] story = LootDefer.rewriteStory(FastTest.bytes(LootDefer.STORY + ".class"), cl);
        check(story != null && FastTransform.verifyError(story, cl) == null, "the story hook fits the game class");
        byte[] stash = LootDefer.rewriteStash(FastTest.bytes(LootDefer.STASH + ".class"), cl);
        check(stash != null && FastTransform.verifyError(stash, cl) == null, "the stash hook fits the game class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("lootDefer: " + what); }
}
