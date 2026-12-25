package pzbutter;

import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.util.function.LongToIntFunction;
import org.lwjgl.glfw.GLFW;

/**
 * windowFocusMemo: over X11 the question whether the window has the focus waits for the X server's answer, 54 us each (2026-12-25). The game asks after every poll, twice a frame, and
 * Viewpoint's mouse watch as often. One answer now serves both for 50 ms, so a lost focus is noticed that much later at most. Windows and Wayland answer from memory: nothing is kept there.
 */
public final class WindowFocus {
    private WindowFocus() {}

    static final Guard guard = Guard.auto("windowFocusMemo");
    static final String DISPLAY = "org/lwjglx/opengl/Display", MOUSE = "viewpoint/input/MouseUse";
    static LongToIntFunction system = w -> GLFW.glfwGetWindowAttrib(w, GLFW.GLFW_FOCUSED);
    static long holdNs = -1;
    private static long of, asked;
    private static int answer;

    /** glfwGetWindowAttrib where it is asked every frame. Render thread. */
    public static int ask(long window, int attribute) {
        if (attribute != GLFW.GLFW_FOCUSED) return GLFW.glfwGetWindowAttrib(window, attribute);
        if (!guard.on) return system.applyAsInt(window);
        if (holdNs < 0) holdNs = GLFW.glfwGetPlatform() == GLFW.GLFW_PLATFORM_X11 ? 50_000_000L : 0L;
        long now = System.nanoTime();
        if (window != of || now - asked >= holdNs) {
            answer = system.applyAsInt(window);
            of = window;
            asked = now;
        }
        return answer;
    }

    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        return Edit.in(bytes, loader, cls, cls.equals(DISPLAY) ? "processMessages" : "sample", Edit.at(1, Edit.call("org/lwjgl/glfw/GLFW", "glfwGetWindowAttrib", "(JI)I"),
            (cb, e, n) -> cb.invokestatic(ClassDesc.of(WindowFocus.class.getName()), "ask", ((InvokeInstruction) e).typeSymbol())));
    }
}
