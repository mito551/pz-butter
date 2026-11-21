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
            if (Settings.flag("zbSeamProbe") || Settings.flag("bootSampler")) Log.say("zb seam status " + new java.util.TreeMap<>(ZbTransform.status));
            if (Settings.flag("zbSeamProbe")) {
                for (String l : ZbTransform.probe) Log.say(l);
                Log.say("zb loadMods enter (" + (ids == null ? -1 : ids.size()) + " ids)");
            }
        } catch (Throwable ignored) {}
        return false;
    }
}
