package vp.perf;

import java.lang.invoke.VarHandle;
import viewpoint.platform.Pool;

public class PoolCapsTest {
    public static void main(String[] args) throws Exception {
        T.check(PoolCaps.capMib("PACKS", 0, 0) == 192 && PoolCaps.capMib("PACKS", 4, 4) == 1024, "PACKS by VRAM tier");
        T.check(PoolCaps.capMib("WALLS", 0, 1) == 112 && PoolCaps.capMib("WALLS", 3, 2) == 224 && PoolCaps.capMib("WALLS", 3, 3) == 256 && PoolCaps.capMib("WALLS", 2, 2) == 160, "WALLS by VRAM tier; 224/256 with RAM >= 3 and VRAM >= 2");
        T.check(PoolCaps.capMib("SHELL", 0, 0) == 96 && PoolCaps.capMib("SHELL", 2, 0) == 256 && PoolCaps.capMib("SHELL", 3, 0) == 0, "SHELL by RAM tier, 0 = unlimited");
        T.check(PoolCaps.capMib("FLOORS", 1, 4) == 96 && PoolCaps.capMib("CORPSES", 2, 0) == 192 && PoolCaps.capMib("MODEL_MESHES", 4, 0) == 0, "FLOORS, CORPSES, MODEL_MESHES");
        T.check(PoolCaps.capMib("CPU", 0, 0) == 96 && PoolCaps.capMib("CPU", 4, 0) == 320 && PoolCaps.capMib("TEXTURE_PACKS", 4, 0) == 256, "ranges end to end");
        T.check(PoolCaps.wallStepMib(128, 109, 2, false) == 160 && PoolCaps.wallStepMib(128, 100, 2, false) == 128, "85 % used: +32 MiB");
        T.check(PoolCaps.wallStepMib(224, 220, 2, false) == 224 && PoolCaps.wallStepMib(240, 239, 4, false) == 256, "up to 192/224/256");
        T.check(PoolCaps.wallStepMib(128, 120, 2, true) == 128, "not under VRAM pressure");
        T.check(PoolCaps.mostLayers(100, null, 256L << 20) == 2048, "min(2048, max(256, 3514)) = 2048");
        T.check(PoolCaps.mostLayers(100, null, 16L << 20) == 256 && PoolCaps.mostLayers(100, 200, 256L << 20) == 200, "floor 256; the mostLayers setting caps it");
        T.check(PoolCaps.mostLayers(3000, null, 256L << 20) == 3000, "never below Viewpoint's own");

        // with Viewpoint.jar: apply() on the real Pool objects, then reset(): every pool's limit and raised fields equal their earlier bits
        try {
            Class.forName("viewpoint.platform.Pool");
            PoolCaps.bind();
            Pool[] pools = PoolCaps.all();
            long[][] before = new long[pools.length][];
            for (int i = 0; i < pools.length; i++) before[i] = new long[] { PoolCaps.limitOf(pools[i]), PoolCaps.raisedOf(pools[i]) };
            PoolCaps.apply();
            for (Pool p : pools) {
                long t = PoolCaps.capMib(PoolCaps.keyOf(p), Tiers.ram(), Tiers.vram());
                if (t > 0) T.check(PoolCaps.capOf(p) == t << 20, "cap applied: " + PoolCaps.keyOf(p));
            }
            PoolCaps.reset();
            for (int i = 0; i < pools.length; i++)
                T.check(PoolCaps.limitOf(pools[i]) == before[i][0] && PoolCaps.raisedOf(pools[i]) == before[i][1], "restored bit for bit: " + PoolCaps.keyOf(pools[i]));
            T.check(PoolCaps.poolBytes() >= 0, "poolBytes");
        } catch (ClassNotFoundException e) { /* no jar: pure part only */ }
        System.out.println("PoolCapsTest ok");
    }
}
