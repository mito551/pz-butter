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
        assert LateGlobals.missing(all, Set.of("two")::contains).equals(List.of(Named.class.getName()));
        assert LateGlobals.missing(all, n -> false).size() == 2 : "an unnamed global uses the method name";
        System.out.println("[LateGlobalsTest] ok");
    }
}
