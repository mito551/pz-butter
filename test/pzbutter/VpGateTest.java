package pzbutter;


final class VpGateTest {
    static void run() throws Exception {
        Addons.VP.resetForTest();
        failurePaths();
        luaGate();
        skeletonGate();
        try { lostBones(); } catch (Exception | Error e) { throw e; } catch (Throwable t) { throw new Exception(t); }
        gateFails();
        cardGate();
        animalHold();
        keepChunks();
        lightSplit();
        packLamp();
        gapGate();
        System.out.println("GateTest ok");
    }

    static void check(boolean ok, String what) { assert ok : what; }

    static void gapGate() {
        check(Addons.vpGapOn(true, false) && !Addons.vpGapOn(true, true) && !Addons.vpGapOn(false, false), "gap gate");
        AddonGate g = new AddonGate(Addons.VP, "probe");
        try { AddonGate.staticField(String.class, "noSuchField", int.class); } catch (ReflectiveOperationException e) { g.off("cannot bind: " + e); }
        check(!g.on, "a missing member turns the unit off without throwing");
    }

    /** The held per-minute report (-Dpzbutter.vp.partsSum): the light split and the card counter. */
    static void lightSplit() {
        assert !VpLightSplit.gate.on : "held without its property";
        VpLightSplit.gate.on = true;
        long[] now = {0};
        java.util.List<String> lines = new java.util.ArrayList<>();
        VpLightSplit.clock = () -> now[0];
        VpLightSplit.sink = lines::add;
        VpLightSplit.reset();
        // two frames: lamps 2 ms then 1 ms, daylight 5 ms once; lamps (slot 0) is the first call of a frame
        VpLightSplit.begin(0); now[0] = 2_000_000; VpLightSplit.end(0);
        VpLightSplit.begin(6); now[0] = 7_000_000; VpLightSplit.end(6);
        VpLightSplit.begin(0); now[0] = 8_000_000; VpLightSplit.end(0);
        VpLightSplit.cards(10, 4);
        assert lines.isEmpty() : "nothing before the minute ends";
        now[0] = 60_100_000_000L;
        VpLightSplit.begin(0);   // the frame that ends the window prints it first
        assert lines.size() == 4 : lines;
        assert lines.get(0).contains("60 s") && lines.get(0).contains("2 frames") : lines.get(0);
        assert lines.get(1).contains("lamps avg 1.50 ms worst 2.00 ms") : lines.get(1);
        assert lines.get(2).contains("daylight avg 5.00 ms worst 5.00 ms") : lines.get(2);
        assert lines.get(3).contains("5.0 added per frame, 2.0 of them in the corpse view (60 % off screen)") : lines.get(3);
        // the new window started with that frame; a backward clock never counts negative
        now[0] -= 1_000_000; VpLightSplit.end(0);
        lines.clear();
        now[0] += 61_000_000_000L; VpLightSplit.begin(0);
        assert lines.size() == 2 && lines.get(1).contains("lamps avg 0.00") : lines;
        VpLightSplit.gate.on = false;
    }

    static void packLamp() {
        String line = "return min(vp_lampField(i, pos, n), vp_lampShadow(i, pos, n));";
        String text = "a\n  " + line + "\nb\n";
        assert !VpPatches.PackLamp.gate.on : "held without its property";
        assert VpPatches.PackLamp.patch("iris/mesh_fragment.glsl", text) == text : "off: untouched";
        VpPatches.PackLamp.gate.on = true;
        assert VpPatches.PackLamp.patch("iris/mesh_fragment.glsl", text).equals("a\n  return vp_lampShadow(i, pos, n);\nb\n");
        assert VpPatches.PackLamp.patch("iris/far_fragment.glsl", text) == text : "other pieces untouched";
        assert VpPatches.PackLamp.patch("iris/mesh_fragment.glsl", text + text).equals(text + text) : "twice: all or nothing";
        assert VpPatches.PackLamp.patch("iris/mesh_fragment.glsl", "nothing").equals("nothing");
        assert VpPatches.PackLamp.patch("iris/mesh_fragment.glsl", null) == null;
        VpPatches.PackLamp.gate.on = false;
    }

    static void luaGate() {
        VpLuaGate.reset();
        VpLuaGate.idle = () -> true;
        assert VpLuaGate.skip() : "nothing asked: skip the timing";
        VpLuaGate.asked();
        assert !VpLuaGate.skip() : "asked: time the calls";
        VpLuaGate.idle = () -> false;
        for (int i = 0; i < 100; i++) VpLuaGate.frame();
        assert !VpLuaGate.skip() : "a call in flight: the switch waits";
        VpLuaGate.idle = () -> true;
        VpLuaGate.frame();
        assert VpLuaGate.skip() : "idle and past the hold: off";
        VpLuaGate.asked();
        for (int i = 0; i < 30; i++) VpLuaGate.frame();
        assert !VpLuaGate.skip() : "held for 30 frames after the ask";
        VpLuaGate.frame();
        assert VpLuaGate.skip() : "the 31st frame switches off";
        VpLuaGate.asked();
        assert !VpLuaGate.skip() : "asked again";
    }

    /** Viewpoint is not on this class path: the live lookups must fail closed (stock behaviour) and switch the item off. */
    static void failurePaths() {
        VpLuaGate.reset();
        assert !VpLuaGate.idle.getAsBoolean() : "no LuaTimes: not idle";
        assert !VpLuaGate.skip() : "and the item is off, so the original runs";
        VpLuaGate.reset();
        VpPatches.SkeletonGate.reset();
        assert VpPatches.SkeletonGate.stale.getAsInt() != 0 : "no SkeletonPort: not zero";
        assert !VpPatches.SkeletonGate.skip() : "and the item is off";
        VpPatches.SkeletonGate.reset();
    }

    static final class Slot { zombie.core.skinnedmodel.animation.AnimationPlayer player; Object owner; }
    static final class Slots {
        final java.util.Map<Object, Slot> slots = new java.util.IdentityHashMap<>();
        void drop(Slot s) { slots.remove(s.owner, s); }
    }

    /** A posed slot whose animation player went through the pool is dropped; one with its bones stays. */
    static void lostBones() throws Throwable {
        VpPatches.LostBones.resolve(Slots.class, Slot.class);
        var all = new Slots(); var s = new Slot();
        s.owner = "zombie"; all.slots.put(s.owner, s);
        s.player = (zombie.core.skinnedmodel.animation.AnimationPlayer) ModScanTest.unsafe().allocateInstance(zombie.core.skinnedmodel.animation.AnimationPlayer.class);
        s.player.boneTransforms = new zombie.core.skinnedmodel.animation.AnimatorsBoneTransform[0];
        VpPatches.LostBones.asked(all, s.owner);
        assert all.slots.size() == 1 && !VpPatches.LostBones.skip(s) : "bones there: untouched";
        s.player.boneTransforms = null;
        assert VpPatches.LostBones.skip(s) : "nothing to hand back";
        VpPatches.LostBones.asked(all, "another");
        assert all.slots.size() == 1 : "another zombie's slot stays";
        VpPatches.LostBones.asked(all, s.owner);
        assert all.slots.isEmpty() : "dropped";
    }

    static void skeletonGate() {
        VpPatches.SkeletonGate.stale = () -> 0;
        assert VpPatches.SkeletonGate.skip() : "no stale slot: skip";
        VpPatches.SkeletonGate.stale = () -> 2;
        assert !VpPatches.SkeletonGate.skip() : "stale slots: the original runs";
    }

    static void cardGate() {
        var got = new java.util.ArrayList<Integer>();
        VpCardGate.run(5, i -> i != 1, i -> i != 3, got::add);
        assert got.equals(java.util.List.of(0, 2, 4)) : "eligible and in view, in list order: " + got;
        assert !VpCardGate.enabled() : "held: off by default";
    }

    static void animalHold() {
        assert !VpPatches.AnimalHold.enabled() : "held: off by default";
        Object a = new Object();
        assert !VpPatches.AnimalHold.skip(a, true) : "off: a cull passes";
        VpPatches.AnimalHold.forceOn();
        long[] t = {0};
        VpPatches.AnimalHold.clock = () -> t[0];
        assert !VpPatches.AnimalHold.skip(a, true) : "never un-culled: the cull passes";
        assert !VpPatches.AnimalHold.skip(a, false) : "an un-cull always passes";
        t[0] = 1_999_000_000L;
        assert VpPatches.AnimalHold.skip(a, true) : "a cull 1999 ms after the un-cull is dropped";
        t[0] = 2_001_000_000L;
        assert !VpPatches.AnimalHold.skip(a, true) : "past 2000 ms it passes";
        assert !VpPatches.AnimalHold.skip(new Object(), true) : "another animal is not held";
    }

    static void keepChunks() {
        assert !VpPatches.KeepChunks.enabled() : "held: off by default";
        assert !VpPatches.KeepChunks.skipClear();
    }

    static void gateFails() {
        var g = new AddonGate(Addons.VP, "t");
        for (int i = 0; i < 4; i++) g.fail(new RuntimeException("x"));
        assert g.on : "four failures: still on";
        g.fail(new RuntimeException("x"));
        assert !g.on : "five failures: off";
    }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
