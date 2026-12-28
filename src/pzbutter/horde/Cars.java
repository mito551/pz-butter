package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.Arrays;
import java.util.IdentityHashMap;
import zombie.core.skinnedmodel.animation.AnimationMultiTrack;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehicleDoor;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.VehicleWindow;

/** Standing vehicle parts' bones (doors, windows, the bonnet): after CALM full runs in a row with an unchanged input, the run
 *  happens once in REST frames. Any change - back to every frame. A door and its window share one AnimationPlayer, so the memory
 *  belongs to each player+part pair, and the rare-run queue belongs to the player: its parts run in one frame, in one order. */
public final class Cars {
    private Cars() {}

    static { pzbutter.WorldExit.join("vehicleAnimIdleSkip", Cars::clear).holds(Cars::size); }

    static final int CALM = 20, REST = 30, ROOM = 4000;

    static final class C { BaseVehicle v; AnimationPlayer p; VehiclePart part; C more; long sig; int same, next, seen; }

    static final IdentityHashMap<AnimationPlayer, C> map = new IdentityHashMap<>(); static int born;
    /** Sequential cursor for steady per-frame vehicle-part order: primitive index avoids GC write barriers and IdentityHashMap probes.
     *  ponytail: capped at 512 parts/frame; larger fleets fall through to map.get(p) past slot 511. */
    private static final C[] seq = new C[512];
    private static int seqIdx, seqFrame = Integer.MIN_VALUE;
    /** Players the memory holds before it drops the ones no longer updated. */
    private static int room = ROOM;

    /** Why the game's body ran: something plays, an input changed, or the part was not updated for some ticks; and the runs left out. */
    private static final java.util.concurrent.atomic.LongAdder PLAYS = pzbutter.Work.counter("carPartPlays"), CHANGED = pzbutter.Work.counter("carPartChanged"),
        GAP = pzbutter.Work.counter("carPartGap"), CALMED = pzbutter.Work.counter("carPartCalm");

    /** Not HordeCore.frame: it stands still while the crowd engine is off, and this part does not need it. */
    private static int frame() { return (int) pzbutter.FrameClock.frameNo; }

    public static int size() { return map.size(); }

    public static void clear() { map.clear(); Arrays.fill(seq, null); seqIdx = 0; seqFrame = Integer.MIN_VALUE; room = ROOM; }

    static C find(BaseVehicle v, AnimationPlayer p, VehiclePart part) {
        int i = seqIdx;
        if (i < seq.length) {
            C hit = seq[i];
            if (hit != null && hit.p == p && hit.part == part && hit.v == v) { seqIdx = i + 1; return hit; }
        }
        return findSlow(v, p, part, i);
    }

    private static C findSlow(BaseVehicle v, AnimationPlayer p, VehiclePart part, int i) {
        C h = map.get(p);
        if (h != null && h.v != v) h = null;   // a player from the spare pool came to another vehicle
        for (C c = h; c != null; c = c.more) {
            if (c.part == part) {
                if (c == seq[0]) { seqIdx = 1; return c; }
                if (i < seq.length) { seq[i] = c; seqIdx = i + 1; }
                return c;
            }
        }
        if (h == null && map.size() >= room) {   // 60 modded cars have more parts than that: the live ones must stay
            int f = frame();
            map.values().removeIf(x -> f - x.seen > REST);
            Arrays.fill(seq, null);
            seqIdx = 0;
            room = Math.max(ROOM, 2 * map.size());
        }
        C c = new C(); c.v = v; c.p = p; c.part = part; c.next = h != null ? h.next : born++ % REST; c.seen = frame();
        if (h != null) { c.more = h.more; h.more = c; } else map.put(p, c);
        if (i < seq.length) { seq[i] = c; seqIdx = i + 1; }
        return c;
    }

    /** updateAnimationPlayer; false lets the game's own body answer. */
    public static boolean update(BaseVehicle v, AnimationPlayer p, VehiclePart part) {
        if (p == null || !p.isReady()) return false;
        int frame = frame();
        if (frame != seqFrame) { seqFrame = frame; seqIdx = 0; }
        C c = find(v, p, part);
        if (frame - c.seen > 2) { c.same = 0; GAP.increment(); }
        c.seen = frame;
        long s = sig(p, part);
        if (s != c.sig || s == 0) { (s == 0 ? PLAYS : CHANGED).increment(); c.sig = s; c.same = 0; }
        else if (c.same < CALM) c.same++;
        else if ((frame + c.next) % REST != 0) { CALMED.increment(); return true; }   // the rare run's turn waits
        return false;   // the game's body runs (this is the run itself)
    }

    /** 0 = something moves. */
    static long sig(AnimationPlayer p, VehiclePart part) {
        AnimationMultiTrack m = p.getMultiTrack(); int n = m.getTrackCount(); long h = n + 1;
        if (n > 0) {
            var l = m.getTracks();
            for (int i = 0; i < n; i++) {
                AnimationTrack t = l.get(i);
                if (t.isPlaying) return 0;
                h = h * 31 + System.identityHashCode(t);
                h = h * 31 + Float.floatToRawIntBits(t.getCurrentTimeValue());
                h = h * 31 + Float.floatToRawIntBits(t.getBlendWeight());
            }
        }
        if (part != null) {
            VehicleDoor d = part.getDoor(); if (d != null) h = h * 31 + (d.isOpen() ? 7 : 3);
            VehicleWindow w = part.getWindow(); if (w != null) h = h * 31 + Float.floatToRawIntBits(w.getOpenDelta());
        }
        h = h * 31 + System.identityHashCode(p.getSkinningData());
        return h == 0 ? 1 : h;
    }
}
