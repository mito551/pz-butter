package pzbutter;

import java.util.ArrayList;
import java.util.Set;
import zombie.core.TilePropertyAliasMap;

/**
 * propertySurfaceNoAlloc, second half: to learn how high a tile's surface is, the game walks all properties of the tile and compares the name of
 * each with eight names. Here the number of a property says whether its name is one of them. The table is made again whenever the game numbers its
 * properties again: all its property objects are new then. Any thread: a finished table never changes.
 */
public final class SurfaceKeys {
    private SurfaceKeys() {}

    /** The names PropertyContainer.initSurface looks for; the rewrite is refused when the game's differ. */
    static final Set<String> NAMES = Set.of("Surface", "IsSurfaceOffset", "IsTable", "IsTableTop", "StackReplaceTileOffset", "ItemHeight", "SlopedSurfaceDirection",
        "SlopedSurfaceHeightMin", "SlopedSurfaceHeightMax");

    private record Table(Object last, boolean[] other) {}
    private static volatile Table table = new Table(null, new boolean[0]);

    /** By property number: true for a name initSurface does not look for. Public (both): the rewritten class calls them. */
    public static boolean[] others() {
        Table t = table;
        try {
            ArrayList<TilePropertyAliasMap.TileProperty> all = TilePropertyAliasMap.instance.properties;
            int n = all.size();
            if (n == t.other.length && (n == 0 || all.get(n - 1) == t.last)) return t.other;
            boolean[] other = new boolean[n];
            for (int i = 0; i < n; i++) other[i] = !NAMES.contains(all.get(i).propertyName);
            table = new Table(n == 0 ? null : all.get(n - 1), other);
            return other;
        } catch (RuntimeException e) { return new boolean[0]; }   // the table is being made right now: every property goes the game's way
    }

    public static boolean skip(boolean[] others, short id) { return Integer.compareUnsigned(id, others.length) < 0 && others[id]; }
}
