package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;

/** C-577: Viewpoint's own Graphics.changed, hooked by the real ZombieBuddy: closing the settings window keeps a player pack's live sliders. */
final class VpPackLiveWeaveTest {
    private static Method changed, active;
    private static Field shown, defines, generation;

    public static void main(String[] args) throws Throwable {
        ClassLoader cl = VpPackLiveWeaveTest.class.getClassLoader();
        for (String n : new String[]{"Graphics", "SettingsWindow"}) Class.forName("viewpoint.platform." + n, false, cl);   // a loaded class is changed at once, others when they load
        Field f = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        f.setAccessible(true);
        f.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", cl); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
        VpT.check(!log.contains("ERROR") && log.contains("Transformed: viewpoint.platform.Graphics") && log.contains("Transformed: viewpoint.platform.SettingsWindow"), log);

        Class<?> g = Class.forName("viewpoint.platform.Graphics", true, cl), packs = Class.forName("viewpoint.platform.ShaderPacks");
        Method start = g.getDeclaredMethod("start", File.class), inUse = g.getDeclaredMethod("inUse");
        changed = g.getDeclaredMethod("changed");
        active = packs.getDeclaredMethod("active");
        shown = Class.forName("viewpoint.platform.SettingsWindow").getDeclaredField("shown");
        Class<?> act = Class.forName("viewpoint.platform.ShaderPacks$Active");
        defines = act.getDeclaredField("defines");
        generation = act.getDeclaredField("generation");
        for (AccessibleObject o : new AccessibleObject[]{start, inUse, changed, active, shown, defines, generation}) o.setAccessible(true);
        start.invoke(null, Files.createDirectories(Path.of(System.getProperty("java.io.tmpdir"), "vp-pack-live-" + ProcessHandle.current().pid())).toFile());

        window(true);
        VpT.check(live(), "the open window uses live sliders");
        window(false);
        VpT.check(!live(), "a pack of Viewpoint's own goes back to fixed values, as in stock");

        Object p = inUse.invoke(null);
        Field own = p.getClass().getDeclaredField("builtIn");
        own.setAccessible(true);
        own.setBoolean(p, false);
        window(false);
        VpT.check(!live(), "never opened with this pack: fixed values, as in stock");
        window(true);
        int n = generation();
        window(false);
        VpT.check(live() && generation() == n, "closing keeps the live sliders and asks for no new build");
        VpT.check(!(boolean) Class.forName("viewpoint.platform.SettingsWindow").getMethod("shown").invoke(null), "everyone else sees the window closed");
        window(true);
        VpT.check(live() && generation() == n, "opening again asks for no new build");

        VpPatches.packLiveGate.off("test");
        window(false);
        VpT.check(!live() && generation() > n, "switched off: stock");
        System.out.println("VpPackLiveWeaveTest ok");
    }

    /** What Viewpoint does when its settings window opens or closes. */
    private static void window(boolean open) throws Exception {
        shown.setBoolean(null, open);
        changed.invoke(null);
    }

    private static boolean live() throws Exception { return ((String) defines.get(active.invoke(null))).contains("uPackOptions"); }
    private static int generation() throws Exception { return generation.getInt(active.invoke(null)); }
}
