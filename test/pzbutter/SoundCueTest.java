package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/** VisualSoundsKA: the roll made in Java hits as often as the mod's; both files read for a patch are still the installed ones. */
final class SoundCueTest {
    static void run() {
        Random r = new Random(5);
        for (double d2 : new double[] {0, 4, 100, 224.9}) {
            int sides = (int) (25 + Math.sqrt(d2) * 10) + 1, n = 400_000, hits = 0;
            for (int i = 0; i < n; i++) if (SoundCue.rolls(d2, r)) hits++;
            double want = n / (double) sides;
            assert Math.abs(hits - want) < 6 * Math.sqrt(want) : "one in " + sides + ": " + hits + " hits, expected about " + want;
        }
        for (int i = 0; i < 1000; i++) assert !SoundCue.rolls(225, r) : "at 15 tiles the mod stops";
        assert !SoundCue.start("x", null) && SoundCue.marker == null : "off without two functions";
        Path workshop = Path.of(System.getProperty("pzb.workshop", System.getenv("HOME") + "/Samsung/SteamLibrary/steamapps/workshop/content/108600"));
        same(workshop.resolve("3778861193/mods/VisualSoundsKA/42/media/lua/client/SoundDirectionIndicatorMain.lua"), SoundCue.READ);
        same(workshop.resolve("3778511497/mods/SkullysZombieCollision/42/media/lua/shared/ZombieHitboxCollision.lua"), SkullyNear.READ);
    }

    /** A failure after a mod update means: read the new file, then update READ. Until then the patch is off in game. */
    private static void same(Path f, String read) {
        if (Files.isRegularFile(f)) assert read.equals(Callbacks.sha256(f.toString())) : f + " changed, SHA-256 " + Callbacks.sha256(f.toString());
    }
}
