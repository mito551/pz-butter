package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.concurrent.atomic.AtomicInteger;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.entity.ComponentType;
import zombie.entity.GameEntity;
import zombie.entity.GameEntityFactory;
import zombie.entity.GameEntityManager;
import zombie.entity.MetaEntity;
import zombie.entity.meta.MetaTagComponent;
import zombie.iso.IsoObject;

/**
 * entityTagRepair: when a map area unloads, the working parts of an object (a drying rack, a furnace, a rain collector) move into
 * entity_data.bin and the object keeps a tag with their number. The two are written at different moments, so after a crash they can disagree,
 * and the game then leaves the object dead for good. Two cases, both put right just before the game registers the object:
 * a tag without parts: the object gets new, empty parts from its script; parts in the file although the object has its own: the ones in the
 * file are dropped, unless another object on the tile still has the tag for them.
 */
@On(Threads.Kind.ANY)
public final class EntityTagRepair {
    private EntityTagRepair() {}

    public static final Guard guard = new Guard("entityTagRepair");
    private static MethodHandle unregister;

    @Guarded("guard")
    static void init() {
        try {
            unregister = Game.lookup(GameEntityManager.class).findStatic(GameEntityManager.class, "UnregisterEntity", MethodType.methodType(void.class, GameEntity.class));
            guard.arm();
        } catch (ReflectiveOperationException e) { guard.fail(e); }
    }

    private static final AtomicInteger said = new AtomicInteger();

    enum Fix { NONE, REBUILD, DROP_STORED }

    /** stored: the file has parts under the number the object asks for. claimed: a tag on another object of the tile names that number. */
    static Fix fix(boolean tagged, boolean stored, boolean claimed) {
        if (tagged) return stored ? Fix.NONE : Fix.REBUILD;
        return stored && !claimed ? Fix.DROP_STORED : Fix.NONE;
    }

    @Guarded(value = "guard", check = true)
    public static void before(Object entity) throws Throwable {
        if (!(entity instanceof IsoObject o) || !o.hasComponents() || zombie.network.GameClient.client) return;
        MetaTagComponent tag = o.getComponent(ComponentType.MetaTag);
        long id = tag != null ? tag.getStoredID() : o.getEntityNetID();
        GameEntity stored = GameEntityManager.GetEntity(id);
        boolean meta = stored instanceof MetaEntity;
        switch (fix(tag != null, meta, meta && tag == null && claimed(o, id))) {
            case REBUILD -> {
                GameEntityFactory.RemoveComponentType(o, ComponentType.MetaTag);
                if (!o.hasComponents()) GameEntityFactory.CreateIsoEntityFromCellLoading(o);
                say(o, o.hasComponents() ? "its saved parts were missing, it got new empty ones" : "its saved parts were missing and it has no script to make new ones from");
            }
            case DROP_STORED -> {
                unregister.invokeExact(stored);
                say(o, "it was saved with its parts, an old second copy was dropped");
            }
            case NONE -> {}
        }
    }

    private static boolean claimed(IsoObject self, long id) {
        zombie.iso.IsoGridSquare sq = self.getSquare();
        if (sq == null) return true;   // cannot tell: leave the parts alone
        for (int i = 0, n = GridObjects.list(sq).size(); i < n; i++) {
            IsoObject other = GridObjects.list(sq).get(i);
            if (other == self || other == null || !other.hasComponents()) continue;
            MetaTagComponent t = other.getComponent(ComponentType.MetaTag);
            if (t != null && t.getStoredID() == id) return true;
        }
        return false;
    }

    private static void say(IsoObject o, String what) {
        if (said.get() < 20 && said.incrementAndGet() <= 20)
            Log.say("entityTagRepair: object at " + (int) o.getX() + "," + (int) o.getY() + "," + (int) o.getZ() + ": " + what);
    }

    @Patch(className = "zombie.entity.GameEntityManager", methodName = "RegisterEntity", strictMatch = true)
    @Uses({"entityTagRepair"})
    public static class Register {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object entity) throws Throwable { before(entity); }
    }
}
