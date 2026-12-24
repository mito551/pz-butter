package pzbutter;

import java.util.List;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.characters.BodyDamage.BodyPart;
import zombie.characters.IsoPlayer;

/** modProjectViewpointQOL: the question its first-aid display asks of every body part ten times a second, in one call. */
public final class OpenWounds {
    private OpenWounds() {}

    /** True when a part has an injury or stitches and no bandage; also when that cannot be told. */
    @LuaMethod(name = "pzbOpenWound", global = true)
    public static boolean any(Object player) {
        try {
            List<BodyPart> parts = ((IsoPlayer) player).getBodyDamage().getBodyParts();
            for (int i = 0; i < parts.size(); i++) {
                BodyPart p = parts.get(i);
                if (!p.bandaged() && (p.HasInjury() || p.stitched())) return true;
            }
            return parts.isEmpty();
        } catch (Throwable t) { return true; }
    }
}
