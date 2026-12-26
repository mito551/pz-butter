package pzbutter;

/**
 * Which side of the game this JVM is. A dedicated or hosted server runs the same jar as a client
 * (media/java/common), so every feature asks here before it reads its key.
 *
 * <p>Read live, not cached at startup: a multiplayer client only sets GameClient.client after the
 * mod has loaded. The static reads use sun.misc.Unsafe so looking at a game class never initialises it.
 */
public final class Side {
    private static final java.util.Set<String> told = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static volatile boolean testSet, testServer, testMpClient;
    private static volatile boolean serverResolved, clientResolved;
    private static volatile Slot serverFlag, clientFlag;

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
        if (startedAsServer()) return true;   // also before GameServer.main sets its flag
        if (noLoad()) return false;   // resolving GameServer/GameClient fields loads their field types (IsoPlayer, IsoGameCharacter ...)
        return read(serverHandle());
    }

    /** A dedicated server is started with GameServer as the main class; no class is loaded to know. */
    static boolean serverCommand(String cmd) { return cmd != null && cmd.trim().startsWith("zombie.network.GameServer"); }

    private static final java.util.regex.Pattern SERVER_MAIN = java.util.regex.Pattern.compile("\"mainClass\"\\s*:\\s*\"zombie[/.]network[/.]GameServer\"");
    private static volatile Boolean started;

    /** The side of this process from how it was started, for the time before a game class may be asked. */
    static boolean startedAsServer() {
        Boolean s = started;
        if (s == null) started = s = serverStart(System.getProperty("sun.java.command"), java.nio.file.Path.of(System.getProperty("user.dir", "."), "ProjectZomboid64.json"));
        return s;
    }

    /** The game's own launcher (every Linux server) makes Java itself: no command line then, and the main class stands in the launcher file. */
    static boolean serverStart(String cmd, java.nio.file.Path launcher) {
        if (cmd != null && !cmd.isBlank()) return serverCommand(cmd);
        try { return SERVER_MAIN.matcher(java.nio.file.Files.readString(launcher)).find(); } catch (Throwable t) { return false; }
    }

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
        return allowed(key, Keys.BY_NAME.get(key));
    }

    static boolean allowed(String key, Keys.Key k) {
        Keys.Where side = k == null ? Keys.Where.CLIENT : k.side();
        boolean server = server();
        boolean ok = side == Keys.Where.SERVER ? server : side == Keys.Where.BOTH || !server;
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

    private static Slot serverHandle() {
        if (!serverResolved) {
            serverFlag = flag("zombie.network.GameServer", "server");
            serverResolved = true;
        }
        return serverFlag;
    }

    private static Slot clientHandle() {
        if (!clientResolved) {
            clientFlag = flag("zombie.network.GameClient", "client");
            clientResolved = true;
        }
        return clientFlag;
    }

    /** Where a static field lives. Looked up once: both Unsafe lookups are native calls, and every Settings read comes through here. */
    private record Slot(Object base, long offset) {}

    // The slots are resolved without initialising the owner,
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

    private static Slot flag(String className, String field) {
        try {
            Class<?> c = Class.forName(className, false, Side.class.getClassLoader());
            java.lang.reflect.Field f = c.getDeclaredField(field);
            return new Slot(UNSAFE.staticFieldBase(f), UNSAFE.staticFieldOffset(f));
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean read(Slot s) {
        if (s == null) return false;
        try { return UNSAFE.getBoolean(s.base, s.offset); }
        catch (Throwable t) { return false; }
    }
}
