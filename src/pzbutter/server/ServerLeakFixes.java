package pzbutter;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * serverDisconnectLeakFix (audit M-04): a disconnected player stays in the server's per-connection tables (zombie ownership
 * lists, the zombie packer's request and send maps, the animal sync's extra-update map) and its IsoPlayer in the trading
 * manager's lightweight data, so the connection and everything it references are never freed; TradingManager keeps every
 * finalised trading forever. After GameServer.disconnect the connection is removed from each, and finalised tradings
 * are dropped once TradingManager.update has used them. Every access is reflective and skipped when a field is missing.
 */
@On(Threads.Kind.ANY)
public final class ServerLeakFixes {
    public static final Guard guard = new Guard("serverDisconnectLeakFix");

    @Guarded("guard")
    public static void init() { guard.arm(); }

    /** Removes {@code conn} from every connection-keyed map, nzLists (under lock) and its players from playerMap. Idempotent, null-safe. */
    static void purge(Object conn, Object[] players, List<Map<?, ?>> connMaps, Map<?, ?> playerMap,
                      Collection<?> nzList, Object lock, Function<Object, Object> connOf) {
        if (conn == null) return;
        for (Map<?, ?> m : connMaps) if (m != null) synchronized (m) { m.remove(conn); }
        if (nzList != null) synchronized (lock != null ? lock : nzList) {
            for (Iterator<?> it = nzList.iterator(); it.hasNext(); ) if (connOf.apply(it.next()) == conn) it.remove();
        }
        if (playerMap != null && players != null) for (Object p : players) if (p != null) synchronized (playerMap) { playerMap.remove(p); }
    }

    static void purgePlayer(Object player, Map<?, ?> playerMap) {
        if (player != null && playerMap != null) synchronized (playerMap) { playerMap.remove(player); }
    }

    private static Field field(Class<?> c, String name) {
        try { Field f = c.getDeclaredField(name); f.setAccessible(true); return f; }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static Object get(Class<?> c, String name, Object on) {
        try { return field(c, name).get(on); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    private static Object get(String cls, String name, Object on) {
        try { return get(Class.forName(cls), name, on); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }

    /** GameServer.disconnect exit. */
    @Guarded("guard")
    public static void onDisconnect(Object conn) {
        if (conn == null) return;
        var nzm = zombie.popman.NetworkZombieManager.getInstance();
        var packer = zombie.popman.NetworkZombiePacker.getInstance();
        Object owns = get(zombie.popman.NetworkZombieManager.class, "owns", nzm);
        Object reqs = packer.zombiesRequest;
        Class<?> nzl = zombie.popman.NetworkZombieList.class;
        Field nzf = field(zombie.popman.NetworkZombieList.NetworkZombie.class, "connection");
        Function<Object, Object> connOf = e -> { try { return nzf.get(e); } catch (IllegalAccessException x) { return null; } };
        for (Object list : new Object[] {owns, reqs}) {
            purge(conn, null, List.of(), null, (Collection<?>) get(nzl, "networkZombies", list), get(nzl, "lock", list), connOf);
        }
        Object animals = null;
        try { animals = get("zombie.popman.animal.AnimalSynchronizationManager", "extraUpdate", null); } catch (IllegalStateException e) { /* absent: stock */ }
        Object lw = get("zombie.core.TransactionManager", "lightweightData", null);
        Object[] players = conn instanceof zombie.core.raknet.UdpConnection u ? u.players : null;
        purge(conn, players, java.util.Arrays.<Map<?, ?>>asList(packer.zombiesToSend, (Map<?, ?>) animals), (Map<?, ?>) lw, null, null, connOf);
    }

    /** GameServer.disconnectPlayer exit. */
    @Guarded("guard")
    public static void onPlayerDisconnect(Object player) {
        purgePlayer(player, (Map<?, ?>) get("zombie.core.TransactionManager", "lightweightData", null));
    }

    /** TradingManager.update exit: finalised tradings were used by the removeAll above and are not read again. */
    @Guarded("guard")
    public static void onTradingUpdateExit(Object tradingManager) {
        if (get("zombie.core.TradingManager", "finalisedTradings", tradingManager) instanceof Collection<?> c && !c.isEmpty()) c.clear();
    }

    static void resetForTest() { guard.rearm(); }

    @Patch(className = "zombie.network.GameServer", methodName = "disconnect")
    @Uses({"serverDisconnectLeakFix"})
    public static class Disconnect {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) Object conn) { ServerLeakFixes.onDisconnect(conn); }
    }

    @Patch(className = "zombie.network.GameServer", methodName = "disconnectPlayer")
    @Uses({"serverDisconnectLeakFix"})
    public static class DisconnectPlayer {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) Object player) { ServerLeakFixes.onPlayerDisconnect(player); }
    }

    @Patch(className = "zombie.core.TradingManager", methodName = "update")
    @Uses({"serverDisconnectLeakFix"})
    public static class TradingUpdate {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { ServerLeakFixes.onTradingUpdateExit(self); }
    }
}
