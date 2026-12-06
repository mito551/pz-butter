package pzbutter;

import java.util.ArrayList;
import java.util.List;

/**
 * Plan 39 T13: the Java add-ons that live inside PZ Butter. Each has a Targets entry (its target mod is enabled and its hidden
 * mod&lt;Target&gt; key is on), an {@link AddonGate.Cfg} for its item switches, and an optional start routine (was the add-on
 * jar's ZombieBuddy main) that runs once, when its target first counts as enabled.
 */
final class Addons {
    private Addons() {}

    private record Entry(Targets.Target target, AddonGate.Cfg cfg, Runnable start, boolean[] started) {}

    private static final List<Entry> ENTRIES = new ArrayList<>();

    static void add(Targets.Target target, AddonGate.Cfg cfg, Runnable start) {
        ENTRIES.add(new Entry(target, cfg, start, new boolean[1]));
    }

    /** Targets.recompute: follow the target flags; start what is newly enabled. */
    static void refresh(boolean[] enabled) {
        for (Entry e : ENTRIES) {
            boolean on = enabled[e.target.ordinal()];
            e.cfg.refresh(on);
            if (on && e.start != null && !e.started[0]) {
                e.started[0] = true;
                try { e.start.run(); } catch (Throwable t) { Log.say(e.cfg.tag + ": start failed: " + t); }
            }
        }
    }

    static {
        // one line per merged add-on, added by its merge commit
        add(Targets.Target.VIEWPOINT, VpGateConfig.CFG, null);
        add(Targets.Target.SHELFCONTENTS3D, ShelfGateConfig.CFG, null);
        add(Targets.Target.XENSENHANCEDGUIVIEWPOINT, XegGateConfig.CFG, null);
        add(Targets.Target.VIEWPOINTATMOSPHERICS, AtmGateConfig.CFG, null);
        add(Targets.Target.VIEWPOINTVEHICLEHANDLING, VhGateConfig.CFG, null);
        add(Targets.Target.VIEWPOINTPHYSICSPROPS, VppGateConfig.CFG, () -> VppMain.main(null));
    }
}
