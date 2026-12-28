package pzbutter;

import imgui.ImGui;
import imgui.internal.ImGuiContext;

/**
 * Keeps Viewpoint's ImGui context alive while another mod opens an ImGui window. ZombieBuddy's window for approving Java mods destroys the current
 * context when it closes, and that was Viewpoint's: imgui-java hands out one shared ImGuiContext object, so Viewpoint cannot put back its own. Its
 * next window (on entering a world) then ended the game with "No current context" (2026-12-28: a mod was approved between two worlds).
 * Render thread only. Off: {@code -Dpzbutter.vp.imguiContext=false} or {@code overrides=-vp.imguiContext}.
 */
public final class VpImGui {
    private VpImGui() {}

    public static final AddonGate gate = AddonGate.shipped(Addons.VP, "imguiContext");
    /** Viewpoint's context, known after its first window; 0 before, and without Viewpoint. */
    private static long own;
    /** The other mod's context while Viewpoint draws; 0 for none. */
    private static long other;

    /** ImGui.createContext entry: with no context current, the new one becomes current, and closing it leaves Viewpoint's alone. */
    public static void beforeCreate() {
        try {
            if (own != 0 && current() == own) set(0);
        } catch (Throwable t) { gate.fail(t); }
    }

    /** ImGuiFrame.draw entry. */
    public static void beforeDraw() {
        if (!gate.on) return;
        try {
            other = current();
            if (own != 0 && other != own) set(own);
        } catch (Throwable t) { gate.fail(t); }
    }

    /** ImGuiFrame.draw exit. The first one that drew leaves its new context current; one that drew nothing leaves what was there. */
    public static void afterDraw() {
        if (!gate.on) return;
        try {
            if (own == 0 && current() != other) own = current();
            if (other != 0 && other != own) set(other);
        } catch (Throwable t) { gate.fail(t); }
    }

    private static long current() { return ImGui.getCurrentContext().ptr; }

    private static void set(long ptr) {
        ImGuiContext shared = ImGui.getCurrentContext();
        shared.ptr = ptr;
        ImGui.setCurrentContext(shared);
    }
}
