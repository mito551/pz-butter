package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Plan 34 Z-LIGHT: {@code lightingReadParallel}. updateChunkLighting's level loop only queues the squares to read; at its end they
 * are read on the frame workers, one task per chunk (a chunk's render levels are shared by its floor levels). Inside a task the
 * game's JNI scratch array is private, and the two effects that reach shared objects (room seen: rooms and music; meta square
 * seen) are recorded and applied afterwards on the game thread in serial order. The natives touch only the asked square
 * (getSquareLighting clears that square's own dirty byte).
 */
@On(Threads.Kind.ANY)
public final class LightRead {
    private LightRead() {}

    public static final Guard guard = new Guard("lightingReadParallel");

    /** Applies one recorded effect: arg is the player for a room check, META for the meta hook. */
    interface Effect { void apply(Object who, int arg); }
    interface Runner { void run(int n, IntConsumer task); }

    static final int META = -1;

    /** One chunk's squares in the queue, with the effects its task recorded. Reused frame to frame. */
    private static final class Group {
        int from, to;
        Object[] who = new Object[16];
        int[] arg = new int[16];
        int effects;
        int[] ints;
        int reads;                                          // native reads in this task, for the check's sample
        final java.util.ArrayList<Sample> samples = new java.util.ArrayList<>();

        void effect(Object o, int a) {
            if (effects == who.length) { who = java.util.Arrays.copyOf(who, effects * 2); arg = java.util.Arrays.copyOf(arg, effects * 2); }
            who[effects] = o;
            arg[effects++] = a;
        }
    }

    private static volatile boolean batching;
    private static final ThreadLocal<Group> TASK = new ThreadLocal<>();

    /** The squares waiting to be read, grouped by runs of the same chunk. */
    static final class Queue {
        private Object[] items = new Object[1024];
        private int n, groups;
        private Group[] g = new Group[16];
        private Object lastKey;

        void add(Object item, Object key) {
            if (groups == 0 || key != lastKey) {
                if (groups == g.length) g = java.util.Arrays.copyOf(g, groups * 2);
                if (g[groups] == null) g[groups] = new Group();
                g[groups].from = g[groups].to = n;
                g[groups].reads = 0;
                g[groups].samples.clear();
                g[groups++].effects = 0;
                lastKey = key;
            }
            if (n == items.length) items = java.util.Arrays.copyOf(items, n * 2);
            items[n++] = item;
            g[groups - 1].to = n;
        }

        int groups() { return groups; }
        int size() { return n; }

        /** Runs every square once, then the effects in serial order. A failing task latches the guard; every square is then run again here. */
        @SuppressWarnings("unchecked")
        <S> void drain(Consumer<S> read, Runner runner, Effect effect) {
            int count = groups;
            boolean failed = false;
            try {
                batching = true;
                runner.run(count, k -> {
                    Group gr = g[k];
                    TASK.set(gr);
                    try { for (int i = gr.from; i < gr.to; i++) read.accept((S) items[i]); }
                    finally { TASK.remove(); }
                });
            } catch (Throwable t) {
                failed = true;
                guard.fail(t);
            } finally {
                batching = false;
            }
            try {
                for (int k = 0; k < count; k++) {
                    Group gr = g[k];
                    for (int i = 0; i < gr.effects; i++) { effect.apply(gr.who[i], gr.arg[i]); gr.who[i] = null; }
                    gr.effects = 0;
                    if (!gr.samples.isEmpty()) recheck(gr.samples);
                }
                // a square already read is up to date and returns at once; the ones the failed task missed are read now
                if (failed) for (int i = 0; i < n; i++) read.accept((S) items[i]);
            } finally {
                java.util.Arrays.fill(items, 0, n, null);
                n = groups = 0;
                lastKey = null;
            }
        }
    }

    /** True when the effect was recorded for the join (inside a task); false: the caller applies it now. */
    static boolean record(Object who, int arg) {
        Group gr = batching ? TASK.get() : null;
        if (gr == null) return false;
        gr.effect(who, arg);
        return true;
    }

    // ---- called from the rewritten game classes ----

    public static void roomSeen(zombie.iso.IsoGridSquare sq, int player) {
        if (!record(sq, player)) sq.checkRoomSeen(player);
    }

    public static void squareSeen(zombie.meta.Meta meta, zombie.iso.IsoGridSquare sq) {
        if (!record(sq, META)) meta.dealWithSquareSeen(sq);
    }

    /** After each read of LightingJNI's scratch array: a task gets its own. */
    public static int[] ints(int[] shared) {
        Group gr = batching ? TASK.get() : null;
        if (gr == null) return shared;
        if (gr.ints == null || gr.ints.length != shared.length) gr.ints = new int[shared.length];
        return gr.ints;
    }

    // ---- devLightingReadCheck ----

    /** One square in this many has its native answer kept by its task and asked again on the game thread after the batch. */
    static final int SAMPLE = 16;
    static boolean check;
    static long checked, mismatches;

    private record Sample(int player, int x, int y, int z, int[] ints, boolean answer) {}

    interface Native { boolean get(int player, int x, int y, int z, int[] into); }

    static Native stock = zombie.iso.LightingJNI::getSquareLighting;

    /** In place of the game's getSquareLighting call. A sampled call starts from a zeroed array, so unwritten entries compare equal. */
    public static boolean lighting(int player, int x, int y, int z, int[] into) {
        Group gr = check && batching ? TASK.get() : null;
        if (gr == null || gr.reads++ % SAMPLE != 0) return stock.get(player, x, y, z, into);
        java.util.Arrays.fill(into, 0);
        boolean answer = stock.get(player, x, y, z, into);
        gr.samples.add(new Sample(player, x, y, z, into.clone(), answer));
        return answer;
    }

    /** Game thread, after the batch: the same squares asked again, alone. */
    private static void recheck(java.util.List<Sample> samples) {
        try {
            for (Sample s : samples) {
                int[] again = new int[s.ints.length];
                boolean answer = stock.get(s.player, s.x, s.y, s.z, again);
                checked++;
                if ((answer != s.answer || !java.util.Arrays.equals(again, s.ints)) && mismatches++ < 10)
                    Log.say("devLightingReadCheck: square " + s.x + "," + s.y + "," + s.z + " read differently on a worker (" + mismatches + " of " + checked + ")");
            }
        } catch (Throwable t) {
            check = false;
            Log.say("devLightingReadCheck off: " + t);
        }
        samples.clear();
    }

    private static final Queue QUEUE = new Queue();
    private static Thread collector;

    private static boolean ready;

    /** Both rewrites, or the queue stays unused: a queued square read by an unrewritten class would share the scratch array across threads. */
    static boolean ready(java.util.Set<String> applied) {
        return applied.contains(guard.name + "|" + SQUARE) && applied.contains(guard.name + "|" + CELL);
    }

    /** Entry of updateChunkLighting (game thread). */
    public static void begin() {
        if (!guard.on || !FrameBatch.guard.on || !(ready || (ready = ready(FastTransform.applied)))) return;
        try {
            zombie.iso.fboRenderChunk.FBORenderCutaways.getInstance();   // created on first use: not from a task
            collector = Thread.currentThread();
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    /** In place of the level loop's cacheLightInfo. */
    public static void cache(zombie.iso.IsoGridSquare sq) {
        if (collector != Thread.currentThread()) { sq.cacheLightInfo(); return; }
        QUEUE.add(sq, sq.chunk);
    }

    /** Exit of updateChunkLighting, also after a throw. */
    public static void end() {
        if (collector != Thread.currentThread()) return;
        collector = null;
        if (QUEUE.size() == 0) return;
        reads += QUEUE.size();
        passes++;
        QUEUE.<zombie.iso.IsoGridSquare>drain(zombie.iso.IsoGridSquare::cacheLightInfo, FrameBatch::run, (who, arg) -> {
            var sq = (zombie.iso.IsoGridSquare) who;
            if (arg == META) zombie.meta.Meta.instance.dealWithSquareSeen(sq);
            else sq.checkRoomSeen(arg);
        });
    }

    static long reads, passes;

    // ---- rewrites ----

    static final String SQUARE = "zombie/iso/LightingJNI$JNILighting", CELL = "zombie/iso/fboRenderChunk/FBORenderCell";
    private static final ClassDesc SELF = ClassDesc.of("pzbutter.LightRead");
    private static final ClassDesc ISQ = ClassDesc.of("zombie.iso.IsoGridSquare");

    /** JNILighting: private scratch reads, deferred effects. Null unless both effects and the scratch array are there. */
    static byte[] rewriteSquare(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(SQUARE)) return pzbutter.Miss.because("LightRead.rewriteSquare: !m.thisClass().asInternalName().equals(SQUARE)");
        int rooms = 0, meta = 0, scratch = 0;
        var count = scratchRead();
        for (var x : m.methods()) {
            if (x.methodName().equalsString("<clinit>")) continue;
            for (CodeElement e : x.code().map(CodeModel::elementList).orElse(java.util.List.of())) {
                if (e instanceof InvokeInstruction i && isRoom(i)) rooms++;
                if (e instanceof InvokeInstruction i && isMeta(i)) meta++;
                if (count.at(e)) scratch++;
            }
        }
        if (rooms == 0 || meta == 0 || scratch == 0) return pzbutter.Miss.because("LightRead.rewriteSquare: rooms == 0 || meta == 0 || scratch == 0");
        var read = scratchRead();
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> !x.methodName().equalsString("<clinit>"),
            (CodeBuilder cb, CodeElement e) -> {
                boolean scratchDone = read.at(e);
                if (e instanceof InvokeInstruction i && isRoom(i))
                    cb.invokestatic(SELF, "roomSeen", MethodTypeDesc.of(ConstantDescs.CD_void, ISQ, ConstantDescs.CD_int));
                else if (e instanceof InvokeInstruction i && isMeta(i))
                    cb.invokestatic(SELF, "squareSeen", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("zombie.meta.Meta"), ISQ));
                else if (e instanceof InvokeInstruction i && isLighting(i))
                    cb.invokestatic(SELF, "lighting", i.typeSymbol());
                else {
                    cb.with(e);
                    if (scratchDone) cb.invokestatic(SELF, "ints", MethodTypeDesc.ofDescriptor("([I)[I"));
                }
            }));
    }

    private static boolean isRoom(InvokeInstruction i) {
        return i.owner().asInternalName().equals("zombie/iso/IsoGridSquare") && i.name().stringValue().equals("checkRoomSeen") && i.type().stringValue().equals("(I)V");
    }

    private static boolean isMeta(InvokeInstruction i) {
        return i.owner().asInternalName().equals("zombie/meta/Meta") && i.name().stringValue().equals("dealWithSquareSeen");
    }

    private static boolean isLighting(InvokeInstruction i) {
        return i.owner().asInternalName().equals("zombie/iso/LightingJNI") && i.name().stringValue().equals("getSquareLighting");
    }

    /** The lightInts read: the stock getstatic, or (frame workers on) the per-thread Scratch.get WorkerTransform left in its place. */
    private static WorkerTransform.StaticRead scratchRead() { return new WorkerTransform.StaticRead(SQUARE, "lightInts", "[I"); }

    /** FBORenderCell.updateChunkLevelLighting's one cacheLightInfo call goes to the queue. Null unless there is exactly one. */
    static byte[] rewriteLoop(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CELL)) return pzbutter.Miss.because("LightRead.rewriteLoop: !m.thisClass().asInternalName().equals(CELL)");
        long sites = m.methods().stream().filter(x -> x.methodName().equalsString("updateChunkLevelLighting")).flatMap(x -> x.code().stream())
            .flatMap(c -> c.elementList().stream()).filter(e -> e instanceof InvokeInstruction i && isCache(i)).count();
        if (sites != 1) return pzbutter.Miss.because("LightRead.rewriteLoop: sites != 1");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateChunkLevelLighting"),
            (CodeBuilder cb, CodeElement e) -> {
                if (e instanceof InvokeInstruction i && isCache(i)) cb.invokestatic(SELF, "cache", MethodTypeDesc.of(ConstantDescs.CD_void, ISQ));
                else cb.with(e);
            }));
    }

    private static boolean isCache(InvokeInstruction i) {
        return i.owner().asInternalName().equals("zombie/iso/IsoGridSquare") && i.name().stringValue().equals("cacheLightInfo");
    }
}
