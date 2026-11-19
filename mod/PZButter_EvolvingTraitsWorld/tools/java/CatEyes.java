package etw.perf;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;

/**
 * ETW-2 (plan 16), variant A: the Cat Eyes 61x61 square walk in Java, y-outer/x-inner order,
 * square fetch through hoisted integer base coordinates. Same per-square arithmetic as the
 * target's catEyes (doubles, left-to-right); never throws, null -> the Lua loop.
 */
public final class CatEyes {
    private CatEyes() {}

    /** The four per-square questions, so the walk itself is testable without the game. */
    public interface Grid {
        /** The square at the offset, or null — mirrors getSquare(plX+dx, plY+dy, plZ). */
        Object at(int dx, int dy);
        boolean visible(Object square, int playerNum);
        float light(Object square, int playerNum);
        boolean room(Object square);
    }

    public static final class Result {
        public double sum;
        public int visible;
    }

    public static Result sum(Grid g, int radius, double nightStrength, int playerNum, boolean playerInside, boolean hasEagleEyed) {
        Result r = new Result();
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                Object sq = g.at(dx, dy);
                if (sq == null || !g.visible(sq, playerNum)) continue;
                double penalty = 1.0 - g.light(sq, playerNum);
                int roomMult = g.room(sq) && playerInside ? 2 : 1;
                int eagleMult = hasEagleEyed ? 2 : 1;
                r.sum += nightStrength * penalty * 0.01 * roomMult * eagleMult;
                r.visible++;
            }
        }
        return r;
    }

    /** The live grid: floored base coordinates hoisted out of the loop. */
    private static final class RealGrid implements Grid {
        private final IsoCell cell;
        private final int baseX, baseY, z;
        RealGrid(IsoPlayer player) {
            this.cell = player.getCell();
            this.baseX = (int) Math.floor(player.getX());
            this.baseY = (int) Math.floor(player.getY());
            this.z = (int) Math.floor(player.getZ());
        }
        public Object at(int dx, int dy) { return cell.getGridSquare(baseX + dx, baseY + dy, z); }
        public boolean visible(Object sq, int playerNum) { return ((IsoGridSquare) sq).isCanSee(playerNum); }
        public float light(Object sq, int playerNum) { return ((IsoGridSquare) sq).getLightLevel(playerNum); }
        public boolean room(Object sq) { return ((IsoGridSquare) sq).isInARoom(); }
    }

    @LuaMethod(name = "etwCatEyesSum", global = true)
    public static KahluaTable catEyesSum(Object player, double radius, double nightStrength, Object hasEagleEyed) {
        try {
            if (!(player instanceof IsoPlayer)) return null;
            Result r = sum(new RealGrid((IsoPlayer) player), (int) radius, nightStrength,
                    ((IsoPlayer) player).getPlayerNum(), ((IsoPlayer) player).isInARoom(),
                    Boolean.TRUE.equals(hasEagleEyed));
            KahluaTable out = LuaManager.platform.newTable();
            out.rawset("sum", Double.valueOf(r.sum));
            out.rawset("visible", Double.valueOf(r.visible));
            return out;
        } catch (Throwable t) {
            return null;
        }
    }
}
