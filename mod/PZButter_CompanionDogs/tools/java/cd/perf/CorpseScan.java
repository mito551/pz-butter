package cd.perf;

import java.util.ArrayList;
import java.util.List;

import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.objects.IsoDeadBody;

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
                IsoGridSquare[] level = chunk.getSquaresForLevel(z);
                if (level == null) continue;
                for (int i = 0, len = level.length; i < len; i++) {
                    IsoGridSquare sq = level[i];
                    if (sq != null && !sq.getStaticMovingObjects().isEmpty()) {
                        repair(sq, repair);
                    }
                }
            }
        }
        ran = true;
    }

    // The Lua handler ran on LoadGridsquare, before the engine's addToWorld, so a body it took off the square was never
    // registered. This runs after addToWorld: removeFromWorld undoes the corpse count, flies sound and object id.
    private static void repair(IsoGridSquare sq, Object repair) {
        List<IsoMovingObject> had = new ArrayList<>(sq.getStaticMovingObjects());
        LuaManager.caller.protectedCallVoid(LuaManager.thread, repair, sq);
        for (IsoMovingObject o : gone(had, sq.getStaticMovingObjects())) {
            if (o instanceof IsoDeadBody body) body.removeFromWorld();
        }
    }

    public static <T> List<T> gone(List<T> had, List<T> left) {
        List<T> out = new ArrayList<>(had);
        out.removeAll(left);
        return out;
    }

    @Patch(className = "zombie.iso.IsoChunk", methodName = "doLoadGridsquare")
    public static class Loaded {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object chunk) {
            scan((IsoChunk) chunk);
        }
    }
}
