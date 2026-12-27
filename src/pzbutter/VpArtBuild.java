package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/** G8 texture build (CPU): crop, alpha-weighted halving, padding, mips, BC3/BC7 encode. Pure; only pzbutter.Bc7 is reached reflectively. */
public final class VpArtBuild {
  private VpArtBuild() {}

  public record Rgba(int w, int h, byte[] px) {}

  private static final int MAX_EDGE = 2016;

  /** Crop rectangle over PackData-style vertex floats (stride 9, u at +6, v at +7): {x, y, w, h}. */
  public static int[] drawnArea(Rgba img, float[] uvs) {
    float minU = Float.MAX_VALUE, minV = Float.MAX_VALUE, maxU = -Float.MAX_VALUE, maxV = -Float.MAX_VALUE;
    for (int i = 6; i + 1 < uvs.length; i += 9) {
      minU = Math.min(minU, uvs[i]);
      maxU = Math.max(maxU, uvs[i]);
      minV = Math.min(minV, uvs[i + 1]);
      maxV = Math.max(maxV, uvs[i + 1]);
    }
    int x = Math.max(0, (int) Math.floor(minU * img.w()));
    int y = Math.max(0, (int) Math.floor(minV * img.h()));
    int w = Math.min(img.w() - x, Math.max(1, (int) Math.ceil(maxU * img.w()) - x));
    int h = Math.min(img.h() - y, Math.max(1, (int) Math.ceil(maxV * img.h()) - y));
    return new int[]{x, y, w, h};
  }

  /** Alpha-weighted 2x2 halving: colour = sum(a*c)/sum(a), alpha = round(sum(a)/n). */
  public static Rgba halve(Rgba img) {
    int w = img.w(), h = img.h(), ow = (w + 1) / 2, oh = (h + 1) / 2;
    byte[] src = img.px();
    byte[] out = new byte[ow * oh * 4];
    int fullW = w >> 1, fullH = h >> 1, stride = w << 2;
    for (int y = 0; y < fullH; y++) {
      int r0 = (y << 1) * stride, r1 = r0 + stride, o = y * ow << 2;
      for (int x = 0; x < fullW; x++, r0 += 8, r1 += 8, o += 4) {
        int a0 = src[r0 + 3] & 255, a1 = src[r0 + 7] & 255, a2 = src[r1 + 3] & 255, a3 = src[r1 + 7] & 255;
        int sum = a0 + a1 + a2 + a3;
        if (sum == 1020) { // All 4 opaque: exact average with shifts, zero divisions
          out[o] = (byte) (((src[r0] & 255) + (src[r0 + 4] & 255) + (src[r1] & 255) + (src[r1 + 4] & 255)) >>> 2);
          out[o + 1] = (byte) (((src[r0 + 1] & 255) + (src[r0 + 5] & 255) + (src[r1 + 1] & 255) + (src[r1 + 5] & 255)) >>> 2);
          out[o + 2] = (byte) (((src[r0 + 2] & 255) + (src[r0 + 6] & 255) + (src[r1 + 2] & 255) + (src[r1 + 6] & 255)) >>> 2);
          out[o + 3] = (byte) 255;
        } else if (sum > 0) {
          int sr = a0 * (src[r0] & 255) + a1 * (src[r0 + 4] & 255) + a2 * (src[r1] & 255) + a3 * (src[r1 + 4] & 255);
          int sg = a0 * (src[r0 + 1] & 255) + a1 * (src[r0 + 5] & 255) + a2 * (src[r1 + 1] & 255) + a3 * (src[r1 + 5] & 255);
          int sb = a0 * (src[r0 + 2] & 255) + a1 * (src[r0 + 6] & 255) + a2 * (src[r1 + 2] & 255) + a3 * (src[r1 + 6] & 255);
          out[o] = (byte) (sr / sum);
          out[o + 1] = (byte) (sg / sum);
          out[o + 2] = (byte) (sb / sum);
          out[o + 3] = (byte) ((sum + 2) >>> 2);
        }
      }
      if (fullW < ow) halveEdge(src, w, h, ow, out, fullW, y);
    }
    if (fullH < oh) {
      for (int x = 0; x < ow; x++) halveEdge(src, w, h, ow, out, x, fullH);
    }
    return new Rgba(ow, oh, out);
  }

  private static void halveEdge(byte[] src, int w, int h, int ow, byte[] out, int x, int y) {
    int sr = 0, sg = 0, sb = 0, sum = 0, n = 0;
    for (int dy = 0; dy < 2; dy++) {
      int sy = y * 2 + dy;
      if (sy >= h) continue;
      for (int dx = 0; dx < 2; dx++) {
        int sx = x * 2 + dx;
        if (sx >= w) continue;
        int p = (sy * w + sx) * 4;
        int a = src[p + 3] & 255;
        sr += a * (src[p] & 255);
        sg += a * (src[p + 1] & 255);
        sb += a * (src[p + 2] & 255);
        sum += a;
        n++;
      }
    }
    int o = (y * ow + x) * 4;
    if (sum > 0) {
      out[o] = (byte) (sr / sum);
      out[o + 1] = (byte) (sg / sum);
      out[o + 2] = (byte) (sb / sum);
    }
    out[o + 3] = (byte) ((sum + n / 2) / n);
  }

  /** Pads to a multiple of grain (at most 2016); edge pixels repeat 2 px into the padding, the rest stays transparent. */
  public static Rgba pad(Rgba img, int grain) {
    int iw = img.w(), ih = img.h();
    int tw = Math.min(roundUp(iw, grain), MAX_EDGE);
    int th = Math.min(roundUp(ih, grain), MAX_EDGE);
    byte[] src = img.px();
    byte[] out = new byte[tw * th * 4];
    int copyW = Math.min(iw, tw), copyH = Math.min(ih, th);
    int padX = Math.min(2, Math.max(0, tw - iw));
    int padY = Math.min(2, Math.max(0, th - ih));
    int rowBytes = copyW << 2;
    for (int y = 0; y < copyH; y++) {
      int sOff = y * iw << 2, dOff = y * tw << 2;
      System.arraycopy(src, sOff, out, dOff, rowBytes);
      if (padX > 0 && iw > 0) {
        int lastS = sOff + ((iw - 1) << 2);
        byte r = src[lastS], g = src[lastS + 1], b = src[lastS + 2], a = src[lastS + 3];
        for (int k = 0; k < padX; k++) {
          int po = dOff + ((iw + k) << 2);
          out[po] = r; out[po + 1] = g; out[po + 2] = b; out[po + 3] = a;
        }
      }
    }
    if (padY > 0 && ih > 0) {
      int lastRow = (ih - 1) * tw << 2;
      int fullCopy = Math.min(tw, iw + padX) << 2;
      for (int k = 0; k < padY; k++) {
        System.arraycopy(out, lastRow, out, (ih + k) * tw << 2, fullCopy);
      }
    }
    return new Rgba(tw, th, out);
  }

  public static Rgba[] mips(Rgba img, int count) {
    Rgba[] out = new Rgba[count];
    out[0] = img;
    for (int i = 1; i < count; i++) out[i] = halve(out[i - 1]);
    return out;
  }

  /** 0 raw RGBA, 1 BC3, 2 BC7 (falls back to BC3 when pzbutter.Bc7 is absent — record the real format with actualFormat). */
  public static byte[] encode(Rgba img, int format) {
    if (format == 0) return img.px().clone();
    if (format == 2 && bc7Ready()) {
      try {
        byte[] dst = new byte[blocks(img) * 16];
        bc7.invoke(img.px(), img.w(), img.h(), dst);
        return dst;
      } catch (Throwable ignored) {
        // fall through to BC3
      }
    }
    byte[] dst = new byte[blocks(img) * 16];
    byte[] px = img.px();
    int w = img.w(), h = img.h(), bw = (w + 3) / 4;
    int[] levels = new int[8], pal = new int[12];
    for (int by = 0; by < h; by += 4)
      for (int bx = 0; bx < w; bx += 4)
        bc3Block(px, w, h, bx, by, dst, ((by >>> 2) * bw + (bx >>> 2)) << 4, levels, pal);
    return dst;
  }

  /** The format a cache entry must record: BC7 only when pzbutter.Bc7 is really loadable. */
  static int actualFormat(int format) {
    return format == 2 && !bc7Ready() ? 1 : format;
  }

  /** Size cap by raw setting: the spec names 512, 1024 and 2016. */
  public static int cap(int setting) {
    if (setting >= 2016) return 2016;
    if (setting >= 1024) return 1024;
    return 512;
  }

  private static int blocks(Rgba img) {
    return ((img.w() + 3) / 4) * ((img.h() + 3) / 4);
  }

  private static int roundUp(int v, int g) {
    return (v + g - 1) / g * g;
  }

  // ---- BC3 (self-contained, zero per-block array allocations)

  private static void bc3Block(byte[] px, int w, int h, int bx, int by, byte[] dst, int off, int[] levels, int[] pal) {
    int xEnd = Math.min(bx + 4, w), yEnd = Math.min(by + 4, h);

    int a0 = 0, a1 = 255, c0 = -1, c1 = 1 << 24;
    for (int y = by; y < yEnd; y++) {
      int row = (y * w + bx) << 2;
      for (int x = bx; x < xEnd; x++, row += 4) {
        int r = px[row] & 255, g = px[row + 1] & 255, b = px[row + 2] & 255, a = px[row + 3] & 255;
        if (a > a0) a0 = a;
        if (a < a1) a1 = a;
        int c = (r >> 3) << 11 | (g >> 2) << 5 | (b >> 3);
        if (c > c0) c0 = c;
        if (c < c1) c1 = c;
      }
    }
    if (c0 < 0) { c0 = 0; c1 = 0; }
    dst[off] = (byte) a0;
    dst[off + 1] = (byte) a1;
    long abits = 0;
    if (a0 != a1) {
      levels[0] = a0;
      for (int i = 1; i <= 6; i++) levels[i] = ((8 - i) * a0 + i * a1 + 4) >>> 3;
      levels[7] = a1;
      for (int t = 0, y = by; y < by + 4; y++) {
        int row = (y * w + bx) << 2;
        for (int x = bx; x < bx + 4; x++, t++, row += 4) {
          if (x < xEnd && y < yEnd) {
            int a = px[row + 3] & 255;
            int best = Integer.MAX_VALUE, idx = 0;
            for (int i = 0; i < 8; i++) {
              int d = levels[i] - a;
              if (d < 0) d = -d;
              if (d < best) { best = d; idx = i; }
            }
            abits |= (long) idx << (t * 3);
          }
        }
      }
    }
    for (int k = 0; k < 6; k++) dst[off + 2 + k] = (byte) (abits >>> (k * 8));

    dst[off + 8] = (byte) c0;
    dst[off + 9] = (byte) (c0 >> 8);
    dst[off + 10] = (byte) c1;
    dst[off + 11] = (byte) (c1 >> 8);
    long cbits = 0;
    if (c0 != c1) {
      int r0 = (c0 >> 11 & 31) * 255 / 31, g0 = (c0 >> 5 & 63) * 255 / 63, b0 = (c0 & 31) * 255 / 31;
      int r1 = (c1 >> 11 & 31) * 255 / 31, g1 = (c1 >> 5 & 63) * 255 / 63, b1 = (c1 & 31) * 255 / 31;
      pal[0] = r0; pal[1] = g0; pal[2] = b0;
      pal[3] = r1; pal[4] = g1; pal[5] = b1;
      pal[6] = (r0 * 3 + r1 + 2) >>> 2; pal[7] = (g0 * 3 + g1 + 2) >>> 2; pal[8] = (b0 * 3 + b1 + 2) >>> 2;
      for (int t = 0, y = by; y < by + 4; y++) {
        int row = (y * w + bx) << 2;
        for (int x = bx; x < bx + 4; x++, t++, row += 4) {
          if (x < xEnd && y < yEnd) {
            int r = px[row] & 255, g = px[row + 1] & 255, b = px[row + 2] & 255;
            int idx;
            if (((r >> 3) << 11 | (g >> 2) << 5 | (b >> 3)) == 0) idx = 3;
            else {
              int d0 = abs(pal[0] - r) + abs(pal[1] - g) + abs(pal[2] - b);
              int d1 = abs(pal[3] - r) + abs(pal[4] - g) + abs(pal[5] - b);
              int d2 = abs(pal[6] - r) + abs(pal[7] - g) + abs(pal[8] - b);
              idx = d0 <= d1 ? (d0 <= d2 ? 0 : 2) : (d1 <= d2 ? 1 : 2);
            }
            cbits |= (long) idx << (t << 1);
          }
        }
      }
    } else if (c0 == 0) {
      // All-black uniform block: black texels map to idx 3 in original loop
      for (int t = 0, y = by; y < by + 4; y++)
        for (int x = bx; x < bx + 4; x++, t++)
          if (x < xEnd && y < yEnd) cbits |= 3L << (t << 1);
    }
    for (int k = 0; k < 4; k++) dst[off + 12 + k] = (byte) (cbits >>> (k * 8));
  }

  private static int abs(int v) { return v < 0 ? -v : v; }

  // ---- pzbutter.Bc7 via reflection (absent in the test JVM and whenever core is not installed)

  private static volatile MethodHandle bc7;
  private static volatile boolean bc7Probed;

  private static boolean bc7Ready() {
    if (!bc7Probed) {
      synchronized (VpArtBuild.class) {
        if (!bc7Probed) {
          try {
            Class<?> c = AddonGate.cls("pzbutter.Bc7");
            bc7 = MethodHandles.privateLookupIn(c, MethodHandles.lookup())
                .unreflect(c.getMethod("encodeTo", byte[].class, int.class, int.class, byte[].class));
          } catch (Throwable ignored) {
            bc7 = null;
          }
          bc7Probed = true;
        }
      }
    }
    return bc7 != null;
  }
}
