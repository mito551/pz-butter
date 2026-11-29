package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.List;

final class HotSaveStagesTest {
    static void run() throws Exception {
        rewriteSwapsTheOneCall();
        offRunsStock();
        oneFramePerStageInOrder();
        fullSaveAtEveryPoint();
        throwingStageEndsTheRun();
        saveThreadStaysOutWhileFlushing();
        gameSideResolves();
        HotSaveStages.guard.on = false;
        HotSaveStages.flush = HotSaveStages.GAME_FLUSH;
    }

    private static void rewriteSwapsTheOneCall() {
        byte[] stock = FastTest.bytes("zombie/iso/ChunkSaveWorker.class");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = HotSaveStages.rewrite(stock, l);
        check(out != null, "the installed game has the known shape");
        check(FastTransform.verifyError(out, l) == null, "rewritten class verifies: " + FastTransform.verifyError(out, l));
        check(calls(out, "HotsaveAncilliarySystems").equals(calls(stock, "HotsaveAncilliarySystems").stream()
            .map(c -> c.equals("zombie/MainThread.invokeOnMainThread") ? "pzbutter/HotSaveStages.invoke" : c).toList()), "only that call changed");
        check(HotSaveStages.rewrite(out, l) == null, "no stock call left: another shape, left alone");
        check(HotSaveStages.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static List<String> calls(byte[] cf, String method) {
        List<String> out = new ArrayList<>();
        for (var m : ClassFile.of().parse(cf).methods())
            if (m.methodName().equalsString(method))
                for (var e : m.code().orElseThrow())
                    if (e instanceof InvokeInstruction i) out.add(i.owner().asInternalName() + "." + i.name().stringValue());
        return out;
    }

    /** A fake main thread: each invoke is one frame; before(frame) is what the game does between two frames. */
    static final List<String> log = new ArrayList<>();
    static int frames;

    private static void frameRun(int fullSaveBeforeFrame, int stages) {
        log.clear();
        frames = 0;
        Runnable[] s = new Runnable[stages];
        for (int i = 0; i < stages; i++) { int n = i; s[i] = () -> log.add("s" + n); }
        HotSaveStages.<RuntimeException>run(() -> log.add("stock"), s, r -> {
            if (frames == fullSaveBeforeFrame) { HotSaveStages.beforeFullSave(); log.add("fullsave"); }
            frames++;
            r.run();
        });
    }

    private static void offRunsStock() {
        HotSaveStages.guard.on = false;
        frameRun(-1, 3);
        check(log.equals(List.of("stock")) && frames == 1, "off: the stock task in one frame, got " + log);
    }

    private static void oneFramePerStageInOrder() {
        HotSaveStages.guard.on = true;
        HotSaveStages.flush = () -> log.add("flush");
        frameRun(-1, 3);
        check(log.equals(List.of("s0", "s1", "s2")) && frames == 3, "one frame each, in order, got " + log);
        HotSaveStages.beforeFullSave();
        check(!log.contains("flush"), "a full save after the run flushes nothing");
    }

    private static void fullSaveAtEveryPoint() {
        HotSaveStages.guard.on = true;
        HotSaveStages.flush = () -> log.add("flush");
        frameRun(0, 3);
        check(log.equals(List.of("fullsave", "s0", "s1", "s2")), "before the first stage nothing is buffered: all stages run after it, got " + log);
        frameRun(1, 3);
        check(log.equals(List.of("s0", "flush", "fullsave")), "after stage 0: write it first, then stop, got " + log);
        frameRun(2, 3);
        check(log.equals(List.of("s0", "s1", "flush", "fullsave")), "after stage 1, got " + log);
        frameRun(-1, 3);
        check(log.equals(List.of("s0", "s1", "s2")), "an aborted run does not stop the next one, got " + log);
    }

    private static void throwingStageEndsTheRun() {
        HotSaveStages.guard.on = true;
        log.clear();
        HotSaveStages.flush = () -> log.add("flush");
        Runnable[] s = {() -> log.add("s0"), () -> { throw new IllegalStateException("boom"); }, () -> log.add("s2")};
        boolean threw = false;
        try { HotSaveStages.<RuntimeException>run(() -> {}, s, Runnable::run); }
        catch (IllegalStateException e) { threw = true; }
        check(threw, "the game's exception reaches the stock handler");
        HotSaveStages.beforeFullSave();
        check(log.equals(List.of("s0")), "no later stage, no flush afterwards (stock discards the buffer), got " + log);
    }

    /** The save thread leaves its loop on "aborted" and writes the same map: the flag may only show after the flush. */
    private static void saveThreadStaysOutWhileFlushing() {
        HotSaveStages.guard.on = true;
        boolean[] during = {true};
        HotSaveStages.flush = () -> during[0] = HotSaveStages.stopped();
        frameRun(1, 3);
        check(!during[0], "not yet stopped while the buffer is being written");
        check(HotSaveStages.stopped(), "stopped afterwards");
    }

    /** The private names HotSaveGame reaches exist in this game, and an empty flush works. */
    private static void gameSideResolves() {
        check(HotSaveStages.gameStages() != null && HotSaveStages.gameStages().length == 6, "HotSaveGame resolves");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("HotSaveStagesTest: " + what); }
}
