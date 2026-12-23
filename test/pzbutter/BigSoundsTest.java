package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** soundStreamMb: big files get up to four streams in turn, small ones and ones that do not open stay with the game. */
public final class BigSoundsTest {
    private BigSoundsTest() {}

    public static void run() throws Exception {
        Path big = Files.createTempFile("big", ".ogg"), small = Files.createTempFile("small", ".ogg");
        var was = BigSounds.opener;
        try {
            Files.write(big, new byte[1000]);
            Files.write(small, new byte[999]);
            List<Long> modes = new ArrayList<>();
            BigSounds.opener = (f, m) -> { modes.add(m); return modes.size(); };
            BigSounds.forget();
            long[] got = new long[6];
            for (int i = 0; i < 6; i++) got[i] = BigSounds.stream(big.toString(), false, 1000);
            assert java.util.Arrays.equals(got, new long[] {1, 2, 3, 4, 1, 2}) : java.util.Arrays.toString(got);
            assert BigSounds.stream(big.toString(), true, 1000) == 5 : "a looped play has streams of its own";
            assert modes.equals(List.of(144L, 144L, 144L, 144L, 146L)) : modes.toString();
            assert BigSounds.stream(small.toString(), false, 1000) == 0 && modes.size() == 5 : "a small file is the game's";
            BigSounds.forget();
            BigSounds.opener = (f, m) -> 0;
            assert BigSounds.stream(big.toString(), false, 1000) == 0;
            BigSounds.opener = (f, m) -> 9;
            assert BigSounds.stream(big.toString(), false, 1000) == 0 : "a file that did not open once is left to the game";
        } finally { BigSounds.opener = was; BigSounds.forget(); Files.delete(big); Files.delete(small); }
    }
}
