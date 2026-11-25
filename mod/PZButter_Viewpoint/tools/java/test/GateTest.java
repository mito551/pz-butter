import vp.perf.*;

public class GateTest {
    public static void main(String[] args) throws Exception {
        failurePaths();
        luaGate();
        skeletonGate();
        gateFails();
        cardGate();
        animalHold();
        keepChunks();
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

    /** Viewpoint is not on this class path: the live lookups must fail closed (stock behaviour) and switch the item off. */
    static void failurePaths() {
        LuaGate.reset();
        assert !LuaGate.idle.getAsBoolean() : "no LuaTimes: not idle";
        assert !LuaGate.skip() : "and the item is off, so the original runs";
        LuaGate.reset();
        SkeletonGate.reset();
        assert SkeletonGate.stale.getAsInt() != 0 : "no SkeletonPort: not zero";
        assert !SkeletonGate.skip() : "and the item is off";
        SkeletonGate.reset();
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

    static void animalHold() {
        assert !AnimalHold.enabled() : "held: off by default";
        Object a = new Object();
        assert !AnimalHold.skip(a, true) : "off: a cull passes";
        AnimalHold.forceOn();
        long[] t = {0};
        AnimalHold.clock = () -> t[0];
        assert !AnimalHold.skip(a, true) : "never un-culled: the cull passes";
        assert !AnimalHold.skip(a, false) : "an un-cull always passes";
        t[0] = 1_999_000_000L;
        assert AnimalHold.skip(a, true) : "a cull 1999 ms after the un-cull is dropped";
        t[0] = 2_001_000_000L;
        assert !AnimalHold.skip(a, true) : "past 2000 ms it passes";
        assert !AnimalHold.skip(new Object(), true) : "another animal is not held";
    }

    static void keepChunks() {
        assert !KeepChunks.enabled() : "held: off by default";
        assert !KeepChunks.skipClear();
    }

    static void gateFails() {
        var g = new Gate("t");
        for (int i = 0; i < 4; i++) g.fail(new RuntimeException("x"));
        assert g.on : "four failures: still on";
        g.fail(new RuntimeException("x"));
        assert !g.on : "five failures: off";
    }
}
