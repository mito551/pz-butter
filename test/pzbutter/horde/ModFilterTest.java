package pzbutter.horde;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/**
 * modEventFilters: each filtered handler of the installed mod still has the fingerprint its filter was written for (skipped where the
 * mod is not installed). A failure after a mod update means: read the new handler, then update Known.
 */
public final class ModFilterTest {
    private static final String[][] MODS = {
        {"2286124931/mods/CombatText/42/media/lua/client/CombatText/CombatText.lua", "CombatText"},
        {"3775936786/mods/RagdollsInMP/42/media/lua/client/RagdollsInMP_DeathRagdoll.lua", "Ragdoll"},
        {"3778861193/mods/VisualSoundsKA/42/media/lua/client/SoundDirectionIndicatorMain.lua", "SoundIndicator"},
    };

    /** VisualSoundsKA: the roll made in Java hits as often as the mod's own, and the mod's roll after a hit is a 1. */
    private static void soundRoll() throws Exception {
        LuaClosure c = LuaCompiler.loadstring("local on, x, y, r2, rnd = true, 0, 0, 225, ... return function(z) return on, x, y, r2, rnd end", "sound", J2SEPlatform.getInstance().newTable());
        var env = J2SEPlatform.getInstance().newEnvironment();
        var kt = new se.krka.kahlua.vm.KahluaThread(J2SEPlatform.getInstance(), env);
        kt.debugOwnerThread = Thread.currentThread();
        LuaClosure h = (LuaClosure) kt.call(c, new java.util.Random(), null, null);
        var f = new Filter.Sound(h);
        assert f.rolls && Filter.up(h, 4) == f.roll : "the handler rolls on the filter's random object";
        for (double d2 : new double[] {0, 4, 100, 224}) {
            int sides = (int) (25 + Math.sqrt(d2) * 10) + 1, n = 400_000, hits = 0;
            for (int i = 0; i < n; i++) if (f.hit(f.seeds.nextLong(), d2)) {
                hits++;
                assert f.roll.nextInt(sides) == 1 : "the handler's own roll repeats the hit";
            }
            double want = n / (double) sides;
            assert Math.abs(hits - want) < 6 * Math.sqrt(want) : "one in " + sides + ": " + hits + " hits, expected about " + want;
        }
    }

    public static void run() throws Exception {
        soundRoll();
        Path workshop = Path.of(System.getProperty("pzb.workshop", System.getenv("HOME") + "/Samsung/SteamLibrary/steamapps/workshop/content/108600"));
        for (String[] m : MODS) {
            Path f = workshop.resolve(m[0]);
            if (!Files.isRegularFile(f)) continue;
            LuaClosure c = LuaCompiler.loadstring(Files.readString(f), f.getFileName().toString(), J2SEPlatform.getInstance().newTable());
            StringBuilder seen = new StringBuilder();
            for (String k : new String[] {Known.COMBAT, Known.RAGDOLL}) {   // pz-luajit: the same handler by file and line
                String[] w = k.split(" ");
                if (!Known.kind(w[2]).equals(m[1])) continue;
                assert w[0].equals(pzbutter.Callbacks.sha256(f.toString())) : m[1] + ": the file changed, SHA-256 " + pzbutter.Callbacks.sha256(f.toString());
                assert at(c.prototype, Integer.parseInt(w[1]), w[2]) : m[1] + ": no handler " + w[2] + " at line " + w[1];
                assert Files.readAllLines(f).get(Integer.parseInt(w[1]) - 1).contains("function") : m[1] + ": line " + w[1] + " starts no function";
            }
            assert find(c.prototype, m[1], seen) : m[1] + ": no handler with a known fingerprint in " + f + "; line:hash =" + seen;
        }
    }

    private static boolean at(Prototype p, int line, String hash) {
        if (p.prototypes != null) for (Prototype q : p.prototypes)
            if (q.lines != null && q.lines.length > 0 && (q.lines[0] == line || q.lines[0] == line + 1) && Long.toHexString(Events.hash(q)).equals(hash) || at(q, line, hash)) return true;
        return false;
    }

    private static boolean find(Prototype p, String kind, StringBuilder seen) {
        if (p.prototypes == null) return false;
        for (Prototype q : p.prototypes) {
            String h = Long.toHexString(Events.hash(q));
            seen.append(' ').append(q.lines == null || q.lines.length == 0 ? 0 : q.lines[0]).append(':').append(h);
            if (Known.kind(h).equals(kind) || find(q, kind, seen)) return true;
        }
        return false;
    }
}
