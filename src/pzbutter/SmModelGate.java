package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * U1: PlayerModels.selectVisual runs on every body-model lookup of every character and can only change the result when an
 * atlas visual is bound, or when Size Matters has a Tomb "original" body loaded (without one, every other path ends in a null
 * entry of PlayerModels.models()). While neither holds it is skipped and the input is returned.
 *
 * <p>The answer is read again every 100 ms, Size Matters' own period for models(), and at once after an atlas visual is
 * bound. The read calls models(), which also tells Lua whether the bodies are ready: that goes on while the lookup is skipped.
 */
public final class SmModelGate {
    private SmModelGate() {}

    static final String PLAYER_MODELS = "igorgogolev.zombieheight.PlayerModels";
    private static final long PERIOD_NS = 100_000_000L;

    private static volatile long nextRead;
    private static volatile boolean active = true;   // until read: Size Matters' own path
    private static volatile int binds;
    private static MethodHandle models;
    private static Map<?, ?> atlas;

    static LongSupplier clock = System::nanoTime;
    static Probe probe = SmModelGate::read;

    interface Probe { boolean active() throws Throwable; }

    /** True when the lookup cannot change anything and is to be skipped. */
    public static boolean idle() {
        if (!SmGate.item("U1")) return false;
        long now = clock.getAsLong();
        if (now - nextRead >= 0) refresh(now);
        return !active;
    }

    /** For the advice: idle() that never throws; a failure turns the item off and leaves Size Matters' path. */
    public static boolean skip() {
        try { return idle(); }
        catch (Throwable t) { try { SmGate.fail("U1", t); } catch (Throwable ignored) { } return false; }
    }

    /** For the advice: bound() that never throws. */
    public static void boundQuiet() {
        try { bound(); }
        catch (Throwable t) { try { SmGate.fail("U1", t); } catch (Throwable ignored) { } }
    }

    /** After bindAtlasVisual: an atlas visual may be there now. */
    public static synchronized void bound() {
        binds++;
        active = true;
        nextRead = clock.getAsLong();
    }

    private static void refresh(long now) {
        int before = binds;
        boolean a;
        try { a = probe.active(); }
        catch (Throwable t) { SmGate.fail("U1", t); a = true; }
        synchronized (SmModelGate.class) {
            if (binds != before) return;   // bound while reading: stay active, read again at the next call
            active = a;
            nextRead = now + PERIOD_NS;
        }
    }

    private static boolean read() throws Throwable {
        if (models == null) {
            Class<?> c = loadTarget(PLAYER_MODELS);
            var lookup = MethodHandles.privateLookupIn(c, MethodHandles.lookup());
            var m = c.getDeclaredMethod("models");
            m.setAccessible(true);
            atlas = (Map<?, ?>) lookup.findStaticVarHandle(c, "atlasVisuals", Map.class).get();
            models = lookup.unreflect(m);
        }
        if (!atlas.isEmpty()) return true;
        for (Object body : (Object[]) (Object) models.invoke()) if (body != null) return true;
        return false;
    }

    /** A Size Matters class by name: its jar is not on the compile path. */
    private static Class<?> loadTarget(String name) throws ClassNotFoundException {
        ClassNotFoundException last = null;
        for (ClassLoader l : new ClassLoader[] {SmModelGate.class.getClassLoader(), Thread.currentThread().getContextClassLoader(), ClassLoader.getSystemClassLoader()}) {
            if (l == null) continue;
            try { return Class.forName(name, false, l); } catch (ClassNotFoundException e) { last = e; }
        }
        throw last != null ? last : new ClassNotFoundException(name);
    }

    static synchronized void reset() {
        nextRead = clock.getAsLong();
        active = true;
        binds = 0;
        models = null;
        atlas = null;
    }
}
