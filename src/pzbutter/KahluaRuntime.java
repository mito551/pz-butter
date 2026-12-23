package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.expose.LuaJavaInvoker;
import se.krka.kahlua.integration.expose.MethodArguments;
import se.krka.kahlua.integration.expose.ReturnValues;
import se.krka.kahlua.integration.expose.caller.MethodCaller;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.Prototype;

/**
 * Single owner of Kahlua/Lua runtime introspection ({@code MethodCaller}, {@code LuaJavaInvoker},
 * {@code KahluaThread} breakpoint maps, {@code MethodArguments.Pools}) and the inline Kahlua runtime
 * optimizations ({@code luaSkipEmpty}, {@code luaInternConstants}, {@code kahluaPoolDoublePut},
 * {@code bodyLocationOnce}, {@code luaListWalk}, {@code luaBreakpointSkip}, {@code kahluaTableAlloc},
 * {@code luaRequireIndex}, {@code luaCallInvoker}).
 */
public final class KahluaRuntime {
    private KahluaRuntime() {}

    // ---- single VarHandle bindings for Kahlua internals (shared by LuaFastCall, UiRetain, UiCensus, LuaPatches) ----

    private static final class Handles {
        static final VarHandle MC_METHOD = Game.field(MethodCaller.class, "method", Method.class);
        static final VarHandle MC_OWNER = Game.field(MethodCaller.class, "owner", Object.class);
        static final VarHandle MC_HAS_SELF = Game.field(MethodCaller.class, "hasSelf", boolean.class);

        static final VarHandle INV_CALLER = Game.field(LuaJavaInvoker.class, "caller", se.krka.kahlua.integration.expose.caller.Caller.class);
        static final VarHandle INV_HAS_VARARGS = Game.field(LuaJavaInvoker.class, "hasVarargs", boolean.class);
        static final VarHandle INV_NEEDS_RV = Game.field(LuaJavaInvoker.class, "needsReturnValues", boolean.class);
        static final VarHandle INV_MANAGER = Game.field(LuaJavaInvoker.class, "manager", KahluaConverterManager.class);
        static final VarHandle INV_PARAM_TYPES = Game.field(LuaJavaInvoker.class, "parameterTypes", Class[].class);
        static final VarHandle INV_CLAZZ = Game.field(LuaJavaInvoker.class, "clazz", Class.class);
        static final VarHandle INV_HAS_SELF = Game.field(LuaJavaInvoker.class, "hasSelf", boolean.class);

        static final VarHandle BP_MAP = Game.field(KahluaThread.class, "breakpointMap", java.util.HashMap.class);
        static final VarHandle BP_DATA_MAP = Game.field(KahluaThread.class, "breakpointDataMap", java.util.HashMap.class);
        static final VarHandle BP_READ_DATA_MAP = Game.field(KahluaThread.class, "breakpointReadDataMap", java.util.HashMap.class);

        static final VarHandle MA_POOLS = Game.staticField(MethodArguments.class, "Pools", ArrayList[].class);
    }

    static Method method(MethodCaller mc) { return Handles.MC_METHOD == null ? null : (Method) Handles.MC_METHOD.get(mc); }
    static Object owner(MethodCaller mc) { return Handles.MC_OWNER == null ? null : Handles.MC_OWNER.get(mc); }
    static boolean hasSelf(MethodCaller mc) { return Handles.MC_HAS_SELF == null || (boolean) Handles.MC_HAS_SELF.get(mc); }
    static boolean hasCallerHandles() { return Handles.MC_METHOD != null && Handles.MC_OWNER != null && Handles.MC_HAS_SELF != null; }

    static String methodName(Object caller) {
        Method m = method((MethodCaller) caller);
        return m == null ? "-" : m.getName();
    }

    static Object invokerCaller(LuaJavaInvoker inv) { return Handles.INV_CALLER.get(inv); }
    static boolean invokerHasVarargs(LuaJavaInvoker inv) { return (boolean) Handles.INV_HAS_VARARGS.get(inv); }
    static boolean invokerNeedsReturnValues(LuaJavaInvoker inv) { return (boolean) Handles.INV_NEEDS_RV.get(inv); }
    static KahluaConverterManager invokerManager(LuaJavaInvoker inv) { return (KahluaConverterManager) Handles.INV_MANAGER.get(inv); }
    static Class<?>[] invokerParameterTypes(LuaJavaInvoker inv) { return (Class<?>[]) Handles.INV_PARAM_TYPES.get(inv); }
    static Class<?> invokerClazz(LuaJavaInvoker inv) { return (Class<?>) Handles.INV_CLAZZ.get(inv); }
    static boolean invokerHasSelf(LuaJavaInvoker inv) { return (boolean) Handles.INV_HAS_SELF.get(inv); }

    // ---- luaSkipEmpty & luaInternConstants (folded from LuaFast) ----

    static final int EMPTY_RETURN = 0x0080001e;
    public static volatile boolean skipEmpty, internConstants;

    static void initFast() {
        skipEmpty = Settings.flag("luaSkipEmpty");
        internConstants = Settings.flag("luaInternConstants");
    }

    public static boolean isEmpty(Prototype p) { return p != null && p.code != null && p.code.length == 1 && p.code[0] == EMPTY_RETURN; }

    /** Interns every String constant in p and the prototypes nested in it. */
    public static void internConstants(Prototype p) {
        if (p == null) return;
        Object[] c = p.constants;
        if (c != null) for (int i = 0; i < c.length; i++) if (c[i] instanceof String s) c[i] = s.intern();
        if (p.prototypes != null) for (Prototype q : p.prototypes) internConstants(q);
    }

    // ---- kahluaPoolDoublePut ----

    public static final Guard poolGuard = new Guard("kahluaPoolDoublePut");

    @Guarded("poolGuard")
    static void initPoolPut() {
        poolGuard.arm();
    }

    /** True when m is already sitting in the game's own MethodArguments pool. */
    public static boolean isPooled(MethodArguments m) {
        if (m == null || Handles.MA_POOLS == null) return false;
        ArrayList<?>[] pools = (ArrayList<?>[]) Handles.MA_POOLS.get();
        if (pools == null) return false;
        Object[] params = m.getParams();
        int idx = params == null ? -1 : params.length;
        if (idx < 0 || idx >= pools.length) return false;
        return pools[idx].contains(m);
    }

    // ---- bodyLocationOnce ----

    public static final Guard bodyLocGuard = new Guard("bodyLocationOnce");

    @Guarded("bodyLocGuard")
    static void initBodyLoc() {
        bodyLocGuard.arm();
    }

    /** All item full names equippable by a body location, in the given order; null/blank gives an empty fresh table. */
    public static KahluaTable getAllItemsForBodyLocationOnce(String location, List<?> allItems) {
        KahluaTable result = zombie.Lua.LuaManager.platform.newTable();
        if (zombie.util.StringUtils.isNullOrWhitespace(location)) return result;
        int idx = 1;
        zombie.scripting.objects.ItemBodyLocation resolved = null;
        boolean haveResolved = false;
        for (int i = 0; i < allItems.size(); i++) {
            zombie.scripting.objects.Item item = (zombie.scripting.objects.Item) allItems.get(i);
            if (zombie.util.StringUtils.isNullOrWhitespace(item.getClothingItem())) continue;
            if (!haveResolved) {
                resolved = zombie.scripting.objects.ItemBodyLocation.get(
                    zombie.scripting.objects.ResourceLocation.of(location));
                haveResolved = true;
            }
            if (resolved != item.getBodyLocation() && resolved != item.canBeEquipped) continue;
            result.rawset(idx++, item.getFullName());
        }
        return result;
    }

    // ---- luaListWalk ----

    public static final Guard walkGuard = new Guard("luaListWalk");

    @Guarded("walkGuard")
    static void initWalk() {
        walkGuard.arm();
    }

    /** Same list and order as stock searchFolders; single Files.walkFileTree pass eliminates per-file Wine lstat/stat/toURI syscalls. */
    public static List<String> walkFolders(java.net.URI uri, java.io.File dir, List<String> out) throws Exception {
        if (BootDirs.guard.on && tableWalkFolders(uri, dir, out)) return out;
        java.nio.file.Path root = dir.toPath();
        java.nio.file.attribute.BasicFileAttributes rootAttr;
        try {
            rootAttr = java.nio.file.Files.readAttributes(root, java.nio.file.attribute.BasicFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        } catch (java.io.IOException e) {
            return out;
        }
        if (rootAttr.isSymbolicLink()) {
            zombie.Lua.LuaManager.searchFolders(uri, dir);
            return out;
        }
        if (!rootAttr.isDirectory()) {
            String abs = dir.getAbsolutePath();
            if (abs.toLowerCase(java.util.Locale.ENGLISH).endsWith(".lua")) {
                out.add(zombie.ZomboidFileSystem.instance.getRelativeFile(uri, abs).toLowerCase(java.util.Locale.ENGLISH));
            }
            return out;
        }
        java.nio.file.Files.walkFileTree(root, new java.nio.file.SimpleFileVisitor<>() {
            @Override public java.nio.file.FileVisitResult preVisitDirectory(java.nio.file.Path d, java.nio.file.attribute.BasicFileAttributes attrs) throws java.io.IOException {
                if (attrs.isSymbolicLink()) {
                    try { zombie.Lua.LuaManager.searchFolders(uri, d.toFile()); } catch (Exception e) { throw new java.io.IOException(e); }
                    return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                }
                return java.nio.file.FileVisitResult.CONTINUE;
            }
            @Override public java.nio.file.FileVisitResult visitFile(java.nio.file.Path f, java.nio.file.attribute.BasicFileAttributes attrs) throws java.io.IOException {
                if (attrs.isSymbolicLink()) {
                    try { zombie.Lua.LuaManager.searchFolders(uri, f.toFile()); } catch (Exception e) { throw new java.io.IOException(e); }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
                String name = f.getFileName() == null ? "" : f.getFileName().toString();
                if (name.length() > 4 && name.regionMatches(true, name.length() - 4, ".lua", 0, 4)) {
                    String abs = f.toAbsolutePath().toString();
                    String rel = zombie.ZomboidFileSystem.instance.getRelativeFile(uri, abs);
                    out.add(rel.toLowerCase(java.util.Locale.ENGLISH));
                }
                return java.nio.file.FileVisitResult.CONTINUE;
            }
            @Override public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path f, java.io.IOException exc) {
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
        return out;
    }

    /** bootDirCache only: the same list with no OS call; false (nothing added) when any node is not answered by the table. */
    @Guarded(value = "BootDirs.guard", orElse = "false")
    public static boolean tableWalkFolders(java.net.URI uri, java.io.File dir, List<String> out) {
        List<String> tmp = new ArrayList<>();
        if (!tableRec(uri, dir, tmp)) return false;
        out.addAll(tmp);
        return true;
    }

    private static boolean tableRec(java.net.URI uri, java.io.File f, List<String> out) {
        String abs = f.getAbsolutePath();
        int d = BootDirs.isDir(abs);
        if (d < 0) return false;
        if (d == 1) {
            String[] names = BootDirs.list(f);
            if (names == null) return false;
            for (String name : names) if (!tableRec(uri, new java.io.File(abs + java.io.File.separator + name), out)) return false;
        } else if (abs.toLowerCase().endsWith(".lua")) {
            out.add(zombie.ZomboidFileSystem.instance.getRelativeFile(uri, abs).toLowerCase(java.util.Locale.ENGLISH));
        }
        return true;
    }

    /** True when the path or an ancestor resolves elsewhere (junction chain keeps the game's code). */
    public static boolean walkTainted(java.io.File f) throws Exception {
        return !f.getCanonicalFile().getAbsolutePath().equals(f.getAbsolutePath());
    }

    // ---- luaBreakpointSkip (lock-free, zero-allocation VarHandle reads) ----

    public static final Guard bpGuard = new Guard("luaBreakpointSkip");

    @Guarded("bpGuard")
    static void initBp() {
        bpGuard.arm();
    }

    private static boolean mapEmpty(Object thread, VarHandle vh) {
        if (thread == null) return true;
        if (vh == null) return false;
        Map<?, ?> m = (Map<?, ?>) vh.get(thread);
        return m != null && m.isEmpty();
    }

    /** Lock-free, zero-allocation check for breakpointDataMap. */
    @Guarded(value = "bpGuard", orElse = "false")
    public static boolean bpDataEmpty(Object thread) {
        return bpGuard.on && mapEmpty(thread, Handles.BP_DATA_MAP);
    }

    /** Lock-free, zero-allocation check for breakpointReadDataMap. */
    @Guarded(value = "bpGuard", orElse = "false")
    public static boolean bpReadDataEmpty(Object thread) {
        return bpGuard.on && mapEmpty(thread, Handles.BP_READ_DATA_MAP);
    }

    /** Lock-free, zero-allocation check that all three breakpoint maps are empty. */
    @Guarded(value = "bpGuard", orElse = "false")
    public static boolean bpAllEmpty(Object thread) {
        return bpGuard.on && mapEmpty(thread, Handles.BP_MAP)
            && mapEmpty(thread, Handles.BP_DATA_MAP)
            && mapEmpty(thread, Handles.BP_READ_DATA_MAP);
    }

    /** Named-map check for tests and callers. */
    public static boolean mapsEmpty(Object thread, String[] names) {
        try {
            if (thread == null) return true;
            for (String n : names) {
                VarHandle vh = switch (n) {
                    case "breakpointMap" -> Handles.BP_MAP;
                    case "breakpointDataMap" -> Handles.BP_DATA_MAP;
                    case "breakpointReadDataMap" -> Handles.BP_READ_DATA_MAP;
                    default -> null;
                };
                if (!mapEmpty(thread, vh)) return false;
            }
            return true;
        } catch (Throwable t) {
            bpGuard.fail(t);
            return false;
        }
    }

    // ---- kahluaTableAlloc ----

    public static final Guard taGuard = new Guard("kahluaTableAlloc");

    @Guarded("taGuard")
    static void initTa() {
        taGuard.arm();
    }

    /** The pre-sized answer for the table constructor; iteration order stays the stock LinkedHashMap's. */
    public static KahluaTable newTablePresized() {
        return new KahluaTableImpl(CompactTables.guard.on ? new LuaTableMap() : new LinkedHashMap<>(32));
    }

    // ---- luaRequireIndex ----

    public static final Guard liGuard = new Guard("luaRequireIndex");

    @Guarded("liGuard")
    static void initLi() {
        liGuard.arm();
    }

    public static final class IndexList<E> extends ArrayList<E> {
        private HashSet<E> names;
        private int namesOf = -1;

        private void hash() {
            if (names != null && namesOf == size()) return;
            names = new HashSet<>(this);
            namesOf = size();
        }

        @Override public boolean contains(Object o) {
            if (o != null && !(o instanceof String)) return super.contains(o);   // null is asked too: a recipe without a meta recipe
            hash();
            return names.contains(o);
        }

        @Override public boolean add(E e) { namesOf = -1; return super.add(e); }
        @Override public void add(int i, E e) { namesOf = -1; super.add(i, e); }
        @Override public boolean addAll(Collection<? extends E> c) { namesOf = -1; return super.addAll(c); }
        @Override public boolean addAll(int i, Collection<? extends E> c) { namesOf = -1; return super.addAll(i, c); }
        @Override public boolean remove(Object o) { namesOf = -1; return super.remove(o); }
        @Override public E remove(int i) { namesOf = -1; return super.remove(i); }
        @Override public E set(int i, E e) { namesOf = -1; return super.set(i, e); }
        @Override public boolean removeAll(Collection<?> c) { namesOf = -1; return super.removeAll(c); }
        @Override public boolean retainAll(Collection<?> c) { namesOf = -1; return super.retainAll(c); }
        @Override public void replaceAll(UnaryOperator<E> op) { namesOf = -1; super.replaceAll(op); }
        @Override public void clear() { namesOf = -1; super.clear(); }
    }

    @Guarded(value = "liGuard", check = true)
    public static void swapLoadedIndex() {
        if (!(zombie.Lua.LuaManager.loaded instanceof IndexList)) {
            @SuppressWarnings("unchecked")
            IndexList<String> l = new IndexList<>();
            l.addAll((List<String>) zombie.Lua.LuaManager.loaded);
            zombie.Lua.LuaManager.loaded = l;
        }
    }

    // ---- luaCallInvoker ----

    public static final Guard invGuard = new Guard("luaCallInvoker");

    @Guarded("invGuard")
    static void initInv() {
        invGuard.arm();
    }

    static final ConcurrentHashMap<MethodCaller, long[]> invCounts = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<MethodCaller, Invoker> invokers = new ConcurrentHashMap<>();

    static final class Invoker {
        final MethodHandle h;
        final boolean hasRet;
        final boolean hasSelf;
        final Object owner;

        Invoker(MethodHandle h, boolean hasRet, boolean hasSelf, Object owner) {
            this.h = h;
            this.hasRet = hasRet;
            this.hasSelf = hasSelf;
            this.owner = owner;
        }

        Object apply(Object self, Object[] args) throws Throwable {
            return h.invoke(self, args);
        }
    }

    static Method methodOf(MethodCaller mc) {
        return method(mc);
    }

    static Invoker invokerOf(MethodCaller mc) throws Exception {
        Method m = method(mc);
        boolean stat = Modifier.isStatic(m.getModifiers());
        MethodHandle h = MethodHandles.lookup().unreflect(m);
        h = h.asFixedArity();
        h = h.asSpreader(Object[].class, m.getParameterTypes().length);
        boolean hs = hasSelf(mc);
        Object own = hs ? null : owner(mc);
        if (!stat) {
            h = h.asType(MethodType.methodType(Object.class, Object.class, Object[].class));
        } else {
            h = MethodHandles.dropArguments(h, 0, Object.class);
            h = h.asType(MethodType.methodType(Object.class, Object.class, Object[].class));
        }
        return new Invoker(h, !m.getReturnType().equals(void.class), hs, own);
    }

    /** The log the stock MethodCaller.call does for a thrown Java method (swallowed the same way). */
    static void logCallerError(Throwable t) {
        try {
            zombie.ui.UIManager.defaultthread.doStacktraceProper();
            zombie.ui.UIManager.defaultthread.debugException(t);
            zombie.core.logger.ExceptionLogger.logException(t);
        } catch (Throwable t2) {
            try {
                zombie.core.logger.ExceptionLogger.logException(t);
            } catch (Throwable ignored) {
            }
        }
    }

    @Guarded(value = "invGuard", orElse = "false")
    public static boolean callThrough(MethodCaller mc, Object self, ReturnValues rv, Object[] args) {
        if (!invGuard.on || args == null) return false;
        Invoker inv = invokers.get(mc);
        if (inv == null) {
            long[] c = invCounts.computeIfAbsent(mc, k -> new long[1]);
            if (++c[0] < 64) return false;
            try {
                inv = invokerOf(mc);
                invokers.put(mc, inv);
            } catch (Throwable t) {
                invGuard.fail(t);
                c[0] = 0;
                return false;
            }
        }
        Object recv = inv.hasSelf ? self : inv.owner;
        Object r;
        try {
            r = inv.apply(recv, args);
        } catch (Throwable t) {
            logCallerError(t);
            return true;
        }
        if (inv.hasRet) rv.push(r);
        return true;
    }
}
