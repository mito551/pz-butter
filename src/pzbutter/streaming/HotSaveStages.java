package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/**
 * Plan 33 E1: {@code hotsaveStaged}. Stock serializes the world's other state in one game-thread task; this runs the same six
 * calls, in stock's order, as six tasks. The game thread takes one snapshot of its task queue per frame and each invoke blocks,
 * so each stage gets its own frame. Stages clear "changed" flags, so a full save that starts in between may not drop what is
 * already buffered: it is written to disk first, and the full save then writes over it. The remaining stages are left to the full save.
 */
@On(Threads.Kind.ANY)
public final class HotSaveStages {
    private HotSaveStages() {}

    public static final Guard guard = new Guard("hotsaveStaged");

    static final String OWNER = "zombie/iso/ChunkSaveWorker";
    /** What stock's task calls, in order; the rewrite refuses any other task, and GAME mirrors it. */
    private static final List<String> STOCK_SAVES = List.of(
        "zombie/iso/IsoMetaGrid.saveToBufferMap", "zombie/characters/animals/AnimalPopulationManager.saveToBufferMap",
        "zombie/GameTime.saveToBufferMap", "zombie/inventory/types/MapItem.SaveWorldMapToBufferMap",
        "zombie/worldMap/WorldMapVisited.saveToBufferMap", "zombie/entity/GameEntityManager.saveToBufferMap");

    interface Invoker<E extends Exception> { void invoke(Runnable task) throws E; }

    static final Runnable GAME_FLUSH = HotSaveGame::flush;
    static Runnable flush = GAME_FLUSH;

    /** Game thread only (stage tasks and the full save), except the reset by the save thread while no task is queued. */
    private static volatile boolean buffered, aborted;
    static volatile int runs, abortedRuns;
    static final long[] maxStageNs = new long[STOCK_SAVES.size()];

    /** For the minute line: how many staged saves ran and the longest game-thread time of each stage. */
    static String line() {
        StringBuilder b = new StringBuilder("hotsaveStaged: ").append(runs).append(" runs, ").append(abortedRuns).append(" cut short by a full save; longest stages ms");
        for (long ns : maxStageNs) b.append(' ').append(Math.round(ns / 1e5) / 10.0);
        return b.toString();
    }

    public static void invoke(Runnable stock) throws zombie.MainThreadQueueException {
        Runnable[] stages = guard.on ? gameStages() : null;
        if (stages != null) run(stock, stages, zombie.MainThread::invokeOnMainThread);
        else HotSaveSlack.run(stock, zombie.MainThread::invokeOnMainThread);   // off: it is the stock call
    }

    /** Null when the game side cannot be reached: then the stock task runs. */
    @Guarded(value = "guard", orElse = "null")
    static Runnable[] gameStages() {
        return HotSaveGame.STAGES;
    }

    static boolean stopped() { return aborted; }

    static <E extends Exception> void run(Runnable stock, Runnable[] stages, Invoker<E> thread) throws E {
        if (!guard.on) { thread.invoke(stock); return; }
        buffered = aborted = false;
        runs++;
        try {
            for (int i = 0; i < stages.length && !aborted; i++) {
                int n = i;
                boolean last = i == stages.length - 1;
                thread.invoke(() -> {
                    if (aborted) return;
                    buffered = true;
                    long t0 = System.nanoTime();
                    stages[n].run();
                    if (n < maxStageNs.length) maxStageNs[n] = Math.max(maxStageNs[n], System.nanoTime() - t0);
                    if (last) buffered = false;   // complete: from here on it is stock's buffer, written by the save thread
                });
            }
        } finally {
            buffered = false;
        }
    }

    /** Before GameWindow.save, on the game thread. */
    public static void beforeFullSave() {
        try {
            HotSaveSlack.drop();
        } catch (Throwable t) {
            HotSaveSlack.guard.fail(t);
        }
        if (!buffered) return;
        buffered = false;
        abortedRuns++;
        try {
            flush.run();
        } catch (Throwable t) {
            guard.fail(t);
        } finally {
            aborted = true;   // only now: the save thread leaves its loop on this and writes the same map. No queued stage can run in between (same thread).
        }
    }

    /** Swaps the one invokeOnMainThread call; null when the task or the call site has another shape. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return pzbutter.Miss.because("HotSaveStages.rewrite: !m.thisClass().asInternalName().equals(OWNER)");
        List<String> saves = new ArrayList<>();
        int sites = 0;
        for (MethodModel x : m.methods()) {
            CodeModel code = x.code().orElse(null);
            if (code == null) continue;
            boolean task = x.methodName().equalsString("lambda$HotsaveAncilliarySystems$0");
            boolean caller = x.methodName().equalsString("HotsaveAncilliarySystems");
            for (CodeElement e : code) {
                if (!(e instanceof InvokeInstruction i)) continue;
                if (task && !i.name().stringValue().equals("getInstance")) saves.add(i.owner().asInternalName() + "." + i.name().stringValue());
                if (caller && isStockInvoke(i)) sites++;
            }
        }
        if (sites != 1 || !saves.equals(STOCK_SAVES)) return pzbutter.Miss.because("HotSaveStages.rewrite: sites != 1 || !saves.equals(STOCK_SAVES)");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("HotsaveAncilliarySystems"),
            (CodeBuilder cb, CodeElement e) -> {
                if (e instanceof InvokeInstruction i && isStockInvoke(i))
                    cb.invokestatic(ClassDesc.of("pzbutter.HotSaveStages"), "invoke", MethodTypeDesc.ofDescriptor("(Ljava/lang/Runnable;)V"));
                else cb.with(e);
            }));
    }

    private static boolean isStockInvoke(InvokeInstruction i) {
        return i.owner().asInternalName().equals("zombie/MainThread") && i.name().stringValue().equals("invokeOnMainThread")
            && i.type().stringValue().equals("(Ljava/lang/Runnable;)V");
    }
}
