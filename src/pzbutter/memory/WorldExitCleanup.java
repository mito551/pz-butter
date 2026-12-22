package pzbutter;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * worldExitCleanupFix (audit M-06, M-09): static collections the game fills during play and never empties on leaving
 * the world keep their entries (squares, bodies, players, zones) reachable until the JVM exits. After IngameState.exit they
 * are cleared; caches added by other parts register their own clear with {@link #register}. A missing class, field or a
 * collection that is already null is skipped, so a changed game version runs stock.
 */
@On(Threads.Kind.ANY)
public final class WorldExitCleanup {
    public static final Guard guard = new Guard("worldExitCleanupFix");

    /** A static field to empty: clear() it, or (nullIt) set it to null for lazy re-creation. */
    record Target(String cls, String field, boolean nullIt) {
        Target(String cls, String field) { this(cls, field, false); }
    }

    static final Target[] TARGETS = {
        new Target("zombie.iso.IsoCell", "ShadowSquares"), new Target("zombie.iso.IsoCell", "MinusFloorCharacters"),
        new Target("zombie.iso.IsoCell", "SolidFloor"), new Target("zombie.iso.IsoCell", "ShadedFloor"),
        new Target("zombie.iso.IsoCell", "VegetationCorpses"), new Target("zombie.iso.IsoCell", "stchoices"),
        new Target("zombie.iso.IsoCell", "buildingscores"),
        new Target("zombie.core.FishingAction", "fishForPickUp"),
        new Target("zombie.core.TransactionManager", "lightweightData"),
        new Target("zombie.characters.animals.pathfind.CombinedZones", "combinedZonesMap"),
        new Target("zombie.iso.objects.IsoDeadBody", "tempBodies"),
        new Target("zombie.iso.FishSchoolManager", "zoneCache"),
        new Target("zombie.vehicles.VehicleCache", "mapXY"),
        new Target("zombie.entity.GameEntityManager", "cacheByteBuffer", true),
        new Target("zombie.iso.InstanceTracker", "InstanceGroups"),
    };

    private static final List<Runnable> hooks = new CopyOnWriteArrayList<>();
    static volatile int cleared;

    private static Field soundParent;

    public static void init() {
        guard.arm();
        try { soundParent = Game.fieldOf(Class.forName("fmod.fmod.FMODSoundEmitter$Sound"), "parent"); }
        catch (Throwable t) { Log.say("worldExitCleanupFix: sound parent: " + t); }
    }

    /** A sound back in its emitter's pool keeps its parent object, and through it that square and chunk, until it is reused. */
    public static void forgetParent(Object sound) {
        if (!guard.on || soundParent == null) return;
        try { soundParent.set(sound, null); } catch (Throwable t) { guard.fail(t); }
    }

    @Patch(className = "fmod.fmod.FMODSoundEmitter$EventSound", methodName = "release")
    @Uses({"worldExitCleanupFix"})
    public static class ReleaseEventSound {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { WorldExitCleanup.forgetParent(self); }
    }

    @Patch(className = "fmod.fmod.FMODSoundEmitter$FileSound", methodName = "release")
    @Uses({"worldExitCleanupFix"})
    public static class ReleaseFileSound {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { WorldExitCleanup.forgetParent(self); }
    }

    /** Other caches add their clear here; it runs on every world exit (also with this key off), in registration order, one throwing hook never stops the rest. */
    public static void register(Runnable onWorldExit) { if (onWorldExit != null) hooks.add(onWorldExit); }

    /** IngameState.exit, after the game's own: public (advice inlines it). The game's statics only with the key on; the hooks (other features' own state) always. */
    @Guarded("guard")
    public static void onWorldExit() {
        if (guard.on) for (Target t : TARGETS) clear(t);
        for (Runnable r : hooks) { try { r.run(); } catch (Throwable x) { Log.say("worldExitCleanupFix: hook " + x); } }
    }

    static void clear(Target t) {
        try {
            Field f = Game.fieldOf(Class.forName(t.cls), t.field);
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) return;
            if (t.nullIt) { if (!java.lang.reflect.Modifier.isFinal(f.getModifiers())) { f.set(null, null); cleared++; } return; }
            if (clearValue(f.get(null))) cleared++;
        } catch (ClassNotFoundException e) {
            // absent in this game version: stock
        } catch (IllegalStateException e) {
            // field absent in this game version: stock
        } catch (Throwable e) { Log.say("worldExitCleanupFix: " + t.cls + "." + t.field + ": " + e); }
    }

    /** Empties a collection, map or any object with a public clear() (the trove maps); false for null or nothing to call. */
    static boolean clearValue(Object v) throws ReflectiveOperationException {
        if (v == null) return false;
        if (v instanceof Collection<?> c) { c.clear(); return true; }
        if (v instanceof Map<?, ?> m) { m.clear(); return true; }
        v.getClass().getMethod("clear").invoke(v);
        return true;
    }

    static void resetForTest() { hooks.clear(); cleared = 0; guard.rearm(); }
}
