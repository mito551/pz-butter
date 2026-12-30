package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.LongAdder;
import zombie.GameTime;
import zombie.core.raknet.UdpConnection;
import zombie.network.packets.vehicle.VehiclePhysicsPacket;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehicleInterpolationData;

/**
 * serverCarClock (server): the server takes a car's place from its driver only while the driver's clock is less than a second away from its own. The game
 * sets that clock once, at the join, and a mod that speeds up time moves it on both sides: from then on every place is dropped, the server believes the car
 * stands still and sends the map around the wrong spot. The difference of a connection's clock is taken off instead, and put into the message, so that the
 * other players' games, which draw the car by the same clock, get a usable time too.
 */
@On(Threads.Kind.ANY)
public final class CarClock {
    private CarClock() {}

    public static final Guard guard = Guard.auto("serverCarClock");
    /** The game's own limit (VehiclePhysicsPacket.TIME_STAMP_MAX_DIVERGENCE_MS). */
    static final long LIMIT_MS = 1000;
    private static final VarHandle TIME = Game.field(VehicleInterpolationData.class, "time", long.class);
    private static final LongAdder MOVED = Work.counter("serverCarClock");
    private static final Map<Object, long[]> OFF = new WeakHashMap<>();   // connection -> what its clock is behind the server's; the server's main thread only

    /** The time to use for a message sent at {@code sent} and read at {@code now}; {@code off[0]} changes only when it no longer fits. */
    static long fit(long[] off, long sent, long now) {
        long t = sent + off[0];
        if (Math.abs(t - now) < LIMIT_MS) return t;
        off[0] = now - sent;
        return now;
    }

    @Guarded(value = "guard", check = true)
    public static void before(Object message, Object connection) {
        if (TIME == null || !(message instanceof VehiclePhysicsPacket p)) return;
        BaseVehicle car = p.getVehicle();
        if (car == null || !car.hasAuthorization((UdpConnection) connection)) return;
        long sent = (long) TIME.get(p), now = GameTime.getServerTimeMills();
        long[] off = OFF.computeIfAbsent(connection, c -> new long[1]);
        long had = off[0], t = fit(off, sent, now);
        if (t != sent) { TIME.set(p, t); MOVED.increment(); }
        // the last place was stamped with another difference: its time says nothing about this one's
        if (off[0] != had && car.networkUpdateTime >= t) car.networkUpdateTime = t - 1;
        if (off[0] != had) Log.fmt("serverCarClock: a driver's clock is %.1f s away from the server's, taken off", -off[0] / 1000.0);
    }

    // serverTickLog: what became of the drivers' messages, every ten seconds with any
    private static final Window TEN = new Window(10_000);
    private static int taken, tooFar, old, foreign;
    private static long farthest, longestGap, lastTaken;

    /** After the game looked at the message: taken means the car now carries its time. */
    public static void after(Object message, Object connection) {
        if (!ServerTick.on || TIME == null) return;
        try {
            if (!(message instanceof VehiclePhysicsPacket p)) return;
            BaseVehicle car = p.getVehicle();
            long now = GameTime.getServerTimeMills(), t = (long) TIME.get(p), far = Math.abs(t - now);
            farthest = Math.max(farthest, far);
            if (car == null || !car.hasAuthorization((UdpConnection) connection)) foreign++;
            else if (car.networkUpdateTime == t) {
                taken++;
                if (lastTaken != 0) longestGap = Math.max(longestGap, now - lastTaken);
                lastTaken = now;
            } else if (far >= LIMIT_MS) tooFar++;
            else old++;
            if (TEN.due(now) < 0) return;
            Log.say("cars: " + taken + " places taken, dropped " + tooFar + " for the clock, " + old + " overtaken, " + foreign + " not by the driver; clock at most "
                + farthest + " ms off, longest gap " + longestGap + " ms");
            taken = tooFar = old = foreign = 0;
            farthest = longestGap = 0;
        } catch (Throwable t) { guard.fail(t); }
    }

    static void resetForTest() { OFF.clear(); }
}
