package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** G6 gpuCull — compute-shader culling/LOD over pack indirect draw commands (held). */
public final class VpGpuCull {
  private VpGpuCull() {}

  public static final AddonGate gate = Addons.vpGap("gpuCull");
  private static final float[] VIEW_PROJ = new float[16];   // render thread: refilled on each draw
  private static final float[] PLANES_SCRATCH = new float[24];
  private static final float[] EYE_SCRATCH = new float[3];
  private static boolean hasEye;
  static final boolean DEBUG = System.getProperty("pzbutter.vp.gpuCullDebug") != null;

  private static final float[] L0 = {8f, 11.5f, 15f, 18.5f, 22f};
  private static final float[] L1 = {16f, 24f, 32f, 40f, 48f};
  private static final float[] SH = {14f, 22.5f, 31f, 39.5f, 48f};
  private static final float[] MC = {0.85f, 0.6875f, 0.525f, 0.3625f, 0.2f};
  private static final float[] RA = {0.018f, 0.015f, 0.012f, 0.009f, 0.006f};

  public record Dist(float lod0, float lod1, float shadow, float minCaster, float ratio) {}

  public static Dist dist(int gpuTier, float gpuScale) {
    int t = Math.max(0, Math.min(4, gpuTier));
    float s = Math.max(0f, Math.min(1f, gpuScale));
    return new Dist(mix(t, L0, s), mix(t, L1, s), mix(t, SH, s), mix(t, MC, s), mix(t, RA, s));
  }

  // gpuScale 0 = the tier-0 (weakest GPU) values, 1 = this tier's own values
  private static float mix(int t, float[] a, float s) {
    return a[t] + (a[0] - a[t]) * (1f - s);
  }

  public static int passKind(String programName) {
    if (programName == null) return -1;
    if (programName.contains("shadow")) return 2;
    if (programName.contains("outline") || programName.contains("mask")) return 1;
    return 0;
  }

  public static float[] union(float[][] instanceAabbs) {
    float[] out = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
    for (float[] b : instanceAabbs) {
      for (int i = 0; i < 3; i++) out[i] = Math.min(out[i], b[i]);
      for (int i = 3; i < 6; i++) out[i] = Math.max(out[i], b[i]);
    }
    return out;
  }

  /** Gribb-Hartmann planes from a column-major view-projection: left,right,bottom,top,near,far.
   * Negated so the inside half-space is a*x+b*y+c*z+d <= 0 — the convention cullOrLod tests against. */
  public static float[] planes(float[] m) {
    float[] p = new float[24];
    fillPlanes(m, p);
    return p;
  }

  private static void fillPlanes(float[] m, float[] p) {
    plane(p, 0, -(m[0] + m[3]), -(m[4] + m[7]), -(m[8] + m[11]), -(m[12] + m[15]));
    plane(p, 1, -(m[3] - m[0]), -(m[7] - m[4]), -(m[11] - m[8]), -(m[15] - m[12]));
    plane(p, 2, -(m[1] + m[3]), -(m[5] + m[7]), -(m[9] + m[11]), -(m[13] + m[15]));
    plane(p, 3, -(m[3] - m[1]), -(m[7] - m[5]), -(m[11] - m[9]), -(m[15] - m[13]));
    plane(p, 4, -(m[2] + m[3]), -(m[6] + m[7]), -(m[10] + m[11]), -(m[14] + m[15]));
    plane(p, 5, -(m[3] - m[2]), -(m[7] - m[6]), -(m[11] - m[10]), -(m[15] - m[14]));
  }

  private static void plane(float[] p, int i, float a, float b, float c, float d) {
    float len = (float) Math.sqrt(a * a + b * b + c * c);
    p[i * 4] = a / len;
    p[i * 4 + 1] = b / len;
    p[i * 4 + 2] = c / len;
    p[i * 4 + 3] = d / len;
  }

  /** -1 culled, else LOD 0..2. */
  public static int cullOrLod(float[] aabb6, float[] planes24, float[] eye3, Dist d, int kind, int modelFlags) {
    if (outsideAny(aabb6, planes24, kind)) return -1;
    float cx = Math.max(aabb6[0], Math.min(eye3[0], aabb6[3])) - eye3[0];
    float cy = Math.max(aabb6[1], Math.min(eye3[1], aabb6[4])) - eye3[1];
    float cz = Math.max(aabb6[2], Math.min(eye3[2], aabb6[5])) - eye3[2];
    float dist = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
    float size = Math.max(aabb6[3] - aabb6[0], Math.max(aabb6[4] - aabb6[1], aabb6[5] - aabb6[2]));
    boolean thin = (modelFlags & 2) != 0;
    boolean emissive = (modelFlags & 4) != 0;
    if (kind == 2) {
      if (dist > d.shadow()) return -1;
      if (!thin && size < d.minCaster()) return -1;
      return dist <= 0.75f * d.lod0() ? 1 : 2;
    }
    float l0 = thin ? d.lod0() * 1.25f : d.lod0();
    float l1 = thin ? d.lod1() * 1.25f : d.lod1();
    if (dist > l1 && !thin && !emissive && size < 0.85f && size < dist * d.ratio()) return -1;
    if (kind == 1 && dist > Math.max(0.75f * d.lod1(), 18f) && size < 0.7f && size < dist * Math.max(d.ratio(), 0.010f)) return -1;
    return dist <= l0 ? 0 : dist <= l1 ? 1 : 2;
  }

  /** Reject when the padded box lies beyond any plane's inside half-space (inside = a*x+b*y+c*z+d <= 0). */
  private static boolean outsideAny(float[] aabb6, float[] planes24, int kind) {
    float x0 = aabb6[0] - 0.5f, y0 = aabb6[1] - 2.5f, z0 = aabb6[2] - 0.5f;
    float x1 = aabb6[3] + 0.5f, y1 = aabb6[4] + 2.5f, z1 = aabb6[5] + 0.5f;
    for (int p = 0; p < 6; p++) {
      if (kind == 2 && p == 4) continue;
      float a = planes24[p * 4], b = planes24[p * 4 + 1], c = planes24[p * 4 + 2], d = planes24[p * 4 + 3];
      float x = a > 0 ? x0 : x1, y = b > 0 ? y0 : y1, z = c > 0 ? z0 : z1;
      if (a * x + b * y + c * z + d > 0) return true;
    }
    return false;
  }

  // ---------------------------------------------------------------- hook side

  private static final int VALID = 1 << 31;
  // model flags in the table: 1 alpha cutout, 2 thin, 4 emissive (values of VpLods)
  private static final int ALPHA = 1, THIN = 2, EMISSIVE = 4;
  private static boolean bound;
  private static Class<?> gl11, gl20, gl30, gl43;
  private static Class<?> modelClass, packDraws, frameStream, meshArena, glProgramClass;
  private static MethodHandle stateMH, boundsMH, getMH, bufferMH, byIndexGetter;
  private static VarHandle firstIndexVH, indicesVH, firstVertexVH, runCountVH, vertexBufferVH, nameVH, idVH;

  private static MethodHandle createShader, shaderSource, compileShader, getShaderi, shaderLog;
  private static MethodHandle createProgram, attachShader, linkProgram, getProgrami, programLog, deleteShader;
  private static MethodHandle getUniformLoc, getUniformfv, useProgram, getError;
  private static MethodHandle uniform1i, uniform1f, uniform3f, uniform4fv;
  private static MethodHandle genBuffers, bindBuffer, bufferData, bufferSubData;
  private static MethodHandle bindBufferBase, bindBufferRange, dispatchCompute, memoryBarrier;

  private static int prog;             // our compute program
  private static int uCommandsLoc = -1, uModelsLoc = -1, uKindLoc = -1, uDebugLoc = -1;
  private static int uLod0Loc = -1, uLod1Loc = -1, uShadowLoc = -1, uMinCasterLoc = -1, uRatioLoc = -1;
  private static int uEyeLoc = -1, uPlanesLoc = -1;
  private static final int PROG_CACHE_SIZE = 16;
  private static final int[] progCacheId = new int[PROG_CACHE_SIZE];
  private static final int[] progVpLoc = new int[PROG_CACHE_SIZE];
  private static final int[] progEyeLoc = new int[PROG_CACHE_SIZE];
  private static int tableBuf;         // per-model SSBO
  private static int[] table = new int[0];
  private static int tableModels;
  private static boolean dirty;
  private static ByteBuffer tableBytes;
  private static int dispatches;

  /** Fills our per-model table entry: one mesh serves all three LODs (G8 registers real LODs in Task 22). */
  public static synchronized void registerOneLod(int model, int firstIndex, int indexCount, int baseVertex, float[] aabb6) {
    if (model < 0) return;
    if (model >= tableModels) {
      int[] bigger = new int[(model + 1) * 20];
      System.arraycopy(table, 0, bigger, 0, table.length);
      table = bigger;
      tableModels = model + 1;
    }
    int s = model * 20;
    for (int i = 0; i < 3; i++) {
      table[s + i * 3] = firstIndex;
      table[s + i * 3 + 1] = indexCount;
      table[s + i * 3 + 2] = baseVertex;
    }
    table[s + 9] = VALID; // flags 0 for now: alpha-cutout/thin/emissive arrive with G8
    for (int i = 0; i < 3; i++) {
      table[s + 10 + i] = Float.floatToRawIntBits(aabb6[i]);
      table[s + 13 + i] = Float.floatToRawIntBits(aabb6[i + 3]);
    }
    table[s + 18] = firstIndex; // re-registration marker
    dirty = true;
  }

  /** G8 form: three real LODs adjacent in the arena plus the VpLods flags (1 cutout, 2 thin, 4 emissive). */
  public static synchronized void register(int model, int[] firstIndex3, int[] indexCount3, int[] baseVertex3, int flags, float[] aabb6) {
    if (model < 0 || firstIndex3 == null || firstIndex3.length != 3) return;
    if (model >= tableModels) {
      int[] bigger = new int[(model + 1) * 20];
      System.arraycopy(table, 0, bigger, 0, table.length);
      table = bigger;
      tableModels = model + 1;
    }
    int s = model * 20;
    for (int i = 0; i < 3; i++) {
      table[s + i * 3] = firstIndex3[i];
      table[s + i * 3 + 1] = indexCount3[i];
      table[s + i * 3 + 2] = baseVertex3[i];
    }
    table[s + 9] = (flags & (ALPHA | THIN | EMISSIVE)) | VALID;
    for (int i = 0; i < 3; i++) {
      table[s + 10 + i] = Float.floatToRawIntBits(aabb6[i]);
      table[s + 13 + i] = Float.floatToRawIntBits(aabb6[i + 3]);
    }
    table[s + 18] = firstIndex3[0]; // marker: registerModels compares model.firstIndex against this
    dirty = true;
  }

  public static synchronized void bind() {
    if (bound) return;
    try {
      try {
        gl11 = AddonGate.cls("org.lwjgl.opengl.GL11");
        gl20 = AddonGate.cls("org.lwjgl.opengl.GL20");
        gl30 = AddonGate.cls("org.lwjgl.opengl.GL30");
        gl43 = AddonGate.cls("org.lwjgl.opengl.GL43");
      } catch (ClassNotFoundException e) {
        gate.off("needs GL 4.3");
        return;
      }
      modelClass = AddonGate.cls("viewpoint.render.PackModel");
      packDraws = AddonGate.cls("viewpoint.render.PackDraws");
      frameStream = AddonGate.cls("viewpoint.render.FrameStream");
      meshArena = AddonGate.cls("viewpoint.render.MeshArena");
      glProgramClass = AddonGate.cls("viewpoint.platform.GlProgram");
      Class<?> packModels = AddonGate.cls("viewpoint.render.PackModels");
      var pub = MethodHandles.publicLookup();
      var priv = MethodHandles.privateLookupIn(packModels, pub);
      stateMH = pub.unreflect(modelClass.getMethod("state"));
      boundsMH = pub.unreflect(modelClass.getMethod("bounds"));
      firstIndexVH = AddonGate.field(modelClass, "firstIndex", int.class);
      indicesVH = AddonGate.field(modelClass, "indices", int.class);
      firstVertexVH = AddonGate.field(modelClass, "firstVertex", int.class);
      runCountVH = AddonGate.staticField(packDraws, "runCount", int.class);
      vertexBufferVH = AddonGate.staticField(meshArena, "vertexBuffer", int.class);
      nameVH = AddonGate.field(glProgramClass, "name", String.class);
      idVH = AddonGate.field(glProgramClass, "id", int.class);
      bufferMH = priv.findStatic(frameStream, "buffer", MethodType.methodType(int.class));
      byIndexGetter = priv.findStaticGetter(packModels, "byIndex", modelClass.arrayType());
      getMH = pub.unreflect(packModels.getMethod("get", int.class));

      getError = gl(gl11, "glGetError");
      getUniformLoc = gl(gl20, "glGetUniformLocation", int.class, CharSequence.class);
      getUniformfv = gl(gl20, "glGetUniformfv", int.class, int.class, float[].class);
      useProgram = gl(gl20, "glUseProgram", int.class);
      uniform1i = gl(gl20, "glUniform1i", int.class, int.class);
      uniform1f = gl(gl20, "glUniform1f", int.class, float.class);
      uniform3f = gl(gl20, "glUniform3f", int.class, float.class, float.class, float.class);
      uniform4fv = gl(gl20, "glUniform4fv", int.class, float[].class);
      createShader = gl(gl20, "glCreateShader", int.class);
      shaderSource = gl(gl20, "glShaderSource", int.class, CharSequence.class);
      compileShader = gl(gl20, "glCompileShader", int.class);
      getShaderi = gl(gl20, "glGetShaderi", int.class, int.class);
      shaderLog = gl(gl20, "glGetShaderInfoLog", int.class, int.class);
      createProgram = gl(gl20, "glCreateProgram");
      attachShader = gl(gl20, "glAttachShader", int.class, int.class);
      linkProgram = gl(gl20, "glLinkProgram", int.class);
      getProgrami = gl(gl20, "glGetProgrami", int.class, int.class);
      programLog = gl(gl20, "glGetProgramInfoLog", int.class, int.class);
      deleteShader = gl(gl20, "glDeleteShader", int.class);
      genBuffers = gl(gl11, "glGenBuffers");
      bindBuffer = gl(gl11, "glBindBuffer", int.class, int.class);
      bufferData = gl(gl11, "glBufferData", int.class, long.class, int.class);
      bufferSubData = gl(gl11, "glBufferSubData", int.class, long.class, ByteBuffer.class);
      bindBufferBase = gl(gl30, "glBindBufferBase", int.class, int.class, int.class);
      bindBufferRange = gl(gl30, "glBindBufferRange", int.class, int.class, int.class, long.class, long.class);
      dispatchCompute = gl(gl43, "glDispatchCompute", int.class, int.class, int.class);
      memoryBarrier = gl(gl43, "glMemoryBarrier", int.class);
      bound = true;
    } catch (Throwable t) {
      gate.off("cannot bind: " + t);
    }
  }

  private static MethodHandle gl(Class<?> c, String name, Class<?>... params) throws Exception {
    return MethodHandles.publicLookup().unreflect(c.getMethod(name, params));
  }

  private static void ensureBound() {
    if (!bound) bind();
  }

  /** Rides PackDraws.multiDraw: cull/LOD this pass's commands on the GPU before the draws. */
  public static void onMultiDraw(Object program, long runOffset, long cmdOffset) {
    if (!gate.on) return;
    ensureBound();
    if (!bound || !gate.on) return;
    try {
      int kind = passKind((String) nameVH.get(program));
      if (kind < 0) return;
      int progId = (int) idVH.get(program);
      if (progId == 0) return;
      int commands = (int) runCountVH.get();
      if (commands <= 0) return;

      registerModels();

      // Cached uViewProjection and uEye locations per program ID (eliminates 2 glGetUniformLocation calls/pass).
      int slot = progId & (PROG_CACHE_SIZE - 1);
      int loc, eyeLoc;
      if (progCacheId[slot] == progId) {
        loc = progVpLoc[slot];
        eyeLoc = progEyeLoc[slot];
      } else {
        loc = (int) getUniformLoc.invoke(progId, "uViewProjection");
        eyeLoc = (int) getUniformLoc.invoke(progId, "uEye");
        progCacheId[slot] = progId;
        progVpLoc[slot] = loc;
        progEyeLoc[slot] = eyeLoc;
      }
      if (loc < 0) return;
      getUniformfv.invoke(progId, loc, VIEW_PROJ);
      fillPlanes(VIEW_PROJ, PLANES_SCRATCH);

      // eye: latched from non-shadow passes into scratch array (zero allocation)
      if (kind != 2 && eyeLoc >= 0) {
        getUniformfv.invoke(progId, eyeLoc, EYE_SCRATCH);
        hasEye = true;
      }
      if (!hasEye) return;

      int t = Math.max(0, Math.min(4, VpTiers.gpu()));
      float s = Math.max(0f, Math.min(1f, VpLadders.gpuScale()));
      float lod0 = mix(t, L0, s), lod1 = mix(t, L1, s), shadow = mix(t, SH, s);
      float minCaster = mix(t, MC, s), ratio = mix(t, RA, s);

      ensureProgram();
      if (!gate.on || prog == 0) return;

      int fb = (int) bufferMH.invoke();
      int vb = (int) vertexBufferVH.get();
      if (fb == 0 || vb == 0) return;

      int cur = GlShadow.readProgram();
      useProgram.invoke(prog);
      uniform1i.invoke(uCommandsLoc, commands);
      uniform1i.invoke(uModelsLoc, tableModels);
      uniform1i.invoke(uKindLoc, kind);
      uniform1i.invoke(uDebugLoc, DEBUG ? 1 : 0);
      uniform1f.invoke(uLod0Loc, lod0);
      uniform1f.invoke(uLod1Loc, lod1);
      uniform1f.invoke(uShadowLoc, shadow);
      uniform1f.invoke(uMinCasterLoc, minCaster);
      uniform1f.invoke(uRatioLoc, ratio);
      uniform3f.invoke(uEyeLoc, EYE_SCRATCH[0], EYE_SCRATCH[1], EYE_SCRATCH[2]);
      uniform4fv.invoke(uPlanesLoc, PLANES_SCRATCH);

      bindBufferRange.invoke(0x90D2 /* GL_SHADER_STORAGE_BUFFER */, 0, fb, runOffset, 16L * commands);
      bindBufferBase.invoke(0x90D2, 1, tableBuf);
      bindBufferRange.invoke(0x90D2, 2, fb, cmdOffset, 20L * commands);
      bindBufferBase.invoke(0x90D2, 3, vb);
      dispatchCompute.invoke((commands + 63) / 64, 1, 1);
      memoryBarrier.invoke(0x20 /* GL_COMMAND_BARRIER_BIT */);
      bindBufferBase.invoke(0x90D2, 0, 0);
      bindBufferBase.invoke(0x90D2, 1, 0);
      bindBufferBase.invoke(0x90D2, 2, 0);
      bindBufferBase.invoke(0x90D2, 3, 0);
      useProgram.invoke(cur);

      dispatches++;
      if (dispatches <= 3 || dispatches % 600 == 0) {
        int err = (int) getError.invoke();
        if (err != 0) gate.off("gl error 0x" + Integer.toHexString(err));
      }
    } catch (Throwable t) {
      gate.fail(t);
    }
  }

  private static int uniform(String name) throws Throwable {
    return (int) getUniformLoc.invoke(prog, name);
  }

  /** Registers every resident model lacking a table entry (one mesh, all three LODs). */
  private static void registerModels() throws Throwable {
    Object[] byIndex = (Object[]) byIndexGetter.invoke();
    int n = byIndex == null ? 0 : byIndex.length;
    if (n > tableModels) {
      table = new int[n * 20];
      tableModels = n;
      dirty = true;
    }
    for (int i = 0; i < n; i++) {
      Object m = byIndex[i];
      int s = i * 20;
      if (m == null) {
        if ((table[s + 9] & VALID) != 0) {
          table[s + 9] &= ~VALID;
          dirty = true;
        }
        continue;
      }
      int fi = (int) firstIndexVH.get(m);
      int state = (int) stateMH.invoke(m);
      boolean known = (table[s + 9] & VALID) != 0 && table[s + 18] == fi;
      if (state != 3) {
        if ((table[s + 9] & VALID) != 0) {
          table[s + 9] &= ~VALID;
          dirty = true;
        }
        continue;
      }
      if (known) continue;
      float[] b = (float[]) boundsMH.invoke(m);
      if (b == null || b.length < 6) {
        if ((table[s + 9] & VALID) != 0) {
          table[s + 9] &= ~VALID;
          dirty = true;
        }
        continue;
      }
      registerOneLod(i, fi, (int) indicesVH.get(m), (int) firstVertexVH.get(m), b);
    }
    if (dirty) uploadTable();
  }

  private static void uploadTable() throws Throwable {
    if (tableBuf == 0) tableBuf = (int) genBuffers.invoke();
    if (tableBytes == null || tableBytes.capacity() < tableModels * 80) {
      tableBytes = ByteBuffer.allocateDirect(Math.max(80, tableModels * 80)).order(ByteOrder.nativeOrder());
    }
    tableBytes.clear();
    for (int v : table) tableBytes.putInt(v);
    tableBytes.flip();
    bindBuffer.invoke(0x90D2, tableBuf);
    bufferData.invoke(0x90D2, (long) tableModels * 80L, 0x88E8 /* GL_DYNAMIC_DRAW */);
    bufferSubData.invoke(0x90D2, 0L, tableBytes);
    bindBuffer.invoke(0x90D2, 0);
    dirty = false;
  }

  private static void ensureProgram() {
    if (prog != 0) return;
    try {
      String source = resource();
      int sh = (int) createShader.invoke(0x91B9 /* GL_COMPUTE_SHADER */);
      shaderSource.invoke(sh, source);
      compileShader.invoke(sh);
      if ((int) getShaderi.invoke(sh, 0x8B81 /* GL_COMPILE_STATUS */) == 0) {
        gate.off("compute shader: " + (String) shaderLog.invoke(sh, 4096));
        return;
      }
      prog = (int) createProgram.invoke();
      attachShader.invoke(prog, sh);
      linkProgram.invoke(prog);
      if ((int) getProgrami.invoke(prog, 0x8B82 /* GL_LINK_STATUS */) == 0) {
        gate.off("compute link: " + (String) programLog.invoke(prog, 4096));
        prog = 0;
        return;
      }
      deleteShader.invoke(sh);
      uCommandsLoc = uniform("uCommands");
      uModelsLoc = uniform("uModels");
      uKindLoc = uniform("uKind");
      uDebugLoc = uniform("uDebug");
      uLod0Loc = uniform("uLod0");
      uLod1Loc = uniform("uLod1");
      uShadowLoc = uniform("uShadow");
      uMinCasterLoc = uniform("uMinCaster");
      uRatioLoc = uniform("uRatio");
      uEyeLoc = uniform("uEye");
      uPlanesLoc = uniform("uPlanes");
    } catch (Throwable t) {
      gate.fail(t);
    }
  }

  private static String resource() throws Exception {
    try (InputStream in = VpGpuCull.class.getResourceAsStream("/pzbutter/gpucull.comp")) {
      if (in == null) throw new IllegalStateException("gpucull.comp missing from PZButter.jar");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      int r;
      while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
  }
}
