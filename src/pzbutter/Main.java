package pzbutter;

public class Main {
    /** enabled=false: the early-loaded classes whose patches the dev harness needs (Patches.Frame drives onFrameEnd). */
    static final java.util.Set<String> HARNESS_CLASSES = java.util.Set.of("zombie.GameWindow");

    public static void main(String[] args) {
        ZbAccess.audit("main");
        java.util.Set<String> mods = ZbAccess.modSet();
        if (mods != null && !Preload.inModList(mods)) {
            ModWatch.guard.on = false;   // the one hook premain switches on, before the mod list exists
            Log.say("not in the active mod list; nothing is switched on");
            return;
        }
        Settings.load();
        if (Settings.enabled) {
            if (Settings.flag("horde"))
                try { ZbAccess.applyHorde(null); } catch (Throwable t) { Log.say("horde: its own hooks were not installed: " + t); }
            long t0 = System.nanoTime();
            int n = ZbAccess.retransformLoadedTargets();
            Log.say("patches: " + (n < 0 ? "no ZombieBuddy Instrumentation, early classes may stay unpatched"
                : "re-applied to " + n + " classes loaded before ZombieBuddy patched them (" + (System.nanoTime() - t0) / 1_000_000 + " ms)"));
        } else if (Settings.flag("devAutoContinue") || Settings.frameLog) {
            // C-383: stock comparison arms still need the frame hook (auto-continue, scene marks, frames.out);
            // GameWindow loads before ZombieBuddy patches, so re-apply that one class and leave the rest stock.
            var harness = new java.util.HashSet<>(HARNESS_CLASSES);
            if (Settings.frameLog) harness.add("org.lwjglx.opengl.Display");   // present.out: the off arm's screen fps
            int n = ZbAccess.retransformLoadedTargets(harness);
            Log.say("patches: enabled=false, dev harness frame hook re-applied to " + n + " class" + (n == 1 ? "" : "es"));
        }
        Features.start(Features.ALL);
    }

    /** True when the system class loader can load the class (not initialised). */
    public static boolean classPresent(String name) {
        try { Class.forName(name, false, Main.class.getClassLoader()); return true; }
        catch (ClassNotFoundException | LinkageError e) { return false; }
    }
}
