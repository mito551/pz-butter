package pzbutter;

import org.lwjgl.system.MemoryUtil;

/** VpEntitiesFast: tangents, corpse distances and effect names as before. */
public final class VpEntitiesFastTest {
    public static void run() throws Exception {
        tangentsAreKept();
        corpsesOutOfReach();
        effectNames();
        installedMod();
        System.out.println("VpEntitiesFastTest ok");
    }

    static void tangentsAreKept() {
        int before = VpEntitiesFast.tangents;
        for (int i = 0; i < 100; i++) for (float d : new float[] {1.3f, 24f}) assert VpEntitiesFast.tanDeg(d) == Math.tan(Math.toRadians(d));
        assert VpEntitiesFast.tangents == before + 2;
        for (float d = -1; d < 45; d += 0.1f) assert VpEntitiesFast.tanDeg(d) == Math.tan(Math.toRadians(d));
    }

    static void corpsesOutOfReach() {
        for (float limit = 2; limit <= 40; limit++) for (float s = 0; s < 2000; s += 0.7f) assert (float) VpEntitiesFast.corpseRoot(s) >= limit == (float) Math.sqrt(s) >= limit;
        assert VpEntitiesFast.corpseRoot(1500) == Math.sqrt(1500);
    }

    static void effectNames() {
        long at = MemoryUtil.nmemCalloc(1, 32);
        try {
            for (String s : new String[] {"FMOD Pan", "FMOD Pan2", "FMOD Pa", "", "Steam Audio Spatializer", "FMOD pan", "FMOD Panner"}) {
                MemoryUtil.memSet(at, 0, 32);
                MemoryUtil.memUTF8(s, true, MemoryUtil.memByteBuffer(at, 32));
                assert VpEntitiesFast.isFmodPan(at) == MemoryUtil.memUTF8(at).equals("FMOD Pan") : s;
            }
        } finally { MemoryUtil.nmemFree(at); }
    }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpEntitiesFastTest")) return;
        try (var l = new VpJar.Loader().with(VpEntitiesFast.HEADLIGHTS, VpEntitiesFast::rewriteHeadlights).with(VpEntitiesFast.CORPSES, VpEntitiesFast::rewriteCorpses).with(VpEntitiesFast.SOUND, VpEntitiesFast::rewriteSound)) {
            assert VpJar.calls(l.own.get(VpEntitiesFast.SOUND), "visit", "org/lwjgl/system/MemoryUtil", "memUTF8") == 0;
            assert VpJar.calls(l.own.get(VpEntitiesFast.HEADLIGHTS), null, "pzbutter/VpEntitiesFast", "tanDeg") == 3;
        }
    }
}
