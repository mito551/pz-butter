package pzbutter;

import java.lang.reflect.Field;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * lugliCoord (Plan 41): with Lugli Optimizations or Lugli Fast Loading installed, each part both
 * mods have runs on the faster side only. premain writes Lugli's switch properties; main (from
 * ModCompat.init, before any feature init reads its key) forces our keys. Both are no-ops when no
 * Lugli jar is found or the game revision is not 42.22. Table rows whose verdict is still open
 * carry a provisional winner (bench/game-run tasks settle it).
 */
final class LugliCoord {
    private LugliCoord() {}

    enum Side { PZB, LUGLI, KEEP, OFF }

    record Row(String mod, String lugliProp, String offValue, String lugliField, List<String> ourKeys, Side winner, String cluster) {}

    static final String OPT_MARKER = "lugli/optimizations/Main.class";
    static final String FL_MARKER = "lugli/fastloading/Main.class";

    private static List<String> clusterP() {
        return List.of("fileThreads", "fileInflight", "textureBufferMb", "demandPrio", "vehicleWarm", "bootPump");
    }

    private static List<String> clusterW() {
        return List.of("modScanWalk", "modReadAhead", "luaListWalk");
    }

    /** One row per switched Lugli part; OFF rows (chunklua, logo) only write, never force. */
    static final List<Row> TABLE = List.of(
        new Row("opt", "lugli.opt.windgate", "off", "lugli.optimizations.WindGate.ENABLED", List.of("windGate"), Side.LUGLI, "windgate"),
        new Row("opt", "lugli.opt.roomindex", "off", "lugli.optimizations.RoomSquareIndex.ENABLED", List.of("roomSquareIndex"), Side.PZB, ""),
        new Row("opt", "lugli.opt.zextents", "off", "lugli.optimizations.ZExtents.ENABLED", List.of("chunkZExtentsFast"), Side.PZB, ""),
        new Row("opt", "lugli.opt.chunklua", "off", "lugli.optimizations.ChunkLuaSpread.ENABLED", List.of(), Side.OFF, ""),
        new Row("fl", "fastloading.assets", "off", "lugli.fastloading.AssetThrottle.ON", clusterP(), Side.LUGLI, "P"),
        new Row("fl", "fastloading.assetcap", "off", "lugli.fastloading.AssetCap.ON", clusterP(), Side.LUGLI, "P"),
        new Row("fl", "fastloading.assetcapload", "off", "lugli.fastloading.AssetCap.LOAD_SCOPE", clusterP(), Side.LUGLI, "P"),
        new Row("fl", "fastloading.demandprio", "off", "lugli.fastloading.DemandPriority.ON", clusterP(), Side.LUGLI, "P"),
        new Row("fl", "fastloading.vehtex", "off", "lugli.fastloading.VehicleTextureWarm.ON", clusterP(), Side.LUGLI, "P"),
        new Row("fl", "fastloading.modwalk", "off", "lugli.fastloading.ModWalkPrefetch.ON", clusterW(), Side.LUGLI, "W"),
        new Row("fl", "fastloading.luascan", "off", "lugli.fastloading.LuaScan.ON", clusterW(), Side.LUGLI, "W"),
        new Row("fl", "fastloading.modinfo", "off", "lugli.fastloading.ModInfoPrefetch.ON", List.of("modInfoPrefetch"), Side.LUGLI, ""),
        new Row("fl", "fastloading.progress", "off", "lugli.fastloading.BootProgress.ON", List.of(BootScreen.COMPAT), Side.PZB, ""),
        new Row("fl", "fastloading.logo", "keep", "lugli.fastloading.LogoSkip.KEEP", List.of("logoSkip"), Side.OFF, ""),
        new Row("fl", "fastloading.dxtprep", "off", "lugli.fastloading.DxtPrep.ON",
            List.of("texCompress", "texCompressGpu", "texCompressDiskCache"), Side.LUGLI, ""), // C-368: R-266 S6, handing it to ours cost ~60 s of world load (ours encoded 4 textures, the driver compressed the rest)
        new Row("fl", "fastloading.pixelprep", "off", "lugli.fastloading.PixelPrep.ON", List.of("mipmapArrays"), Side.LUGLI, ""),
        new Row("fl", "fastloading.paeth", "off", "lugli.fastloading.PngPaeth.ON", List.of("pngPaethFast"), Side.LUGLI, "paeth"), // B1: Lugli 28-57% faster both rounds (bench logs b1_paeth_r1/r2)
        new Row("fl", "fastloading.parse", "off", "lugli.fastloading.ScriptParse.ON", List.of("scriptParserFast"), Side.PZB, "parse"),
        new Row("fl", "fastloading.luaindex", "off", "lugli.fastloading.LuaLoadedIndex.ON", List.of("luaRequireIndex"), Side.PZB, ""),
        new Row("fl", "fastloading.luamatch", "off", "lugli.fastloading.LuaMatch.ON", List.of("luaStringPool"), Side.PZB, ""),
        new Row("fl", "fastloading.finditem", "off", "lugli.fastloading.ItemLookup.ON", List.of("findItemOnce"), Side.PZB, ""),
        new Row("fl", "fastloading.querycache", "off", "lugli.fastloading.QueryCache.ON", List.of("queryCache"), Side.PZB, ""),
        new Row("fl", "fastloading.shadercache", "off", "lugli.fastloading.ShaderCache.ON", List.of("shaderCache"), Side.PZB, ""),
        new Row("fl", "fastloading.tilejit", "off", "lugli.fastloading.TileJit.ON", List.of("tileJit"), Side.PZB, ""),
        new Row("fl", "fastloading.tilegeom", "off", "lugli.fastloading.TileGeometryPrefetch.ON", List.of("tileGeoPrefetch"), Side.PZB, ""),
        new Row("fl", "fastloading.metaindex", "off", "lugli.fastloading.MetaGridIndex.ON", List.of("skipIdChecks"), Side.PZB, ""),
        new Row("fl", "fastloading.vehiclezones", "off", "lugli.fastloading.VehicleZoneDedup.ON", List.of("loaderCpuFixes"), Side.PZB, ""));

    private static final Set<String> NUMERIC = Set.of("fileThreads", "fileInflight", "textureBufferMb");

    /** memoized detected set; package-visible test seam (LugliCoordTest swaps it) */
    static volatile Set<String> installedMemo;

    /** what premain actually wrote, for main's log line (recomputed when premain did not run) */
    private static volatile Map<String, String> premainDone;

    static boolean coordOn() {
        return Settings.enabled && Settings.flag("lugliCoord");
    }

    static void premain() {
        try {
            if (!coordOn()) { Log.say(Log.PREFIX + "lugliCoord: off"); return; }
            Set<String> inst = installedMemo != null ? installedMemo : installed();   // memo: a test seam (null at a real premain)
            installedMemo = inst;
            if (inst.isEmpty()) { Log.say(Log.PREFIX + "lugliCoord: no Lugli mod detected"); return; }
            String rev = Preload.gameVersion();
            if (!Preload.coordVersion(rev)) { Log.say(Log.PREFIX + "lugliCoord: game version " + rev + " is not 42.22 or 42.23, skipping"); return; }
            Map<String, Side> override = overrides();
            Map<String, String> writes = premainWrites(inst, LugliCoord::ourKeyOn, override);
            for (Map.Entry<String, String> e : writes.entrySet()) System.setProperty(e.getKey(), e.getValue());
            Settings.force(bootYield(inst, override)); // the patch scan runs before main
            Settings.force(mainForces(inst, LugliCoord::ourKeyOn, field -> false, override));   // R-295: Lugli's rows before any rewrite; ours wait for main (Lugli's switch is read there)
            premainDone = writes;
            Log.say(Log.PREFIX + "lugliCoord: " + join(inst) + "; Lugli parts off: " + join(writes.keySet()));
        } catch (Throwable t) {
            Log.say(Log.PREFIX + "lugliCoord premain failed: " + t);
        }
    }

    static void main() {
        try {
            if (!coordOn()) { Log.say(Log.PREFIX + "lugliCoord: off"); return; }
            Set<String> inst = enabled();
            if (inst.isEmpty()) { Log.say(Log.PREFIX + "lugliCoord: no Lugli mod loaded"); return; }
            String rev = Preload.gameVersion();
            if (!Preload.coordVersion(rev)) { Log.say(Log.PREFIX + "lugliCoord: game version " + rev + " is not 42.22 or 42.23, skipping"); return; }
            Map<String, Side> override = overrides();
            Set<String> off = mainForces(inst, LugliCoord::ourKeyOn, LugliCoord::partOn, override);
            if (bootChoice().equals("off")) off.add(BootScreen.COMPAT); // both off: our screen yields too
            off.addAll(bootYield(inst, override));
            Settings.force(off);
            Map<String, String> writes = premainDone != null ? premainDone : premainWrites(inst, LugliCoord::ourKeyOn, override);
            Log.say(Log.PREFIX + "lugliCoord: " + join(inst) + "; Lugli parts off: " + join(writes.keySet()) + "; ours off: " + join(off));
        } catch (Throwable t) {
            Log.say(Log.PREFIX + "lugliCoord main failed: " + t);
        }
    }

    /**
     * C-243: with Lugli Fast Loading loaded, PZ Butter's {@code loadParallel} unit answers stock BY DEFAULT. R-254e (S2, full list, jar a9123329,
     * 1 warm-up + 2 rounds): total boot lugli 81.5 s, with PZ Butter 100.5 s (+23.4 %), with loadParallel off 87.5 s (+7.4 %); Lua load phase 14.2 /
     * 27.1 / 16.1 s and Lugli's directory walk back at its own level, while every other single unit off (cache, parsers, launch) left it at 27-30 s.
     * `devLugliSide=boot=pzb` keeps the unit (the A/B arm); `boot=lugli` is the old whole-group seam (every BOOT key). The boot screen modes keep their own row.
     */
    static Set<String> bootYield(Set<String> installed, Map<String, Side> override) {
        Set<String> out = new TreeSet<>();
        Side side = override.get("boot");
        if (!installed.contains("fl") || side == Side.PZB) return out;
        for (Keys.Key k : Keys.BY_NAME.values()) {
            if (k.group() != Keys.Group.BOOT || k.name().equals("bootScreen") || k.name().equals("bootScreens")) continue;
            if (side == Side.LUGLI || k.unit() == Unit.LOAD_PARALLEL) out.add(k.name());
        }
        return out;
    }

    /** PZB side: write Lugli's off value when at least one of our keys runs; OFF rows always write. */
    static Map<String, String> premainWrites(Set<String> installed, Predicate<String> ourKeyOn, Map<String, Side> override) {
        Map<String, String> out = new TreeMap<>();
        for (Row r : TABLE) {
            if (!installed.contains(r.mod())) continue;
            Side side = side(r, override);
            if (side == Side.LUGLI || side == Side.KEEP) continue;
            if (side == Side.PZB) {
                boolean on = false;
                for (String k : r.ourKeys()) if (ourKeyOn.test(k)) { on = true; break; }
                if (!on) continue;
            }
            out.put(r.lugliProp(), r.offValue());
        }
        return out;
    }

    /** LUGLI rows force their keys; PZB rows whose Lugli part is still on (late switch or unreadable) yield. */
    static Set<String> mainForces(Set<String> installed, Predicate<String> ourKeyOn,
            Function<String, Boolean> lugliPartOn, Map<String, Side> override) {
        Set<String> out = new TreeSet<>();
        for (Row r : TABLE) {
            if (!installed.contains(r.mod())) continue;
            Side side = side(r, override);
            if (side == Side.LUGLI) {
                out.addAll(r.ourKeys());
            } else if (side == Side.PZB) {
                Boolean on = lugliPartOn.apply(r.lugliField());
                if (on == null || on.booleanValue()) out.addAll(r.ourKeys());
            }
        }
        return out;
    }

    /** override by cluster id (P, W, windgate, paeth, parse) or part name (progress), else the table's winner */
    private static Side side(Row r, Map<String, Side> override) {
        Side s = override.get(r.cluster());
        if (s == null) s = override.get(part(r.lugliProp()));
        return s != null ? s : r.winner();
    }

    static String part(String prop) {
        return prop.substring(prop.lastIndexOf('.') + 1);
    }

    /** devLugliSide pairs first (test arms), then the bootScreen choice for the progress row */
    private static Map<String, Side> overrides() {
        Map<String, Side> out = new HashMap<>();
        String dev = Settings.raw("devLugliSide");
        if (dev != null) {
            for (String pair : dev.split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                Side s = switch (pair.substring(eq + 1).trim().toLowerCase(Locale.ROOT)) {
                    case "pzb" -> Side.PZB;
                    case "lugli" -> Side.LUGLI;
                    default -> null;
                };
                if (s != null) out.put(pair.substring(0, eq).trim(), s);
            }
        }
        String boot = bootChoice();
        if (boot.equals("lugli")) out.put("progress", Side.LUGLI);
        else if (boot.equals("off")) out.put("progress", Side.OFF);
        return out;
    }

    /**
     * Lugli reads BootProgress.ON once, when its class loads, at the game's first loading text: before our premain runs. A property written at
     * premain is too late and its screen then draws the whole boot. So the off value also goes to the launcher JSON (-D at JVM start) for the next launch.
     */
    static List<String> jsonFlags(boolean flInstalled, String choice, boolean screenOn) {
        boolean yield = choice.equals("off") || (choice.equals("butter") && screenOn);
        return flInstalled && yield ? List.of("-Dfastloading.progress=off") : List.of();
    }

    static JvmJson.Edit edit() {
        boolean coord = coordOn(), rev = Preload.coordVersion(Preload.gameVersion());   // gameRevision() is a git hash
        boolean fl = coord && rev && installed().contains("fl");
        String choice = bootChoice();
        boolean screen = Settings.flag("bootScreens");
        List<String> add = coord && rev ? jsonFlags(fl, choice, screen) : List.of();
        Log.say(Log.PREFIX + "lugliCoord: launcher boot-screen flag " + (add.isEmpty() ? "not written" : "written")
            + " (coord " + coord + ", 42.22 " + rev + ", Lugli FL " + fl + ", bootScreen " + choice + ", bootScreens " + screen + ")");
        return new JvmJson.Edit("lugliboot", add, v -> v.startsWith("-Dfastloading.progress="));
    }

    /** bootScreen is a custom-word MODE key: read raw, unknown or absent answers the default butter */
    static String bootChoice() {
        String v = Settings.raw("bootScreen");
        if (v == null) return "butter";
        v = v.trim().toLowerCase(Locale.ROOT);
        return v.equals("lugli") || v.equals("off") ? v : "butter";
    }

    static boolean ourKeyOn(String key) {
        if (key.equals(BootScreen.COMPAT)) return !Settings.forced(key);
        if (NUMERIC.contains(key)) return Settings.num(key) != 0;
        return Settings.flag(key);
    }

    /** Reads Lugli's switch field (its jar is on the system classloader); null = unreadable, yield. */
    static Boolean partOn(String field) {
        try {
            int dot = field.lastIndexOf('.');
            Class<?> c = Class.forName(field.substring(0, dot), false, LugliCoord.class.getClassLoader());
            Field f = c.getDeclaredField(field.substring(dot + 1));
            f.setAccessible(true);
            return (Boolean) f.get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** bootScreen row filter for the options page: the setting shows only while Lugli FL is installed/subscribed */
    static boolean flInstalled() {
        Set<String> s = installedMemo;
        if (s == null) { s = installed(); installedMemo = s; }
        return s.contains("fl");
    }

    /** subscribed-or-enabled Lugli parts: marker scan over the Workshop copies of both mods (F3) */
    static Set<String> installed() {
        Set<String> out = new TreeSet<>();
        for (Path jar : workshopJars()) {
            if (ModCompat.jarHas(jar, OPT_MARKER)) out.add("opt");
            if (ModCompat.jarHas(jar, FL_MARKER)) out.add("fl");
        }
        return out;
    }

    /** parts among the jars the game actually loaded; without a ZB jar list fall back to the detected floor */
    private static Set<String> enabled() {
        List<java.nio.file.Path> jars = ModCompat.jarList();
        if (jars == null) return installedMemo == null ? Set.of() : installedMemo;
        Set<String> out = new TreeSet<>();
        for (Path jar : jars) {
            if (ModCompat.jarHas(jar, OPT_MARKER)) out.add("opt");
            if (ModCompat.jarHas(jar, FL_MARKER)) out.add("fl");
        }
        return out;
    }

    /**
     * Jar files of both Lugli mods under the Workshop tree. Over-detection is harmless (writes are
     * inert without Lugli); under-detection is caught at main by the loaded-jar scan (any version dir).
     */
    private static List<Path> workshopJars() {
        List<Path> out = new ArrayList<>();
        Path root = workshopRoot();
        for (String id : new String[] {"3790863696", "3787104045"}) {
            Path mods = root.resolve(id).resolve("mods");
            try (DirectoryStream<Path> list = Files.newDirectoryStream(mods)) {
                for (Path mod : list) {
                    try (DirectoryStream<Path> jars = Files.newDirectoryStream(mod.resolve("42.20").resolve("media").resolve("java").resolve("client"), "*.jar")) {
                        for (Path jar : jars) out.add(jar);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static Path workshopRoot() {
        return workshopRoot(ModCompat.ownJar(), System.getProperty("user.dir", ""), System.getProperty("user.home", ""));
    }

    /**
     * content/108600 above our own jar; else the one in the game's Steam library (user.dir is steamapps/common/ProjectZomboid:
     * PZ Butter under Zomboid/mods, and under Proton user.home is C:\\users\\steamuser, R-294); else the default Linux location.
     */
    static Path workshopRoot(Path own, String userDir, String userHome) {
        if (own != null) {
            for (Path p = own.getParent(); p != null; p = p.getParent()) {
                if (p.getFileName() != null && p.getFileName().toString().equals("108600")
                        && p.getParent() != null && p.getParent().getFileName() != null
                        && p.getParent().getFileName().toString().equals("content")) {
                    return p;
                }
            }
        }
        try {
            Path steamapps = Path.of(userDir).toAbsolutePath().getParent().getParent();
            Path ws = steamapps.resolve("workshop").resolve("content").resolve("108600");
            if (steamapps.getFileName() != null && steamapps.getFileName().toString().equalsIgnoreCase("steamapps") && Files.isDirectory(ws)) return ws;
        } catch (Throwable ignored) {
        }
        return Path.of(userHome, ".local", "share", "Steam", "steamapps", "workshop", "content", "108600");
    }

    private static String join(Collection<String> xs) {
        return String.join(",", xs);
    }
}
