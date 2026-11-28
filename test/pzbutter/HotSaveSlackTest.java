package pzbutter;

import java.util.ArrayList;
import java.util.List;

final class HotSaveSlackTest {
    static void run() throws Exception {
        HotSaveSlack.guard.on = true;
        try {
            noCapRunsStock();
            firstRunIsStockAndLearns();
            slackRunsTheTaskOnTheGameThread();
            noSlackInTimeGoesBackToStock();
            fullSaveDropsTheWaitingTask();
            aThrowingTaskReachesTheSaveThread();
        } finally {
            HotSaveSlack.guard.on = false;
            HotSaveSlack.active = SlackWork::active;
            HotSaveSlack.limitMs = 2000;
            HotSaveSlack.resetForTest();
            SlackWork.reset();
        }
    }

    private static final List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
    private static final HotSaveStages.Invoker<RuntimeException> STOCK = r -> { log.add("stock"); r.run(); };

    private static void fresh(boolean capped) {
        log.clear();
        HotSaveSlack.resetForTest();
        HotSaveSlack.active = () -> capped;
        HotSaveSlack.limitMs = 2000;
    }

    private static void noCapRunsStock() {
        fresh(false);
        HotSaveSlack.run(() -> log.add("task"), STOCK);
        check(log.equals(List.of("stock", "task")), "uncapped: stock path, " + log);
    }

    private static void firstRunIsStockAndLearns() {
        fresh(true);
        HotSaveSlack.run(() -> log.add("task"), STOCK);
        check(log.equals(List.of("stock", "task")), "no cost known yet: stock path, " + log);
        check(HotSaveSlack.cost.seen(), "and it learned the cost");
    }

    /** Starts the save thread's call and waits until its job is offered to the slack scheduler. */
    private static Thread offer(Runnable task, Throwable[] thrown) throws InterruptedException {
        Thread t = new Thread(() -> {
            try { HotSaveSlack.run(task, STOCK); } catch (Throwable x) { thrown[0] = x; }
            log.add("returned");
        });
        t.start();
        for (int i = 0; i < 2000 && !HotSaveSlack.PRODUCER.pending(); i++) Thread.sleep(1);
        check(HotSaveSlack.PRODUCER.pending(), "the job is waiting for slack");
        return t;
    }

    private static void slackRunsTheTaskOnTheGameThread() throws InterruptedException {
        fresh(true);
        HotSaveSlack.cost.learn(1_000_000);
        Thread[] ran = new Thread[1];
        Thread t = offer(() -> { ran[0] = Thread.currentThread(); log.add("task"); }, new Throwable[1]);
        check(!log.contains("returned"), "the save thread blocks until the task ran");
        HotSaveSlack.PRODUCER.runOne();
        t.join(5000);
        check(log.equals(List.of("task", "returned")), "run once, no stock call, " + log);
        check(ran[0] == Thread.currentThread(), "on the thread that has the slack");
        check(!HotSaveSlack.PRODUCER.pending(), "nothing left");
        HotSaveSlack.PRODUCER.runOne();   // a late scheduler call is a no-op
        check(log.size() == 2, "not run twice");
    }

    private static void noSlackInTimeGoesBackToStock() {
        fresh(true);
        HotSaveSlack.cost.learn(1_000_000);
        HotSaveSlack.limitMs = 20;
        HotSaveSlack.run(() -> log.add("task"), STOCK);
        check(log.equals(List.of("stock", "task")), "claimed back after the limit, " + log);
        check(HotSaveSlack.forced == 1 && !HotSaveSlack.PRODUCER.pending(), "counted, and withdrawn");
    }

    private static void fullSaveDropsTheWaitingTask() throws InterruptedException {
        fresh(true);
        HotSaveSlack.cost.learn(1_000_000);
        Thread t = offer(() -> log.add("task"), new Throwable[1]);
        HotSaveStages.beforeFullSave();
        t.join(5000);
        check(log.equals(List.of("returned")), "the full save covers it: not run, no stock call, " + log);
    }

    private static void aThrowingTaskReachesTheSaveThread() throws InterruptedException {
        fresh(true);
        HotSaveSlack.cost.learn(1_000_000);
        Throwable[] thrown = new Throwable[1];
        Thread t = offer(() -> { throw new IllegalStateException("boom"); }, thrown);
        HotSaveSlack.PRODUCER.runOne();   // must not throw: the game's error is not the scheduler's
        t.join(5000);
        check(thrown[0] != null && thrown[0].getMessage().contains("boom"), "the save thread sees the error: " + thrown[0]);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("HotSaveSlackTest: " + what);
    }
}
