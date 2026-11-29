package xegvp.fix;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

/**
 * Where current Viewpoint keeps what XEG asks for: the row helpers moved from LootPanel to PanelRows with the same
 * signatures, and the menu-wide locked() became a flag Viewpoint copies from the looked-at target onto its row. A class
 * that still has the method asked for is left alone, so on a Viewpoint XEG already understands this does nothing.
 */
public final class Moved {
    private Moved() {}

    private static Field menuRows, rowList, rowLocked;
    private static boolean told;

    public static Class<?> owner(Class<?> owner, String name) {
        try {
            if (declares(owner, name)) return owner;
            Class<?> to = switch (owner.getName() + "." + name) {
                case "viewpoint.interact.LootPanel.left", "viewpoint.interact.LootPanel.progress",
                     "viewpoint.interact.LootPanel.weight" -> Class.forName("viewpoint.interact.PanelRows", false, owner.getClassLoader());
                case "viewpoint.interact.LootMenu.locked" -> locked(owner.getClassLoader()) ? Moved.class : null;
                default -> null;
            };
            if (to == null || !declares(to, name)) return owner;
            if (!told) {
                told = true;
                System.out.println("[PZButter_XensEnhancedGUIViewpoint] on: XEG's look-at prompt reads Viewpoint's current classes");
            }
            return to;
        } catch (Throwable t) {
            System.out.println("[PZButter_XensEnhancedGUIViewpoint] off for " + name + ": " + t);
            return owner;   // XEG then reports its prompt unavailable, as without this patch
        }
    }

    private static boolean declares(Class<?> c, String name) {
        return Arrays.stream(c.getDeclaredMethods()).anyMatch(m -> m.getName().equals(name));
    }

    /** Resolves what {@link #locked()} reads; throws when this Viewpoint has none of it. */
    private static boolean locked(ClassLoader l) throws ReflectiveOperationException {
        menuRows = open(Class.forName("viewpoint.interact.LootMenu", false, l), "rows");
        rowList = open(menuRows.getType(), "rows");
        rowLocked = open(Class.forName("viewpoint.interact.LootRows$Row", false, l), "locked");
        return true;
    }

    private static Field open(Class<?> c, String name) throws ReflectiveOperationException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** Stands in for LootMenu.locked(): whether a row of the shown menu is marked locked. */
    public static boolean locked() {
        try {
            for (Object row : (List<?>) rowList.get(menuRows.get(null)))
                if (rowLocked.getBoolean(row)) return true;
        } catch (Throwable t) {
            // XEG shows no "Locked" line
        }
        return false;
    }
}
