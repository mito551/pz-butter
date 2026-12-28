package pzbutter.vaf;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.TreeMap;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;

/** The stock mod's own file is run up to the look handler; of all its handlers only that one may fit. Argument: the stock Lua file. */
public class LookCheck {
    public static void main(String[] a) throws Exception {
        check(Stock.ready(), "the stock mod's class is readable");
        Stock.shaderHasDrag();   // package-private there: throws when the handle has no access
        String text = Files.readString(Path.of(a[0]));
        int end = text.indexOf("Events.OnRenderTick.Add(function() pushLook() end)");
        check(end > 0, "the stock file still registers the look handler this way");
        end = text.indexOf("\nend", end) + 4;
        var platform = new J2SEPlatform();
        KahluaTable env = platform.newEnvironment();
        var thread = new KahluaThread(platform, env);
        TreeMap<String, ArrayList<LuaClosure>> on = new TreeMap<>();
        env.rawset("pzbAdd", (JavaFunction) (f, n) -> { on.computeIfAbsent((String) f.get(0), k -> new ArrayList<>()).add((LuaClosure) f.get(1)); return 0; });
        run(thread, env, "Events = setmetatable({}, { __index = function(t, k) return { Add = function(f) pzbAdd(k, f) end } end })\n"
            // every other global: a table whose fields are such tables, whose call answers nil, and derive a new table
            + "local mt = {} local function any() return setmetatable({}, mt) end\n"
            + "mt.__call = function() return nil end\n"
            + "mt.__index = function(t, k) if k == 'derive' then return any end return any() end\n"
            + "for _, g in ipairs({ 'Keyboard', 'Mouse', 'ISPanel', 'ISLightSourceRadialMenu', 'ISRadialMenu', 'ISUIElement', 'ISBaseTimedAction',"
            + " 'ISInventoryPaneContextMenu', 'PZAPI', 'SandboxVars', 'getCore', 'getPlayer', 'require', 'isServer', 'isClient', 'getActivatedMods',"
            + " 'UIFont', 'getTextManager', 'getText', 'getTexture', 'getSoundManager', 'ISToolTip', 'ISButton', 'ISCollapsableWindow' }) do _G[g] = any() end\n");
        run(thread, env, text.substring(0, end));
        int fits = 0;
        for (var e : on.entrySet()) for (LuaClosure c : e.getValue()) if (Look.fits(c)) { fits++; check(e.getKey().equals(Look.EVENT), "found on " + e.getKey()); }
        check(fits == 1, "exactly one handler fits, not " + fits);
        var l = on.get(Look.EVENT);
        int before = l.size();
        check(before >= 2, "another handler shares the event");
        check(Look.drop(l) && l.size() == before - 1 && l.stream().noneMatch(Look::fits), "it alone is taken off");
        check(!Look.drop(l) && l.size() == before - 1, "nothing more to take off");

        ArrayList<LuaClosure> two = new ArrayList<>();
        env.rawset("pzbAdd2", (JavaFunction) (f, n) -> { two.add((LuaClosure) f.get(0)); return 0; });
        run(thread, env, "local function p() x('setLook') end pzbAdd2(function() p() end) pzbAdd2(function() p() end)\n"
            + "local function q() x('setAir') end pzbAdd2(function() q() end) pzbAdd2(function() p() y() end) pzbAdd2(p)");
        check(two.size() == 5 && two.stream().filter(Look::fits).count() == 2, "only the bare call of a function that names setLook fits");
        check(!Look.drop(two) && two.size() == 5, "two that fit: neither is touched");
        System.out.println("LookCheck ok, " + on.values().stream().mapToInt(ArrayList::size).sum() + " handlers looked at");
    }

    private static void run(KahluaThread t, KahluaTable env, String text) throws Exception {
        Object[] r = t.pcall(LuaCompiler.loadstring(text, "stock", env), new Object[0]);
        check(Boolean.TRUE.equals(r[0]), "Lua: " + (r.length > 1 ? r[1] + " " + (r.length > 2 ? r[2] : "") : ""));
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
