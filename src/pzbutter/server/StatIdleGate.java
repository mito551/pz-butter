package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * statIdleGate (audit N-12): a server runs StatisticManager.update every second (the default period): JNI network and channel
 * statistics, per-packet accounting and several table rebuilds, even when nobody reads them. Its readers are Prometheus, an admin
 * whose client asked for statistics (UdpConnection.statisticTransmissionEnabled) and the /statistics console command. With the first
 * two idle the sweep runs once every 30 s instead of every second (the console command then shows values up to 30 s old);
 * PerformanceStatistic.addUpdate, which the real method does first, still runs every call. A client always runs stock.
 */
@On(Threads.Kind.ANY)
public final class StatIdleGate {
    private StatIdleGate() {}

    public static final Guard guard = new Guard("statIdleGate");
    static final long IDLE_PERIOD_MS = 30_000L;
    private static VarHandle PROM;
    private static long lastRun = Long.MIN_VALUE;
    private static final LongAdder WORK = Work.counter("statIdleGate");

    @Guarded("guard")
    public static void init() {
        PROM = Game.field(zombie.network.statistics.StatisticManager.class, "prometheusEnabled", boolean.class);
        if (PROM != null) { guard.arm(); WorldExit.join("statIdleGate", () -> lastRun = Long.MIN_VALUE); }
    }

    /** True when this update call is skipped (nobody reads the statistics and the last real sweep is under 30 s old). */
    static boolean idle(boolean server, boolean prometheus, boolean subscribed, long now, long last) {
        return server && !prometheus && !subscribed && last != Long.MIN_VALUE && now - last < IDLE_PERIOD_MS;
    }

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skip(Object manager, long time) {
        if (!zombie.network.GameServer.server) return false;
        long now = System.currentTimeMillis();
        boolean subscribed = false;
        var cons = zombie.network.GameServer.udpEngine == null ? null : zombie.network.GameServer.udpEngine.connections;
        if (cons != null) for (int i = 0; i < cons.size() && !subscribed; i++) subscribed = cons.get(i).statisticTransmissionEnabled;
        boolean prom = (boolean) PROM.get(manager);
        if (!idle(true, prom, subscribed, now, lastRun)) { lastRun = now; return false; }
        zombie.network.statistics.data.PerformanceStatistic.getInstance().addUpdate(time);   // the first line of the real method
        WORK.increment();
        return true;
    }

    @Patch(className = "zombie.network.statistics.StatisticManager", methodName = "update", strictMatch = true)
    @Uses({"statIdleGate"})
    public static class Update {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) long time) { return StatIdleGate.skip(self, time); }
    }
}
