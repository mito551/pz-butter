package pzbutter;

import java.util.List;

/** DevToggle: on, off, off, on per key, then the next key; a switch flips the key's guards and Settings, and back. */
final class DevToggleTest {
    static void run() {
        schedule();
        flips();
        glState();
        System.out.println("ok devToggle");
    }

    private static void schedule() {
        List<String> k = List.of("a", "b");
        String[] want = {null, "a", "a", null, null, "b", "b", null, null, "a"};
        for (int s = 0; s < want.length; s++)
            check(java.util.Objects.equals(DevToggle.offAt(k, s), want[s]), "segment " + s + " -> " + DevToggle.offAt(k, s));
        check(DevToggle.offAt(List.of(), 1) == null, "no keys, nothing off");
        check(DevToggle.parse(" a, ,b ").equals(List.of("a", "b")), "parse trims and drops empties");
    }

    private static void flips() {
        SelfTest.load("enabled=true\ninputLatch=true\n");   // an option, so the file can switch it on
        Guard g = new Guard("inputLatch");
        g.on = true;
        boolean before = Settings.flag("inputLatch");
        check(before, "inputLatch=true in the file reads on");
        DevToggle t = new DevToggle(List.of("inputLatch"), 1000, null);
        t.tick(0);                                     // segment 0: on
        check(g.on, "segment 0 keeps the guard on");
        t.tick(1000);                                  // segment 1: off
        check(!g.on && !Settings.flag("inputLatch"), "segment 1 switches guard and setting off");
        t.tick(3000);                                  // segment 3: on again
        check(g.on && Settings.flag("inputLatch") == before, "segment 3 restores guard and setting");
        t.tick(1000);
        t.restore();
        check(g.on && Settings.flag("inputLatch") == before, "restore puts everything back");
        Guard tripped = new Guard("inputLatch");   // a guard that was off stays off
        tripped.on = false;
        t.tick(1000);
        t.tick(3000);
        check(!tripped.on, "a guard that was off before the switch stays off");
        SelfTest.load("enabled=true\ninputLatch=true\ntreesInChunkTexture=true\n");
        Guard u = new Guard("treesInChunkTexture");
        u.on = true;
        DevToggle grp = new DevToggle(List.of("inputLatch+treesInChunkTexture"), 1000, null);
        grp.tick(1000);
        check(!g.on && !u.on && !Settings.flag("inputLatch") && !Settings.flag("treesInChunkTexture"), "a + group switches every key off together");
        grp.tick(3000);
        check(g.on && u.on && Settings.flag("inputLatch") && Settings.flag("treesInChunkTexture"), "and back on together");
        t.tick(1000);
        Guard late = Guard.auto("inputLatch");   // its class loads while the key is off
        check(!late.on, "built while off: off");
        t.tick(3000);
        check(late.on, "and on with the rest");
        Guard.ALL.remove(late);
        Guard.ALL.remove(u);
        Guard.ALL.remove(g);
        Guard.ALL.remove(tripped);
    }

    private static void glState() {
        DevToggle t = new DevToggle(List.of(DevToggle.GL_STATE), 1000, null);
        t.tick(1000);
        check(VpGlShadow.mute, "the state record answers nothing");
        t.tick(3000);
        check(!VpGlShadow.mute, "and answers again");
        t.tick(1000);
        t.restore();
        check(!VpGlShadow.mute, "also at the scene's end");
        boolean was = VpUniformsKept.gate.on;
        VpUniformsKept.gate.on = true;
        t = new DevToggle(List.of("vp.uniformsKept+" + DevToggle.GL_STATE), 1000, null);
        t.tick(1000);
        check(!VpUniformsKept.gate.on && VpGlShadow.mute, "another switch of the add-on, in a group");
        t.tick(3000);
        check(VpUniformsKept.gate.on && !VpGlShadow.mute, "both back");
        VpUniformsKept.gate.on = false;
        t.tick(1000);
        t.tick(3000);
        check(!VpUniformsKept.gate.on, "one that was off stays off");
        VpUniformsKept.gate.on = was;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("devToggle: " + what); }
}
