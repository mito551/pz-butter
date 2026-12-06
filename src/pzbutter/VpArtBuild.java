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
    byte[] out = new byte[ow * oh * 4];
    for (int y = 0; y < oh; y++) {
      for (int x = 0; x < ow; x++) {
        int sr = 0, sg = 0, sb = 0, sum = 0, n = 0;
        for (int dy = 0; dy < 2; dy++) {
          int sy = y * 2 + dy;
          if (sy >= h) continue;
          for (int dx = 0; dx < 2; dx++) {
            int sx = x * 2 + dx;
            if (sx >= w) continue;
            int p = (sy * w + sx) * 4;
            int a = img.px()[p + 3] & 255;
            sr += a * (img.px()[p] & 255);
            sg += a * (img.px()[p + 1] & 255);
            sb += a * (img.px()[p + 2] & 255);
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
    }
    return new Rgba(ow, oh, out);
  }

  /** Pads to a multiple of grain (at most 2016); edge pixels repeat 2 px into the padding, the rest stays transparent. */
  public static Rgba pad(Rgba img, int grain) {
    int tw = Math.min(roundUp(img.w(), grain), MAX_EDGE);
    int th = Math.min(roundUp(img.h(), grain), MAX_EDGE);
    byte[] out = new byte[tw * th * 4];
    for (int y = 0; y < th; y++) {
      for (int x = 0; x < tw; x++) {
        int sx = x < img.w() ? x : (x < img.w() + 2 ? img.w() - 1 : -1);
        int sy = y < img.h() ? y : (y < img.h() + 2 ? img.h() - 1 : -1);
        if (sx < 0 || sy < 0) continue;
        int p = (sy * img.w() + sx) * 4;
        int o = (y * tw + x) * 4;
        out[o] = img.px()[p];
        out[o + 1] = img.px()[p + 1];
        out[o + 2] = img.px()[p + 2];
        out[o + 3] = img.px()[p + 3];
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
    int bw = (img.w() + 3) / 4;
    for (int by = 0; by < img.h(); by += 4)
      for (int bx = 0; bx < img.w(); bx += 4)
        bc3Block(img, bx, by, dst, ((by / 4) * bw + bx / 4) * 16);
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

  // ---- BC3 (self-contained: the test JVM has no pzbutter classes on its classpath)

  private static void bc3Block(Rgba img, int bx, int by, byte[] dst, int off) {
    int w = img.w(), h = img.h();
    int xEnd = Math.min(bx + 4, w), yEnd = Math.min(by + 4, h);

    int a0 = 0, a1 = 255;
    for (int y = by; y < yEnd; y++)
      for (int x = bx; x < xEnd; x++) {
        int a = img.px()[(y * w + x) * 4 + 3] & 255;
        a0 = Math.max(a0, a);
        a1 = Math.min(a1, a);
      }
    int[] levels = new int[8];
    levels[0] = a0;
    if (a0 > a1) {
      for (int i = 1; i <= 6; i++) levels[i] = ((8 - i) * a0 + i * a1 + 4) / 8;
      levels[7] = a1;
    } else {
      for (int i = 1; i <= 5; i++) levels[i] = ((6 - i) * a0 + i * a1 + 3) / 6;
      levels[6] = 0;
      levels[7] = 255;
    }
    dst[off] = (byte) a0;
    dst[off + 1] = (byte) a1;
    long abits = 0;
    for (int t = 0, y = by; y < by + 4; y++)
      for (int x = bx; x < bx + 4; x++, t++) {
        int idx = 0;
        if (x < xEnd && y < yEnd) {
          int a = img.px()[(y * w + x) * 4 + 3] & 255;
          int best = Integer.MAX_VALUE;
          for (int i = 0; i < 8; i++) {
            int d = Math.abs(levels[i] - a);
            if (d < best) {
              best = d;
              idx = i;
            }
          }
        }
        abits |= (long) idx << (t * 3);
      }
    for (int k = 0; k < 6; k++) dst[off + 2 + k] = (byte) (abits >>> (k * 8));

    int c0 = -1, c1 = 1 << 24;
    for (int y = by; y < yEnd; y++)
      for (int x = bx; x < xEnd; x++) {
        int p = (y * w + x) * 4;
        int c = pack565(img.px()[p] & 255, img.px()[p + 1] & 255, img.px()[p + 2] & 255);
        c0 = Math.max(c0, c);
        c1 = Math.min(c1, c);
      }
    if (c0 < 0) {
      c0 = 0;
      c1 = 0;
    }
    dst[off + 8] = (byte) c0;
    dst[off + 9] = (byte) (c0 >> 8);
    dst[off + 10] = (byte) c1;
    dst[off + 11] = (byte) (c1 >> 8);
    int[][] pal = new int[4][3];
    pal[0] = expand565(c0);
    pal[1] = expand565(c1);
    if (c0 > c1) {
      for (int i = 1; i <= 2; i++)
        for (int ch = 0; ch < 3; ch++) pal[1 + i][ch] = (pal[0][ch] * (4 - i) + pal[1][ch] * i + 2) / 4;
      pal[3][0] = pal[3][1] = pal[3][2] = 0;
    } else {
      for (int ch = 0; ch < 3; ch++) pal[2][ch] = (pal[0][ch] + pal[1][ch]) / 2;
      pal[3][0] = pal[3][1] = pal[3][2] = 0;
    }
    long cbits = 0;
    for (int t = 0, y = by; y < by + 4; y++)
      for (int x = bx; x < bx + 4; x++, t++) {
        int idx = 0;
        if (x < xEnd && y < yEnd) {
          int p = (y * w + x) * 4;
          int r = img.px()[p] & 255, g = img.px()[p + 1] & 255, b = img.px()[p + 2] & 255;
          if (((r >> 3) << 11 | (g >> 2) << 5 | (b >> 3)) == 0) idx = 3; // black texels may use the black endpoint
          else {
            int best = Integer.MAX_VALUE;
            for (int i = 0; i < 3; i++) {
              int d = Math.abs(pal[i][0] - r) + Math.abs(pal[i][1] - g) + Math.abs(pal[i][2] - b);
              if (d < best) {
                best = d;
                idx = i;
              }
            }
          }
        }
        cbits |= (long) idx << (t * 2);
      }
    for (int k = 0; k < 4; k++) dst[off + 12 + k] = (byte) (cbits >>> (k * 8));
  }

  private static int pack565(int r, int g, int b) {
    return (r >> 3) << 11 | (g >> 2) << 5 | (b >> 3);
  }

  private static int[] expand565(int c) {
    int r = c >> 11 & 31, g = c >> 5 & 63, b = c & 31;
    return new int[]{r * 255 / 31, g * 255 / 63, b * 255 / 31};
  }

  // ---- pzbutter.Bc7 via reflection (absent in the test JVM and whenever core is not installed)

  private static volatile MethodHandle bc7;
  private static boolean bc7Probed;

  private static synchronized boolean bc7Ready() {
    if (!bc7Probed) {
      bc7Probed = true;
      try {
        Class<?> c = AddonGate.cls("pzbutter.Bc7");
        bc7 = MethodHandles.privateLookupIn(c, MethodHandles.lookup())
            .unreflect(c.getMethod("encodeTo", byte[].class, int.class, int.class, byte[].class));
      } catch (Throwable ignored) {
        bc7 = null;
      }
    }
    return bc7 != null;
  }
}
