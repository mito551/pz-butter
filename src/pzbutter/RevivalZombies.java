package pzbutter;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoMovingObject;
import zombie.network.GameServer;

/** Was PZButter_Revival. JR-1: JaxeRevival's per-zombie OnZombieUpdate handler (State.lua:112-121) in one Lua-to-Java call. */
public final class RevivalZombies {
    private RevivalZombies() {}

    private static volatile boolean broken;

    /** The Lua test {@code instanceof(target, "IsoPlayer") and not flag}: nil and false are "not active". */
    static boolean keepTarget(boolean isPlayer, Object flag) {
        return isPlayer && (flag == null || Boolean.FALSE.equals(flag));
    }

    static boolean broken() { return broken; }

    @LuaMethod(name = "pzbRevivalBroken", global = true)
    public static boolean isBroken() { return broken; }

    @LuaMethod(name = "pzbRevivalZombieUpdate", global = true)
    public static void update(Object zombie) {
        try {
            if (!(zombie instanceof IsoZombie) || GameServer.server) return;
            IsoZombie z = (IsoZombie) zombie;
            IsoMovingObject t = z.getTarget();
            if (t != null) {
                boolean player = t instanceof IsoPlayer;
                Object flag = player ? ((IsoPlayer) t).getModData().rawget("JaxeRevival_Incapacitated") : null;
                if (keepTarget(player, flag)) return;
            }
            z.setEatBodyTarget(null, true);
            z.setTarget(null);
        } catch (Throwable e) {
            broken = true;   // Lua checks this once a second and puts the original handler back
        }
    }
}
