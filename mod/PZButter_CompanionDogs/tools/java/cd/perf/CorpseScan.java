package cd.perf;

import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;

/**
 * CD-12: Companion Dogs repairs ragdoll dog corpses from Events.LoadGridsquare, one Lua call per
 * loaded square. This walks the chunk's squares once after the game loaded it and calls the same
 * Lua function only for squares that hold static movers.
 */
public final class CorpseScan {
    private CorpseScan() {}

    static volatile boolean ran;

    @LuaMethod(name = "cdCorpseScanRan", global = true)
    public static boolean ran() {
        return ran;
    }

    public static void scan(IsoChunk chunk) {
        Object cd = LuaManager.env == null ? null : LuaManager.env.rawget("CompanionDogs");
        Object repair = cd instanceof KahluaTable t ? t.rawget("repairRagdollCorpses") : null;
        if (repair != null) {
            for (int z = chunk.getMinLevel(); z <= chunk.getMaxLevel(); z++) {
                for (int i = 0; i < 64; i++) {
                    IsoGridSquare sq = chunk.getGridSquare(i & 7, i >> 3, z);
                    if (sq != null && !sq.getStaticMovingObjects().isEmpty()) {
                        LuaManager.caller.protectedCallVoid(LuaManager.thread, repair, sq);
                    }
                }
            }
        }
        ran = true;
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "doLoadGridsquare")
    public static class Loaded {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object chunk) {
            scan((IsoChunk) chunk);
        }
    }
}
