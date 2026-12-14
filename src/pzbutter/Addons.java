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

    static final AddonGate.Cfg VP = new AddonGate.Cfg("PZ Butter Viewpoint", "vp", "modViewpoint", false, why -> "");
    static final AddonGate.Cfg SHELF = new AddonGate.Cfg("PZ Butter ShelfContents3D", "shelf", "modShelfContents3D", false, why -> "");
    static final AddonGate.Cfg KJEW = new AddonGate.Cfg("PZ Butter KJEW", "kjew", "modKJEveryWall3D", true, why -> " (target 0.8.7 expected)");
    static final AddonGate.Cfg XEG = new AddonGate.Cfg("PZ Butter XEG", "xeg", "modXensEnhancedGUIViewpoint", false, why -> "");
    static final AddonGate.Cfg ATM = new AddonGate.Cfg("PZ Butter ATM", "atm", "modViewpointAtmospherics", true,
        why -> why.startsWith("mismatch") ? "" : " (target 0.2.19 expected)");
    static final AddonGate.Cfg VH = new AddonGate.Cfg("PZ Butter VH", "vh", "modViewpointVehicleHandling", true,
        why -> " (target 0.2.19 expected)");
    /** The VPP target's modversion, as the off line reports it (set by VppState.start). */
    static volatile String vppFound = "unknown";
    static final AddonGate.Cfg VPP = new AddonGate.Cfg("PZ Butter VPP", "vpp", "modViewpointPhysicsProps", true,
        why -> " (target 3.3.1 expected, found " + vppFound + ")");

    /** A Viewpoint gap unit: held, and stays off while PZViewpointOptimizer is installed. */
    static AddonGate vpGap(String name) {
        AddonGate g = AddonGate.held(VP, name);
        if (g.on && !vpGapOn(true, vpOptimizerPresent())) g.off("PZViewpointOptimizer is installed");
        return g;
    }

    /** A Viewpoint gap unit runs only when its switch is set and the optimizer mod is absent. */
    static boolean vpGapOn(boolean property, boolean optimizer) { return property && !optimizer; }

    /** True when the PZViewpointOptimizer mod is on the classpath. */
    static boolean vpOptimizerPresent() {
        try { AddonGate.cls("pz.viewpoint.optimizer.OptimizerConfig"); return true; }
        catch (ClassNotFoundException e) { return false; }
    }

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
        add(Targets.Target.VIEWPOINT, VP, null);
        add(Targets.Target.SHELFCONTENTS3D, SHELF, null);
        add(Targets.Target.KJEVERYWALL3D, KJEW, null);
        add(Targets.Target.XENSENHANCEDGUIVIEWPOINT, XEG, null);
        add(Targets.Target.VIEWPOINTATMOSPHERICS, ATM, null);
        add(Targets.Target.VIEWPOINTVEHICLEHANDLING, VH, null);
        add(Targets.Target.VIEWPOINTPHYSICSPROPS, VPP, VppState::start);
    }
}
