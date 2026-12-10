package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/** G11: model distance guard (Low preset keeps packs nearby) and per-pack toggles from a properties file. Held: -Dpzbutter.vp.ringGuard=true / -Dpzbutter.vp.packToggles=true. Thread: game. */
public final class VpPackChoice {
    private VpPackChoice() {}

    public static final AddonGate ringGate = Addons.vpGap("ringGuard");
    public static final AddonGate toggleGate = Addons.vpGap("packToggles");

    private static final String FILE = "pzbutter/vp-packs.properties";

    // ---- pure rules: no Viewpoint types

    /** The ring to use: -1 means packs off (gather nothing), 0 means Viewpoint's own value. */
    static int ring(int viewpointRing, boolean voxelOn, boolean packsOn, boolean packsExist, int gpuTier, boolean heavy) {
        if (!voxelOn || !packsOn) return -1;
        if (viewpointRing <= 0 && packsExist) viewpointRing = 2 + Math.max(0, Math.min(4, gpuTier));
        if (heavy && viewpointRing > 2) viewpointRing--;
        return viewpointRing;
    }

    static Set<String> parse(String disabledPacks) {
        Set<String> out = new LinkedHashSet<>();
        if (disabledPacks != null) {
            for (String s : disabledPacks.split("\\|\\|")) {
                s = s.trim();
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    static String key(String modId, String packId) { return modId + "/" + packId; }

    static boolean disabled(Set<String> off, String modId, String packId) {
        return off.contains(key(modId, "*")) || off.contains(key(modId, packId));
    }

    // ---- bound Viewpoint members

    private static java.lang.invoke.MethodHandle vanilla, toggleGet, any, rebind, retire, ownersOf, getCacheDir;
    private static VarHandle packsField, modIdField, idField, instanceField, modelPacksToggle;
    private static volatile Object toggleRef;
    private static volatile File cacheDir;
    private static volatile Set<String> OFF = Set.of();
    private static volatile long lastMtime;
    private static volatile long nextCheckMs;

    /** Resolves every Viewpoint member this unit touches. Called on the first hook call and by VpViewpointJarTest. */
    public static void bind() throws ReflectiveOperationException {
        var pl = MethodHandles.publicLookup();
        Class<?> graphics = AddonGate.cls("viewpoint.platform.Graphics");
        vanilla = pl.findStatic(graphics, "vanilla", MethodType.methodType(boolean.class));
        Class<?> toggle = AddonGate.cls("viewpoint.platform.LiveSettings$Toggle");
        toggleGet = pl.findVirtual(toggle, "get", MethodType.methodType(boolean.class));
        modelPacksToggle = AddonGate.staticField(graphics, "MODEL_PACKS", toggle);
        Class<?> mp = AddonGate.cls("viewpoint.packs.ModelPacks");
        any = pl.findStatic(mp, "any", MethodType.methodType(boolean.class));
        var mpl = MethodHandles.privateLookupIn(mp, MethodHandles.lookup());
        rebind = mpl.findStatic(mp, "rebind", MethodType.methodType(void.class));
        packsField = mpl.findStaticVarHandle(mp, "packs", ArrayList.class);
        Class<?> pack = AddonGate.cls("viewpoint.packs.ModelPacks$Pack");
        var plk = MethodHandles.privateLookupIn(pack, MethodHandles.lookup());
        modIdField = plk.findVarHandle(pack, "modId", String.class);
        idField = plk.findVarHandle(pack, "id", String.class);
        Class<?> pm = AddonGate.cls("viewpoint.render.PackModels");
        retire = pl.findStatic(pm, "retire", MethodType.methodType(void.class, int.class));
        Class<?> owners = AddonGate.cls("viewpoint.platform.Owners");
        ownersOf = pl.findStatic(owners, "of", MethodType.methodType(int.class, String.class));
        Class<?> zfs = AddonGate.cls("zombie.ZomboidFileSystem");
        var zl = MethodHandles.privateLookupIn(zfs, MethodHandles.lookup());
        instanceField = zl.findStaticVarHandle(zfs, "instance", zfs);
        getCacheDir = pl.findVirtual(zfs, "getCacheDir", MethodType.methodType(String.class));
        readState();
    }

    /** <cacheDir>/pzbutter/vp-packs.properties; missing pieces degrade to an empty disable list (log line still lists keys). */
    private static void readState() {
        try {
            Object zfs = instanceField.get();
            if (zfs == null) return;
            cacheDir = new File((String) getCacheDir.invoke(zfs));
            File f = file();
            if (f != null && f.isFile()) {
                Properties p = new Properties();
                try (FileInputStream in = new FileInputStream(f)) { p.load(in); }
                OFF = parse(p.getProperty("disabledPacks"));
                lastMtime = f.lastModified();
            }
        }
        catch (Throwable ignored) { cacheDir = null; }
    }

    private static File file() {
        File d = cacheDir;
        return d == null ? null : new File(d, FILE);
    }

    /** true while Viewpoint draws its vanilla (flat, model-less) look. */
    private static boolean inVanilla() {
        try { return (boolean) vanilla.invokeExact(); }
        catch (Throwable t) { return true; }
    }

    private static boolean packsOn() {
        try {
            if (toggleRef == null) toggleRef = modelPacksToggle.get();
            return (boolean) toggleGet.invoke(toggleRef);
        }
        catch (Throwable t) { return false; }
    }

    // ---- hook side

    /** ModelPacks.ring() exit: the distance guard, plus the packToggles file tick. */
    public static int onRing(int ret) {
        if (ringGate.on) {
            try {
                ret = ring(ret, !inVanilla(), packsOn(), (boolean) any.invokeExact(), VpTiers.gpu(), VpLadders.heavy());
            }
            catch (Throwable t) { ringGate.fail(t); }
        }
        if (toggleGate.on) {
            try { tick(System.currentTimeMillis()); }
            catch (Throwable t) { toggleGate.fail(t); }
        }
        return ret;
    }

    /** File mtime every 2 s; a change re-parses and rebinds (the rebind hook retires and logs). */
    private static void tick(long nowMs) throws Throwable {
        if (nowMs < nextCheckMs) return;
        nextCheckMs = nowMs + 2000;
        File f = file();
        if (f == null || !f.isFile()) return;
        long m = f.lastModified();
        if (m == lastMtime) return;
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) { p.load(in); }
        Set<String> off = parse(p.getProperty("disabledPacks"));
        lastMtime = m;
        if (off.equals(OFF)) return;
        OFF = off;
        rebind.invokeExact();
    }

    /** PackGather.object/part enter: skip when voxel models are off (vanilla mode draws no 3D models). */
    public static boolean skipGather() {
        if (!ringGate.on) return false;
        try { return inVanilla(); }
        catch (Throwable t) { return false; }
    }

    /** ModelPacks.put enter: skip a pack the player disabled. */
    public static boolean skipPut(Object pack) {
        if (!toggleGate.on || pack == null) return false;
        try { return disabled(OFF, (String) modIdField.get(pack), (String) idField.get(pack)); }
        catch (Throwable t) { toggleGate.fail(t); return false; }
    }

    /** ModelPacks.rebind exit: retire models of disabled mods, then one key list line for the properties file. */
    public static void afterRebind() {
        if (!toggleGate.on) return;
        try {
            Object packs = packsField.get();
            List<String> keys = new ArrayList<>();
            for (Object pack : (Iterable<?>) packs) {
                String modId = (String) modIdField.get(pack);
                String id = (String) idField.get(pack);
                keys.add(key(modId, id));
                if (disabled(OFF, modId, id)) retire.invokeExact((int) ownersOf.invokeExact(modId));
            }
            System.out.println("[PZ Butter Viewpoint] packToggles keys: " + String.join(", ", keys) + " (set key disabledPacks in " + (file() == null ? FILE : file().getPath()) + ")");
        }
        catch (Throwable t) { toggleGate.fail(t); }
    }
}
