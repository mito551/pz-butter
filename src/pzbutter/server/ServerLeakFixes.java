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

    private static Object get(String cls, String name, Object on) {
        try { return Game.peek(Class.forName(cls), name, on); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
    }

    /** GameServer.disconnect exit. Stock while the key is off (enabled=false or a mod conflict). */
    @Guarded(value = "guard", check = true)
    public static void onDisconnect(Object conn) {
        if (conn == null) return;
        var nzm = zombie.popman.NetworkZombieManager.getInstance();
        var packer = zombie.popman.NetworkZombiePacker.getInstance();
        Object owns = Game.peek(zombie.popman.NetworkZombieManager.class, "owns", nzm);
        Object reqs = packer.zombiesRequest;
        Class<?> nzl = zombie.popman.NetworkZombieList.class;
        Field nzf = Game.fieldOf(zombie.popman.NetworkZombieList.NetworkZombie.class, "connection");
        Function<Object, Object> connOf = e -> { try { return nzf.get(e); } catch (IllegalAccessException x) { return null; } };
        for (Object list : new Object[] {owns, reqs}) {
            purge(conn, null, List.of(), null, (Collection<?>) Game.peek(nzl, "networkZombies", list), Game.peek(nzl, "lock", list), connOf);
        }
        Object animals = null;
        try { animals = get("zombie.popman.animal.AnimalSynchronizationManager", "extraUpdate", null); } catch (IllegalStateException e) { /* absent: stock */ }
        purge(conn, null, java.util.Arrays.<Map<?, ?>>asList(packer.zombiesToSend, (Map<?, ?>) animals), null, null, null, connOf);   // the player's trading data: onPlayerDisconnect
    }

    /** GameServer.disconnectPlayer exit. */
    @Guarded(value = "guard", check = true)
    public static void onPlayerDisconnect(Object player) {
        purgePlayer(player, (Map<?, ?>) get("zombie.core.TransactionManager", "lightweightData", null));
    }

    /** TradingManager.update exit: finalised tradings were used by the removeAll above and are not read again. */
    @Guarded(value = "guard", check = true)
    public static void onTradingUpdateExit(Object tradingManager) {
        if (get("zombie.core.TradingManager", "finalisedTradings", tradingManager) instanceof Collection<?> c && !c.isEmpty()) c.clear();
    }

    /** PlayerDownloadServer.WorkerThread.run exit (normal or thrown): the worker's Deflater holds native zlib memory until end(). */
    @Guarded(value = "guard", check = true)
    public static void endWorkerDeflater(Object worker) {
        if (Game.peek(worker.getClass(), "compressor", worker) instanceof java.util.zip.Deflater d) d.end();
    }

    static final String WORKER = "zombie/network/PlayerDownloadServer$WorkerThread";
    private static final String QUEUE = "zombie/network/ClientChunkRequest";

    private static boolean isPoolGet(java.lang.classfile.CodeElement e) {
        return e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
            && f.owner().asInternalName().equals(QUEUE) && f.name().equalsString("freeBuffers");
    }

    private static boolean isClear(java.lang.classfile.CodeElement e) {
        return e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("clear")
            && i.owner().asInternalName().equals("java/util/concurrent/ConcurrentLinkedQueue");
    }

    static final int POOL_KEEP = 16;

    /** The pool after a large area is sent: stock cleared it (starving other players' requests), the audit asks to keep it, so it keeps POOL_KEEP buffers and frees the rest. */
    public static void trimPool(java.util.concurrent.ConcurrentLinkedQueue<?> q) {
        try { while (q.size() > POOL_KEEP && q.poll() != null) { } } catch (Throwable ignored) { }
    }

    /** sendLargeArea wipes the static buffer pool every other player's chunk requests draw from: the clear after the getstatic becomes trimPool. Null if not exactly one. */
    static byte[] stripFreeBuffersClear(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, WORKER);
        var mm = m == null ? null : Rewrites.method(m, "sendLargeArea", "(Lzombie/network/ClientChunkRequest;)V");
        if (mm == null || mm.code().isEmpty()) return null;
        var els = mm.code().get().elementList();
        int n = 0;
        for (int i = 0; i + 1 < els.size(); i++) if (isPoolGet(els.get(i)) && isClear(els.get(i + 1))) n++;
        if (n != 1) return null;
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.CodeElement held;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (held != null) {
                    java.lang.classfile.CodeElement h = held; held = null;
                    cb.with(h);
                    if (isClear(e)) { cb.invokestatic(java.lang.constant.ClassDesc.of("pzbutter.ServerLeakFixes"), "trimPool", java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void, java.lang.constant.ClassDesc.of("java.util.concurrent.ConcurrentLinkedQueue"))); return; }
                }
                if (isPoolGet(e)) { held = e; return; }
                cb.with(e);
            }
        };
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("sendLargeArea"), ct);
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

    @Patch(className = "zombie.network.PlayerDownloadServer$WorkerThread", methodName = "run")
    @Uses({"serverDisconnectLeakFix"})
    public static class WorkerRun {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { ServerLeakFixes.endWorkerDeflater(self); }
    }

    @Patch(className = "zombie.core.TradingManager", methodName = "update")
    @Uses({"serverDisconnectLeakFix"})
    public static class TradingUpdate {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { ServerLeakFixes.onTradingUpdateExit(self); }
    }
}
