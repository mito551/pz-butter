package pzbutter;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** KP-2: identify one event callback by its file, with that file's SHA-256. */
public final class Callbacks {
    private Callbacks() {}

    /** Index of the single file whose normalised path ends with "/" + suffix (also normalised), or -1. */
    public static int pick(List<String> files, String suffix) {
        if (suffix == null) return -1;
        String want = "/" + suffix.toLowerCase().replace('\\', '/');
        int found = -1;
        for (int i = 0; i < files.size(); i++) {
            String f = files.get(i);
            if (f == null) continue;
            String norm = f.toLowerCase().replace('\\', '/');
            if (norm.endsWith(want)) {
                if (found != -1) return -1;
                found = i;
            }
        }
        return found;
    }

    /** Lowercase hex SHA-256 of the file's bytes, or null when unreadable. */
    public static String sha256(String path) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)));
            StringBuilder b = new StringBuilder(d.length * 2);
            for (byte x : d) b.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
            return b.toString();
        } catch (Throwable t) { return null; }
    }

    /** True when the function was compiled from a file with these bytes. */
    static boolean from(Object fn, String sha) {
        return fn instanceof se.krka.kahlua.vm.LuaClosure c && c.prototype != null && sha.equals(sha256(GameCompat.fullName(c.prototype)));
    }

    /** The only callback of the event whose prototype filename ends with "/" + suffix, or null. */
    public static se.krka.kahlua.vm.LuaClosure find(String event, String suffix) {
        try {
            HashMap<String, zombie.Lua.Event> m = new HashMap<>();
            zombie.Lua.LuaEventManager.getEvents(new ArrayList<>(), m);
            zombie.Lua.Event ev = m.get(event);
            if (ev == null) return null;
            int i = pick(ev.callbacks.stream().<String>map(c -> GameCompat.fullName(c.prototype)).toList(), suffix);
            return i < 0 ? null : ev.callbacks.get(i);
        } catch (Throwable t) { return null; }
    }
}
