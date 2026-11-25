package ves.perf;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Viewpoint Extended Support's Bridge.field(String,String) and Bridge.method(String,String,Class...) are pure lookups (Class.forName,
 * getDeclared*, setAccessible) that return null on any failure. Several per-frame paths call them without a cache of their own (the
 * "captured" field of Look on every mouse update, GameTime.isGamePaused and SettingsWindow.shown on every cursorMode call). Here a lookup
 * that succeeded is remembered per class, member and parameter types; a failure is never remembered (the class may load later).
 */
public final class Lookup {
    private Lookup() {}

    private static final ConcurrentHashMap<String, Object> MEMO = new ConcurrentHashMap<>();

    static String key(String cls, String name, Class<?>[] params) {
        if (params == null || params.length == 0) return cls + '#' + name;
        StringBuilder b = new StringBuilder(cls).append('#').append(name).append('(');
        for (Class<?> c : params) b.append(c.getName()).append(',');
        return b.append(')').toString();
    }

    public static Field field(String cls, String name) {
        return (Field) MEMO.get(key(cls, name, null));
    }

    public static Method method(String cls, String name, Class<?>[] params) {
        return (Method) MEMO.get(key(cls, name, params));
    }

    public static void storeField(String cls, String name, Field f) {
        if (f != null) MEMO.put(key(cls, name, null), f);
    }

    public static void storeMethod(String cls, String name, Class<?>[] params, Method m) {
        if (m != null) MEMO.put(key(cls, name, params), m);
    }

    /** For tests. */
    public static void clear() { MEMO.clear(); }
    public static int size() { return MEMO.size(); }
}
