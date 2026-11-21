package pzbutter;

import java.util.List;

/** Plan 30: hooks that ZbTransform calls from ZombieBuddy classes. Public so ZombieBuddy's classes can link to them. Never throw. */
public final class ZbHooks {
    private ZbHooks() {}

    /** Epoch ms of the last Loader.loadMods entry; 0 before it. */
    static volatile long loadModsAt;

    /** Site Loader.loadMods(List): records the entry and never skips the original. */
    public static boolean loadModsEnter(List<String> ids) {
        try {
            loadModsAt = System.currentTimeMillis();
            BootSampler.mark("zb.loadMods");
            BootDirPatches.startWalk(ids, true);
            if (Settings.flag("bootSampler")) {   // the dev recording also names the seam state (Log is not up at premain)
                Log.say("zb seam status " + new java.util.TreeMap<>(ZbTransform.status));
                for (String l : ZbTransform.probe) Log.say(l);
            }
        } catch (Throwable ignored) {}
        return false;
    }
}
