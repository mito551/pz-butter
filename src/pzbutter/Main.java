package pzbutter;

public class Main {
    public static void main(String[] args) {
        DevAudit.report("main");
        java.util.Set<String> mods = ZbAccess.modSet();
        if (mods != null && !Preload.inModList(mods)) {
            ModWatch.guard.on = false;   // the one hook premain switches on, before the mod list exists
            Log.say("not in the active mod list; nothing is switched on");
            return;
        }
        Settings.load();
        if (Settings.enabled) {
            long t0 = System.nanoTime();
            int n = ZbAccess.retransformLoadedTargets();
            Log.say("patches: " + (n < 0 ? "no ZombieBuddy Instrumentation, early classes may stay unpatched"
                : "re-applied to " + n + " classes loaded before ZombieBuddy patched them (" + (System.nanoTime() - t0) / 1_000_000 + " ms)"));
        }
        Features.start(Features.ALL);
    }

    /** True when the system class loader can load the class (not initialised). */
    public static boolean classPresent(String name) {
        try { Class.forName(name, false, Main.class.getClassLoader()); return true; }
        catch (ClassNotFoundException | LinkageError e) { return false; }
    }
}
