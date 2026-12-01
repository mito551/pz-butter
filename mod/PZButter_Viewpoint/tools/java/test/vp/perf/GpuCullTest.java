package vp.perf;

public class GpuCullTest {
  public static void main(String[] args) throws Exception {
    GpuCull.Dist d0 = GpuCull.dist(0, 1), d4 = GpuCull.dist(4, 1);
    T.near(d0.lod0(), 8, 1e-6, "LOD0 8 at tier 0");
    T.near(d4.lod0(), 22, 1e-6, "22 at tier 4");
    T.near(d0.lod1(), 16, 1e-6, "");
    T.near(d4.lod1(), 48, 1e-6, "");
    T.near(d0.shadow(), 14, 1e-6, "");
    T.near(d4.minCaster(), 0.2, 1e-6, "");
    T.near(d0.ratio(), 0.018, 1e-9, "tier 0 culls more");
    T.near(d4.ratio(), 0.006, 1e-9, "");
    T.near(GpuCull.dist(4, 0).lod0(), 8, 1e-6, "gpuScale 0 eases to tier 0 values");
    T.check(GpuCull.passKind("pack_shadow") == 2 && GpuCull.passKind("pack_outline") == 1
        && GpuCull.passKind("model_mask") == 1 && GpuCull.passKind("pack") == 0
        && GpuCull.passKind(null) == -1, "pass kind by name");
    float[] wide = boxPlanes(1000), narrow = boxPlanes(5), eye = {0, 0, 0};
    T.check(GpuCull.cullOrLod(new float[]{3, 0, 0, 4, 1, 1}, wide, eye, d0, 0, 0) == 0, "near: LOD0");
    T.check(GpuCull.cullOrLod(new float[]{10, 0, 0, 11, 1, 1}, wide, eye, d0, 0, 0) == 1, "past LOD0 distance: LOD1");
    T.check(GpuCull.cullOrLod(new float[]{30, 0, 0, 30.5f, 0.5f, 0.5f}, narrow, eye, d0, 0, 0) == -1, "outside the frustum");
    T.check(GpuCull.cullOrLod(new float[]{30, 0, 0, 30.5f, 0.5f, 0.5f}, wide, eye, d0, 0, 0) == -1, "past LOD1, size 0.5 < 0.85 and < 30 x 0.018");
    T.check(GpuCull.cullOrLod(new float[]{30, 0, 0, 30.5f, 0.5f, 0.5f}, wide, eye, d0, 0, 2) == 2
        && GpuCull.cullOrLod(new float[]{30, 0, 0, 30.5f, 0.5f, 0.5f}, wide, eye, d0, 0, 4) == 2, "thin or emissive: never size-culled");
    T.check(GpuCull.cullOrLod(new float[]{9, 0, 0, 10, 1, 1}, wide, eye, d0, 0, 2) == 0, "thin: LOD distances x 1.25 (10)");
    T.check(GpuCull.cullOrLod(new float[]{70, 0, 0, 70.6f, 0.6f, 0.6f}, wide, eye, d0, 1, 0) == -1
        && GpuCull.cullOrLod(new float[]{20, 0, 0, 20.6f, 0.6f, 0.6f}, wide, eye, d0, 1, 0) != -1, "outline: past max(12, 18), size 0.6 < 0.7 and < distance x 0.018");
    T.check(GpuCull.cullOrLod(new float[]{15, 0, 0, 16, 1, 1}, wide, eye, d0, 2, 0) == -1, "shadow: beyond 14");
    T.check(GpuCull.cullOrLod(new float[]{5, 0, 0, 6, 1, 1}, wide, eye, d0, 2, 0) == 1
        && GpuCull.cullOrLod(new float[]{7, 0, 0, 8, 1, 1}, wide, eye, d0, 2, 0) == 2, "shadow: LOD1 within 0.75 x LOD0 (6), else LOD2");
    float[][] many = new float[300][];
    for (int i = 0; i < 299; i++) many[i] = new float[]{900, 0, 0, 901, 1, 1};
    many[299] = new float[]{1, 0, 0, 2, 1, 1};
    T.check(GpuCull.cullOrLod(GpuCull.union(many), narrow, eye, d0, 0, 0) != -1, "bounds cover all 300 instances");
    System.out.println("GpuCullTest ok");
  }

  static float[] boxPlanes(float h) {
    return new float[]{
        1, 0, 0, -h,   // x <= h
        -1, 0, 0, -h,  // x >= -h
        0, 1, 0, -h,
        0, -1, 0, -h,
        0, 0, 1, -h,
        0, 0, -1, -h};
  }
}
