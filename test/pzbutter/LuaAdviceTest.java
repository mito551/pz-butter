package pzbutter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** LuaAdvice: what the minute report says about handlers over the budget. Run from SelfTest.main. */
public final class LuaAdviceTest {
    private LuaAdviceTest() {}

    public static void run() {
        modOfPaths();
        adviseThreshold();
        adviseLineFormat();
        adviseOncePerSession();
        adviseCap();
    }

    private static LuaTiming.Stat stat(String file, int line, String event, long ns, long calls) {
        LuaTiming.Stat s = new LuaTiming.Stat(file, line, event);
        s.ns = ns;
        s.calls = calls;
        return s;
    }

    static void modOfPaths() {
        assert LuaAdvice.modOf("C:/workshop/content/108600/123/mods/WindSway/42/media/lua/client/WS.lua").equals("WindSway");
        assert LuaAdvice.modOf("/home/u/Zomboid/mods/My Mod/42/media/lua/x.lua").equals("My Mod");
        assert LuaAdvice.modOf("/home/u/ProjectZomboid/projectzomboid/media/lua/client/ISUI/x.lua").equals("vanilla");
        assert LuaAdvice.modOf("x.lua").equals("unknown");
    }

    static void adviseThreshold() {
        List<LuaTiming.Stat> minute = new ArrayList<>();
        minute.add(stat("/x/mods/A/42/media/lua/a.lua", 1, "OnTick", 400_000_000L, 60));
        minute.add(stat("/x/mods/B/42/media/lua/b.lua", 2, "OnTick", 200_000_000L, 60));
        List<String> lines = LuaAdvice.advise(minute, 60, 5, new HashSet<>());
        assert lines.size() == 1 : lines;
        assert lines.get(0).contains("a.lua:1");
    }

    static void adviseLineFormat() {
        List<LuaTiming.Stat> minute = new ArrayList<>();
        minute.add(stat("/x/mods/WindSway/42/media/lua/client/WS.lua", 12, "OnTick", 400_000_000L, 600));
        List<String> lines = LuaAdvice.advise(minute, 60, 5, new HashSet<>());
        assert lines.size() == 1 : lines;
        assert lines.get(0).equals("lua advise: WindSway /x/mods/WindSway/42/media/lua/client/WS.lua:12 on OnTick: 6.7 ms/s in 10.0 calls/s (over 5 ms/s)") : lines.get(0);
    }

    static void adviseOncePerSession() {
        Collection<LuaTiming.Stat> minute = List.of(stat("/x/mods/A/42/media/lua/a.lua", 1, "OnTick", 400_000_000L, 60));
        Set<String> told = new HashSet<>();
        assert LuaAdvice.advise(minute, 60, 5, told).size() == 1;
        assert LuaAdvice.advise(minute, 60, 5, told).isEmpty();
    }

    static void adviseCap() {
        List<LuaTiming.Stat> minute = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            minute.add(stat("/x/mods/M" + i + "/42/media/lua/f" + i + ".lua", i, "OnTick", (100_000_000L + i * 100_000_000L), 60));
        }
        List<String> lines = LuaAdvice.advise(minute, 60, 5, new HashSet<>());
        assert lines.size() == 5 : lines;
        assert lines.get(0).contains("f7.lua");
        assert lines.get(4).contains("f3.lua");
    }
}
