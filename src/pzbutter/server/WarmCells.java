package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Predicate;
import zombie.network.ServerMap;

/**
 * serverWarmCells (server): an area of 64x64 tiles is unloaded and saved the moment no player is near, and read again when one comes back, so
 * a player who runs or drives along such a border causes this over and over. The areas left last stay loaded for up to five minutes, as many as
 * the setting says. They keep running, so their changes are still saved like those of any loaded area.
 */
@On(Threads.Kind.ANY)
public final class WarmCells {
    private WarmCells() {}

    public static final Guard guard = new Guard("serverWarmCells");
    static final long KEEP_NS = 300_000_000_000L;
    private static int max;
    private static MethodHandle outside;
    private static final IdentityHashMap<ServerMap.ServerCell, Long> lastNear = new IdentityHashMap<>();
    private static List<ServerMap.ServerCell> kept = List.of();
    private static long nextLook = System.nanoTime();

    static void init() {
        max = Settings.num("serverWarmCells");
        outside = Game.method(ServerMap.class, "outsidePlayerInfluence", MethodType.methodType(boolean.class, ServerMap.ServerCell.class));
        guard.on = Settings.enabled && max > 0 && outside != null;
    }

    /** The areas to keep: not near anyone now, near someone less than {@code keepNs} ago, the {@code max} left last. Updates and cleans {@code last}. */
    static <T> List<T> keep(IdentityHashMap<T, Long> last, List<T> loaded, Predicate<T> near, long now, long keepNs, int max) {
        IdentityHashMap<T, Long> seen = new IdentityHashMap<>();
        List<T> out = new ArrayList<>();
        for (T c : loaded) {
            if (near.test(c)) { seen.put(c, now); continue; }
            Long at = last.get(c);
            if (at == null || now - at >= keepNs) continue;
            seen.put(c, at);
            out.add(c);
        }
        last.clear();
        last.putAll(seen);
        out.sort((a, b) -> Long.compare(last.get(b), last.get(a)));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    /** After the server cleared its list of wanted areas for this tick. */
    @Guarded(value = "guard", check = true)
    public static void wanted(Object map) {
        ServerMap m = (ServerMap) map;
        long now = System.nanoTime();
        if (now - nextLook >= 0) {
            nextLook = now + 500_000_000L;
            List<ServerMap.ServerCell> loaded = new ArrayList<>(m.loadedCells);
            loaded.removeIf(c -> !c.isLoaded);
            kept = keep(lastNear, loaded, c -> near(m, c), now, KEEP_NS, max);
        }
        for (ServerMap.ServerCell c : kept) if (c.isLoaded && m.loadedCells.contains(c) && !m.releventNow.contains(c)) m.releventNow.add(c);
    }

    private static boolean near(ServerMap m, ServerMap.ServerCell c) {
        try { return !(boolean) outside.invokeExact(m, c); }
        catch (Throwable t) { throw new IllegalStateException(t); }
    }
}
