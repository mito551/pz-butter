package vlpfix;

import java.util.List;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoBarbecue;
import zombie.iso.objects.IsoFireplace;
import zombie.iso.objects.IsoLightSwitch;
import zombie.iso.objects.IsoStove;
import zombie.iso.sprite.IsoSprite;

/**
 * The "objects near the player" walks of Viewpoint: Living Props, done once in Java. Lua gets only the objects that can
 * pass its own filter and applies that filter itself.
 */
public final class Find {
    private Find() {}

    /**
     * Objects of the squares x0..x1 by y0..y1 on floor z, as a list (1..n). what: "switch" (light switches),
     * "appliance" (stoves, fireplaces, barbecues) or a table whose keys are sprite names.
     */
    @LuaMethod(name = "vlpFind", global = true)
    public static KahluaTable find(double x0, double y0, double x1, double y1, double z, Object what) {
        KahluaTable out = LuaManager.platform.newTable();
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.getCell();
        if (cell == null) return out;
        KahluaTable names = what instanceof KahluaTable t ? t : null;
        boolean switches = "switch".equals(what);
        try {   // never throw into the Lua scan: on any doubt it returns what it has
            int n = 0;
            for (int x = (int) x0; x <= (int) x1; x++) {
                for (int y = (int) y0; y <= (int) y1; y++) {
                    IsoGridSquare sq = cell.getGridSquare(x, y, (int) z);
                    if (sq == null) continue;
                    List<IsoObject> objects = Squares.objectsOf(sq);
                    if (objects == null) continue;
                    for (int i = 0, size = objects.size(); i < size; i++) {
                        IsoObject o = objects.get(i);
                        if (o == null) continue;
                        if (names != null) {
                            IsoSprite s = o.getSprite();
                            String name = s == null ? null : s.getName();
                            if (name == null || names.rawget(name) == null) continue;
                        } else if (switches ? !(o instanceof IsoLightSwitch)
                                : !(o instanceof IsoStove || o instanceof IsoFireplace || o instanceof IsoBarbecue)) {
                            continue;
                        }
                        out.rawset(++n, o);
                    }
                }
            }
        } catch (Throwable t) {
            return out;
        }
        return out;
    }
}
