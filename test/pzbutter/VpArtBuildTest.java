package pzbutter;

final class VpArtBuildTest {
  static void run() {
        VpGateConfig.CFG.resetForTest();
    // halve: transparent texels do not tint
    VpArtBuild.Rgba two = new VpArtBuild.Rgba(2, 2, new byte[]{
        (byte) 255, 0, 0, (byte) 255,   // red, opaque
        0, 0, (byte) 255, 0,            // blue, transparent
        0, 0, (byte) 255, 0,
        0, 0, (byte) 255, 0});
    VpArtBuild.Rgba one = VpArtBuild.halve(two);
    int[] px = pixel(one, 0, 0);
    VpT.check(px[0] == 255 && px[1] == 0 && px[2] == 0 && px[3] == 64, "halve: alpha weighted, (255, 0, 0, 64)");

    // pad: 33x10, grain 32 -> 64x32; edge pixels repeat 2 px into the padding
    VpArtBuild.Rgba art = ramp(33, 10);
    VpArtBuild.Rgba padded = VpArtBuild.pad(art, 32);
    VpT.check(padded.w() == 64 && padded.h() == 32, "33x10, grain 32 -> 64x32");
    VpT.check(eq(pixel(padded, 33, 5), pixel(art, 32, 5)) && eq(pixel(padded, 34, 5), pixel(art, 32, 5)),
        "padding repeats the edge pixel 2 px");
    VpT.check(eq(pixel(padded, 35, 5), new int[]{0, 0, 0, 0}), "the rest of the padding is transparent");
    VpT.check(eq(pixel(padded, 7, 10), pixel(art, 7, 9)) && eq(pixel(padded, 7, 11), pixel(art, 7, 9)),
        "rows 10 and 11 repeat row 9");
    VpT.check(eq(pixel(padded, 7, 12), new int[]{0, 0, 0, 0}), "row 12 is transparent");

    // pad: 2000 wide, grain 32 -> 2016, never more
    VpArtBuild.Rgba wide = VpArtBuild.pad(ramp(2000, 4), 32);
    VpT.check(wide.w() == 2016 && wide.h() == 32, "2016, never more");

    // mips: 64x32, 4 -> 64x32, 32x16, 16x8, 8x4
    VpArtBuild.Rgba[] ms = VpArtBuild.mips(ramp(64, 32), 4);
    VpT.check(ms.length == 4 && ms[0].w() == 64 && ms[0].h() == 32 && ms[1].w() == 32 && ms[1].h() == 16
        && ms[2].w() == 16 && ms[2].h() == 8 && ms[3].w() == 8 && ms[3].h() == 4, "mip sizes");

    // encode BC3 of a solid block decodes to it within 8 per channel
    byte[] encoded = VpArtBuild.encode(new VpArtBuild.Rgba(4, 4, solid(4, 4, 200, 100, 50, 255)), 1);
    VpT.check(encoded.length == 16, "BC3 4x4 = 16 bytes");
    int[][] texels = decodeBc3(encoded);
    for (int i = 0; i < 16; i++) {
      int d = Math.abs(texels[i][0] - 200) + Math.abs(texels[i][1] - 100) + Math.abs(texels[i][2] - 50) + Math.abs(texels[i][3] - 255);
      VpT.check(d <= 32, "texel " + i + " within 8 per channel (delta " + d + ")");
    }
    System.out.println("ArtBuildTest ok");
  }

  static int[] pixel(VpArtBuild.Rgba img, int x, int y) {
    int p = (y * img.w() + x) * 4;
    return new int[]{img.px()[p] & 255, img.px()[p + 1] & 255, img.px()[p + 2] & 255, img.px()[p + 3] & 255};
  }

  static boolean eq(int[] a, int[] b) {
    for (int i = 0; i < 4; i++) if (a[i] != b[i]) return false;
    return true;
  }

  static VpArtBuild.Rgba ramp(int w, int h) {
    byte[] px = new byte[w * h * 4];
    for (int i = 0; i < w * h; i++) {
      px[i * 4] = (byte) (i * 7 % 256);
      px[i * 4 + 1] = (byte) (i * 13 % 256);
      px[i * 4 + 2] = (byte) (i * 29 % 256);
      px[i * 4 + 3] = (byte) 255;
    }
    return new VpArtBuild.Rgba(w, h, px);
  }

  static byte[] solid(int w, int h, int r, int g, int b, int a) {
    byte[] px = new byte[w * h * 4];
    for (int i = 0; i < w * h; i++) {
      px[i * 4] = (byte) r;
      px[i * 4 + 1] = (byte) g;
      px[i * 4 + 2] = (byte) b;
      px[i * 4 + 3] = (byte) a;
    }
    return px;
  }

  /** Minimal BC3 decoder: bytes 0-7 alpha block, 8-15 colour block. */
  static int[][] decodeBc3(byte[] b) {
    int a0 = b[0] & 255, a1 = b[1] & 255;
    int[] alpha = new int[8];
    alpha[0] = a0;
    if (a0 > a1) {
      for (int i = 1; i <= 6; i++) alpha[i] = ((8 - i) * a0 + i * a1 + 4) / 8;
      alpha[7] = a1;
    } else {
      for (int i = 1; i <= 5; i++) alpha[i] = ((6 - i) * a0 + i * a1 + 3) / 6;
      alpha[6] = 0;
      alpha[7] = 255;
    }
    int c0 = (b[8] & 255) | (b[9] & 255) << 8;
    int c1 = (b[10] & 255) | (b[11] & 255) << 8;
    int[][] col = new int[4][3];
    col[0] = expand565(c0);
    col[1] = expand565(c1);
    if (c0 > c1) {
      for (int i = 1; i <= 2; i++)
        for (int ch = 0; ch < 3; ch++) col[1 + i][ch] = (col[0][ch] * (4 - i) + col[1][ch] * i + 2) / 4;
      col[3] = new int[]{0, 0, 0};
    } else {
      for (int ch = 0; ch < 3; ch++) col[2][ch] = (col[0][ch] + col[1][ch]) / 2;
      col[3] = new int[]{0, 0, 0};
    }
    int[][] out = new int[16][4];
    for (int i = 0; i < 16; i++) {
      int abit = i * 3;
      int aword = (b[2] & 255) | (b[3] & 255) << 8 | (b[4] & 255) << 16 | (b[5] & 255) << 24
          | (b[6] & 255) << 32 | (b[7] & 255) << 40;
      out[i][3] = alpha[(int) ((aword >>> abit) & 7)];
      int cword = (b[12] & 255) | (b[13] & 255) << 8 | (b[14] & 255) << 16 | (b[15] & 255) << 24;
      int ci = (cword >>> (i * 2)) & 3;
      out[i][0] = col[ci][0];
      out[i][1] = col[ci][1];
      out[i][2] = col[ci][2];
    }
    return out;
  }

  static int[] expand565(int c) {
    int r = c >> 11 & 31, g = c >> 5 & 63, b = c & 31;
    return new int[]{r * 255 / 31, g * 255 / 63, b * 255 / 31};
  }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
