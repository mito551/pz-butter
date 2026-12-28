package pzbutter;

import java.nio.file.Files;

/** videoMemoryHint: due after six full readings in a row, told once. */
final class VideoMemoryHintTest {
    static void run() throws Exception {
        for (int i = 0; i < 5; i++) assert !VideoMemoryHint.full(8_000_000, 700_000);
        assert !VideoMemoryHint.full(8_000_000, 900_000) : "one reading with more room starts over";
        for (int i = 0; i < 5; i++) assert !VideoMemoryHint.full(8_000_000, 700_000);
        assert VideoMemoryHint.full(8_000_000, 700_000);
        assert !VideoMemoryHint.full(0, 0) : "a driver that says nothing";

        var was = VideoMemoryHint.file;
        boolean on = VideoMemoryHint.guard.on;
        var dir = Files.createTempDirectory("pzb-hint");
        try {
            VideoMemoryHint.file = dir.resolve("hint.txt").toFile();
            VideoMemoryHint.guard.on = true;
            assert !VideoMemoryHint.take() : "nothing noted";
            Files.writeString(VideoMemoryHint.file.toPath(), "wanted");
            assert VideoMemoryHint.take() && !VideoMemoryHint.take() : "once";
        } finally {
            VideoMemoryHint.file.delete();
            Files.delete(dir);
            VideoMemoryHint.file = was;
            VideoMemoryHint.guard.on = on;
        }
    }
}
