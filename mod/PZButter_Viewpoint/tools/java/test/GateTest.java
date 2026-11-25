import vp.perf.*;

public class GateTest {
    public static void main(String[] args) throws Exception {
        luaGate();
        skeletonGate();
        gateFails();
        cardGate();
        System.out.println("GateTest ok");
    }

    static void luaGate() {
        LuaGate.reset();
        LuaGate.idle = () -> true;
        assert LuaGate.skip() : "nothing asked: skip the timing";
        LuaGate.asked();
        assert !LuaGate.skip() : "asked: time the calls";
        LuaGate.idle = () -> false;
        for (int i = 0; i < 100; i++) LuaGate.frame();
        assert !LuaGate.skip() : "a call in flight: the switch waits";
        LuaGate.idle = () -> true;
        LuaGate.frame();
        assert LuaGate.skip() : "idle and past the hold: off";
        LuaGate.asked();
        for (int i = 0; i < 30; i++) LuaGate.frame();
        assert !LuaGate.skip() : "held for 30 frames after the ask";
        LuaGate.frame();
        assert LuaGate.skip() : "the 31st frame switches off";
        LuaGate.asked();
        assert !LuaGate.skip() : "asked again";
    }

    static void skeletonGate() {
        SkeletonGate.stale = () -> 0;
        assert SkeletonGate.skip() : "no stale slot: skip";
        SkeletonGate.stale = () -> 2;
        assert !SkeletonGate.skip() : "stale slots: the original runs";
    }

    static void cardGate() {
        var got = new java.util.ArrayList<Integer>();
        CardGate.run(5, i -> i != 1, i -> i != 3, got::add);
        assert got.equals(java.util.List.of(0, 2, 4)) : "eligible and in view, in list order: " + got;
        assert !CardGate.enabled() : "held: off by default";
    }

    static void gateFails() {
        var g = new Gate("t");
        for (int i = 0; i < 4; i++) g.fail(new RuntimeException("x"));
        assert g.on : "four failures: still on";
        g.fail(new RuntimeException("x"));
        assert !g.on : "five failures: off";
    }
}
