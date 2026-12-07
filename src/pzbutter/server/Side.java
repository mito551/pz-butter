package pzbutter;

import java.lang.invoke.VarHandle;

/**
 * Which side of the game this JVM is. A dedicated or hosted server runs the same jar as a client
 * (media/java/common), so every feature asks here before it reads its key.
 *
 * <p>Read live, not cached at startup: a multiplayer client only sets GameClient.client after the
 * mod has loaded. The static reads use VarHandles so looking at a game class never initialises it.
 */
public final class Side {
    /** Keys that only make sense in the server process. */
    private static final java.util.Set<String> SERVER = of(Keys.Where.SERVER);

    /** Keys that run on both sides: the master switch, the frame log and the loader fixes. */
    private static final java.util.Set<String> BOTH = of(Keys.Where.BOTH);

    private static java.util.Set<String> of(Keys.Where w) {
        java.util.Set<String> r = new java.util.HashSet<>();
        for (Keys.Key k : Keys.BY_NAME.values()) if (k.side() == w) r.add(k.name());
        return java.util.Collections.unmodifiableSet(r);
    }

    static java.util.Set<String> serverKeys() { return SERVER; }

    static java.util.Set<String> bothKeys() { return BOTH; }

    private static final java.util.Set<String> told = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static volatile boolean testSet, testServer, testMpClient;
    private static volatile boolean serverResolved, clientResolved;
    private static volatile java.lang.reflect.Field serverFlag, clientFlag;

    private Side() {}

    /** Depth of ClassFileTransformer calls on this thread. A class defined while a transformer runs is not offered to the transformers (the instrument agent's reentrancy guard), so nothing here may load a game class then. */
    private static final ThreadLocal<int[]> IN_TRANSFORM = ThreadLocal.withInitial(() -> new int[1]);

    static void enterTransform() { IN_TRANSFORM.get()[0]++; }

    static void exitTransform() { IN_TRANSFORM.get()[0]--; }

    /** True when reading the side must not touch the game's classes: preloading, or inside a transformer call. */
    static boolean noLoad() { return Preload.running || IN_TRANSFORM.get()[0] > 0; }

    /** True in a dedicated or hosted server process. */
    public static boolean server() {
        if (testSet) return testServer;
        if (noLoad()) return serverCommand(System.getProperty("sun.java.command"));   // resolving GameServer/GameClient fields loads their field types (IsoPlayer, IsoGameCharacter ...): ask the command line
        return read(serverHandle());
    }

    /** A dedicated server is started with GameServer as the main class; no class is loaded to know. */
    static boolean serverCommand(String cmd) { return cmd != null && cmd.trim().startsWith("zombie.network.GameServer"); }

    /** True in a multiplayer client process (connected or not); false on a server and in single player. */
    public static boolean mpClient() {
        if (testSet) return testMpClient;
        if (noLoad()) return false;   // resolving GameServer/GameClient fields loads their field types
        return read(clientHandle());
    }

    /**
     * Whether a key may be read on this side. Client keys are inert on a server and server keys are
     * inert on a client; one line says so the first time a suppressed key is asked for.
     */
    public static boolean allowed(String key) {
        boolean server = server();
        boolean ok = SERVER.contains(key) ? server : BOTH.contains(key) || !server;
        if (!ok && told.add(key)) Log.say(key + ": off (" + (server ? "server" : "client") + ")");
        return ok;
    }

    /** Test seam: answers both side questions without a game process. */
    static void forTest(boolean server, boolean mpClient) {
        testServer = server;
        testMpClient = mpClient;
        testSet = true;
        told.clear();
    }

    /** Back to the live game flags. */
    static void resetForTest() {
        testSet = false;
        told.clear();
    }

    private static java.lang.reflect.Field serverHandle() {
        if (!serverResolved) {
            serverFlag = flag("zombie.network.GameServer", "server");
            serverResolved = true;
        }
        return serverFlag;
    }

    private static java.lang.reflect.Field clientHandle() {
        if (!clientResolved) {
            clientFlag = flag("zombie.network.GameClient", "client");
            clientResolved = true;
        }
        return clientFlag;
    }

    // Static field handles kept as java.lang.reflect.Field (resolved without initialising the owner),
    // and read through Unsafe so the owning class is never initialised by the read itself.
    private static final sun.misc.Unsafe UNSAFE;
    static {
        sun.misc.Unsafe u = null;
        try {
            java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            u = (sun.misc.Unsafe) f.get(null);
        } catch (Throwable ignored) { u = null; }
        UNSAFE = u;
    }

    private static java.lang.reflect.Field flag(String className, String field) {
        try {
            Class<?> c = Class.forName(className, false, Side.class.getClassLoader());
            java.lang.reflect.Field f = c.getDeclaredField(field);
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean read(java.lang.reflect.Field f) {
        if (f == null || UNSAFE == null) return false;
        try {
            long off = UNSAFE.staticFieldOffset(f);
            Object base = UNSAFE.staticFieldBase(f);
            return UNSAFE.getBoolean(base, off);
        } catch (Throwable t) { return false; }
    }
}
