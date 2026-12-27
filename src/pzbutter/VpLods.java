package pzbutter;

import java.util.Arrays;
import java.util.function.IntUnaryOperator;

/** G8 runtime LODs (pure): flags, vertex clustering, 6-face box, build. Vertex = 9 floats:
 * position 0-2, normal 3-5, uv 6-7, packed flags 8 (material byte = bits 8..15, emissive = bit 4). */
public final class VpLods {
  private VpLods() {}

  public static final int ALPHA_CUTOUT = 1, THIN = 2, EMISSIVE = 4;

  public static int flags(float[] v9, int[] idx, IntUnaryOperator alphaAt) {
    int f = 0;
    for (int i = 8; i < v9.length; i += 9) {
      if ((Float.floatToRawIntBits(v9[i]) & 16) != 0) {
        f |= EMISSIVE;
        break;
      }
    }
    float[] b = bounds(v9);
    float ex = b[3] - b[0], ey = b[4] - b[1], ez = b[5] - b[2];
    float mn = Math.min(ex, Math.min(ey, ez)), mx = Math.max(ex, Math.max(ey, ez));
    if (mx < 0.12f || (mn < 0.14f && mx >= 0.7f)) f |= THIN;
    int tris = idx.length / 3;
    int samples = Math.min(64, tris);
    if (samples > 0) {
      int opaque = 0;
      for (int s = 0; s < samples; s++) {
        if (alphaAt.applyAsInt(s * tris / samples) >= 200) opaque++;
      }
      if (opaque * 100 < samples * 85) f |= ALPHA_CUTOUT;
    }
    return f;
  }

  /** Clusters vertices by position cell, uv bin, box-face id and material byte; representative is
   * the first vertex of each group. Writes the compacted vertices into outVerts from index 0 and
   * returns the renumbered indices (degenerate triangles dropped). */
  public static int[] cluster(float[] v9, int[] idx, int cells, int uvBins, float[] outVerts) {
    return cluster(v9, idx, cells, uvBins, outVerts, bounds(v9));
  }

  private static int[] cluster(float[] v9, int[] idx, int cells, int uvBins, float[] outVerts, float[] b) {
    int n = v9.length / 9;
    // open-addressed long -> int table: no boxed keys
    int cap = 16;
    while (cap < n * 2) cap <<= 1;
    int mask = cap - 1;
    long[] tabK = new long[cap];
    int[] tabV = new int[cap];
    Arrays.fill(tabK, Long.MIN_VALUE);
    int[] map = new int[n];
    int used = 0;
    for (int i = 0, o = 0; i < n; i++, o += 9) {
      long k = key(v9, o, b, cells, uvBins);
      int slot = (int) ((k ^ (k >>> 16)) * 0x9E3779B9L) & mask;
      int rep;
      for (;;) {
        long ek = tabK[slot];
        if (ek == k) { rep = tabV[slot]; break; }
        if (ek == Long.MIN_VALUE) {
          rep = used++;
          tabK[slot] = k;
          tabV[slot] = rep;
          System.arraycopy(v9, o, outVerts, rep * 9, 9);
          break;
        }
        slot = (slot + 1) & mask;
      }
      map[i] = rep;
    }
    int[] out = new int[idx.length];
    int m = 0;
    for (int t = 0; t < idx.length; t += 3) {
      int a = map[idx[t]], c = map[idx[t + 1]], d = map[idx[t + 2]];
      if (a == c || c == d || a == d) continue;
      out[m++] = a;
      out[m++] = c;
      out[m++] = d;
    }
    return Arrays.copyOf(out, m);
  }

  private static long key(float[] v9, int o, float[] b, int cells, int uvBins) {
    long k = 0;
    k |= cell(v9[o], b[0], b[3], cells);
    k |= cell(v9[o + 1], b[1], b[4], cells) << 4;
    k |= cell(v9[o + 2], b[2], b[5], cells) << 8;
    k |= (long) bin(v9[o + 6], uvBins) << 12;
    k |= (long) bin(v9[o + 7], uvBins) << 15;
    k |= (long) faceId(v9[o + 3], v9[o + 4], v9[o + 5]) << 18;
    k |= (long) ((Float.floatToRawIntBits(v9[o + 8]) >>> 8) & 0xFF) << 21;
    return k;
  }

  /** Unclamped: the vertex sitting exactly on mx owns its own cell, so a 9-vertex axis over 8 cells
   * never merges its ends (a subdivided cube's interior pairs still merge). */
  private static int cell(float p, float mn, float mx, int cells) {
    float span = mx - mn;
    if (span <= 0) return 0;
    return (int) ((p - mn) / span * cells);
  }

  private static int bin(float u, int uvBins) {
    int b = (int) (u * uvBins);
    return Math.max(0, Math.min(uvBins - 1, b));
  }

  private static int faceId(float nx, float ny, float nz) {
    float ax = Math.abs(nx), ay = Math.abs(ny), az = Math.abs(nz);
    int axis = ax > ay ? (ax > az ? 0 : 2) : (ay > az ? 1 : 2);
    float n = axis == 0 ? nx : axis == 1 ? ny : nz;
    return axis * 2 + (n < 0 ? 1 : 0);
  }

  /** The 6-face bounding box: 24 vertices, 12 triangles. Each face's flat uv comes from the
   * largest triangle facing it (centroid uv), or (0,0) when none faces it. */
  public static int[] box(float[] v9, int[] idx, float[] outVerts) {
    float[] b = bounds(v9);
    float x0 = b[0], y0 = b[1], z0 = b[2], x1 = b[3], y1 = b[4], z1 = b[5];
    float sx = x1 - x0, sy = y1 - y0, sz = z1 - z0;
    // per face: o(3), a(3), b(3), n(3) — a x b = outward normal
    float[] f = {
        x1, y0, z0, 0, sy, 0, 0, 0, sz, 1, 0, 0,   // +X
        x0, y0, z0, 0, 0, sz, 0, sy, 0, -1, 0, 0,  // -X
        x0, y1, z0, 0, 0, sz, sx, 0, 0, 0, 1, 0,   // +Y
        x0, y0, z0, sx, 0, 0, 0, 0, sz, 0, -1, 0,  // -Y
        x0, y0, z1, sx, 0, 0, 0, sy, 0, 0, 0, 1,   // +Z
        x0, y0, z0, 0, sy, 0, sx, 0, 0, 0, 0, -1}; // -Z
    float[] uv = faceUvs(v9, idx, f);
    int[] out = new int[36];
    for (int face = 0; face < 6; face++) {
      int s = face * 12;
      for (int corner = 0; corner < 4; corner++) {
        int o = (face * 4 + corner) * 9;
        float fi = corner == 1 || corner == 2 ? 1 : 0;
        float fj = corner == 2 || corner == 3 ? 1 : 0;
        for (int k = 0; k < 3; k++) outVerts[o + k] = f[s + k] + f[s + 3 + k] * fi + f[s + 6 + k] * fj;
        outVerts[o + 3] = f[s + 9];
        outVerts[o + 4] = f[s + 10];
        outVerts[o + 5] = f[s + 11];
        outVerts[o + 6] = uv[face * 2];
        outVerts[o + 7] = uv[face * 2 + 1];
        outVerts[o + 8] = 0;
      }
      int q = face * 6;
      out[q] = face * 4;
      out[q + 1] = face * 4 + 1;
      out[q + 2] = face * 4 + 2;
      out[q + 3] = face * 4;
      out[q + 4] = face * 4 + 2;
      out[q + 5] = face * 4 + 3;
    }
    return out;
  }

  /** Largest triangle facing each face -> its centroid uv (axis-aligned normals checked directly, dead sqrt removed). */
  private static float[] faceUvs(float[] v9, int[] idx, float[] f) {
    float[] uv = new float[12];
    float b0 = 0, b1 = 0, b2 = 0, b3 = 0, b4 = 0, b5 = 0;
    final float THIRD = 1f / 3f;
    for (int t = 0; t + 2 < idx.length; t += 3) {
      int a = idx[t] * 9, c = idx[t + 1] * 9, d = idx[t + 2] * 9;
      float ax = v9[c] - v9[a], ay = v9[c + 1] - v9[a + 1], az = v9[c + 2] - v9[a + 2];
      float bx = v9[d] - v9[a], by = v9[d + 1] - v9[a + 1], bz = v9[d + 2] - v9[a + 2];
      float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
      if (nx > b0) { b0 = nx; uv[0] = (v9[a + 6] + v9[c + 6] + v9[d + 6]) * THIRD; uv[1] = (v9[a + 7] + v9[c + 7] + v9[d + 7]) * THIRD; }
      else if (-nx > b1) { b1 = -nx; uv[2] = (v9[a + 6] + v9[c + 6] + v9[d + 6]) * THIRD; uv[3] = (v9[a + 7] + v9[c + 7] + v9[d + 7]) * THIRD; }
      if (ny > b2) { b2 = ny; uv[4] = (v9[a + 6] + v9[c + 6] + v9[d + 6]) * THIRD; uv[5] = (v9[a + 7] + v9[c + 7] + v9[d + 7]) * THIRD; }
      else if (-ny > b3) { b3 = -ny; uv[6] = (v9[a + 6] + v9[c + 6] + v9[d + 6]) * THIRD; uv[7] = (v9[a + 7] + v9[c + 7] + v9[d + 7]) * THIRD; }
      if (nz > b4) { b4 = nz; uv[8] = (v9[a + 6] + v9[c + 6] + v9[d + 6]) * THIRD; uv[9] = (v9[a + 7] + v9[c + 7] + v9[d + 7]) * THIRD; }
      else if (-nz > b5) { b5 = -nz; uv[10] = (v9[a + 6] + v9[c + 6] + v9[d + 6]) * THIRD; uv[11] = (v9[a + 7] + v9[c + 7] + v9[d + 7]) * THIRD; }
    }
    return uv;
  }

  /** LOD0/LOD1/LOD2 index arrays per spec G8 (meshes <= 48 triangles untouched). */
  public static int[][] build(float[] v9, int[] idx, IntUnaryOperator alpha) {
    return build(v9, idx, alpha, null);
  }

  /** Same, and when vertsOut != null it receives {lod0 verts, lod1 verts, lod2 verts} (the compacted
   * buffers the index arrays refer to). */
  public static int[][] build(float[] v9, int[] idx, IntUnaryOperator alpha, float[][] vertsOut) {
    int tris = idx.length / 3;
    if (tris <= 48) {
      if (vertsOut != null) { vertsOut[0] = v9; vertsOut[1] = v9; vertsOut[2] = v9; }
      return new int[][]{idx, idx, idx};
    }
    int f = flags(v9, idx, alpha);
    boolean cutout = (f & ALPHA_CUTOUT) != 0, thin = (f & THIN) != 0;
    float[] v1 = new float[v9.length];
    int[] l1 = cluster(v9, idx, 8, 6, v1);
    int t1 = l1.length / 3;
    float[] v1F = v9;
    int[] l1F = idx;
    if (t1 >= 12 && t1 < tris * 85 / 100) {
      v1F = v1;
      l1F = l1;
    } else {
      t1 = tris;
    }
    float[] v2 = new float[v9.length];
    int[] l2;
    if (!thin && !cutout && t1 > 16) {
      l2 = box(v1F, l1F, v2);
    } else {
      l2 = cluster(v1F, l1F, 4, 4, v2);
      int t2 = l2.length / 3;
      if (!(t2 >= 8 && t2 < t1 * 80 / 100)) l2 = l1F;
    }
    if (vertsOut != null) {
      vertsOut[0] = v9;
      vertsOut[1] = v1F;
      vertsOut[2] = l2 == l1F ? v1F : v2;
    }
    return new int[][]{idx, l1F, l2};
  }

  /** {minX,minY,minZ,maxX,maxY,maxZ} over positions. */
  static float[] bounds(float[] v9) {
    float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
    for (int i = 0; i + 2 < v9.length; i += 9) {
      for (int k = 0; k < 3; k++) {
        b[k] = Math.min(b[k], v9[i + k]);
        b[k + 3] = Math.max(b[k + 3], v9[i + k]);
      }
    }
    return b;
  }
}
