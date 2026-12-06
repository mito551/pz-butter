package pzbutter;

import java.util.concurrent.ConcurrentHashMap;

/**
 * P8: Access.type(String) (both copies) is Class.forName on every call, 60-80 times a frame. Cache the Class per name; the first
 * 5000 cache hits still run the original and must return the same Class object, else the item switches off.
 * Render and update threads both call it.
 */
public final class AtmTypeCache {
    public static final AtmTypeCache TOP = new AtmTypeCache("typeCache.top"), WORLD = new AtmTypeCache("typeCache.world");

    public final AddonGate gate;
    public final AddonCheck check;
    private final ConcurrentHashMap<String, Class<?>> map = new ConcurrentHashMap<>();

    public AtmTypeCache(String name) {
        gate = new AddonGate(AtmGateConfig.CFG, name);
        check = new AddonCheck(gate, 5000);
    }

    public Class<?> get(String name) { return name == null ? null : map.get(name); }

    public void put(String name, Class<?> c) { if (name != null && c != null) map.put(name, c); }
}
