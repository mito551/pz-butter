package pzbutter;

import java.lang.invoke.VarHandle;

final class VpPoolCapsTest {
    public static void main(String[] args) throws Exception {
        VpT.check(VpPoolCaps.trimmed(320, true) == 240 && VpPoolCaps.trimmed(320, false) == 320 && VpPoolCaps.trimmed(64, true) == 64 && VpPoolCaps.trimmed(80, true) == 64 && VpPoolCaps.trimmed(96, true) == 72, "CPU pool trim: a quarter, never under 64 MiB");
        VpT.check(VpPoolCaps.capMib("PACKS", 0, 0) == 192 && VpPoolCaps.capMib("PACKS", 4, 4) == 1024, "PACKS by VRAM tier");
        VpT.check(VpPoolCaps.capMib("WALLS", 0, 1) == 112 && VpPoolCaps.capMib("WALLS", 3, 2) == 224 && VpPoolCaps.capMib("WALLS", 3, 3) == 256 && VpPoolCaps.capMib("WALLS", 2, 2) == 160, "WALLS by VRAM tier; 224/256 with RAM >= 3 and VRAM >= 2");
        VpT.check(VpPoolCaps.capMib("SHELL", 0, 0) == 96 && VpPoolCaps.capMib("SHELL", 2, 0) == 256 && VpPoolCaps.capMib("SHELL", 3, 0) == 0, "SHELL by RAM tier, 0 = unlimited");
        VpT.check(VpPoolCaps.capMib("FLOORS", 1, 4) == 96 && VpPoolCaps.capMib("CORPSES", 2, 0) == 192 && VpPoolCaps.capMib("MODEL_MESHES", 4, 0) == 0, "FLOORS, CORPSES, MODEL_MESHES");
        VpT.check(VpPoolCaps.capMib("CPU", 0, 0) == 96 && VpPoolCaps.capMib("CPU", 4, 0) == 320 && VpPoolCaps.capMib("TEXTURE_PACKS", 4, 0) == 256, "ranges end to end");
        VpT.check(VpPoolCaps.wallStepMib(128, 109, 2, false) == 160 && VpPoolCaps.wallStepMib(128, 100, 2, false) == 128, "85 % used: +32 MiB");
        VpT.check(VpPoolCaps.wallStepMib(224, 220, 2, false) == 224 && VpPoolCaps.wallStepMib(240, 239, 4, false) == 256, "up to 192/224/256");
        VpT.check(VpPoolCaps.wallStepMib(128, 120, 2, true) == 128, "not under VRAM pressure");
        VpT.check(VpPoolCaps.mostLayers(100, null, 256L << 20) == 2048, "min(2048, max(256, 3514)) = 2048");
        VpT.check(VpPoolCaps.mostLayers(100, null, 16L << 20) == 256 && VpPoolCaps.mostLayers(100, 200, 256L << 20) == 200, "floor 256; the mostLayers setting caps it");
        VpT.check(VpPoolCaps.mostLayers(3000, null, 256L << 20) == 3000, "never below Viewpoint's own");

        // with Viewpoint.jar: apply() on the real Pool objects, then reset(): every pool's limit and raised fields equal their earlier bits
        try {
            Class.forName("viewpoint.platform.Pool");
            VpPoolCaps.bind();
            Object[] pools = VpPoolCaps.all();
            long[][] before = new long[pools.length][];
            for (int i = 0; i < pools.length; i++) before[i] = new long[] { VpPoolCaps.limitOf(pools[i]), VpPoolCaps.raisedOf(pools[i]) };
            VpPoolCaps.apply();
            for (Object p : pools) {
                long t = VpPoolCaps.capMib(VpPoolCaps.keyOf(p), VpTiers.ram(), VpTiers.vram());
                if (t > 0) VpT.check(VpPoolCaps.capOf(p) == t << 20, "cap applied: " + VpPoolCaps.keyOf(p));
            }
            VpPoolCaps.reset();
            for (int i = 0; i < pools.length; i++)
                VpT.check(VpPoolCaps.limitOf(pools[i]) == before[i][0] && VpPoolCaps.raisedOf(pools[i]) == before[i][1], "restored bit for bit: " + VpPoolCaps.keyOf(pools[i]));
            VpT.check(VpPoolCaps.poolBytes() >= 0, "poolBytes");
        } catch (ClassNotFoundException e) { /* no jar: pure part only */ }
        System.out.println("PoolCapsTest ok");
    }
}
