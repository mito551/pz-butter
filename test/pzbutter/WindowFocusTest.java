package pzbutter;

import java.util.function.LongToIntFunction;

/** windowFocusMemo: one answer for 50 ms, per window; the game's and Viewpoint's class take the edit. */
public final class WindowFocusTest {
    public static void run() throws Exception {
        LongToIntFunction was = WindowFocus.system; long hold = WindowFocus.holdNs; boolean on = WindowFocus.guard.on;
        int[] asked = {0, 1};
        try {
            WindowFocus.system = w -> { asked[0]++; return asked[1]; };
            WindowFocus.guard.on = true;
            WindowFocus.holdNs = 60_000_000_000L;
            assert WindowFocus.ask(7, 131073) == 1 && asked[0] == 1;
            asked[1] = 0;
            assert WindowFocus.ask(7, 131073) == 1 && asked[0] == 1 : "the answer is kept";
            assert WindowFocus.ask(8, 131073) == 0 && asked[0] == 2 : "another window has its own";
            asked[1] = 1;
            WindowFocus.guard.on = false;
            assert WindowFocus.ask(8, 131073) == 1 && asked[0] == 3 : "off: asked every time";
            WindowFocus.guard.on = true;
            WindowFocus.holdNs = 0;
            assert WindowFocus.ask(8, 131073) == 1 && asked[0] == 4 : "nothing is kept past its time";
        } finally { WindowFocus.system = was; WindowFocus.holdNs = hold; WindowFocus.guard.on = on; }
        String us = "pzbutter/WindowFocus", glfw = "org/lwjgl/glfw/GLFW", name = "glfwGetWindowAttrib";
        byte[] game;
        try (var in = ClassLoader.getSystemResourceAsStream(WindowFocus.DISPLAY + ".class")) { game = WindowFocus.rewrite(in.readAllBytes(), ClassLoader.getSystemClassLoader(), WindowFocus.DISPLAY); }
        assert VpJar.calls(game, "processMessages", us, "ask") == 1 && VpJar.calls(game, "processMessages", glfw, name) == 0;
        if (VpJar.missing("WindowFocusTest")) return;
        try (var l = new VpJar.Loader()) {
            byte[] mouse = l.with(WindowFocus.MOUSE, (b, x) -> WindowFocus.rewrite(b, x, WindowFocus.MOUSE)).own.get(WindowFocus.MOUSE);
            assert VpJar.calls(mouse, "sample", us, "ask") == 1 && VpJar.calls(mouse, "sample", glfw, name) == 0;
        }
        System.out.println("WindowFocusTest ok");
    }
}
