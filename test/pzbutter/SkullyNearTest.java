package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;

/** The swap finds the state reader in the installed SkullysZombieCollision file (skipped where it is not installed). */
final class SkullyNearTest {
    private SkullyNearTest() {}

    static void run() throws Exception {
        Path f = Path.of(System.getProperty("user.home"), "Samsung/SteamLibrary/steamapps/workshop/content/108600",
            "3778511497/mods/SkullysZombieCollision/42/media/lua/shared/ZombieHitboxCollision.lua");
        if (!Files.isRegularFile(f)) return;
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newEnvironment();
        KahluaThread thread = new KahluaThread(platform, env);
        LuaCaller caller = new LuaCaller(new KahluaConverterManager());
        String stubs = "local n = { Add = function(f) CAPTURED = f end } "
            + "Events = { OnPlayerUpdate = n, OnInitGlobalModData = { Add = function() end } } SandboxVars = {} ZombRand = function() end getTimeInMillis = function() end ";
        Object[] r = caller.pcall(thread, LuaCompiler.loadstring(stubs + Files.readString(f), "ZombieHitboxCollision.lua", env), new Object[0]);
        assert Boolean.TRUE.equals(r[0]) : java.util.Arrays.toString(r);
        assert env.rawget("CAPTURED") instanceof LuaClosure : "no OnPlayerUpdate handler";
        LuaClosure handler = (LuaClosure) env.rawget("CAPTURED");
        Object min = ((KahluaTable) env.rawget("math")).rawget("min");
        assert SkullyNear.swap(handler) : "shape changed: read the new file";
        boolean kept = false;
        for (var a : handler.upvalues) if (a.getValue() instanceof LuaClosure separation)
            for (var b : separation.upvalues) if (b.getValue() instanceof LuaClosure scan)
                for (var c : scan.upvalues) kept |= c.getValue() == min;
        assert min == null || kept : "the swap replaced math.min, not the state reader";
    }
}
