package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;

/** G7b floorBc — floor arrays as BC3 blocks, encoded on the GPU into layer index % 32 (held). */
public final class VpFloorBc {
  private VpFloorBc() {}

  public static final AddonGate gate = Addons.vpGap("floorBc");

  static {
    // vpFloorBc (V6): the setting switches the held add-on on; PZViewpointOptimizer still keeps it off
    if (!gate.on && Addons.vpGapOn(Settings.flag("vpFloorBc"), Addons.vpOptimizerPresent())) gate.on = true;
  }

  /** BC3 needs the slice sides at least 64 and a multiple of 4; surface arrays only in BC7. */
  public static boolean eligible(int w, int h, boolean surfaceArray, int format) {
    if (w < 64 || h < 64) return false;
    if ((w & 3) != 0 || (h & 3) != 0) return false;
    if (surfaceArray) return format == 2;
    return format == 1 || format == 2;
  }

  /** Compressed bytes of one slice: ceil(w/4) x ceil(h/4) blocks of 16, one per mip, x2 for surface arrays. */
  public static long sliceBytes(int w, int h, int mips, boolean surfaceArray) {
    long bytes = 0;
    for (int m = 0; m < mips; m++) {
      int mw = Math.max(1, w >> m), mh = Math.max(1, h >> m);
      bytes += (long) ((mw + 3) >> 2) * ((mh + 3) >> 2) * 16;
    }
    return surfaceArray ? bytes * 2 : bytes;
  }

  // ---------------------------------------------------------------- held wiring

  static final String SOURCE = """
      #version 430
      layout(local_size_x = 64) in;
      layout(std430, binding = 0) writeonly buffer Out { uvec4 blocks[]; };
      layout(rgba8, binding = 2) readonly uniform image2D src;
      uniform ivec2 size;
      int R5(int i) { return (i * 31 + 127) / 255; }
      int R6(int i) { return (i * 63 + 127) / 255; }
      int ex5(int v) { return (v << 3) | (v >> 2); }
      int ex6(int v) { return (v << 2) | (v >> 4); }
      void main() {
          int bw = (size.x + 3) >> 2, bh = (size.y + 3) >> 2;
          if (gl_GlobalInvocationID.x >= uint(bw * bh)) return;
          int bx = int(gl_GlobalInvocationID.x) % bw, by = int(gl_GlobalInvocationID.x) / bw;
          int pr[16], pg[16], pb[16], pa[16];
          int aMin = 255, aMax = 0, rMin = 255, rMax = 0, gMin = 255, gMax = 0, bMin = 255, bMax = 0;
          int sr = 0, sg = 0, sb = 0, srg = 0, srb = 0, sgb = 0;
          for (int i = 0; i < 16; i++) {
              int x = min((bx << 2) + (i & 3), size.x - 1), y = min((by << 2) + (i >> 2), size.y - 1);
              uvec4 c = uvec4(imageLoad(src, ivec2(x, y)) * 255.0 + 0.5);
              uint v = c.x | (c.y << 8) | (c.z << 16) | (c.w << 24);
              int r = int(v & 255u), g = int((v >> 8) & 255u), b = int((v >> 16) & 255u), a = int(v >> 24);
              pr[i] = r; pg[i] = g; pb[i] = b; pa[i] = a;
              aMin = min(aMin, a); aMax = max(aMax, a);
              rMin = min(rMin, r); rMax = max(rMax, r);
              gMin = min(gMin, g); gMax = max(gMax, g);
              bMin = min(bMin, b); bMax = max(bMax, b);
              sr += r; sg += g; sb += b; srg += r * g; srb += r * b; sgb += g * b;
          }
          int covRG = 16 * srg - sr * sg, covRB = 16 * srb - sr * sb, covGB = 16 * sgb - sg * sb;
          int rExt = rMax - rMin, gExt = gMax - gMin, bExt = bMax - bMin;
          rMin += rExt >> 4; rMax -= rExt >> 4;
          gMin += gExt >> 4; gMax -= gExt >> 4;
          bMin += bExt >> 4; bMax -= bExt >> 4;
          int a0 = aMax, a1 = aMin;
          int apal[8];
          if (a0 > a1) {
              apal[0] = a0; apal[1] = a1; apal[2] = (6 * a0 + a1) / 7; apal[3] = (5 * a0 + 2 * a1) / 7;
              apal[4] = (4 * a0 + 3 * a1) / 7; apal[5] = (3 * a0 + 4 * a1) / 7; apal[6] = (2 * a0 + 5 * a1) / 7; apal[7] = (a0 + 6 * a1) / 7;
          } else {
              apal[0] = a0; apal[1] = a1; apal[2] = (4 * a0 + a1) / 5; apal[3] = (3 * a0 + 2 * a1) / 5;
              apal[4] = (2 * a0 + 3 * a1) / 5; apal[5] = (a0 + 4 * a1) / 5; apal[6] = 0; apal[7] = 255;
          }
          bool flipR, flipG, flipB;
          if (rExt >= gExt && rExt >= bExt) { flipR = false; flipG = covRG < 0; flipB = covRB < 0; }
          else if (gExt >= bExt) { flipG = false; flipR = covRG < 0; flipB = covGB < 0; }
          else { flipB = false; flipR = covRB < 0; flipG = covGB < 0; }
          int rHi = flipR ? rMin : rMax, rLo = flipR ? rMax : rMin;
          int gHi = flipG ? gMin : gMax, gLo = flipG ? gMax : gMin;
          int bHi = flipB ? bMin : bMax, bLo = flipB ? bMax : bMin;
          int c0 = (R5(rHi) << 11) | (R6(gHi) << 5) | R5(bHi);
          int c1 = (R5(rLo) << 11) | (R6(gLo) << 5) | R5(bLo);
          if (c0 < c1) { int t = c0; c0 = c1; c1 = t; }
          int e0r = ex5((c0 >> 11) & 31), e0g = ex6((c0 >> 5) & 63), e0b = ex5(c0 & 31);
          int e1r = ex5((c1 >> 11) & 31), e1g = ex6((c1 >> 5) & 63), e1b = ex5(c1 & 31);
          int pal[12] = int[12](e0r, e0g, e0b, e1r, e1g, e1b, (2 * e0r + e1r) / 3, (2 * e0g + e1g) / 3, (2 * e0b + e1b) / 3,
              (e0r + 2 * e1r) / 3, (e0g + 2 * e1g) / 3, (e0b + 2 * e1b) / 3);
          uint aLo = 0u, aHi = 0u, colorBits = 0u;
          if (a0 != a1) {
              for (int i = 0; i < 16; i++) {
                  int best = 0, bestD = abs(pa[i] - apal[0]);
                  for (int k = 1; k < 8; k++) { int dd = abs(pa[i] - apal[k]); if (dd < bestD) { bestD = dd; best = k; } }
                  for (int j = 0; j < 3; j++) {
                      int p = 3 * i + j;
                      uint bit = uint((best >> j) & 1);
                      if (p < 32) aLo |= bit << p; else aHi |= bit << (p - 32);
                  }
              }
          }
          for (int i = 0; i < 16; i++) {
              int best = 0, bestD = 0x7fffffff;
              for (int k = 0; k < 4; k++) {
                  int dr = pr[i] - pal[k * 3], dg = pg[i] - pal[k * 3 + 1], db = pb[i] - pal[k * 3 + 2];
                  int dd = dr * dr + dg * dg + db * db;
                  if (k == 0 || dd < bestD) { bestD = dd; best = k; }
              }
              colorBits |= uint(best) << (2 * i);
          }
          blocks[gl_GlobalInvocationID.x] = uvec4(uint(a0) | (uint(a1) << 8) | ((aLo & 0xFFFFu) << 16),
              (aLo >> 16) | ((aHi & 0xFFFFu) << 16), uint(c0) | (uint(c1) << 16), colorBits);
      }
      """;

  private static boolean bound;
  private static VarHandle sizeVH, mipsVH, surfacesVH, perArrayVH;
  private static MethodHandle texStorage3D, glBindImageTexture, memoryBarrier, dispatchCompute,
      compressedTexSubImage3D, glGenTextures, glGenBuffers, glBindTexture, glTexParameteri, glTexParameterf, glGetFloat,
      glCreateShader, glShaderSource, glCompileShader, glGetShaderi, glCreateProgram, glAttachShader, glLinkProgram,
      glDeleteShader, glGetProgrami, glUseProgram, glGetUniformLocation, glUniform2i, glBindBuffer, glBufferData,
      glBindBufferBase, glGetInteger, glGetIntegeri;

  private static int program, outBuf, sizeLoc;
  private static long outCap;

  private static final int GL_TEXTURE_2D_ARRAY = 35866, GL_TEXTURE_BINDING_2D_ARRAY = 35869,
      GL_RGBA8 = 32856, GL_BC3 = 0x83F3, GL_MIN_FILTER = 10241,
      GL_MAG_FILTER = 10240, GL_WRAP_S = 10242, GL_WRAP_T = 10243, GL_CLAMP_EDGE = 33071, GL_MAX_LEVEL = 33085,
      GL_MAX_ANISOTROPY = 34047, GL_TEXTURE_MAX_ANISOTROPY = 34046,
      GL_PIXEL_UNPACK_BUFFER = 0x88EC, GL_SHADER_STORAGE_BUFFER = 0x90D2, GL_READ_ONLY = 0x88B8,
      GL_SHADER_STORAGE_BARRIER = 0x2000, GL_BUFFER_UPDATE_BARRIER = 0x200, GL_PIXEL_BUFFER_BARRIER = 0x80;

  public static synchronized void bind() throws ReflectiveOperationException {
    if (bound) return;
    Class<?> slices = AddonGate.cls("viewpoint.render.FloorSlices");
    MethodHandles.Lookup priv = MethodHandles.privateLookupIn(slices, MethodHandles.lookup());
    MethodHandles.Lookup pl = MethodHandles.publicLookup();
    sizeVH = priv.findVarHandle(slices, "size", int.class);
    mipsVH = priv.findVarHandle(slices, "mips", int.class);
    surfacesVH = priv.findVarHandle(slices, "surfaces", boolean.class);
    perArrayVH = priv.findVarHandle(slices, "perArray", int.class);

    Class<?> gl11 = AddonGate.cls("org.lwjgl.opengl.GL11");
    Class<?> gl13 = AddonGate.cls("org.lwjgl.opengl.GL13");
    Class<?> gl15 = AddonGate.cls("org.lwjgl.opengl.GL15");
    Class<?> gl30 = AddonGate.cls("org.lwjgl.opengl.GL30");
    Class<?> gl42 = AddonGate.cls("org.lwjgl.opengl.GL42");
    Class<?> gl43 = AddonGate.cls("org.lwjgl.opengl.GL43");
    Class<?> gl20 = AddonGate.cls("org.lwjgl.opengl.GL20");
    glGenTextures = pl.unreflect(gl11.getMethod("glGenTextures"));
    glGenBuffers = pl.unreflect(gl15.getMethod("glGenBuffers"));
    glBindTexture = pl.unreflect(gl11.getMethod("glBindTexture", int.class, int.class));
    glTexParameteri = pl.unreflect(gl11.getMethod("glTexParameteri", int.class, int.class, int.class));
    glTexParameterf = pl.unreflect(gl11.getMethod("glTexParameterf", int.class, int.class, float.class));
    glGetFloat = pl.unreflect(gl11.getMethod("glGetFloat", int.class));
    glGetInteger = pl.unreflect(gl11.getMethod("glGetInteger", int.class));
    texStorage3D = pl.unreflect(gl42.getMethod("glTexStorage3D", int.class, int.class, int.class, int.class, int.class, int.class));
    glBindImageTexture = pl.unreflect(gl42.getMethod("glBindImageTexture", int.class, int.class, int.class, boolean.class, int.class, int.class, int.class));
    memoryBarrier = pl.unreflect(gl42.getMethod("glMemoryBarrier", int.class));
    dispatchCompute = pl.unreflect(gl43.getMethod("glDispatchCompute", int.class, int.class, int.class));
    compressedTexSubImage3D = pl.unreflect(gl13.getMethod("glCompressedTexSubImage3D", int.class, int.class, int.class,
        int.class, int.class, int.class, int.class, int.class, int.class, int.class, long.class));
    glCreateShader = pl.unreflect(gl20.getMethod("glCreateShader", int.class));
    glShaderSource = pl.unreflect(gl20.getMethod("glShaderSource", int.class, CharSequence.class));
    glCompileShader = pl.unreflect(gl20.getMethod("glCompileShader", int.class));
    glGetShaderi = pl.unreflect(gl20.getMethod("glGetShaderi", int.class, int.class));
    glCreateProgram = pl.unreflect(gl20.getMethod("glCreateProgram"));
    glAttachShader = pl.unreflect(gl20.getMethod("glAttachShader", int.class, int.class));
    glLinkProgram = pl.unreflect(gl20.getMethod("glLinkProgram", int.class));
    glDeleteShader = pl.unreflect(gl20.getMethod("glDeleteShader", int.class));
    glGetProgrami = pl.unreflect(gl20.getMethod("glGetProgrami", int.class, int.class));
    glUseProgram = pl.unreflect(gl20.getMethod("glUseProgram", int.class));
    glGetUniformLocation = pl.unreflect(gl20.getMethod("glGetUniformLocation", int.class, CharSequence.class));
    glUniform2i = pl.unreflect(gl20.getMethod("glUniform2i", int.class, int.class, int.class));
    glBindBuffer = pl.unreflect(gl15.getMethod("glBindBuffer", int.class, int.class));
    glBufferData = pl.unreflect(gl15.getMethod("glBufferData", int.class, long.class, int.class));
    glGetIntegeri = pl.unreflect(gl30.getMethod("glGetIntegeri", int.class, int.class));
    glBindBufferBase = pl.unreflect(gl30.getMethod("glBindBufferBase", int.class, int.class, int.class));
    bound = true;
  }

  private static void ensureBound() throws ReflectiveOperationException {
    if (!bound) bind();
  }

  private static int encoded;   // render thread only

  /** The compressed-array allocation (make replacement): same filters and anisotropy as stock, BC3 storage. */
  public static Integer onMake(Object s) throws Throwable {
    if (!gate.on) return null;
    try {
      ensureBound();
    } catch (ReflectiveOperationException e) {
      gate.off("cannot bind: " + e);
      return null;
    }
    try {
      int size = (int) sizeVH.get(s), mips = (int) mipsVH.get(s), perArray = (int) perArrayVH.get(s);
      boolean surfaces = (boolean) surfacesVH.get(s);
      // surfaces are only eligible in BC7 and the GPU encoder is BC3: they stay stock
      if (!eligible(size, size, surfaces, 1) || surfaces) return null;
      // probe before allocating: once an array is BC3 nothing else can fill it, and emptying the list under a bake crashes Viewpoint
      if (!initEncoder()) {
        gate.off("floorBc off: the GPU encoder is not available");
        return null;
      }
      int prev = (int) glGetInteger.invoke(GL_TEXTURE_BINDING_2D_ARRAY);
      int tex = (int) glGenTextures.invoke();
      glBindTexture.invoke(GL_TEXTURE_2D_ARRAY, tex);
      texStorage3D.invoke(GL_TEXTURE_2D_ARRAY, mips, GL_BC3, size, size, perArray);
      glTexParameteri.invoke(GL_TEXTURE_2D_ARRAY, GL_MIN_FILTER, 9987);
      glTexParameteri.invoke(GL_TEXTURE_2D_ARRAY, GL_MAG_FILTER, 9729);
      glTexParameteri.invoke(GL_TEXTURE_2D_ARRAY, GL_WRAP_S, GL_CLAMP_EDGE);
      glTexParameteri.invoke(GL_TEXTURE_2D_ARRAY, GL_WRAP_T, GL_CLAMP_EDGE);
      glTexParameteri.invoke(GL_TEXTURE_2D_ARRAY, GL_MAX_LEVEL, mips - 1);
      try {
        float max = (float) glGetFloat.invoke(GL_MAX_ANISOTROPY);
        glTexParameterf.invoke(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAX_ANISOTROPY, Math.min(16f, max));
      } catch (Throwable ignored) {
      }
      glBindTexture.invoke(GL_TEXTURE_2D_ARRAY, prev);
      Log.say("vpFloorBc: BC3 array " + size + "x" + size + "x" + perArray + " made");
      return tex;
    } catch (Throwable t) {
      gate.fail(t);
      return null;
    }
  }

  /** sliceBytes override: compressed accounting for our arrays. */
  public static long onSliceBytes(Object s, long ret) {
    if (!gate.on) return ret;
    try {
      ensureBound();
      int size = (int) sizeVH.get(s), mips = (int) mipsVH.get(s);
      if ((boolean) surfacesVH.get(s) || !eligible(size, size, false, 1)) return ret;
      return sliceBytes(size, size, mips, false);
    } catch (Throwable t) {
      gate.fail(t);
      return ret;
    }
  }

  /** Viewpoint counts 32 numbers per array, also when an array has fewer layers (then it leaves numbers out). */
  static int layer(int index) {
    return index % 32;
  }

  /** copy replacement: encode the bake's mips as BC3 blocks into the layer of this number. */
  public static boolean onCopy(int srcTex, int arrayTex, Object s, int index) {
    if (!gate.on) return false;
    try {
      ensureBound();
      int size = (int) sizeVH.get(s), mips = (int) mipsVH.get(s);
      if (!eligible(size, size, (boolean) surfacesVH.get(s), 1) || (boolean) surfacesVH.get(s)) return false;
      if (!initEncoder()) return false;
      int layer = layer(index);
      int prevProgram = GlShadow.readProgram();
      int prevArray = (int) glGetInteger.invoke(GL_TEXTURE_BINDING_2D_ARRAY);
      int prevStorage = (int) glGetIntegeri.invoke(0x90D3, 0); // GL_SHADER_STORAGE_BUFFER_BINDING
      try {
        glBindTexture.invoke(GL_TEXTURE_2D_ARRAY, arrayTex);
        for (int m = 0; m < mips; m++) {
          int w = Math.max(1, size >> m);
          int blocks = ((w + 3) >> 2) * ((w + 3) >> 2);
          // every level must be encoded: a compressed array has no raw layout for the stock copy to fill
          glBindImageTexture.invoke(2, srcTex, m, false, 0, GL_READ_ONLY, GL_RGBA8);
          glBindBuffer.invoke(GL_SHADER_STORAGE_BUFFER, outBuf);
          if (outCap < (long) blocks * 16) {
            glBufferData.invoke(GL_SHADER_STORAGE_BUFFER, (long) blocks * 16, 0x88E8); // GL_DYNAMIC_COPY
            outCap = (long) blocks * 16;
          }
          glBindBufferBase.invoke(GL_SHADER_STORAGE_BUFFER, 0, outBuf);
          glUseProgram.invoke(program);
          glUniform2i.invoke(sizeLoc, w, w);
          dispatchCompute.invoke((blocks + 63) / 64, 1, 1);
          memoryBarrier.invoke(GL_SHADER_STORAGE_BARRIER | GL_BUFFER_UPDATE_BARRIER | GL_PIXEL_BUFFER_BARRIER);
          glBindBuffer.invoke(GL_SHADER_STORAGE_BUFFER, 0);
          glBindBuffer.invoke(GL_PIXEL_UNPACK_BUFFER, outBuf);
          compressedTexSubImage3D.invoke(GL_TEXTURE_2D_ARRAY, m, 0, 0, layer, w, w, 1, GL_BC3, blocks * 16, 0L);
          glBindBuffer.invoke(GL_PIXEL_UNPACK_BUFFER, 0);
        }
        if ((encoded++ & 255) == 0) Log.say("vpFloorBc: " + encoded + " floor layer(s) encoded, last " + size + "x" + size);
        return true;
      } finally {
        try {
          glUseProgram.invoke(prevProgram);
          glBindTexture.invoke(GL_TEXTURE_2D_ARRAY, prevArray);
          glBindBufferBase.invoke(GL_SHADER_STORAGE_BUFFER, 0, prevStorage);
          glBindImageTexture.invoke(2, 0, 0, false, 0, GL_READ_ONLY, GL_RGBA8);
        } catch (Throwable ignored) {
        }
      }
    } catch (Throwable t) {
      // first failed bake compression: off for the session. The arrays keep their slots (Viewpoint holds the indices).
      gate.off("floorBc off: " + t);
      return true;
    }
  }

  /** Compiles the compute shader once; false keeps the unit off. */
  private static boolean initEncoder() throws Throwable {
    if (program != 0) return true;
    int computeShader = 0x91B9; // GL_COMPUTE_SHADER
    int sh = (int) glCreateShader.invoke(computeShader);
    glShaderSource.invoke(sh, SOURCE);
    glCompileShader.invoke(sh);
    if ((int) glGetShaderi.invoke(sh, 0x8B81) == 0) { // GL_COMPILE_STATUS
      glDeleteShader.invoke(sh);
      return false;
    }
    int prog = (int) glCreateProgram.invoke();
    glAttachShader.invoke(prog, sh);
    glLinkProgram.invoke(prog);
    glDeleteShader.invoke(sh);
    if ((int) glGetProgrami.invoke(prog, 0x8B82) == 0) { // GL_LINK_STATUS
      return false;
    }
    program = prog;
    sizeLoc = (int) glGetUniformLocation.invoke(prog, "size");
    outBuf = (int) glGenBuffers.invoke();
    return true;
  }
}
