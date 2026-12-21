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
        boolean was = RenderPoolFixes.guard.on;
        try { corpseTransforms(); } finally { RenderPoolFixes.guard.on = was; }
    }

    static void corpseTransforms() {
        RenderPoolFixes.guard.on = false;   // key off: the hook leaves the params as stock does
        Body off = new Body();
        off.diedBoneTransforms = new Object[] {new Object()};
        RenderPoolFixes.releaseTempBodyParams(off);
        assert off.diedBoneTransforms != null : "guard off: stock";
        RenderPoolFixes.guard.on = true;
        Body b = new Body();
        RenderPoolFixes.releaseTempBodyParams(null);
        RenderPoolFixes.releaseTempBodyParams(b);   // no transforms: nothing to do
        assert b.diedBoneTransforms == null;
        // a body with pooled transforms: each is released once, the field is nulled, and a second call does nothing
        int[] rel = {0}; boolean[] free = {false};
        Object t = java.lang.reflect.Proxy.newProxyInstance(RenderPoolFixesTest.class.getClassLoader(), new Class<?>[] {zombie.util.IPooledObject.class}, (p, m, a) -> {
            switch (m.getName()) { case "isFree": return free[0]; case "release": rel[0]++; free[0] = true; return null; default: return null; }
        });
        b.diedBoneTransforms = new Object[] {t, null, t};
        RenderPoolFixes.releaseTempBodyParams(b);
        assert rel[0] == 1 && b.diedBoneTransforms == null : "released once (the second slot is already free), field nulled: " + rel[0];
        RenderPoolFixes.releaseTempBodyParams(b);
        assert rel[0] == 1;
    }
}
