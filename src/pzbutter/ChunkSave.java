package pzbutter;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.concurrent.atomic.AtomicLong;

// TODO: Variant rounds (V-009)
/**
 * chunkSaveBulkWrite (Plan 35 Task 1): the body of ChunkSaveWorker.writeBufferToDisk. That method writes the autosave's data files (meta
 * grid, animals, game time, visited map; map chunk files go through IsoChunk.SafeWrite, already one write). Stock hands a
 * BufferedOutputStream one byte at a time; this writes the same bytes through the file channel. Runs on the world streamer thread.
 */
public final class ChunkSave {
    private ChunkSave() {}

    public static final Guard guard = new Guard("chunkSaveBulkWrite");

    private static final AtomicLong files = new AtomicLong(), bytes = new AtomicLong(), fallbacks = new AtomicLong();

    /** The file at path gets data's remaining bytes. data's position and limit stay. Only stock's own IOException comes out. */
    public static void write(String path, ByteBuffer data) throws IOException {
        if (guard.on) {
            try {
                try (FileOutputStream out = new FileOutputStream(new File(path))) {
                    FileChannel ch = out.getChannel();
                    ByteBuffer left = data.duplicate();
                    while (left.hasRemaining()) ch.write(left);
                }
                files.incrementAndGet();
                bytes.addAndGet(data.remaining());
                return;
            } catch (IOException e) {
                throw e;
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
        fallbacks.incrementAndGet();
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(new File(path)))) {   // stock's way
            for (int i = data.position(); i < data.limit(); i++) out.write(data.get(i));
        }
    }

    static String stats() {
        return "chunkSaveBulkWrite: " + files.get() + " autosave files, " + Fmt.f1(bytes.get() / 1048576.0) + " MB, " + fallbacks.get() + " fallbacks";
    }

    /** At world exit: the applied line, when the rewrite ran at all. */
    static void report() {
        if (files.get() + fallbacks.get() > 0) Log.say(stats());
    }
}
