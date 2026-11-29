package pzbutter;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;

/** Plan 35 Task 1: the autosave data files written with one call must be the files the stock byte loop wrote. Run from SelfTest.main. */
final class ChunkSaveTest {
    private ChunkSaveTest() {}

    static void run() throws Exception {
        ChunkSave.guard.on = true;   // off, write() takes the stock byte loop
        bytesEqualLoop();
        emptyWritesEmptyFile();
        overwriteTruncates();
        sliceUntouched();
        writeFailureIsIOException();
        rewriteApplies();
        ChunkSave.guard.on = false;
    }

    private static File dir() throws IOException { return Files.createTempDirectory("pzbchunksave").toFile(); }

    static void bytesEqualLoop() throws Exception {
        byte[] src = new byte[70_101];
        new Random(35).nextBytes(src);
        File f = new File(dir(), "map_meta.bin");
        ChunkSave.write(f.getPath(), ByteBuffer.wrap(src).slice(13, 70_000));
        assert Arrays.equals(Files.readAllBytes(f.toPath()), Arrays.copyOfRange(src, 13, 70_013));
    }

    static void emptyWritesEmptyFile() throws Exception {
        File f = new File(dir(), "empty.bin");
        ChunkSave.write(f.getPath(), ByteBuffer.allocate(0));
        assert f.isFile() && f.length() == 0;
    }

    static void overwriteTruncates() throws Exception {
        File f = new File(dir(), "old.bin");
        Files.write(f.toPath(), new byte[1 << 20]);
        ChunkSave.write(f.getPath(), ByteBuffer.wrap(new byte[] {1, 2, 3}));
        assert Arrays.equals(Files.readAllBytes(f.toPath()), new byte[] {1, 2, 3});
    }

    static void sliceUntouched() throws Exception {
        ByteBuffer b = ByteBuffer.allocateDirect(64);
        b.position(5).limit(40);
        ChunkSave.write(new File(dir(), "x.bin").getPath(), b);
        assert b.position() == 5 && b.limit() == 40 : b;
    }

    /** Stock lets the writer's IOException out to SaveBufferMap.save; so must we, and nothing else. */
    static void writeFailureIsIOException() throws Exception {
        try {
            ChunkSave.write(dir().getPath(), ByteBuffer.wrap(new byte[] {1}));
            assert false : "writing onto a directory succeeded";
        } catch (IOException expected) { }
    }

    static void rewriteApplies() throws Exception {
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = BootRewrites.chunkSave(FastTest.bytes(BootRewrites.CHUNKSAVE + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite";
        var calls = java.lang.classfile.ClassFile.of().parse(out).methods().stream()
            .filter(m -> m.methodName().equalsString("writeBufferToDisk")).findFirst().orElseThrow().code().orElseThrow().elementList().stream()
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction)
            .map(e -> ((java.lang.classfile.instruction.InvokeInstruction) e).owner().asInternalName() + "." + ((java.lang.classfile.instruction.InvokeInstruction) e).name().stringValue())
            .toList();
        assert calls.contains("zombie/core/Core.isNoSave") && calls.contains("pzbutter/ChunkSave.write") && calls.stream().noneMatch(c -> c.endsWith("BufferedOutputStream.write")) : calls;
        assert BootRewrites.chunkSave(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }
}
