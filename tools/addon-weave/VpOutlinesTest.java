package pzbutter;

import java.util.Arrays;

final class VpOutlinesTest {
    public static void main(String[] args) throws Exception {
        VpT.check(!VpOutlines.prune(0.8f, 0, 14f * 14f, 0.3f, 1f), "within 14 tiles: kept");
        VpT.check(VpOutlines.prune(0.8f, 0, 20.1f * 20.1f, 0.3f, 1f) && !VpOutlines.prune(0.8f, 0, 19.9f * 19.9f, 0.3f, 1f), "small: 14 + 6q");
        VpT.check(VpOutlines.prune(0.8f, 0, 34.1f * 34.1f, 1f, 1f) && !VpOutlines.prune(0.8f, 0, 33.9f * 33.9f, 1f, 1f), "medium: 22 + 12q");
        VpT.check(VpOutlines.prune(0.8f, 0, 52.1f * 52.1f, 2f, 1f) && !VpOutlines.prune(0.8f, 0, 51.9f * 51.9f, 2f, 1f), "large: 36 + 16q");
        VpT.check(VpOutlines.prune(0.8f, 0, 14.5f * 14.5f, 0.3f, 0f), "q = 0 under pressure: limit 14");
        VpT.check(!VpOutlines.prune(0f, 0, 99f * 99f, 0.3f, 1f) && !VpOutlines.prune(0.8f, 16, 99f * 99f, 0.3f, 1f) && !VpOutlines.prune(0.8f, 64, 99f * 99f, 0.3f, 1f), "no alpha, or flags & 80: kept");
        float[] p = VpOutlines.planes(identity16());
        VpT.check(!VpOutlines.outside(p, 0, 0, 0, 0.5f) && VpOutlines.outside(p, 3, 0, 0, 0.5f) && !VpOutlines.outside(p, 1.4f, 0, 0, 0.5f), "sphere vs clip box");
        VpT.check(Arrays.equals(VpOutlines.half(1920, 1080, 1), new int[]{960, 540}) && Arrays.equals(VpOutlines.half(1920, 1080, 2), new int[]{1920, 1080}) && Arrays.equals(VpOutlines.half(2, 9, 0), new int[]{2, 4}), "half on GPU tiers 0-1, only sides > 2");
        try { Class.forName("viewpoint.core.Frame"); VpOutlines.bind(); } catch (ClassNotFoundException e) { }
        System.out.println("OutlinesTest ok");
    }

    static float[] identity16() {
        float[] m = new float[16];
        m[0] = m[5] = m[10] = m[15] = 1;
        return m;
    }
}
