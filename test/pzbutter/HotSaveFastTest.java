package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import zombie.core.Core;
import zombie.iso.ChunkSaveWorker;
import zombie.iso.IsoChunk;
import zombie.iso.SaveBufferMap;
import zombie.util.ByteBufferPooledObject;

/** hotsaveIntervalSec: the save queue is swept as the game sweeps it, and the autosave writes the bytes the game would write. */
final class HotSaveFastTest {
    static void run() throws Exception {
        rewriteApplies();
        sweepsLikeTheGame();
        boolean bulk = ChunkSave.guard.on, noSave = Core.getInstance().isNoSave();
        try {
            for (boolean b : new boolean[] {true, false}) { ChunkSave.guard.on = b; flushWritesEveryBuffer(); }
            aFailedWriteStillEmptiesTheBuffer();
            noSaveWritesNothing();
        } finally { ChunkSave.guard.on = bulk; Core.getInstance().setNoSave(noSave); }
        System.out.println("HotSaveFastTest ok");
    }

    private static void rewriteApplies() {
        byte[] stock = FastTest.bytes(HotSaveFast.WORKER + ".class");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = HotSaveFast.rewrite(stock, l);
        check(out != null, "the installed game has the known shape");
        check(FastTransform.verifyError(out, l) == null, "verifies: " + FastTransform.verifyError(out, l));
        check(calls(out, "removeCompletedJobs").equals(List.of("removeCompleted")), "the sweep is ours: " + calls(out, "removeCompletedJobs"));
        int returns = 0;
        for (var m : ClassFile.of().parse(stock).methods())
            if (m.methodName().equalsString("WriteQueuedSave"))
                for (var e : m.code().orElseThrow()) if (e instanceof ReturnInstruction r && r.opcode() == Opcode.RETURN) returns++;
        check(returns > 0 && calls(out, "WriteQueuedSave").stream().filter("onWriteDone"::equals).count() == returns, "every way out of a write is counted");
        check(HotSaveFast.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static List<String> calls(byte[] cf, String method) {
        List<String> out = new ArrayList<>();
        for (var m : ClassFile.of().parse(cf).methods())
            if (m.methodName().equalsString(method))
                for (var e : m.code().orElseThrow()) if (e instanceof InvokeInstruction i) out.add(i.name().stringValue());
        return out;
    }

    /** Two queues with the same jobs, one swept by the game's own method. A finished job left behind would keep its chunk from being saved again. */
    private static void sweepsLikeTheGame() throws Exception {
        var u = ModScanTest.unsafe();
        Class<?> job = Class.forName("zombie.iso.ChunkSaveWorker$QueuedSave");
        Field queue = Game.fieldOf(ChunkSaveWorker.class, "toSaveMap"), chunk = Game.fieldOf(job, "chunk");
        Method sweep = ChunkSaveWorker.class.getDeclaredMethod("removeCompletedJobs");
        sweep.setAccessible(true);
        ChunkSaveWorker theirs = (ChunkSaveWorker) u.allocateInstance(ChunkSaveWorker.class), ours = (ChunkSaveWorker) u.allocateInstance(ChunkSaveWorker.class);
        Map<Object, Object> a = new HashMap<>(), b = new HashMap<>();
        queue.set(theirs, a);
        queue.set(ours, b);
        HotSaveFast.resetForTest();
        long seed = System.nanoTime();
        Random r = new Random(seed);
        List<Object> open = new ArrayList<>();
        int swept = 0;
        for (int step = 0; step < 3000; step++) {
            int what = r.nextInt(10);
            if (what < 4) {
                Object c = u.allocateInstance(IsoChunk.class), j = u.allocateInstance(job);
                chunk.set(j, c);
                a.put(c, j);
                b.put(c, j);
                open.add(j);
            } else if (what < 7 && !open.isEmpty()) {
                chunk.set(open.remove(r.nextInt(open.size())), null);   // as WriteQueuedSave's finally block does
                HotSaveFast.onWriteDone();
            } else {
                int before = a.size();
                sweep.invoke(theirs);
                HotSaveFast.removeCompleted(ours);
                check(a.keySet().equals(b.keySet()), "same jobs left, seed " + seed + " step " + step + ": " + a.size() + " and " + b.size());
                swept += before - a.size();
            }
        }
        check(swept > 300, "the test swept something: " + swept);
        HotSaveFast.resetForTest();
    }

    private static SaveBufferMap buffers() { return (SaveBufferMap) Game.peek(ChunkSaveWorker.class, "saveBufferMap", null); }

    private static byte[] put(SaveBufferMap map, String name, int size, long seed) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        ByteBufferPooledObject p = map.allocate(size);
        p.put(b);
        map.put(name, p);
        return b;
    }

    private static void flushWritesEveryBuffer() throws Exception {
        Core.getInstance().setNoSave(false);
        SaveBufferMap map = buffers();
        map.clear();
        Path dir = Files.createTempDirectory("hotsave");
        Map<Path, byte[]> want = new HashMap<>();
        int[] sizes = {1, 7, 4096, 70_001, 300_000};
        for (int i = 0; i < sizes.length; i++) {
            Path f = dir.resolve("f" + i + ".bin");
            Files.write(f, new byte[400_000]);   // an older, longer file
            want.put(f, put(map, f.toString(), sizes[i], i));
        }
        List<String> own = new ArrayList<>();
        ByteBufferPooledObject p = map.allocate(3);
        p.put(new byte[] {1, 2, 3});
        map.put("own", p, (name, data) -> own.add(name + data.capacity()));   // some systems bring their own writer
        HotSaveGame.flush();
        for (var e : want.entrySet()) check(Arrays.equals(Files.readAllBytes(e.getKey()), e.getValue()), "the bytes of " + e.getKey().getFileName());
        check(own.equals(List.of("own3")), "a buffer with its own writer goes there: " + own);
        check(map.keySet().isEmpty(), "emptied");
        for (Path f : want.keySet()) Files.delete(f);
        Files.delete(dir);
    }

    private static void aFailedWriteStillEmptiesTheBuffer() throws Exception {
        SaveBufferMap map = buffers();
        Path dir = Files.createTempDirectory("hotsave");
        put(map, dir.toString(), 5, 1);   // a folder cannot be written
        boolean threw = false;
        try { HotSaveGame.flush(); } catch (java.io.UncheckedIOException e) { threw = true; }
        check(threw && map.keySet().isEmpty(), "the error comes out and the buffer is empty for the next autosave");
        Files.delete(dir);
    }

    private static void noSaveWritesNothing() throws Exception {
        Core.getInstance().setNoSave(true);
        SaveBufferMap map = buffers();
        Path f = Files.createTempDirectory("hotsave").resolve("x.bin");
        put(map, f.toString(), 5, 1);
        HotSaveGame.flush();
        check(!Files.exists(f) && map.keySet().isEmpty(), "with saving off nothing is written, as in the game");
        Files.delete(f.getParent());
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("hotSaveFast: " + what); }
}
