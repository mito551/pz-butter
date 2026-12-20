package pzbutter;

import java.util.ArrayDeque;

/** renderPoolLeakFix: oracle (references nulled, transforms released once) and probe (released == allocated). */
public final class RenderPoolFixesTest {
    static final class Rd { Object mesh = "m", slotData = "s", instData = "i"; float z = 3; }
    static final class Body { Object[] diedBoneTransforms; }

    static void run() {
        scrubNullsPooledRenderDataRefs();
        corpseTempTransformsReleasedOnce();
        System.out.println("RenderPoolFixesTest ok");
    }

    static void scrubNullsPooledRenderDataRefs() {
        ArrayDeque<Rd> pool = new ArrayDeque<>();
        for (int i = 0; i < 5; i++) pool.add(new Rd());
        RenderPoolFixes.scrub(pool, "mesh", "slotData", "instData", "noSuchField");
        for (Rd r : pool) assert r.mesh == null && r.slotData == null && r.instData == null && r.z == 3;
        RenderPoolFixes.scrub(java.util.List.of(), "mesh");
    }

    static void corpseTempTransformsReleasedOnce() {
        int[] released = {0};
        Object[] arr = {new Object(), null, new Object()};
        RenderPoolFixes.releaseAll(arr, o -> released[0]++);
        assert released[0] == 2;
        Body b = new Body();
        RenderPoolFixes.releaseTempBodyParams(null);
        RenderPoolFixes.releaseTempBodyParams(b);   // no transforms: nothing to do
        assert b.diedBoneTransforms == null;
    }
}
