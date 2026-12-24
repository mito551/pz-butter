package pzbutter;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.Prototype;

/**
 * Per-file compiled Lua bundle: one JVM class holds every compiled function of a {@code .lua} file
 * (sharing one constant pool and one inline-cache array), paired with a pre-parsed {@link Prototype}
 * resource in {@code woven.jar} for zero-parse boot and zero-warmup JIT binding.
 */
public interface LuaBundle {
    void runFn(int fnIdx, KahluaThread t, LuaCallFrame f);
    boolean hasFn(int fnIdx);
    int count();

    /** Lazy per-file bundle loader: defers Class.forName until the first function in that file is actually called. */
    final class LazyRef {
        private final ClassLoader cl;
        private final String internalName;
        private volatile LuaBundle resolved;
        private volatile boolean failed;

        LazyRef(ClassLoader cl, String internalName) {
            this.cl = cl;
            this.internalName = internalName;
        }

        LuaBundle get() {
            LuaBundle b = resolved;
            if (b != null) return b;
            if (failed) return null;
            synchronized (this) {
                if (resolved != null) return resolved;
                if (failed) return null;
                LuaBundle loaded = Index.loadBundle(cl, internalName);
                if (loaded == null) { failed = true; return null; }
                resolved = loaded;
                return loaded;
            }
        }
    }

    /** Lightweight per-function adapter installed into {@link LuaJit.T} (one shared class for all bundled functions). */
    final class Entry implements LuaJitCompiled {
        private LuaBundle bundle;
        private final LazyRef ref;
        private final int fnIdx;

        public Entry(LuaBundle bundle, int fnIdx) {
            this.bundle = bundle;
            this.ref = null;
            this.fnIdx = fnIdx;
        }

        Entry(LazyRef ref, int fnIdx) {
            this.ref = ref;
            this.fnIdx = fnIdx;
        }

        @Override public void run(KahluaThread t, LuaCallFrame f) {
            LuaBundle b = this.bundle;
            if (b == null) {
                if (ref == null) return;
                b = ref.get();
                if (b == null || !b.hasFn(fnIdx)) {
                    LuaJit.setJit(f.closure.prototype, LuaJit.NEVER);
                    return;
                }
                this.bundle = b;
            }
            b.runFn(fnIdx, t, f);
        }
    }

    /** Binds every compiled function of {@code root} directly into {@link LuaJit.T} in depth-first flatten order. */
    static int bindTree(Prototype root, LuaBundle bundle) {
        if (root == null || bundle == null) return 0;
        List<Prototype> all = LuaBake.flatten(root);
        int limit = Math.min(all.size(), bundle.count());
        int bound = 0;
        for (int i = 0; i < limit; i++) {
            if (bundle.hasFn(i)) {
                LuaJit.setJit(all.get(i), new Entry(bundle, i));
                bound++;
            }
        }
        return bound;
    }

    /** Lazily binds every Prototype in {@code root} to {@code ref} without triggering {@code Class.forName} at boot. */
    static int bindTreeLazy(Prototype root, LazyRef ref) {
        if (root == null || ref == null) return 0;
        List<Prototype> all = LuaBake.flatten(root);
        for (int i = 0; i < all.size(); i++) {
            LuaJit.setJit(all.get(i), new Entry(ref, i));
        }
        return all.size();
    }

    /** Index of baked per-file bundles stored inside {@code woven.jar} under {@code pzbutter/luabundle/index.tsv}. */
    final class Index {
        private Index() {}

        static final String INDEX_RESOURCE = "pzbutter/luabundle/index.tsv";
        static final String RESOURCE_PREFIX = "pzbutter/luabundle/";

        record Item(String bundleClass, String protoResource) {}

        private static volatile Map<String, Item> items;
        private static final ConcurrentHashMap<String, LuaBundle> loaded = new ConcurrentHashMap<>();
        private static final AtomicInteger protoHits = new AtomicInteger(), boundFns = new AtomicInteger();
        /** Test seam: explicit loader and generation override; null uses LuaJitCache.loader + LuaJitCache.generation(). */
        static volatile ClassLoader testLoader;
        static volatile String testGen;

        static { WorldExit.join("luaJit", loaded::clear); }

        static void reset() {
            items = null;
            loaded.clear();
            protoHits.set(0);
            boundFns.set(0);
            testLoader = null;
            testGen = null;
        }

        static int hits() { return protoHits.get(); }
        static int boundFunctions() { return boundFns.get(); }

        private static ClassLoader activeLoader() {
            ClassLoader l = testLoader;
            return l != null ? l : LuaJitCache.loader;
        }

        private static Map<String, Item> ensure() {
            Map<String, Item> m = items;
            if (m != null) return m;
            synchronized (Index.class) {
                if (items != null) return items;
                Map<String, Item> parsed = new HashMap<>();
                try {
                    ClassLoader cl = activeLoader();
                    try (InputStream in = cl.getResourceAsStream(INDEX_RESOURCE)) {
                        if (in != null) {
                            String gen = testGen != null ? testGen : LuaJitCache.generation();
                            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                            String[] lines = text.split("\n");
                            if (lines.length > 0 && lines[0].trim().equals("gen\t" + gen)) {
                                for (int i = 1; i < lines.length; i++) {
                                    String l = lines[i].trim();
                                    if (l.isEmpty()) continue;
                                    String[] parts = l.split("\t", 3);
                                    if (parts.length == 3) parsed.put(parts[0], new Item(parts[1], parts[2]));
                                }
                            }
                        }
                    }
                } catch (Throwable t) {
                    parsed.clear();
                }
                items = parsed;
                return parsed;
            }
        }

        /** Normalizes a LuaPrecompile preKey for TSV index storage. */
        static String indexKey(String preKey) {
            return preKey.replace('\t', '_').replace('\n', '_').replace('\r', '_');
        }

        static boolean has(String preKey) {
            if (preKey == null || LuajitCoord.active()) return false;
            return ensure().containsKey(indexKey(preKey));
        }

        /**
         * Loads a pre-parsed {@link Prototype} tree from {@code woven.jar}, stamps {@code origin},
         * and when {@code bindJit} is true, binds all its compiled functions in {@link LuaJit.T}.
         * Returns null on miss or any error (caller falls back to LexState.compile).
         */
        static Prototype loadAndBind(String preKey, Object origin, boolean bindJit) {
            if (preKey == null || LuajitCoord.active()) return null;
            Item item = ensure().get(indexKey(preKey));
            if (item == null) return null;
            ClassLoader cl = activeLoader();
            byte[] protoBytes;
            try (InputStream in = cl.getResourceAsStream(item.protoResource())) {
                if (in == null) return null;
                protoBytes = in.readAllBytes();
            } catch (Throwable t) {
                return null;
            }
            Prototype p = LuaProtoCodec.decode(protoBytes);
            if (p == null) return null;
            GameCompat.stamp(p, origin);
            protoHits.incrementAndGet();
            if (bindJit && item.bundleClass() != null && !item.bundleClass().isEmpty()) {
                boundFns.addAndGet(bindTreeLazy(p, new LazyRef(cl, item.bundleClass())));
            }
            return p;
        }

        static LuaBundle loadBundle(ClassLoader cl, String internalName) {
            LuaBundle b = loaded.get(internalName);
            if (b != null) return b;
            try {
                Class<?> c = Class.forName(internalName.replace('/', '.'), true, cl);
                b = (LuaBundle) c.getDeclaredConstructor().newInstance();
                loaded.putIfAbsent(internalName, b);
                return b;
            } catch (Throwable t) {
                return null;
            }
        }
    }
}
