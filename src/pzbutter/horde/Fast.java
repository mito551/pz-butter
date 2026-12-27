package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import org.joml.Vector3f;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.ai.StateMachine;
import zombie.ai.State;
import zombie.ai.states.*;
import zombie.characters.*;
import zombie.characters.NetworkZombieAI;
import zombie.characters.component.NetworkZombieComponent;
import zombie.characters.component.StateMachineComponent;
import zombie.characters.ecs.ECSComponent;
import zombie.core.raknet.UdpConnection;
import zombie.iso.IsoCell;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.vehicles.BaseVehicle;

/**
 * The game's own answers without the HashMap search, without the iterator allocation, and without the exact vehicle check for
 * machines far from the sight line. Each answer is null (or -1) when the hook should let the game's own body answer instead.
 */
public final class Fast {
    private Fast() {}

    /** Cached per-frame by Sched.gates(). */
    public static volatile boolean fastOn;

    /** The fast bit and its module gates, read by the frame (Sched.gates). */
    public static boolean on() { return fastOn; }

    private static Sched.S s(Object o) { return on() && o instanceof IsoZombie z ? Sched.s(ZState.of(z)) : null; }

    /** The state-machine component from the zombie's own cache; null lets the game's body answer. */
    public static StateMachineComponent sm(IsoGameCharacter c) {
        Sched.S s = s(c);
        if (s == null) return null;
        StateMachineComponent m = s.sm;
        try {
            if (m != null && m.getECSOwnerEntity() == c) return m;
            // the game's getter answers the zombie's ECS component; the lookup is the plain game path (not hooked here)
            return s.sm = (StateMachineComponent) c.getECSComponent(StateMachineComponent.class);
        } catch (Throwable t) { Sched.guard.fail(t); return null; }
    }

    private static NetworkZombieComponent net(Sched.S s, IsoZombie z) {
        try {
            NetworkZombieComponent m = s.net;
            if (m != null && m.getECSOwnerEntity() == z) return m;
            return s.net = (NetworkZombieComponent) z.tryGetECSComponent(NetworkZombieComponent.class);
        } catch (Throwable t) { Sched.guard.fail(t); return null; }
    }

    public static Boolean remote(IsoGameCharacter c) {
        Sched.S s = s(c);
        NetworkZombieComponent n = s == null ? null : net(s, (IsoZombie) c);
        return n == null ? null : Boolean.valueOf(n.isRemote());
    }

    public static Boolean local(IsoGameCharacter c) {
        Sched.S s = s(c);
        NetworkZombieComponent n = s == null ? null : net(s, (IsoZombie) c);
        return n == null ? null : Boolean.valueOf(n.isLocal());
    }

    public static UdpConnection owner(IsoZombie z) {
        Sched.S s = s(z);
        NetworkZombieComponent n = s == null ? null : net(s, z);
        return n == null ? null : n.getAuthOwner();
    }

    public static NetworkZombieAI ai(IsoZombie z) {
        Sched.S s = s(z);
        NetworkZombieComponent n = s == null ? null : net(s, z);
        return n == null ? null : n.getNetworkAI();
    }

    /** The fast getECSComponent inside separate(): skips the HashMap.get and the getECSClass on every zombie pair. */
    public static ECSComponent ecs(IsoMovingObject o, Class cls) {
        if (cls == NetworkZombieComponent.class) {
            Sched.S s = s(o);
            if (s != null) { NetworkZombieComponent n = net(s, (IsoZombie) o); if (n != null) return n; }
        } else if (cls == StateMachineComponent.class && o instanceof IsoGameCharacter c) {
            StateMachineComponent m = sm(c);
            if (m != null) return m;
        }
        return o.getECSComponent(cls);
    }

    /** StateMachine.getMinimumSimulationLevel without the ArrayList$Itr allocation (that was about 80 % of ZGC's garbage). */
    public static UpdateSchedulerSimulationLevel minSimLevel(StateMachine sm) {
        if (!on()) return null;
        State cur = sm.getCurrent();
        if (cur == null) return UpdateSchedulerSimulationLevel.minimum();
        UpdateSchedulerSimulationLevel lv = cur.getMinimumSimulationLevel();
        int n = sm.getSubStateCount();
        for (int i = 0; i < n; i++) {
            State st = sm.getSubStateAt(i);
            if (st != null) lv = lv.max(st.getMinimumSimulationLevel());
        }
        return lv;
    }

    /** isSolidForSeparate with one getCurrentState() instead of five in the separate() loop. */
    public static Boolean solidForSeparate(IsoZombie z) {
        if (!on()) return null;
        State c = z.getCurrentState();
        if (c == FakeDeadZombieState.instance() || c == ZombieFallDownState.instance() || c == ZombieOnGroundState.instance() || c == ZombieGetUpState.instance()) return Boolean.FALSE;
        if (c == ZombieHitReactionState.instance() && z.speedType != 1) return Boolean.FALSE;
        if (z.isSitAgainstWall() || z.isRagdoll()) return Boolean.FALSE;
        return Boolean.valueOf(z.current != null && z.solid && !z.isOnFloor());
    }

    static final Vector3f a = new Vector3f(), b = new Vector3f(), c = new Vector3f();

    /** -1 lets the game's own isVehicleBetween answer. */
    public static int vehicle(IsoZombie z, float x, float y, float h) {
        int r = -1;
        if (on()) try { r = between(z, x, y, h); } catch (Throwable t) { Sched.guard.fail(t); }
        return r;
    }

    // Vehicle radii once per frame (or when the vehicle count changed): sizes come from the model's description and do not change
    // on the fly; the vehicle's place is read every time.
    static BaseVehicle[] cv = new BaseVehicle[64]; static float[] cr = new float[64]; static int cn, cf = -1, cs; static boolean bad; static IsoCell cc;

    static void cars() {
        IsoCell q = IsoWorld.instance.currentCell;
        var l = q.getVehicles(); int n = l.size();
        if (cf == HordeCore.frame && cs == n && cc == q) return;
        cf = -1; int k = 0; bad = false;
        if (cv.length < n) { cv = new BaseVehicle[n * 2]; cr = new float[n * 2]; }
        for (BaseVehicle v : l) {
            if (v.script == null) { bad = true; continue; }
            float r = v.script.getExtents().length() * 0.5f + v.script.getCenterOfMassOffset().length() * 2 + 1;
            cv[k] = v; cr[k++] = r * r;
        }
        for (int i = k; i < cn; i++) cv[i] = null;
        cn = k; cs = n; cc = q; cf = HordeCore.frame;
    }

    static void drop() { java.util.Arrays.fill(cv, null); cn = 0; cf = -1; cc = null; }

    /** 1 yes, 0 no. */
    private static int between(IsoZombie z, float x, float y, float h) {
        cars(); if (bad) return -1;
        float dx = z.x - x, dy = z.y - y, l = dx * dx + dy * dy;
        float invL = l > 0f ? 1f / l : 0f;
        for (int i = 0; i < cn; i++) {
            BaseVehicle v = cv[i];
            float px = v.x - x, py = v.y - y, k = (px * dx + py * dy) * invL;
            if (k < 0f) k = 0f; else if (k > 1f) k = 1f;
            px -= k * dx; py -= k * dy;
            if (px * px + py * py > cr[i]) continue;
            a.set(x, y, h + 0.1f); b.set(z.x, z.y, z.z + 0.1f);
            if (v.getIntersectPoint(a, b, c) != null) return 1;
        }
        return 0;
    }
}
