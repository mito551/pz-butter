package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

// TODO: Variant rounds (V-023)
/**
 * Two held items on Viewpoint's character capture, ported in behaviour from PZViewpointOptimizer
 * (docs/specs/PZViewpointOptimizer.md B2).
 * poseThin: past 26 tiles a calm zombie that CharacterRate.pose would pose afresh keeps its last render on all but one
 * frame in 4 (8 from 42 tiles), only while Viewpoint holds a render it may reuse.
 * speedCull: ModelCull.range shrinks as the player moves faster. Characters.snapshot writes the range and then calls
 * CharacterRate.begin, so each frame scales a fresh value and nothing has to be restored.
 */
public final class VpCharacters {
    private VpCharacters() {}

    public static final AddonGate poseGate = AddonGate.held(Addons.VP, "poseThin");
    public static final AddonGate cullGate = AddonGate.held(Addons.VP, "speedCull");

    static final float THIN_TILES = 26, THROTTLE_TILES = 20, FAR_EXTRA = 16, CULL_FLOOR = 55;
    private static final float[] THROTTLE_MULT = {1f, 0.82f, 0.68f};
    private static long frame;

    // ---- pure rules ----

    /** True on the frames a zombie at this distance keeps its last pose; the id spreads zombies across frames.
     *  Throttled: starts at 20 tiles and poses one frame in 6 (12 from 16 further). Never below 18 either way. */
    static boolean thin(float distance, long frame, int id, boolean throttled) {
        float start = throttled ? THROTTLE_TILES : THIN_TILES;
        if (distance < start) return false;
        int every = throttled
            ? (distance >= start + FAR_EXTRA ? 12 : 6)
            : (distance >= THIN_TILES + FAR_EXTRA ? 8 : 4);
        return Math.floorMod(frame + (id & 255), every) != 0;
    }

    /** 1 up to 5.5 tiles a second, falling to 0.58 at 22; scaled down by throttle (0.82/0.68) and render-CPU pressure (0.72 at full). */
    static float cullFactor(float tilesPerSecond, int throttle, float rcpuScale) {
        float base = tilesPerSecond <= 5.5f ? 1 : 1 - 0.42f * Math.min(1, (tilesPerSecond - 5.5f) / 16.5f);
        int t = Math.max(0, Math.min(2, throttle));
        float pressure = 1 - 0.28f * (1 - Math.max(0, Math.min(1, rcpuScale)));
        return base * THROTTLE_MULT[t] * pressure;
    }

    /** The scaled range, never under 55 tiles and never over Viewpoint's own. */
    static float culled(float range, float factor) {
        return range <= 0 ? range : Math.min(range, Math.max(Math.min(range, CULL_FLOOR), range * factor));
    }

    /** Speed and eased factor, fed once a frame with the player's place. */
    static final class Speed {
        private boolean seen;
        private long atNs;
        private float x, y, speed;
        float factor = 1;

        void sample(float px, float py, long nowNs, int throttle, float rcpuScale) {
            if (!seen) { seen = true; x = px; y = py; atNs = nowNs; return; }
            double dt = (nowNs - atNs) * 1e-9;
            if (dt > 0.005) {
                float moved = (float) Math.hypot(px - x, py - y);
                x = px; y = py; atNs = nowNs;
                speed = moved > 15 ? 0 : speed * 0.8f + (float) (moved / Math.min(dt, 0.25)) * 0.2f;   // a jump is a teleport
            }
            factor += (cullFactor(speed, throttle, rcpuScale) - factor) * 0.15f;
        }
    }

    private static final Speed speed = new Speed();

    // ---- hooks ----

    private static VarHandle range;

    /** CharacterRate.begin, right after Characters.snapshot wrote ModelCull.range. */
    public static void onBegin() {
        frame++;
        if (!cullGate.on) return;
        try {
            if (range == null) range = AddonGate.staticField(AddonGate.cls("viewpoint.models.ModelCull"), "range", float.class);
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.players[0];
            if (p == null) return;
            speed.sample(p.getX(), p.getY(), System.nanoTime(), VpLadders.throttle(), VpLadders.rcpuScale());
            if (speed.factor < 0.999f) {
                float r = (float) range.getVolatile();
                range.setVolatile(culled(r, speed.factor));
            }
        } catch (ReflectiveOperationException e) { cullGate.off("ModelCull.range: " + e); }
        catch (Throwable t) { cullGate.fail(t); }
    }

    private static volatile Class<?> poseClass;
    private static Object playerPose;
    private static Object last;
    private static MethodHandle kept;
    private static VarHandle keptSlot;

    /** CharacterRate.pose's exit: the pose to use. Never throws; any doubt keeps Viewpoint's answer. */
    public static Object pose(Object character, Object slot, float distance, boolean flag, Object answer) {
        if (!poseGate.on || flag || answer == null || !(character instanceof zombie.characters.IsoZombie z)) return answer;
        try {
            if (poseClass == null) bind(((Enum<?>) answer).getDeclaringClass());
            if (answer != playerPose) return answer;
            boolean throttled = VpLadders.throttle() > 0;
            if (distance < (throttled ? THROTTLE_TILES : THIN_TILES)) return answer;
            if (!thin(distance, frame, System.identityHashCode(z), throttled) || busy(z)) return answer;
            // Viewpoint's own conditions for LAST: it keeps a render, for this model slot, and no texture is being built
            Object render = kept.invokeExact((zombie.characters.IsoGameCharacter) z);
            if (render == null || keptSlot.get(render) != slot || z.getTextureCreator() != null) return answer;
            return last;
        } catch (ReflectiveOperationException e) { poseGate.off("cannot bind: " + e); return answer; }
        catch (Throwable t) { poseGate.fail(t); return answer; }
    }

    /** Binds PLAYER, LAST, CharacterRate.kept and its render's slot. */
    static void bind(Class<?> poses) throws ReflectiveOperationException {
        for (Object c : poses.getEnumConstants()) {
            String n = ((Enum<?>) c).name();
            if ("LAST".equals(n)) last = c;
            else if ("PLAYER".equals(n)) playerPose = c;
        }
        if (last == null) throw new NoSuchFieldException("Pose.LAST");
        Class<?> rate = AddonGate.cls("viewpoint.models.CharacterRate");
        Class<?> data = Class.forName("zombie.core.skinnedmodel.model.ModelSlotRenderData", false, zombie.characters.IsoZombie.class.getClassLoader());
        kept = MethodHandles.privateLookupIn(rate, MethodHandles.lookup())
            .findStatic(rate, "kept", MethodType.methodType(data, zombie.characters.IsoGameCharacter.class))
            .asType(MethodType.methodType(Object.class, zombie.characters.IsoGameCharacter.class));
        keptSlot = MethodHandles.privateLookupIn(data, MethodHandles.lookup())
            .findVarHandle(data, "modelSlot", Class.forName("zombie.core.skinnedmodel.model.ModelInstance", false, data.getClassLoader()).getClassLoader() == null
                ? Object.class : data.getDeclaredField("modelSlot").getType());
        poseClass = poses;
    }

    /** Anything that must be seen moving. */
    private static boolean busy(zombie.characters.IsoZombie z) {
        if (z.isSeatedInVehicle() || z.isRagdollSimulationActive() || z.isAttacking() || z.hasHitReaction() || z.getHitTime() > 0) return true;
        for (int i = 0; i < zombie.characters.IsoPlayer.numPlayers; i++) if (z.isOutlineHighlight(i)) return true;
        return false;
    }
}
