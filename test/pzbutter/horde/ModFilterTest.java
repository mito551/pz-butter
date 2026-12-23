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

    public static void run() throws Exception {
        Path workshop = Path.of(System.getProperty("pzb.workshop", System.getenv("HOME") + "/Samsung/SteamLibrary/steamapps/workshop/content/108600"));
        for (String[] m : MODS) {
            Path f = workshop.resolve(m[0]);
            if (!Files.isRegularFile(f)) continue;
            LuaClosure c = LuaCompiler.loadstring(Files.readString(f), f.getFileName().toString(), J2SEPlatform.getInstance().newTable());
            StringBuilder seen = new StringBuilder();
            assert find(c.prototype, m[1], seen) : m[1] + ": no handler with a known fingerprint in " + f + "; line:hash =" + seen;
        }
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
