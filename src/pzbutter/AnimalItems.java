package pzbutter;

import java.util.ArrayList;

import se.krka.kahlua.integration.annotations.LuaMethod;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.AnimalInventoryItem;

/** PZButter_CompanionDogs: whether a player carries an animal, which that mod asks item by item on every update in a vehicle. */
public final class AnimalItems {
    private AnimalItems() {}

    /** True when the player's own inventory (not the bags in it) holds an animal; also when that cannot be told. */
    @LuaMethod(name = "pzbHasAnimalItem", global = true)
    public static boolean any(Object player) {
        try {
            ArrayList<InventoryItem> items = ((IsoPlayer) player).getInventory().getItems();
            for (int i = 0, n = items.size(); i < n; i++) if (items.get(i) instanceof AnimalInventoryItem) return true;
            return false;
        } catch (Throwable t) { return true; }
    }
}
