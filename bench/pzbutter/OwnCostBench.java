package pzbutter;

import java.io.StringReader;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.GameTime;
import zombie.Lua.LuaManager;
import zombie.characters.BodyDamage.BodyDamage;
import zombie.characters.CharacterStat;
import zombie.characters.IsoPlayer;
import zombie.characters.Stats;
import zombie.characters.traits.CharacterTraits;
import zombie.scripting.objects.CharacterTrait;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.VehicleParts;

/**
 * Own cost of a target mod's per-update handlers, in the game's Lua engine, with the installed mod's files and real (bare)
 * game objects. Arms: original (no patch), shipped (the patch before this branch), new. Two parts per target:
 *   replay  the same seeded random events on every arm; the traces of all stats and saved tables must be equal
 *   time    median ns per update when nothing happens, and with something happening every 50th update
 * Usage: ./bench.sh . owncost [gs|etw|etwcrowd|etwguard|damn|skully|smb|xeg|ping ...]   env SEED=n repeats a replay
 */
public final class OwnCostBench {
    static final Path REPO = Path.of(System.getProperty("repo", "."));
    static final Path WORKSHOP = Path.of(System.getProperty("workshop"));
    static final String[] ARMS = { "original", "shipped", "new" };

    static final sun.misc.Unsafe U;
    static {
        try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (sun.misc.Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    @SuppressWarnings("deprecation")
    static void set(Object o, String name, Object v) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            Field f;
            try { f = c.getDeclaredField(name); } catch (NoSuchFieldException e) { continue; }
            long at = U.objectFieldOffset(f);
            if (f.getType() == float.class) U.putFloat(o, at, (Float) v);
            else if (f.getType() == int.class) U.putInt(o, at, (Integer) v);
            else if (f.getType() == boolean.class) U.putBoolean(o, at, (Boolean) v);
            else U.putObject(o, at, v);
            return;
        }
        throw new NoSuchFieldException(name);
    }

    // ---- one Lua world ----

    static final TreeMap<String, Path> files = new TreeMap<>();
    static final java.util.Map<String, Object> required = new java.util.HashMap<>();

    static void index(Path root) throws Exception {
        try (var s = Files.walk(root)) {
            s.filter(p -> p.toString().endsWith(".lua")).forEach(p -> {
                String rel = root.relativize(p).toString().replace('\\', '/');
                rel = rel.substring(rel.indexOf('/') + 1, rel.length() - 4);   // without client|server|shared
                files.put(rel, p);
            });
        }
    }

    static Object[] call(Object fn, Object... args) {
        Object[] r = LuaManager.caller.pcall(LuaManager.thread, fn, args);
        if (!Boolean.TRUE.equals(r[0])) throw new RuntimeException("Lua: " + Arrays.toString(r));
        return r;
    }

    static Object[] lua(String text, Object... args) throws Exception {
        return call(LuaCompiler.loadstring(text, "bench", LuaManager.env), args);
    }

    static Object run(Path p) throws Exception {
        String text = Files.readString(p).replace("\r", "");
        Object[] r = call(load(text, p));
        return r.length > 1 ? r[1] : null;
    }

    /** Compiled as coming from that file, which is what getFilenameOfClosure answers. */
    static Object load(String text, Path p) throws Exception {
        String name = p.toString().replace('\\', '/');
        return LuaCompiler.loadis(new StringReader(text), name, LuaManager.env, new se.krka.kahlua.vm.ChunkOrigin(p.getFileName().toString(), name, "bench"));
    }

    /** LuaManager.init with the few classes these handlers touch: exposing all of them needs a running game. */
    static void lightInit() throws Exception {
        LuaManager.platform = new se.krka.kahlua.j2se.J2SEPlatform();
        LuaManager.env = LuaManager.platform.newEnvironment();
        var converters = new se.krka.kahlua.converter.KahluaConverterManager();
        LuaManager.converterManager = converters;
        LuaManager.thread = new se.krka.kahlua.vm.KahluaThread(LuaManager.platform, LuaManager.env);
        LuaManager.thread.debugOwnerThread = Thread.currentThread();
        zombie.ui.UIManager.defaultthread = LuaManager.thread;
        LuaManager.caller = new se.krka.kahlua.integration.LuaCaller(converters);
        zombie.Lua.KahluaNumberConverter.install(converters);
        LuaManager.exposer = new LuaManager.Exposer(converters, LuaManager.platform, LuaManager.env);
        Class<?>[] used = { IsoPlayer.class, Stats.class, CharacterStat.class, CharacterTrait.class, BodyDamage.class, zombie.characters.BodyDamage.BodyPart.class,
            zombie.characters.BodyDamage.BodyPartType.class, ArrayList.class, BaseVehicle.class, VehiclePart.class, zombie.inventory.types.Moveable.class,
            zombie.characters.IsoZombie.class, zombie.iso.IsoCell.class, zombie.iso.IsoGridSquare.class, GameTime.class, zombie.scripting.objects.MoodleType.class, zombie.characters.Moodles.Moodles.class, java.util.Calendar.class, java.util.GregorianCalendar.class, zombie.core.math.PZMath.class, zombie.WorldSoundManager.class };
        for (Class<?> c : used) LuaManager.exposer.setExposed(c);
        for (Class<?> c : used) LuaManager.exposer.exposeLikeJavaRecursively(c, LuaManager.env);
        LuaManager.env.rawset("getGameTime", (JavaFunction) (f, n) -> { f.push(GameTime.instance); return 1; });
        LuaManager.env.rawset("getTimestampMs", (JavaFunction) (f, n) -> { f.push(Double.valueOf(System.currentTimeMillis())); return 1; });
        LuaManager.env.rawset("getWorldSoundManager", (JavaFunction) (f, n) -> { f.push(zombie.WorldSoundManager.instance); return 1; });
        LuaManager.env.rawset("getOnlinePlayers", (JavaFunction) (f, n) -> { f.push(new ArrayList<IsoPlayer>()); return 1; });   // single player
        LuaManager.env.rawset("getPlayer", (JavaFunction) (f, n) -> { f.push(IsoPlayer.getInstance()); return 1; });
        LuaManager.env.rawset("instanceof", (JavaFunction) (f, n) -> {
            Object o = f.get(0);
            boolean is = false;
            for (Class<?> c = o == null ? null : o.getClass(); c != null; c = c.getSuperclass()) is |= c.getSimpleName().equals(f.get(1));
            f.push(is);
            return 1;
        });
    }

    static void world() throws Exception {
        lightInit();
        files.clear();
        required.clear();
        LuaManager.env.rawset("require", (JavaFunction) (f, n) -> {
            String name = (String) f.get(0);
            if (!required.containsKey(name)) {
                Path p = files.get(name);
                if (p == null) throw new RuntimeException("require: no file for " + name);
                required.put(name, Boolean.TRUE);
                try { required.put(name, run(p)); } catch (RuntimeException e) { throw e; } catch (Exception e) { throw new RuntimeException(e); }
            }
            f.push(required.get(name));
            return 1;
        });
        // handlers by event and file, with the parts of PZ Butter's shared Lua the patches use
        lua("""
            print = function() end
            H = {}
            Events = setmetatable({}, { __index = function(t, name)
                local list = {}
                H[name] = list
                t[name] = {
                    Add = function(fn) list[#list + 1] = fn end,
                    Remove = function(fn) for i = #list, 1, -1 do if list[i] == fn then table.remove(list, i) end end end }
                return t[name]
            end })
            function fire(name, a, b) local list = H[name] or {} for i = 1, #list do list[i](a, b) end end
            isClient, isServer = function() return false end, function() return false end
            local function file(fn) return getFilenameOfClosure(fn):gsub("\\\\", "/"):lower() end
            PZButter = { smooth = { gradualstress = true, damnlib = true, smbqol = true },
                setting = function() return true end,
                Fix = { origin = file, owns = function(t, n) return type(t) == "table" and type(t[n]) == "function" end },
                Census = { finish = function() end, routeByFile = function(event, suffix)
                    for _, fn in ipairs(H[event] or {}) do
                        if file(fn):sub(-#suffix) == suffix:lower() then Events[event].Remove(fn) return fn end
                    end
                    return nil, "none"
                end, route = function(event, match)
                    for _, fn in ipairs(H[event] or {}) do
                        if match({ fn = fn, file = file(fn) }) then Events[event].Remove(fn) return fn end
                    end
                    return nil, "none"
                end } }
            """);
        LuaManager.env.rawset("getFilenameOfClosure", (JavaFunction) (f, n) -> {
            f.push(f.get(0) instanceof se.krka.kahlua.vm.LuaClosure c ? GameCompat.fullName(c.prototype) : "java");
            return 1;
        });
        SandboxTables();
    }

    static void SandboxTables() throws Exception { lua("SandboxVars = { EvolvingTraitsWorld = {}, GradualStress = {} }"); }

    static void expose(Class<?> holder) throws Exception {
        var c = holder.getDeclaredConstructors()[0];
        c.setAccessible(true);
        LuaManager.exposer.exposeGlobalFunctions(c.newInstance());
    }

    static IsoPlayer player() throws Exception {
        IsoPlayer p = (IsoPlayer) U.allocateInstance(IsoPlayer.class);
        set(p, "health", 1f);
        set(p, "stats", new Stats());
        set(p, "characterTraits", new CharacterTraits());
        set(p, "bodyDamage", new BodyDamage(p));
        set(p, "table", LuaManager.platform.newTable());
        set(p, "cheats", new zombie.characters.PlayerCheats());
        set(p, "extraInfoFlags", new zombie.characters.PlayerCheats());
        set(p, "moodles", new zombie.characters.Moodles.Moodles(p));
        return p;
    }

    static void time(double minutes) throws Exception {
        set(GameTime.instance, "nightsSurvived", (int) (minutes / 1440));
        set(GameTime.instance, "timeOfDay", (float) (7 + (minutes % 1440) / 60) % 24);
    }

    /** Every value reachable from a table, in key order. */
    static void dump(Object v, StringBuilder out, int depth) {
        if (!(v instanceof KahluaTable t)) { out.append(v instanceof String || v instanceof Double || v instanceof Boolean ? v : v == null ? "nil" : v.getClass().getSimpleName()).append(';'); return; }
        if (depth > 8) return;
        TreeMap<String, Object> m = new TreeMap<>();
        KahluaTableIterator it = t.iterator();
        while (it.advance()) m.put(String.valueOf(it.getKey()), it.getValue());
        m.remove("GradualStressCharacterId");   // holds a real-time stamp
        out.append('{');
        for (var e : m.entrySet()) { out.append(e.getKey()).append('='); dump(e.getValue(), out, depth + 1); }
        out.append('}');
    }

    interface Target {
        void start(String arm) throws Exception;
        void event(Random r) throws Exception;
        void update() throws Exception;
        void trace(StringBuilder out);
    }

    // ---- Gradual Stress: both OnPlayerUpdate handlers ----

    static final class Gs implements Target {
        IsoPlayer p;
        Object fire;
        double minutes;

        public void start(String arm) throws Exception {
            world();
            Path mod = WORKSHOP.resolve("3777481047/mods/GradualStress/42/media/lua");
            index(mod);
            minutes = 600;
            time(minutes);
            p = player();
            lua("ZomboidGlobals = { StressDecrease = 0.00003, StressFromSoundsMultiplier = 0.00002, StressFromDiscomfort = 0.00001, StressFromHemophobic = 0.0001, StressFromBiteOrScratch = 0.00005 }");
            run(mod.resolve("shared/GradualStress_Runtime.lua"));
            run(mod.resolve("shared/GradualStress_Engine.lua"));
            Path ours = REPO.resolve("mod/PZButter/42/media/lua");
            if (!arm.equals("original")) {
                expose(GsStress.class);
                run(ours.resolve("shared/PZButter/Mods/GradualStress/PZB_GS_Engine.lua"));
                run(ours.resolve("shared/PZButter/Mods/GradualStress/PZB_GS_Runtime.lua"));
            }
            run(mod.resolve("client/GradualStress_Controller.lua"));
            // the floor Evolving Traits World's part registers, from the mod's own file
            lua("local f = ... GradualStress.registerBaseFloor('ETW_Alcoholic.withdrawal', f)", floor(mod));
            if (arm.equals("new")) run(ours.resolve("client/PZButter/Mods/GradualStress/PZB_GS_Controller.lua"));
            lua("fire('OnGameBoot') fire('OnGameStart') GradualStress.Runtime.configure(GradualStress.getOptions()) fire('OnCreatePlayer', 0, ...)", p);
            fire = LuaManager.env.rawget("fire");
        }

        private static Object floor(Path mod) throws Exception {
            Path f = mod.resolve("shared/GradualStress_CompatETW.lua");
            String s = Files.readString(f).replace("\r", "");
            int a = s.indexOf("local function alcoholicWithdrawalFloor"), b = s.indexOf("\nend", a) + 4;
            String text = s.substring(a, b) + "\nreturn function(player) return alcoholicWithdrawalFloor({ getAlcoholicTraitStage = function() return 1 end }, player) end";
            return call(load(text, f))[1];
        }

        public void event(Random r) throws Exception {
            Stats s = p.getStats();
            KahluaTable d = p.getModData();
            switch (r.nextInt(8)) {
                case 0 -> s.set(CharacterStat.STRESS, r.nextFloat());
                case 1 -> s.set(CharacterStat.STRESS, s.get(CharacterStat.STRESS) + (r.nextFloat() - 0.5f) * 4e-5f);   // around the mod's epsilon
                case 2 -> s.set(CharacterStat.NICOTINE_WITHDRAWAL, r.nextFloat() * 0.5f);
                case 3 -> s.set(CharacterStat.PANIC, r.nextFloat() * 100);
                case 4 -> minutes += r.nextDouble() * 3;
                case 5 -> minutes -= r.nextDouble();
                case 6 -> {
                    KahluaTable etw = LuaManager.platform.newTable(), a = LuaManager.platform.newTable();
                    a.rawset("WithdrawalSeverity", (double) r.nextInt(3) * 20);
                    a.rawset("WithdrawalStress", r.nextInt(3) * 0.2);
                    etw.rawset("AlcoholicSystem", a);
                    d.rawset("EvolvingTraitsWorld", r.nextInt(3) == 0 ? null : etw);
                }
                default -> { if (r.nextInt(6) == 0) d.rawset("GradualStressNewCharacterPending", Boolean.TRUE); }
            }
            time(minutes);
        }

        public void update() { call(fire, "OnPlayerUpdate", p); }

        public void trace(StringBuilder out) {
            for (CharacterStat s : new CharacterStat[] { CharacterStat.STRESS, CharacterStat.NICOTINE_WITHDRAWAL, CharacterStat.PANIC }) out.append(p.getStats().get(s)).append(';');
            dump(p.getModData(), out, 0);
        }
    }

    // ---- damnlib: DAMN.inVehicleUpdateTask with an installed vehicle's armor script ----

    static final class Damn implements Target {
        static final String[] CAR = { "2962175696/mods/92fordCVPI/42.13/media/lua/client/92fordCVPI_armor.lua" };
        BaseVehicle v;
        IsoPlayer p;
        Object task;
        final List<VehiclePart> parts = new ArrayList<>();

        public void start(String arm) throws Exception {
            world();
            Path mod = WORKSHOP.resolve("3171167894/mods/damnlib/42.20/media/lua");
            index(mod);
            p = player();
            parts.clear();
            v = (BaseVehicle) U.allocateInstance(BaseVehicle.class);
            VehicleParts all = new VehicleParts();
            set(v, "parts", all);
            set(v, "passengers", new BaseVehicle.Passenger[1]);
            Path car = WORKSHOP.resolve(CAR[0]);
            lua("DAMN = { Parts = {}, log = function() end, arrayIsEmpty = function(self, t) for _ in pairs(t) do return false end return true end }\nSENT = 0\nfunction DAMN:sendLibCommand() SENT = SENT + 1 end\nlocal seed = 7 ZombRandBetween = function(a, b) seed = (seed * 16807) % 2147483647 return a + seed % (b - a) end ZombRand = function(n) return ZombRandBetween(0, n) end");
            run(mod.resolve("shared/DAMN_Armor_Shared.lua"));
            run(mod.resolve("client/DAMN_Armor_Client.lua"));
            // the update task alone, cut from its file: the rest of that file needs a running game
            String s = Files.readString(mod.resolve("client/DAMN_Client.lua")).replace("\r", "");
            int a = s.indexOf("function DAMN.inVehicleUpdateTask"), b = s.indexOf("\nend", a) + 4;
            lua(s.substring(a, b));
            String script = Files.readString(car);
            run(car);
            Field list = VehicleParts.class.getDeclaredField("parts"), ids = VehicleParts.class.getDeclaredField("partsById");
            list.setAccessible(true); ids.setAccessible(true);
            var names = new java.util.LinkedHashSet<String>();
            var m = java.util.regex.Pattern.compile("\"([A-Za-z0-9]+)\"").matcher(script);
            while (m.find()) names.add(m.group(1));
            for (String id : names) {
                VehiclePart part = new VehiclePart(v);
                set(part, "partId", id);
                set(part, "condition", 80);
                zombie.inventory.InventoryItem item = (zombie.inventory.InventoryItem) U.allocateInstance(zombie.inventory.types.Moveable.class);
                set(item, "fullType", "Base." + id);
                set(item, "condition", 80);
                set(item, "conditionMax", 100);
                set(part, "item", item);
                part.getModData().rawset("saveCond", 80.0);
                parts.add(part);
                @SuppressWarnings("unchecked") List<Object> l = (List<Object>) list.get(all);
                @SuppressWarnings("unchecked") java.util.Map<String, Object> i = (java.util.Map<String, Object>) ids.get(all);
                l.add(part);
                i.put(id, part);
            }
            String key = (String) lua("for k in pairs(DAMN.Armor.byVehicleScript) do return k end")[1];
            lua("for i = #(H.OnGameStart or {}), 1, -1 do H.OnGameStart[i] = nil end");   // the library's own start-up needs a game
            lua("local v, k = ... DAMN.currentVehicle, DAMN.currentVehicleScript = v, k", v, key);
            if (arm.equals("new")) {
                expose(ArmorQuiet.class);
                run(REPO.resolve("mod/PZButter/42/media/lua/client/PZButter/Mods/DamnLib/PZB_DamnArmor.lua"));
            }
            lua("fire('OnGameStart')");
            task = lua("return DAMN.inVehicleUpdateTask")[1];
        }

        public void event(Random r) throws Exception {
            VehiclePart part = parts.get(r.nextInt(parts.size()));
            switch (r.nextInt(4)) {
                case 0, 1 -> set(part, "condition", r.nextInt(101));
                case 2 -> part.getModData().rawset("saveCond", r.nextInt(4) == 0 ? null : (Object) (double) r.nextInt(101));
                default -> {
                    zombie.inventory.InventoryItem item = (zombie.inventory.InventoryItem) U.allocateInstance(zombie.inventory.types.Moveable.class);
                    set(item, "fullType", "Base." + part.getId() + r.nextInt(3));
                    set(item, "condition", 50);
                    set(item, "conditionMax", 100);
                    set(part, "item", item);
                }
            }
        }

        public void update() { call(task, p); }

        public void trace(StringBuilder out) {
            for (VehiclePart part : parts) out.append(part.getCondition()).append(',');
            dump(((KahluaTable) ((KahluaTable) LuaManager.env.rawget("DAMN")).rawget("Armor")).rawget("partUpdateBuffer"), out, 0);
        }
    }

    // ---- Evolving Traits World: the per-tick trait pass ----

    /** crowd: ten zombies within two tiles, Indefatigable used up. A replay has the bouncer roll always pass, so both sides stagger on the same ticks. */
    static final class Etw implements Target {
        static boolean timing;
        final boolean crowd;
        final ArrayList<zombie.characters.IsoZombie> near = new ArrayList<>();
        boolean guard;   // Indefatigable's two minutes of protection run
        Etw(boolean crowd) { this.crowd = crowd; }
        Etw guarded() { guard = true; return this; }
        static final String[] TRAITS = { "PainTolerance", "NoodleLegs", "BrittleBones", "StrongBones", "MadeOfGlass", "Bouncer", "Indefatigable", "AntiGunActivist", "QuickRest" };
        static final TreeMap<String, CharacterTrait> traits = new TreeMap<>();
        IsoPlayer p;
        Object fire;
        boolean patched;
        java.lang.reflect.Method tick;

        public void start(String arm) throws Exception {
            for (String t : TRAITS) if (!traits.containsKey(t)) traits.put(t, CharacterTrait.register("ETW:" + t));
            world();
            index(WORKSHOP.resolve("2914075159/mods/Evolving Traits World/42.19/media/lua"));
            patched = !arm.equals("original");
            if (patched) index(REPO.resolve("mod/PZButter_EvolvingTraitsWorld/42/media/lua"));
            KahluaTable reg = LuaManager.platform.newTable(), byName = LuaManager.platform.newTable();
            for (String t : TRAITS) byName.rawset(t.replaceAll("(?<=[a-z])([A-Z])", "_$1").toUpperCase(java.util.Locale.ROOT), traits.get(t));
            lua("local t = ... setmetatable(t, { __index = function(_, k) return CharacterTrait.DEAF end })", byName);
            reg.rawset("traits", byName);
            required.put("ETW_Registry", reg);
            // the mod's data set-up needs a running game: the table it leaves behind stands in for it
            KahluaTable any = (KahluaTable) lua("local any = {} return setmetatable(any, { __index = function() return any end, __call = function() return any end })")[1];
            for (String m : new String[] { "ETW_ModDataServer", "ETW_CommonServerFunctions", "ETW_CommonLogicChecks", "TraitsLogic/ETW_Alcoholic", "TraitsLogic/ETW_MentalTraits", "TraitsLogic/ETW_WeatherTraits" })
                required.put(m, any);
            LuaManager.env.rawset("PZAPI", any);
            lua("local frame = 0 local w = { getFrameNo = function() frame = frame + 1 return frame end } getWorld = function() return w end");
            lua("SandboxVars.EvolvingTraitsWorld.PainToleranceThreshold = 40");
            p = player();
            for (String t : new String[] { "PainTolerance", "StrongBones", "Bouncer", "Indefatigable", "QuickRest" }) p.getCharacterTraits().set(traits.get(t), true);
            p.getStats().set(CharacterStat.ENDURANCE, 1);
            lua("""
                local p = ...
                local s = {}
                local parts = p:getBodyDamage():getBodyParts()
                for i = 0, parts:size() - 1 do s[BodyPartType.ToString(parts:get(i):getType())] = 0 end
                p:getModData().EvolvingTraitsWorld = { ModDataVersion = 1.19, BouncerCooldownTicks = 0, IndefatigableUses = 0, IndefatigableCooldownUntilHours = 0,
                    IndefatigableProtectionExpiresAt = 0, QuickRestLastEndurance = 1, InjurySnapshotSystem = { FractureTimeSnapshots = s, InjuredBodyParts = {}, BurnedBodyParts = {}, BrokenBodyParts = {} } }
                """, p);
            IsoPlayer.setInstance(p);
            time(600);
            if (patched) {
                for (String c : new String[] { "Nearby", "Tick", "Due" }) {
                    if (c.equals("Due") && !arm.equals("new")) continue;
                    expose(Class.forName("etw.perf." + c));
                }
                tick = Class.forName("etw.perf.Tick").getMethod("run");
            }
            run(files.get("TraitsLogic/ETW_EventsOrchestrator"));
            lua("fire('OnCreatePlayer', 0, ...)", p);
            fire = LuaManager.env.rawget("fire");
            if (crowd) crowd();
            if (guard) ((KahluaTable) p.getModData().rawget("EvolvingTraitsWorld")).rawset("IndefatigableProtectionExpiresAt", (Object) 4e12);
        }

        private void crowd() throws Exception {
            set(p, "x", 100.5f);
            set(p, "y", 100.5f);
            // the game's own cell, map and chunk, bare: one chunk, tiles 96 to 103, looked up by the game's code
            var cell = (zombie.iso.IsoCell) U.allocateInstance(zombie.iso.IsoCell.class);
            var map = (zombie.iso.IsoChunkMap) U.allocateInstance(zombie.iso.IsoChunkMap.class);
            var chunk = (zombie.iso.IsoChunk) U.allocateInstance(zombie.iso.IsoChunk.class);
            var squares = new zombie.iso.IsoGridSquare[1][64];
            set(chunk, "squares", squares);
            set(chunk, "loaded", true);
            var chunks = new zombie.iso.IsoChunk[zombie.iso.IsoChunkMap.chunkGridWidth * zombie.iso.IsoChunkMap.chunkGridWidth];
            chunks[0] = chunk;
            set(map, "chunksSwapB", chunks);
            set(map, "xMinTiles", 96);
            set(map, "yMinTiles", 96);
            set(cell, "chunkMap", new zombie.iso.IsoChunkMap[] { map, map, map, map });
            if (zombie.iso.IsoWorld.instance == null) zombie.iso.IsoWorld.instance = (zombie.iso.IsoWorld) U.allocateInstance(zombie.iso.IsoWorld.class);
            zombie.iso.IsoWorld.instance.currentCell = cell;
            Random r = new Random(5);
            for (int i = 0; i < 10; i++) {
                var z = (zombie.characters.IsoZombie) U.allocateInstance(zombie.characters.IsoZombie.class);
                float x = 99 + r.nextFloat() * 3, y = 99 + r.nextFloat() * 3;
                set(z, "x", x);
                set(z, "y", y);
                set(z, "health", 1f);
                near.add(z);
                int at = ((int) y - 96) * 8 + (int) x - 96;
                var q = squares[0][at];
                if (q == null) {
                    q = (zombie.iso.IsoGridSquare) U.allocateInstance(zombie.iso.IsoGridSquare.class);
                    set(q, "movingObjects", new ArrayList<>());
                    squares[0][at] = q;
                }
                q.getMovingObjects().add(z);
            }
            if (cell.getGridSquare(100, 100, 0) == null) throw new AssertionError("the bare map does not answer");
            lua("SandboxVars.EvolvingTraitsWorld.BouncerChance = ... HITS = 0 require('ETW_CommonFunctions').triggerBouncerStagger = function() HITS = HITS + 1 end", timing ? 5.0 : 100.0);
            ((KahluaTable) p.getModData().rawget("EvolvingTraitsWorld")).rawset("IndefatigableUses", (Object) 1.0);
        }

        public void event(Random r) throws Exception {
            Stats s = p.getStats();
            if (guard && r.nextInt(3) == 0) {   // it starts, expires, or a wound slows a body part
                KahluaTable etw = (KahluaTable) p.getModData().rawget("EvolvingTraitsWorld");
                int what = r.nextInt(4);
                if (what == 0) etw.rawset("IndefatigableProtectionExpiresAt", (Object) (r.nextBoolean() ? 4e12 : 1.0));
                else p.getBodyDamage().getBodyParts().get(r.nextInt(17)).setCutSpeedModifier(r.nextFloat() * 130);
                return;
            }
            if (crowd && r.nextInt(3) == 0) { set(near.get(r.nextInt(near.size())), "knockedDown", r.nextBoolean()); return; }
            switch (r.nextInt(crowd ? 7 : 8)) {
                case 6 -> p.getBodyDamage().setOverallBodyHealth(r.nextBoolean() ? 100 : 20 + r.nextInt(30));   // Indefatigable looks at it only while it can act
                case 7 -> {
                    KahluaTable etw = (KahluaTable) p.getModData().rawget("EvolvingTraitsWorld");
                    etw.rawset("IndefatigableUses", (double) r.nextInt(2));
                    etw.rawset("IndefatigableCooldownUntilHours", r.nextInt(3) * 1e6);
                }
                case 0 -> s.set(CharacterStat.PAIN, r.nextFloat() * 100);
                case 1 -> s.set(CharacterStat.ENDURANCE, r.nextFloat());
                case 2, 3 -> p.getBodyDamage().getBodyParts().get(r.nextInt(17)).setFractureTime(r.nextInt(3) == 0 ? 0 : r.nextFloat() * 50);
                case 4 -> {
                    KahluaTable etw = (KahluaTable) p.getModData().rawget("EvolvingTraitsWorld");
                    etw.rawset("BouncerCooldownTicks", (double) r.nextInt(5));
                }
                default -> {
                    String t = TRAITS[r.nextInt(TRAITS.length)];
                    if (t.equals("StrongBones") || t.equals("BrittleBones") || t.equals("PainTolerance") || t.equals("QuickRest"))
                        p.getCharacterTraits().set(traits.get(t), r.nextBoolean());
                }
            }
        }

        public void update() throws Exception {
            if (patched) tick.invoke(null);
            else call(fire, "OnTick");
        }

        public void trace(StringBuilder out) {
            out.append(p.getStats().get(CharacterStat.PAIN)).append(';').append(p.getStats().get(CharacterStat.ENDURANCE)).append(';');
            for (var b : p.getBodyDamage().getBodyParts()) out.append(b.getFractureTime()).append(',').append(b.getScratchSpeedModifier()).append(',').append(b.getCutSpeedModifier()).append(',').append(b.getDeepWoundSpeedModifier()).append(',').append(b.getBurnSpeedModifier()).append(',');
            dump(p.getModData(), out, 0);
            if (crowd) out.append("hits ").append(LuaManager.env.rawget("HITS"));
        }
    }

    // ---- SkullysZombieCollision: its OnPlayerUpdate handler in a horde of 120, 33 ms of game clock per update ----

    static final class Skully implements Target {
        static final String[] STATES = { "walktoward", "walktoward", "lunge", "attack", "staggerback", "falldown", "onground", "thump" };
        final ArrayList<zombie.characters.IsoZombie> horde = new ArrayList<>();
        final double[] clock = new double[1];
        final java.util.IdentityHashMap<Object, Object> contexts = new java.util.IdentityHashMap<>();
        IsoPlayer p;
        Object fire;

        public void start(String arm) throws Exception {
            world();
            p = player();
            set(p, "x", 100f);
            set(p, "y", 100f);
            IsoPlayer.setInstance(p);
            zombie.iso.IsoCell cell = (zombie.iso.IsoCell) U.allocateInstance(zombie.iso.IsoCell.class);
            set(cell, "zombieList", horde);
            if (zombie.iso.IsoWorld.instance == null) zombie.iso.IsoWorld.instance = (zombie.iso.IsoWorld) U.allocateInstance(zombie.iso.IsoWorld.class);
            zombie.iso.IsoWorld.instance.currentCell = cell;
            horde.clear();
            Random r = new Random(3);
            for (int i = 0; i < 120; i++) horde.add(zombie(r));
            LuaManager.env.rawset("getTimeInMillis", (JavaFunction) (f, n) -> { f.push(clock[0]); return 1; });
            // the state's name comes from a component a bare zombie lacks: one map lookup stands in for the game's
            lua("local z, name = ... getmetatable(z).__index.getActionStateName = name", horde.get(0),
                (JavaFunction) (f, n) -> { f.push(contexts.get(f.get(0))); return 1; });
            lua("local seed = 7 ZombRand = function(n) seed = (seed * 16807) % 2147483647 return seed % n end SandboxVars.ZCollision = {}");
            run(WORKSHOP.resolve("3778511497/mods/SkullysZombieCollision/42/media/lua/shared/ZombieHitboxCollision.lua"));
            if (arm.equals("new")) {
                Settings.enabled = true;   // its keys at their defaults
                expose(SkullyNear.class);
                SkullyNear.stateName = z -> (String) contexts.get(z);
                SkullyNear.handler();   // arms the guard, as the real lookup does; without it every scan falls back to the full list
                lua("pzbSkullyHandler = function() return H.OnPlayerUpdate[1] end");   // the game's own event list stands empty here
                run(REPO.resolve("mod/PZButter/42/media/lua/client/PZButter/Mods/Skully/PZB_SkullyNear.lua"));
            }
            Object stock = ((KahluaTable) ((KahluaTable) LuaManager.env.rawget("H")).rawget("OnPlayerUpdate")).rawget(1.0);
            lua("fire('OnInitGlobalModData') fire('OnGameStart')");
            if (arm.equals("new") && ((KahluaTable) ((KahluaTable) LuaManager.env.rawget("H")).rawget("OnPlayerUpdate")).rawget(1.0) == stock) throw new AssertionError("the patch did not switch on");
            if (arm.equals("new") && SkullyNear.near(p, 36, 6) == null) throw new AssertionError("the patch hands out no near list");
            fire = LuaManager.env.rawget("fire");
        }

        /** One in three crowds around the player, the rest is spread over 80 tiles. */
        private zombie.characters.IsoZombie zombie(Random r) throws Exception {
            var z = (zombie.characters.IsoZombie) U.allocateInstance(zombie.characters.IsoZombie.class);
            float wide = r.nextInt(3) == 0 ? 4 : 80;
            set(z, "x", 100 + (r.nextFloat() - 0.5f) * wide);
            set(z, "y", 100 + (r.nextFloat() - 0.5f) * wide);
            set(z, "health", 1f);
            contexts.put(z, STATES[r.nextInt(STATES.length)]);
            if (r.nextInt(5) > 0) z.target = p;
            return z;
        }

        public void event(Random r) throws Exception {
            var z = horde.get(r.nextInt(horde.size()));
            switch (r.nextInt(5)) {
                case 0 -> horde.set(r.nextInt(horde.size()), zombie(r));
                case 1 -> contexts.put(z, STATES[r.nextInt(STATES.length)]);
                case 2 -> z.target = r.nextBoolean() ? p : null;
                case 3 -> set(z, "knockedDown", r.nextBoolean());
                default -> set(p, "x", p.getX() + (r.nextFloat() - 0.5f));
            }
        }

        public void update() { clock[0] += 33; call(fire, "OnPlayerUpdate", p); }

        public void trace(StringBuilder out) { for (var z : horde) out.append(z.getX()).append(',').append(z.getY()).append(';'); }
    }

    // ---- SMB QOL: the moodle texts, rebuilt on every 30th tick; the game's text and moodle calls are small stand-ins ----

    static final class Smb implements Target {
        Object fire, level;
        KahluaTable texts;

        public void start(String arm) throws Exception {
            world();
            Path mod = WORKSHOP.resolve("3771987192/mods/SMB_QOL/42.22/media/lua");
            for (String m : new String[] { "SMB_QOL_Switches", "SMB_QOL_ExplainData", "ISUI/ISUIElement" }) required.put(m, Boolean.TRUE);
            lua("""
                local any = { __index = function(_, k) return k end }
                MoodleType, CharacterStat, UIFont = setmetatable({}, any), setmetatable({}, any), {}
                VALUE, LEVEL, ON = 0.3, { HUNGRY = 1, TIRED = 2 }, true
                getText = function(k, a, b, c) return k .. "(" .. tostring(a) .. "," .. tostring(b) .. "," .. tostring(c) .. ")" end
                local manager = { MeasureStringX = function(_, _, t) return #t * 7 end }
                getTextManager = function() return manager end
                local moodles = { getMoodleLevel = function(_, k) return LEVEL[k] or 0 end }
                local stats = { get = function() return VALUE end, getNicotineStress = function() return VALUE end }
                local body = { getApparentInfectionLevel = function() return VALUE end, getNumPartsBleeding = function() return 1 end,
                    getColdStrength = function() return VALUE end, getHealth = function() return 90 + VALUE end }
                local bag = { getCapacityWeight = function() return 10 + VALUE end }
                local p = { isDead = function() return false end, getMoodles = function() return moodles end, getStats = function() return stats end,
                    getBodyDamage = function() return body end, getMaxWeight = function() return 20 end, getInventory = function() return bag end }
                getSpecificPlayer = function() return p end
                getNumActivePlayers = function() return 1 end
                smbQOLLigada = function() return ON end
                TEXTS = {}
                local map = { get = function(_, k) return TEXTS[k] or "vanilla " .. k end, put = function(_, k, v) TEXTS[k] = v end }
                Translator = { BY_NAME = { get = function() return map end } }
                function level(k, n, v) LEVEL[SMBQOLExplainMoodles[k % #SMBQOLExplainMoodles + 1].mt] = n VALUE = v end
                """);
            run(mod.resolve("shared/SMB_QOL_ExplainData.lua"));
            run(mod.resolve("client/SMB_QOL_MoodleNumbers.lua"));
            if (arm.equals("new")) run(REPO.resolve("mod/PZButter/42/media/lua/client/PZButter/Mods/SMBQOL/PZB_SMBQOL_Moodles.lua"));
            Object stock = ((KahluaTable) ((KahluaTable) LuaManager.env.rawget("H")).rawget("OnTick")).rawget(1.0);
            lua("fire('OnGameStart')");
            if (arm.equals("new") && ((KahluaTable) ((KahluaTable) LuaManager.env.rawget("H")).rawget("OnTick")).rawget(1.0) == stock) throw new AssertionError("the patch did not switch on");
            fire = LuaManager.env.rawget("fire");
            level = LuaManager.env.rawget("level");
            texts = (KahluaTable) LuaManager.env.rawget("TEXTS");
        }

        public void event(Random r) { call(level, (double) r.nextInt(40), (double) (r.nextInt(4) == 0 ? 1 + r.nextInt(4) : 0), r.nextInt(100) / 100.0); }

        public void update() { call(fire, "OnTick"); }

        public void trace(StringBuilder out) { dump(texts, out, 0); }
    }

    // ---- Xen's Enhanced GUI cursor and Ping Items' tick handler: the mods' own files, small stand-ins for the game's calls ----

    static final class Xeg implements Target {
        Object tick;

        public void start(String arm) throws Exception {
            world();
            Path mod = WORKSHOP.resolve("3819012597/mods/XensEnhancedGUI/42/media/lua/client/XEG");
            required.put("XEG/XEG_Core", Boolean.TRUE);
            required.put("XEG/XEG_Cursor", Boolean.TRUE);
            lua("""
                CFG = { cursorOn = true, cursorSize = 2, cursorColour = 1, cursorBusy = true } BUSY = false SHOWN = {}
                local function rgb(a) return { r = a, g = a, b = a } end
                XEG = { version = "1.1.3", Config = { get = function(k) return CFG[k] end }, T = { accent = rgb(0.1), text = rgb(0.4), base = rgb(0) } }
                Mouse = { isCursorVisible = function() return true end, setCursorVisible = function() end }
                local core = { getOptionUIFBO = function() return false end, getOptionUIRenderFPS = function() return 60 end,
                    getOptionLockCursorToWindow = function() return false end, getScreenHeight = function() return 1080 end }
                getCore = function() return core end
                getTexture = function() return core end
                getSpecificPlayer = function() return core end
                CLOCK = 0 getTimestampMs = function() return CLOCK end
                ISTimedActionQueue = { isPlayerDoingAction = function() return BUSY end }
                XEGCursor = { broken = function() return false end, reset = function() end, show = function(s, r, g, b, tr, tg, tb, br, bg, bb, frame) SHOWN.size = s SHOWN.red = r SHOWN.frame = frame end }
                """);
            run(mod.resolve("XEG_Cursor.lua"));
            if (!arm.equals("original")) run(REPO.resolve("mod/PZButter_XensEnhancedGUI/42/media/lua/client/XEG/PZB_XEG_Cursor.lua"));
            tick = lua("return function() CLOCK = CLOCK + 33 XEG.Cursor.onTick() end")[1];
        }

        public void event(Random r) throws Exception { lua("BUSY = not BUSY"); }

        /** Three ticks: the patch looks at the hardware cursor on every third one. */
        public void update() { call(tick); call(tick); call(tick); }

        /** The ring's step may be one off (it starts up to two ticks later); whether it shows may not. */
        public void trace(StringBuilder out) {
            KahluaTable shown = (KahluaTable) LuaManager.env.rawget("SHOWN");
            out.append(shown.rawget("size")).append(' ').append(shown.rawget("red")).append(' ').append(shown.rawget("frame") instanceof Double d && d > 0);
        }
    }

    /** Moodle Quarters: six frames of its panel's drawing, four moodles shown; the engine's draw and moodle calls are small stand-ins. */
    static final class MoodleQ implements Target {
        Object frame;

        public void start(String arm) throws Exception {
            world();
            required.put("ISUI/ISUIElement", Boolean.TRUE);
            required.put("MoodleQuarters", Boolean.TRUE);
            lua("""
                PZButter.smooth.moodlequarters = true MoodleQuarters, MoodleQuartersUI, PZBMoodleQuartersTextures = nil, nil, nil
                local E = {} E.__index = E ISUIElement = E
                function E:derive() local c = setmetatable({}, E) c.__index = c return c end
                function E:new() return setmetatable({}, E) end
                for _, n in ipairs({ "setX", "setY", "setWidth", "setHeight", "drawTexture", "drawRect", "drawTextRight" }) do E[n] = function() end end
                local core = { getOptionMoodleSize = function() return 2 end, getScreenWidth = function() return 1920 end }
                getCore = function() return core end getNumActivePlayers = function() return 1 end
                getTexture = function(path) return path end
                MoodleType = setmetatable({}, { __index = function(_, k) return k end })
                LEVEL = { HUNGRY = 1, TIRED = 2, PANIC = 3, STRESS = 1 }
                local m = { getMoodleLevel = function(_, t) return LEVEL[t] or 0 end, getGoodBadNeutral = function() return 2 end }
                local who = { getMoodles = function() return m end } getSpecificPlayer = function(n) if n == 0 then return who end end
                local vanilla = { isVisible = function() return true end, getY = function() return 100 end }
                UIManager = { getMillisSinceLastRender = function() return 22 end, getMoodleUI = function() return vanilla end }
                VANILLA = vanilla
                """);
            run(WORKSHOP.resolve("2854030563/mods/moodle_quarters/42/media/lua/client/MoodleQuarters.lua"));
            if (!arm.equals("original")) {
                Path dir = REPO.resolve("mod/PZButter/42/media/lua/client/PZButter/Mods/MoodleQuarters");
                run(dir.resolve("PZB_MoodleQuarters.lua"));
                run(dir.resolve("PZB_MoodleQuarters_Textures.lua"));
                if (!Boolean.TRUE.equals(((KahluaTable) LuaManager.env.rawget("MoodleQuartersUI")).rawget("pzbDone"))) throw new AssertionError("the patch did not switch on");
            }
            frame = lua("PANEL = MoodleQuartersUI:new(0, VANILLA) MoodleQuarters.panels[0] = PANEL return function() for _ = 1, 6 do PANEL:render() end end")[1];
            traceInit();
        }

        public void event(Random r) throws Exception {
            String[] names = { "HUNGRY", "TIRED", "PANIC", "STRESS", "WET", "FOOD_EATEN" };
            lua("LEVEL." + names[r.nextInt(names.length)] + " = " + r.nextInt(5));
        }

        public void update() { call(frame); }

        /** What is shown and where it goes; the slide itself may start up to five frames later. */
        public void trace(StringBuilder out) { out.append(call(shown)[1]); }
        Object shown;
        void traceInit() throws Exception {
            shown = (lua("return function() local t = {} for i, s in ipairs(PANEL.slots) do t[i] = s.shown and (s.level .. '@' .. s.desired) or '-' end return table.concat(t, ' ') end")[1]);
        }
    }

    /** NeatUI Game Options: one key typed in the search moves every third of a page's 200 widgets to the results and the last ones back; the game's own ISUIElement. */
    static final class Neat implements Target {
        Object frame, shown;

        public void start(String arm) throws Exception {
            world();
            Path lua = Path.of(System.getProperty("user.dir")).resolve("media/lua");
            LuaManager.env.rawset("require", (JavaFunction) (f, n) -> 0);
            run(lua.resolve("shared/ISBaseObject.lua"));
            run(lua.resolve("shared/luautils.lua"));
            run(lua.resolve("client/ISUI/ISUIElement.lua"));
            lua("""
                PZButter.smooth.neatuigameoptions = true
                ISUIElement.IDMax = 1
                local J = {} J.__index = J function J:AddChild() end function J:RemoveChild() end
                ISUIElement.instantiate = function(self) self.javaObject = setmetatable({}, J) end
                ISUIElement.getParent = function(self) return self.parent end
                local function el() local e = setmetatable({}, ISUIElement) ISUIElement.__index = ISUIElement e:initialise() e:instantiate() return e end
                PAGE, PANEL = el(), el()
                KIDS = {} for i = 1, 200 do KIDS[i] = el() PAGE:addChild(KIDS[i]) end
                NeatGameOptions = { sectionDelta = 0, buttonHeight = 20, padding = 4, Search = {}, Main = { applySectionSize = function() end } }
                local S, moved, at = NeatGameOptions.Search, {}, 0
                S.buildPage, S.getIndex, S.refreshSelfPages, S.invalidateText = function() end, function() end, function() end, function() end
                S.restore = function() for i = #moved, 1, -1 do PAGE:addChild(moved[i]) end moved = {} end
                S.apply = function() S.restore() at = at + 1 for i = at % 3 + 1, 200, 3 do moved[#moved + 1] = KIDS[i] PANEL:addChild(KIDS[i]) end end
                """);
            if (!arm.equals("original")) {
                run(REPO.resolve("mod/PZButter/42/media/lua/client/PZButter/Mods/NeatUIGameOptions/PZB_NeatUIGameOptions_Menu.lua"));
                if (!Boolean.TRUE.equals(((KahluaTable) ((KahluaTable) LuaManager.env.rawget("NeatGameOptions")).rawget("Search")).rawget("pzbDone"))) throw new AssertionError("the patch did not switch on");
            }
            frame = lua("return function() NeatGameOptions.Search.apply() end")[1];
            shown = lua("return function() local t = {} for _, p in ipairs({ PAGE, PANEL }) do for _, c in ipairs(p.childrenInOrder) do t[#t + 1] = c.ID end t[#t + 1] = '|' end return table.concat(t, ' ') end")[1];
        }

        public void event(Random r) {}

        public void update() { call(frame); }

        public void trace(StringBuilder out) { out.append(call(shown)[1]); }
    }

    static final class Ping implements Target {
        Object tick;

        public void start(String arm) throws Exception {
            world();
            Path mod = WORKSHOP.resolve("3776262249/mods/PingItemsFriends/common/media/lua/client/WorldPing_Client.lua");
            for (String m : new String[] { "WorldPing/WorldPing_Shared", "WorldPing/SandboxOptions", "WorldPing_Keybind", "WorldPing_UI", "WorldPing_Chat" }) required.put(m, Boolean.TRUE);
            lua("""
                DOWN = false CLOCK = 0 local b = { keyboardCode = 34 }
                isKeyDown = function(k) return DOWN and k == 34 end isMouseButtonDown = function() return false end isCtrlKeyDown = function() return false end
                WorldPing = { nowMs = function() return CLOCK end, clamp = function(v) return v end, ClientOptions = { getPingBinding = function() return b end },
                    UI = { cancelWheel = function() end }, NET_MODULE = "x", COMMAND_RECEIVE = "y" }
                """);
            run(mod);
            if (!arm.equals("original")) {
                run(REPO.resolve("mod/PZButter_PingItemsFriends/42/media/lua/client/PZB_PingItemsFriends_Tick.lua"));
                lua("fire('OnGameStart')");
            }
            tick = LuaManager.env.rawget("fire");
        }

        public void event(Random r) throws Exception { lua("DOWN = not DOWN"); }

        public void update() { call(tick, "OnTick"); }

        public void trace(StringBuilder out) { try { out.append(lua("return tostring(WorldPing.Client.bindingWasSatisfied)")[1]); } catch (Exception e) { throw new IllegalStateException(e); } }
    }

    static Target target(String name) {
        return switch (name) { case "gs" -> new Gs(); case "damn" -> new Damn(); case "skully" -> new Skully(); case "smb" -> new Smb(); case "xeg" -> new Xeg(); case "ping" -> new Ping(); case "moodleq" -> new MoodleQ(); case "neat" -> new Neat(); case "etwcrowd" -> new Etw(true); case "etw" -> new Etw(false); case "etwguard" -> new Etw(true).guarded(); default -> throw new IllegalArgumentException("no target " + name); };
    }

    static void replay(String name, long seed, int steps) throws Exception {
        String[] first = null;
        for (String arm : ARMS) {
            if (List.of("damn", "skully", "smb", "xeg", "ping", "moodleq", "neat").contains(name) && arm.equals("shipped")) continue;   // no shipped patch, or one that worked another way
            Target t = target(name);
            t.start(arm);
            Random r = new Random(seed);
            String[] trace = new String[steps];
            int moved = 0;
            for (int i = 0; i < steps; i++) {
                if (r.nextInt(4) == 0) t.event(r);
                t.update();
                StringBuilder b = new StringBuilder();
                t.trace(b);
                trace[i] = b.toString();
                if (i > 0 && !trace[i].equals(trace[i - 1])) moved++;
            }
            if (first == null) { first = trace; System.out.printf("%s replay seed=%d: %d updates, state moved on %d%n", name, seed, steps, moved); continue; }
            for (int i = 0; i < steps; i++) {
                if (!trace[i].equals(first[i])) throw new AssertionError(name + " " + arm + " differs at update " + i + "\n  original " + first[i] + "\n  " + arm + "      " + trace[i]);
            }
            System.out.printf("%s replay seed=%d: %s equals original%n", name, seed, arm);
        }
    }

    static void time(String name, String arm, int every) throws Exception {
        Etw.timing = true;
        Target t = target(name);
        t.start(arm);
        Random r = new Random(1);
        int n = System.getenv("N") != null ? Integer.parseInt(System.getenv("N")) : 8_000;
        double[] ns = new double[9];
        for (int round = -6; round < ns.length; round++) {
            long spent = 0;
            for (int i = 0; i < n; i++) {
                if (every > 0 && i % every == 0) t.event(r);
                long t0 = System.nanoTime();
                t.update();
                spent += System.nanoTime() - t0;
            }
            if (round >= 0) ns[round] = spent / (double) n;
        }
        Arrays.sort(ns);
        System.out.printf("%s time %-8s %-10s median %8.0f ns/update  (min %.0f, max %.0f)%n", name, arm, every == 0 ? "quiet" : "event/" + every, ns[4], ns[0], ns[8]);
        if (name.startsWith("etw") && !name.equals("etw")) System.out.printf("  bouncer hits in %d updates: %s%n", n * (ns.length + 6), LuaManager.env.rawget("HITS"));
    }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("time")) { time(a[1], a[2], Integer.parseInt(a[3])); System.exit(0); }
        long seed = System.getenv("SEED") != null ? Long.parseLong(System.getenv("SEED")) : System.nanoTime();
        for (int i = 0; i < 5; i++) replay(a[1], seed + i, 3000);
        System.exit(0);
    }
}
