package pzbutter;

import java.io.DataInputStream;
import java.util.ArrayList;
import java.util.List;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;

/**
 * Last Ones Standing speedup (plan LOS-Z): its Camps.readWoods parses every map's objects.lua line by line in Lua on each
 * world load. This reads the stream getGameFilesInput gave it and keeps only the lines readWoods can use; readWoods still
 * parses each kept line itself (PZButter_LastOnesStanding/.../PZB_LOS_Zones.lua).
 */
public final class LosZones {
    private LosZones() {}

    // a line whose first type = "%a+" is one of these holds that text, so the kept lines are a superset of the used ones
    private static final String[] KINDS = { "type = \"Forest\"", "type = \"DeepForest\"", "type = \"TownZone\"" };

    /** The kept lines as a Lua list (1..n), or nil when input is not the game's file stream (then Lua reads it itself). */
    @LuaMethod(name = "pzbLosZoneLines", global = true)
    public static KahluaTable zoneLines(Object input) {
        if (!(input instanceof DataInputStream in)) return null;
        long t0 = System.nanoTime();
        int[] total = new int[1];
        List<String> kept = keep(in, total);
        Log.say("LOS zone read: kept " + kept.size() + " of " + total[0] + " lines in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        KahluaTable out = LuaManager.platform.newTable();
        for (int i = 0, n = kept.size(); i < n; i++) out.rawset(i + 1, kept.get(i));
        return out;
    }

    /**
     * Reads to the end, splitting lines as the stream's own readLine does (Lua's input:readLine(): \n, \r or \r\n; one char per
     * byte, ISO-8859-1). The game's stream is an unbuffered DataInputStream(FileInputStream), so readLine costs a read() call
     * per byte (6.2 s for the 3.8 MB base map in R-LOSZ); the BufferedReader reads 8 KB at a time. Never throws: an error ends the read.
     */
    static List<String> keep(DataInputStream in, int[] total) {
        List<String> kept = new ArrayList<>(8192);
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.ISO_8859_1), 1 << 16);
            for (String line; (line = r.readLine()) != null; ) {
                total[0]++;
                for (String k : KINDS) {
                    if (line.contains(k)) { kept.add(line); break; }
                }
            }
        } catch (Throwable t) {
            Log.say("LOS zone read: stopped after " + kept.size() + " lines: " + t);
        }
        return kept;
    }
}
