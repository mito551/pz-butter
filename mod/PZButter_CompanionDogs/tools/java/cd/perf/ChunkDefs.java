package cd.perf;

import java.util.ArrayList;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.iso.BuildingDef;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.areas.IsoBuilding;

/**
 * CD-13: the stray-spawn scan of a loaded chunk asks each of its 64 ground squares for a building,
 * from Lua. This does that walk once in Java: element 1 is the number of squares present, the rest
 * are the distinct building definitions in the walk order.
 */
public final class ChunkDefs {
    private ChunkDefs() {}

    @LuaMethod(name = "cdChunkDefs", global = true)
    public static KahluaTable chunkDefs(IsoChunk chunk) {
        ArrayList<BuildingDef> defs = new ArrayList<>(4);
        int live = 0;
        for (int i = 0; i < 64; i++) {
            IsoGridSquare sq = chunk.getGridSquare(i & 7, i >> 3, 0);
            if (sq == null) continue;
            live++;
            IsoBuilding b = sq.getBuilding();
            BuildingDef def = b == null ? null : b.getDef();
            if (def != null && !defs.contains(def)) defs.add(def);
        }
        KahluaTable out = LuaManager.platform.newTable();
        out.rawset(1, Double.valueOf(live));
        for (int i = 0; i < defs.size(); i++) out.rawset(i + 2, defs.get(i));
        return out;
    }
}
