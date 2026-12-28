package pzbutter;

import imgui.ImGui;
import imgui.internal.ImGuiContext;
import java.nio.file.Path;

/** VpImGui with the game's own ImGui library: Viewpoint's context lives through another mod's window. Viewpoint's part is played as ImGuiFrame.draw does it. */
final class VpImGuiTest {
    static boolean hooks = true;
    static ImGuiContext context;   // ImGuiFrame.context
    static long mine;

    static void viewpointDraws() {
        if (hooks) VpImGui.beforeDraw();
        ImGuiContext before = ImGui.getCurrentContext();
        if (context == null) {
            context = create();
            ImGui.setCurrentContext(context);
            mine = context.ptr;
            ImGui.getIO().setIniFilename(null);
            ImGui.getIO().getFonts().build();
        } else ImGui.setCurrentContext(context);
        assert ImGui.getCurrentContext().ptr == mine : "Viewpoint draws in " + ImGui.getCurrentContext().ptr + ", its own is " + mine;
        frame();
        if (before != null && before.ptr != 0) ImGui.setCurrentContext(before);
        if (hooks) VpImGui.afterDraw();
    }

    static ImGuiContext create() {
        if (hooks) VpImGui.beforeCreate();
        ImGuiContext before = ImGui.getCurrentContext(), made = ImGui.createContext();
        boolean switched = before != null && before.ptr != 0 && before.ptr != made.ptr && ImGui.getCurrentContext().ptr == before.ptr;
        if (switched) ImGui.setCurrentContext(made);
        ImGui.getIO().setIniFilename(null);   // else every window leaves an imgui.ini in the working folder
        if (switched) ImGui.setCurrentContext(before);
        return made;
    }

    static void frame() {
        ImGui.getIO().setDisplaySize(800, 600);
        ImGui.newFrame();
        ImGui.begin("w");
        ImGui.text("x");
        ImGui.end();
        ImGui.render();
    }

    /** ZombieBuddy's window; in between Viewpoint may draw. */
    static void otherWindow(boolean viewpointToo) {
        create();
        long theirs = ImGui.getCurrentContext().ptr;
        assert theirs != mine : "the other window draws in Viewpoint's context";
        ImGui.getIO().getFonts().build();
        for (int i = 0; i < 3; i++) {
            frame();
            if (viewpointToo) viewpointDraws();
            assert ImGui.getCurrentContext().ptr == theirs : "the other window's context is current again after Viewpoint's draw";
        }
        ImGui.destroyContext();
    }

    public static void main(String[] args) throws Exception {
        hooks = args.length == 0;   // any argument: without the hooks, which must fail
        Path game = Path.of(ImGui.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
        System.setProperty("imgui.library.path", game.resolve("natives").toString());
        otherWindow(false);   // before Viewpoint ever drew: nothing to keep
        ImGuiContext games = create();   // the game's own debug windows are on: ImGuiFrame.draw returns at once, that context is not Viewpoint's
        long theirs = games.ptr;
        if (hooks) { VpImGui.beforeDraw(); VpImGui.afterDraw(); }
        create();
        assert ImGui.getCurrentContext().ptr == theirs : "the game's context stays current when another one is made, as without us";
        ImGui.destroyContext();
        viewpointDraws();
        viewpointDraws();
        otherWindow(false);
        viewpointDraws();
        otherWindow(true);
        viewpointDraws();
        System.out.println("VpImGuiTest ok");
    }
}
