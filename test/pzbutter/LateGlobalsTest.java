package pzbutter;

import java.util.List;
import java.util.Set;

import se.krka.kahlua.integration.annotations.LuaMethod;

final class LateGlobalsTest {
    private LateGlobalsTest() {}

    static final class Named {
        @LuaMethod(name = "pzbOne", global = true) public static void one() {}
    }

    static final class Plain {
        @LuaMethod(global = true) public static void two() {}
    }

    static final class Local {
        @LuaMethod(name = "pzbThree") public static void three() {}
    }

    static void run() {
        List<Class<?>> all = List.of(Named.class, Plain.class, Local.class);
        assert LateGlobals.missing(all, Set.of("pzbOne", "two")::contains).isEmpty() : "all present, local method ignored";
        assert LateGlobals.missing(all, Set.of("two")::contains).equals(List.of(Named.class));
        assert LateGlobals.missing(all, n -> false).size() == 2 : "an unnamed global uses the method name";
        assert LateGlobals.ours("/C:/users/steamuser/Zomboid/mods/PZButter_CompanionDogs/42/media/java/client/CDPerf.jar");
        assert LateGlobals.ours("C:\\x\\mods\\PZButter\\42\\media\\java\\common\\PZButter.jar");
        assert !LateGlobals.ours("/home/u/workshop/content/108600/1/mods/RealWater/42/media/java/RealWater.jar") : "another author's jar";
        assert !LateGlobals.ours("/home/u/mods/NotPZButter/x.jar") && !LateGlobals.ours("/home/u/pz-butter/build/test-classes/") && !LateGlobals.ours(null);
        System.out.println("[LateGlobalsTest] ok");
    }
}
