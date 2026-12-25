package pzbutter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaTable;
import zombie.core.TilePropertyAliasMap;
import zombie.core.properties.IsoPropertyType;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;

/** RepairableWindowsFast: broken and glassless window tiles lead to the whole one, as the mod's own loop over all sprites fills its table. */
final class RepairableWindowsFastTest {
    static void run() {
        withProperties(Map.of(IsoPropertyType.IS_MOVE_ABLE.getName(), List.of(), IsoPropertyType.SMASHED_TILE_OFFSET.getName(), List.of("8", " -4 ", "1", "7", "x"),
            IsoPropertyType.GLASS_REMOVED_OFFSET.getName(), List.of("16")), RepairableWindowsFastTest::pairs);
        System.out.println("RepairableWindowsFastTest ok");
    }

    /** Runs the body with these tile property names and values registered, as the game does with what it finds in the tile definitions. */
    static void withProperties(Map<String, List<String>> properties, Runnable body) {
        TilePropertyAliasMap names = TilePropertyAliasMap.instance;
        var ids = new HashMap<>(names.propertyToId);
        var all = new ArrayList<>(names.properties);
        try {
            names.propertyToId.clear();
            names.properties.clear();
            properties.forEach((name, values) -> {
                var p = new TilePropertyAliasMap.TileProperty();
                p.propertyName = name;
                for (String v : values) { p.idMap.put(v, p.possibleValues.size()); p.possibleValues.add(v); }
                names.propertyToId.put(name, names.properties.size());
                names.properties.add(p);
            });
            body.run();
        } finally {
            names.propertyToId.clear();
            names.propertyToId.putAll(ids);
            names.properties.clear();
            names.properties.addAll(all);
        }
    }

    private static void pairs() {
        IsoSpriteManager m = new IsoSpriteManager();
        sprite(m, "whole_w", 100, IsoFlagType.WindowW, true, "8", "16");
        sprite(m, "smashed_w", 108, null, false, null, null);
        sprite(m, "noglass_w", 116, null, false, null, null);
        sprite(m, "whole_n", 200, IsoFlagType.WindowN, true, " -4 ", null);     // Lua's tonumber takes blanks and signs
        sprite(m, "smashed_n", 196, null, false, null, null);
        sprite(m, "fixed_w", 300, IsoFlagType.WindowW, false, "1", null);        // not moveable: the mod leaves it out
        sprite(m, "smashed_fixed", 301, null, false, null, null);
        sprite(m, "chair", 400, null, true, "1", null);                          // moveable, no window
        sprite(m, "broken_chair", 401, null, false, null, null);
        sprite(m, "alone_w", 500, IsoFlagType.WindowW, true, "7", null);         // its broken tile does not exist
        sprite(m, "odd_w", 700, IsoFlagType.WindowW, true, "x", null);           // no number
        sprite(m, "plain_w", 600, IsoFlagType.WindowW, true, null, null);        // no broken form at all
        KahluaTable out = J2SEPlatform.getInstance().newTable();
        check(RepairableWindowsFast.populate(m, out), "filled");
        check("whole_w".equals(out.rawget("smashed_w")) && "whole_w".equals(out.rawget("noglass_w")) && "whole_n".equals(out.rawget("smashed_n")), "the three pairs");
        int n = 0;
        for (var it = out.iterator(); it.advance(); ) n++;
        check(n == 3, "and nothing else: " + n);
        check(!RepairableWindowsFast.populate("no manager", out) && !RepairableWindowsFast.populate(m, "no table"), "other arguments: false, so the Lua side runs the mod's own loop");
    }

    private static void sprite(IsoSpriteManager m, String name, int id, IsoFlagType window, boolean moveable, String smashed, String noGlass) {
        IsoSprite s = new IsoSprite(m);
        s.name = name;
        s.id = id;
        var p = s.getProperties();
        if (window != null) p.set(window);
        if (moveable) p.set(IsoPropertyType.IS_MOVE_ABLE, "");
        if (smashed != null) p.set(IsoPropertyType.SMASHED_TILE_OFFSET, smashed);
        if (noGlass != null) p.set(IsoPropertyType.GLASS_REMOVED_OFFSET, noGlass);
        m.namedMap.put(name, s);
        m.intMap.put(id, s);
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("repairableWindows: " + what); }
}
