package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.CodeElement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class LightReadTest {
    static void run() throws Exception {
        rewrites();
        bothRewritesOrNothing();
        groupsRunOnceEffectsInSerialOrder();
        scratchIsPrivateInsideATask();
        failureFinishesSerially();
        checkAsksSampledSquaresAgain();
    }

    /** devLightingReadCheck: 1 read in 16 is asked again alone after the batch; a different answer counts. */
    private static void checkAsksSampledSquaresAgain() {
        var was = LightRead.stock;
        boolean wasOn = LightRead.check;
        int[] changed = {-1};
        LightRead.stock = (p, x, y, z, into) -> { into[0] = x; into[1] = x == changed[0] ? 1 : 0; return true; };
        try {
            LightRead.check = true;
            for (int wrong : new int[] {-1, 16}) {
                LightRead.checked = LightRead.mismatches = 0;
                var q = new LightRead.Queue();
                for (int i = 0; i < 40; i++) q.add(i, "chunk");
                int[] scratch = new int[43];
                java.util.Arrays.fill(scratch, 7);   // stale entries from another square must not count
                q.<Integer>drain(i -> LightRead.lighting(0, i, 0, 32, LightRead.ints(scratch)), (n, task) -> {
                    for (int k = 0; k < n; k++) task.accept(k);
                    changed[0] = wrong;   // what the library says afterwards
                }, (who, a) -> {});
                check(LightRead.checked == 3, "squares 0, 16 and 32 of 40: " + LightRead.checked);
                check(LightRead.mismatches == (wrong < 0 ? 0 : 1), "mismatches: " + LightRead.mismatches);
                changed[0] = -1;
            }
            LightRead.check = false;
            LightRead.checked = 0;
            LightRead.lighting(0, 1, 2, 3, new int[43]);
            check(LightRead.checked == 0, "off: only the game's own call");
        } finally { LightRead.stock = was; LightRead.check = wasOn; }
    }

    private static List<String> calls(byte[] cf, String method) {
        List<String> out = new ArrayList<>();
        for (var m : ClassFile.of().parse(cf).methods())
            if (method == null || m.methodName().equalsString(method))
                for (CodeElement e : m.code().map(c -> c.elementList()).orElse(List.of()))
                    if (e instanceof InvokeInstruction i) out.add(i.owner().asInternalName() + "." + i.name().stringValue());
        return out;
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] jni = FastTest.bytes("zombie/iso/LightingJNI$JNILighting.class");
        byte[] out = LightRead.rewriteSquare(jni, l);
        check(out != null, "the per-square class rewrites");
        check(FastTransform.verifyError(out, l) == null, "verifies: " + FastTransform.verifyError(out, l));
        var before = calls(jni, null);
        var after = calls(out, null);
        check(!after.contains("zombie/iso/IsoGridSquare.checkRoomSeen") && !after.contains("zombie/meta/Meta.dealWithSquareSeen"), "no direct room or meta effect left");
        check(Collections.frequency(after, "pzbutter/LightRead.roomSeen") == Collections.frequency(before, "zombie/iso/IsoGridSquare.checkRoomSeen"), "every room check goes through");
        check(Collections.frequency(after, "pzbutter/LightRead.squareSeen") == Collections.frequency(before, "zombie/meta/Meta.dealWithSquareSeen"), "every meta hook goes through");
        long reads = 0;
        for (var m : ClassFile.of().parse(jni).methods()) {
            if (m.methodName().equalsString("<clinit>")) continue;
            for (CodeElement e : m.code().map(c -> c.elementList()).orElse(List.of()))
                if (e instanceof FieldInstruction f && f.name().equalsString("lightInts") && f.opcode() == java.lang.classfile.Opcode.GETSTATIC) reads++;
        }
        check(reads > 0 && Collections.frequency(after, "pzbutter/LightRead.ints") == reads, "every scratch read is made private to a task: " + reads);
        check(LightRead.rewriteSquare(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");

        byte[] cell = FastTest.bytes("zombie/iso/fboRenderChunk/FBORenderCell.class");
        byte[] c2 = LightRead.rewriteLoop(cell, l);
        check(c2 != null && FastTransform.verifyError(c2, l) == null, "the level loop rewrites and verifies");
        check(Collections.frequency(calls(c2, "updateChunkLevelLighting"), "pzbutter/LightRead.cache") == 1, "the loop queues the square");
        check(!calls(c2, "updateChunkLevelLighting").contains("zombie/iso/IsoGridSquare.cacheLightInfo"), "no direct read left in the loop");
        check(Collections.frequency(calls(c2, null), "zombie/iso/IsoGridSquare.cacheLightInfo") == Collections.frequency(calls(cell, null), "zombie/iso/IsoGridSquare.cacheLightInfo") - 1,
            "other callers of cacheLightInfo are untouched");
    }

    /** Fake squares "chunk:index"; each records an effect; replay order must equal the serial order whatever the threads did. */
    private static void groupsRunOnceEffectsInSerialOrder() throws Exception {
        List<Object> items = new ArrayList<>();
        for (int c = 0; c < 7; c++) for (int i = 0; i < 30 + c; i++) items.add(c + ":" + i);
        List<Object> done = Collections.synchronizedList(new ArrayList<>());
        List<String> effects = new ArrayList<>();
        var queue = new LightRead.Queue();
        for (Object o : items) queue.add(o, o.toString().split(":")[0].intern());
        check(queue.groups() == 7, "one group per chunk, got " + queue.groups());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            queue.drain(o -> { done.add(o); LightRead.record(o, 3); }, (n, task) -> {
                var fs = new ArrayList<java.util.concurrent.Future<?>>();
                for (int g = n - 1; g >= 0; g--) { int k = g; fs.add(pool.submit(() -> task.accept(k))); }   // reversed start order
                for (var f : fs) try { f.get(); } catch (Exception e) { throw new RuntimeException(e); }
            }, (who, arg) -> effects.add(who + "/" + arg));
        } finally { pool.shutdown(); }
        check(done.size() == items.size() && new java.util.HashSet<>(done).equals(new java.util.HashSet<>(items)), "every square exactly once");
        check(effects.equals(items.stream().map(o -> o + "/3").toList()), "effects replayed in serial order");
        check(queue.groups() == 0, "drained queue is empty");
    }

    private static void scratchIsPrivateInsideATask() {
        int[] shared = {1, 2, 3};
        check(LightRead.ints(shared) == shared, "outside a batch: the game's own array");
        var queue = new LightRead.Queue();
        queue.add("a", "c1");
        int[][] seen = new int[1][];
        queue.drain(o -> seen[0] = LightRead.ints(shared), (n, task) -> { for (int g = 0; g < n; g++) task.accept(g); }, (w, a) -> {});
        check(seen[0] != shared && seen[0].length == shared.length, "inside a task: a private array of the same size");
        check(LightRead.ints(shared) == shared, "afterwards: shared again");
    }

    /** A task that throws: recorded effects still apply, then every square runs again on the caller (the read skips fresh squares). */
    private static void failureFinishesSerially() {
        LightRead.guard.on = true;
        var queue = new LightRead.Queue();
        queue.add("a", "c1"); queue.add("b", "c1"); queue.add("c", "c2");
        List<String> log = new ArrayList<>();
        boolean[] thrown = {false};
        queue.drain(o -> {
            if (o.equals("b") && !thrown[0]) { thrown[0] = true; throw new IllegalStateException("boom"); }
            log.add("read " + o);
            LightRead.record(o, 0);
        }, (n, task) -> { RuntimeException first = null; for (int g = 0; g < n; g++) try { task.accept(g); } catch (RuntimeException e) { first = e; } if (first != null) throw first; },
            (who, arg) -> log.add("effect " + who));
        check(log.equals(List.of("read a", "read c", "effect a", "effect c", "read a", "read b", "read c")), "got " + log);
        LightRead.guard.on = false;
    }

    private static void bothRewritesOrNothing() {
        String a = "lightingReadParallel|zombie/iso/LightingJNI$JNILighting", b = "lightingReadParallel|zombie/iso/fboRenderChunk/FBORenderCell";
        check(LightRead.ready(java.util.Set.of(a, b)), "both applied");
        check(!LightRead.ready(java.util.Set.of(b)), "loop only: queued squares would share the game's scratch array");
        check(!LightRead.ready(java.util.Set.of(a)), "square only");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("LightReadTest: " + what); }
}
