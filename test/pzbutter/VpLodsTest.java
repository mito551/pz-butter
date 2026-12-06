package pzbutter;

import java.util.Arrays;

final class VpLodsTest {
  static void run() {
        VpGateConfig.CFG.resetForTest();
    // 40-triangle mesh: all three LODs are lod0 (meshes <= 48 triangles untouched)
    float[] small = grid(5, 4);
    int[] smallIdx = lastIdx;
    int[][] r = VpLods.build(small, smallIdx, t -> 255);
    VpT.check(Arrays.equals(r[0], smallIdx) && Arrays.equals(r[1], r[0]) && Arrays.equals(r[2], r[0]), "40 triangles: untouched");

    // subdivided cube: LOD1 shrinks below 85 %, faces stay apart, LOD2 is the 12-triangle box
    float[][] cm = boxMesh(1, 1, 1, 16);
    float[] cube = cm[0];
    int[] cubeIdx = toIdx(cm[1]);
    int cubeTris = cubeIdx.length / 3;
    int cf = VpLods.flags(cube, cubeIdx, t -> 255);
    VpT.check((cf & (VpLods.THIN | VpLods.ALPHA_CUTOUT | VpLods.EMISSIVE)) == 0, "cube: no flags");
    r = VpLods.build(cube, cubeIdx, t -> 255);
    int t1 = r[1].length / 3;
    VpT.check(t1 >= 12 && t1 < cubeTris * 85 / 100, "cube LOD1 kept: " + t1 + " of " + cubeTris);
    // faces stay apart: clustering one face alone yields A verts, all six faces yield 6 x A
    int a = clusterVerts(face0(cube, cubeIdx, cubeTris / 6));
    int b = clusterVerts(new Object[]{cube, cubeIdx});
    VpT.check(b == 6 * a, "box faces stay apart: " + b + " vs 6 x " + a);
    VpT.check(r[2].length == 36, "opaque cube LOD2 is the 6-face box (12 triangles)");

    // thin plank: THIN set, LOD1 not kept (== lod0), LOD2 is a re-cluster, not the box
    float[][] pm = boxMesh(0.05f, 1, 1, 8);
    float[] plank = pm[0];
    int[] plankIdx = toIdx(pm[1]);
    int pf = VpLods.flags(plank, plankIdx, t -> 255);
    VpT.check((pf & VpLods.THIN) != 0, "0.05 plank is thin");
    r = VpLods.build(plank, plankIdx, t -> 255);
    VpT.check(Arrays.equals(r[1], plankIdx), "plank LOD1 not kept: == lod0");
    int t2 = r[2].length / 3;
    VpT.check(t2 != 12 && t2 >= 8 && t2 < plankIdx.length / 3 * 80 / 100, "thin plank LOD2 is a re-cluster: " + t2);

    // alpha: 60 % of sampled centroids >= 200 -> cutout; 90 % -> not
    float[] m60 = grid(10, 3);
    int[] i60 = lastIdx;
    VpT.check((VpLods.flags(m60, i60, t -> t % 5 < 3 ? 255 : 0) & VpLods.ALPHA_CUTOUT) != 0, "60 % opaque: cutout");
    VpT.check((VpLods.flags(m60, i60, t -> t % 10 < 9 ? 255 : 0) & VpLods.ALPHA_CUTOUT) == 0, "90 % opaque: no cutout");

    // thin second rule: min < 0.14 with max >= 0.7
    {
      float[][] m = boxMesh(0.13f, 1, 1, 8);
      VpT.check((VpLods.flags(m[0], toIdx(m[1]), t -> 255) & VpLods.THIN) != 0, "0.13 plank: second thin rule");
      float[][] m2 = boxMesh(0.15f, 1, 1, 8);
      VpT.check((VpLods.flags(m2[0], toIdx(m2[1]), t -> 255) & VpLods.THIN) == 0, "0.15 plank: not thin");
    }

    // emissive: vertex flag bit 4 in float 8
    {
      float[] e = small.clone();
      e[8] = Float.intBitsToFloat(16);
      VpT.check((VpLods.flags(e, smallIdx, t -> 255) & VpLods.EMISSIVE) != 0, "emissive bit 4");
    }

    // box(): 6 faces, 12 triangles, bounds match
    {
      int[] out = new int[36];
      float[] verts = new float[24 * 9];
      int[] bi = VpLods.box(plank, plankIdx, verts);
      VpT.check(bi.length == 36, "box: 12 triangles");
      float[] bnd = boundsOf(verts, bi);
      float[] pb = boundsOf(plank, plankIdx);
      VpT.near(bnd[0], pb[0], 1e-4, "box bounds min x");
      VpT.near(bnd[4], pb[4], 1e-4, "box bounds max y");
      VpT.near(bnd[5], pb[5], 1e-4, "box bounds max z");
    }

    // uv bins split apart vertices the position cells would merge
    {
      float[] tv = same(0.0f, 0.2f, 0.5f);
      VpT.check(Arrays.equals(VpLods.cluster(tv, new int[]{0, 1, 2}, 8, 6, new float[tv.length]), new int[]{0, 1, 2}),
          "different uv bins: not merged");
      float[] tv2 = same(0.2f, 0.2f, 0.2f);
      VpT.check(VpLods.cluster(tv2, new int[]{0, 1, 2}, 8, 6, new float[tv2.length]).length == 0,
          "same position cell and uv bin: merged");
    }

    // material byte keeps vertices apart
    {
      float[] mv = same(0.2f, 0.2f, 0.2f);
      mv[8] = Float.intBitsToFloat(0 << 8);
      mv[17] = Float.intBitsToFloat(1 << 8);
      mv[26] = Float.intBitsToFloat(2 << 8);
      VpT.check(Arrays.equals(VpLods.cluster(mv, new int[]{0, 1, 2}, 8, 6, new float[mv.length]), new int[]{0, 1, 2}),
          "different material bytes: not merged");
    }

    System.out.println("LodsTest ok");
  }

  // ---- helpers

  static int[] lastIdx;

  /** n-quads-per-axis... grid(wQuad, hQuad) on z = 0, uv = grid, normal +z. */
  static float[] grid(int wq, int hq) {
    int w = wq + 1, h = hq + 1;
    float[] v = new float[w * h * 9];
    int p = 0;
    for (int j = 0; j < h; j++)
      for (int i = 0; i < w; i++) {
        v[p++] = (float) i / wq;
        v[p++] = (float) j / hq;
        v[p++] = 0;
        v[p++] = 0;
        v[p++] = 0;
        v[p++] = 1;
        v[p++] = (float) i / wq;
        v[p++] = (float) j / hq;
        v[p++] = 0;
      }
    int[] idx = new int[wq * hq * 6];
    int m = 0;
    for (int j = 0; j < hq; j++)
      for (int i = 0; i < wq; i++) {
        int b = j * w + i;
        idx[m++] = b;
        idx[m++] = b + 1;
        idx[m++] = b + w + 1;
        idx[m++] = b;
        idx[m++] = b + w + 1;
        idx[m++] = b + w;
      }
    lastIdx = idx;
    return v;
  }

  /** Axis-aligned box mesh, n x n quads per face, per-face constant uv (0.5, 0.5). sx,sy,sz = full sizes. */
  static float[][] boxMesh(float sx, float sy, float sz, int n) {
    float x1 = sx, y1 = sy, z1 = sz; // from 0
    // face table: o(3), a(3), b(3), normal(3) — a x b = normal (outward)
    float[] f = {
        x1, 0, 0, 0, sy, 0, 0, 0, sz, 1, 0, 0,   // +X
        0, 0, 0, 0, 0, sz, 0, sy, 0, -1, 0, 0,   // -X
        0, y1, 0, 0, 0, sz, sx, 0, 0, 0, 1, 0,   // +Y
        0, 0, 0, sx, 0, 0, 0, 0, sz, 0, -1, 0,   // -Y
        0, 0, z1, sx, 0, 0, 0, sy, 0, 0, 0, 1,   // +Z
        0, 0, 0, 0, sy, 0, sx, 0, 0, 0, 0, -1};  // -Z
    int vpf = (n + 1) * (n + 1);
    float[] v = new float[6 * vpf * 9];
    int[] idx = new int[6 * n * n * 6];
    int vp = 0, ip = 0;
    for (int face = 0; face < 6; face++) {
      int b = face * 12;
      int base = face * vpf;
      for (int j = 0; j <= n; j++)
        for (int i = 0; i <= n; i++) {
          float fi = (float) i / n, fj = (float) j / n;
          for (int k = 0; k < 3; k++) v[vp++] = f[b + k] + f[b + 3 + k] * fi + f[b + 6 + k] * fj;
          v[vp++] = f[b + 9];
          v[vp++] = f[b + 10];
          v[vp++] = f[b + 11];
          v[vp++] = 0.5f; // constant per-face uv
          v[vp++] = 0.5f;
          v[vp++] = 0;
        }
      for (int j = 0; j < n; j++)
        for (int i = 0; i < n; i++) {
          int s = base + j * (n + 1) + i;
          idx[ip++] = s;
          idx[ip++] = s + 1;
          idx[ip++] = s + (n + 1) + 1;
          idx[ip++] = s;
          idx[ip++] = s + (n + 1) + 1;
          idx[ip++] = s + (n + 1);
        }
    }
    return new float[][]{v, toFloats(idx)};
  }

  static float[] toFloats(int[] idx) {
    float[] f = new float[idx.length];
    for (int i = 0; i < idx.length; i++) f[i] = idx[i];
    return f;
  }

  static int[] toIdx(float[] f) {
    int[] idx = new int[f.length];
    for (int i = 0; i < f.length; i++) idx[i] = (int) f[i];
    return idx;
  }

  /** First face's submesh (faces are contiguous in boxMesh output). */
  static Object[] face0(float[] v, int[] idx, int trisPerFace) {
    return new Object[]{v, Arrays.copyOfRange(idx, 0, trisPerFace * 3)};
  }

  static int clusterVerts(Object[] mesh) {
    float[] v = (float[]) mesh[0];
    int[] idx = (int[]) mesh[1];
    float[] out = new float[v.length];
    int[] clustered = VpLods.cluster(v, idx, 8, 6, out);
    int max = -1;
    for (int i : clustered) max = Math.max(max, i);
    return max + 1;
  }

  static float[] same(float u0, float u1, float u2) {
    // three verts at the same position/normal, differing uv; flags carry distinct material bytes unless zeroed
    float[] v = new float[27];
    for (int i = 0; i < 3; i++) {
      int o = i * 9;
      v[o] = 0.5f;
      v[o + 1] = 0.5f;
      v[o + 2] = 0.5f;
      v[o + 3] = 0;
      v[o + 4] = 0;
      v[o + 5] = 1;
      v[o + 6] = i == 0 ? u0 : i == 1 ? u1 : u2;
      v[o + 7] = i == 0 ? u0 : i == 1 ? u1 : u2;
      v[o + 8] = 0;
    }
    return v;
  }

  static float[] boundsOf(float[] v, int[] idx) {
    float[] out = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
    for (int t : idx) {
      int o = t * 9;
      for (int k = 0; k < 3; k++) {
        out[k] = Math.min(out[k], v[o + k]);
        out[k + 3] = Math.max(out[k + 3], v[o + k]);
      }
    }
    return out;
  }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
