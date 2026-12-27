package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/** G8 modelCache — first load builds and writes a cache entry, later loads read it and skip parsing (held). */
public final class VpModelCache {
  private VpModelCache() {}

  public static final AddonGate gate = Addons.vpGap("modelCache");
  private static final int[] STAGING_MIB = {16, 32, 64, 128, 192};

  /** Staging cap by RAM tier, at most 96 entries. */
  static int stagingMib(int ramTier) {
    return STAGING_MIB[Math.max(0, Math.min(4, ramTier))];
  }

  /** Only pack:// art keys, no other scheme; excludes vegetation paths and .dds art. */
  public static boolean eligible(String artKey, String path) {
    if (artKey == null || !artKey.startsWith("pack://")) return false;
    if (artKey.endsWith(".dds")) return false;
    if (path == null) return false;
    String p = path.toLowerCase(java.util.Locale.ROOT);
    return !p.contains("nearvegetation") && !p.contains("/pvnv/");
  }

  /** Native staging for real PackData: bounded bytes, bounded entries, 25 s expiry (5 s under pressure). */
  public static final class Staging {
    private static final class Entry {
      final String key;
      final ByteBuffer data;
      final long atMs;
      Entry(String key, ByteBuffer data, long atMs) {
        this.key = key;
        this.data = data;
        this.atMs = atMs;
      }
    }

    private final long capBytes;
    private final int maxEntries;
    private final long expiryMs;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>();
    private long usedBytes;

    public Staging(long capBytes, int maxEntries, long expiryMs) {
      this.capBytes = capBytes;
      this.maxEntries = maxEntries;
      this.expiryMs = expiryMs;
    }

    public synchronized boolean put(String key, ByteBuffer data, long nowMs) {
      long size = data.remaining();
      if (size > capBytes) return false;
      dropExpired(nowMs, expiryMs, false);
      while (!entries.isEmpty() && (usedBytes + size > capBytes || entries.size() >= maxEntries)) {
        Entry oldest = entries.pollFirst();
        usedBytes -= oldest.data.remaining();
      }
      entries.addLast(new Entry(key, data, nowMs));
      usedBytes += size;
      return true;
    }

    public synchronized ByteBuffer take(String key, long nowMs) {
      dropExpired(nowMs, expiryMs, false);
      for (var it = entries.iterator(); it.hasNext(); ) {
        Entry e = it.next();
        if (e.key.equals(key)) {
          it.remove();
          usedBytes -= e.data.remaining();
          return e.data;
        }
      }
      return null;
    }

    public synchronized void expire(long nowMs, boolean memoryPressure) {
      dropExpired(nowMs, memoryPressure ? 5_000 : expiryMs, true);
    }

    private void dropExpired(long nowMs, long limit, boolean pressure) {
      while (!entries.isEmpty() && nowMs - entries.peekFirst().atMs >= limit) {
        Entry e = entries.pollFirst();
        usedBytes -= e.data.remaining();
      }
      if (pressure) {
        while (usedBytes > capBytes / 2 && !entries.isEmpty()) {
          Entry e = entries.pollFirst();
          usedBytes -= e.data.remaining();
        }
      }
    }
  }

  /** Shelf allocator over a 2064x2064 art page (2048 usable plus gutter). */
  public static final class Shelf {
    private static final class Rect {
      final int x, y, w, h;
      Rect(int x, int y, int w, int h) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
      }
    }

    private final int w, h, grain;
    private final List<Rect> free = new ArrayList<>();
    private Rect last; // right remainder of the most recent placement: rows fill left to right

    public Shelf(int w, int h, int grain) {
      this.w = w;
      this.h = h;
      this.grain = grain;
      free.add(new Rect(0, 0, w, h));
    }

    /** Rounded up to the grain; a request at most the page edge clamps to the edge, past it fails; x, y or null. */
    public synchronized int[] place(int w, int h) {
      int pw = round(w, this.w);
      int ph = round(h, this.h);
      if (pw < 0 || ph < 0) return null;
      if (last != null && last.w >= pw && last.h >= ph) {
        int[] p = {last.x, last.y};
        last = last.w > pw ? new Rect(last.x + pw, last.y, last.w - pw, last.h) : null;
        return p;
      }
      int best = -1, bx = 0, by = 0, bestWaste = Integer.MAX_VALUE;
      for (int i = 0; i < free.size(); i++) {
        Rect r = free.get(i);
        if (r.w < pw || r.h < ph) continue;
        int waste = r.w * r.h - pw * ph;
        if (waste < bestWaste) {
          bestWaste = waste;
          best = i;
          bx = r.x;
          by = r.y;
        }
      }
      if (best < 0) return null;
      Rect r = free.remove(best);
      last = r.w > pw ? new Rect(r.x + pw, r.y, r.w - pw, r.h) : null;
      if (r.h > ph) free.add(new Rect(r.x, r.y + ph, pw, r.h - ph));
      return new int[]{bx, by};
    }

    private int round(int v, int limit) {
      int r = (v + grain - 1) / grain * grain;
      if (r > limit) return v <= limit ? limit : -1;
      return r;
    }

    /** Returns a placed rect to the free list (no coalescing — fragmentation is left to a fresh page). */
    public synchronized void give(int x, int y, int w, int h) {
      free.add(new Rect(x, y, w, h));
    }
  }


  // ---------------------------------------------------------------- held wiring (hook glue)

  static final class Payload {
    float[] allVerts; // lod0+lod1+lod2 concatenated, uv already remapped into the cropped texture
    int[] allIdx;
    final int[] vertCounts = new int[3];
    final int[] idxCounts = new int[3];
    int flags, texFormat, texCap, texW, texH, cropW, cropH;
    byte[][] levels; // 4 mips of the padded texture (raw RGBA8 or compressed blocks)
  }

  private static final class ModelDesc {
    final int[] fi3 = new int[3], ic3 = new int[3], bv3 = new int[3];
    int flags, nvAll, niAll;
  }

  private static final class Art {
    String key;
    int artPage, tex, x, y, tw, th, cropW, cropH;
    long bytes;
    int users;
    Shelf shelf;
  }

  private static final class OurPage {
    final int tex;
    final Shelf shelf;
    OurPage(int tex, Shelf shelf) { this.tex = tex; this.shelf = shelf; }
  }

  private static final HashMap<Integer, ModelDesc> MODELS = new HashMap<>();
  private static final HashMap<String, Art> ARTS = new HashMap<>();
  private static final HashMap<String, Payload> PAYLOADS = new HashMap<>();
  private static final ArrayList<OurPage> OUR_PAGES = new ArrayList<>();
  private static volatile Staging STAGING;
  private static int writesSincePrune;

  private static boolean bound;
  private static Class<?> packDataCls, poolSharesCls;
  private static VarHandle indexVH, ownerVH, firstVertexVH, verticesVH, firstIndexVH, indicesVH, meshPageVH,
      artPageVH, artXVH, artYVH, artWVH, artHVH, artWidthVH, artHeightVH, artFileVH;
  private static VarHandle arenaPagesVH, arenaOwnedVH, artTexturesVH, artOnGpuVH, artOwnedVH;
  private static VarHandle pageVertBufVH, pageIdxBufVH, pageVertexRoomVH, pageIndexRoomVH;
  private static Class<?> rangesCls;
  private static MethodHandle rangesTake, rangesAdd, ownedAdd, pageMH, dataCtor, boundsMH;
  private static MethodHandle dataVerts, dataIdx, dataArt, dataArtW, dataArtH, dataW, dataH, dataLevels;
  private static MethodHandle glBindBuffer, glBufferSubDataF, glBufferSubDataI, glPixelStorei,
      glCreateTextures, glTextureStorage2D, glTextureParameteri, glTextureSubImage2D, glCompressedTextureSubImage2D;

  /** The real renderable payload a cache hit needs; parsed from staging or rebuilt from disk. */
  private static Payload payloadOf(VpModelCacheFiles.MeshEntry e, String artKey, long nowMs) throws Throwable {
    ByteBuffer s = staging().take(artKey, nowMs);
    if (s != null) return parsePayload(s);
    Path texFile = VpModelCacheFiles.texPath(root(), e.texHash(), e.texFormat(), e.texCap());
    VpModelCacheFiles.TexEntry t = VpModelCacheFiles.readTex(texFile, e.texFormat(), e.texCap());
    if (t == null) return null;
    Payload p = new Payload();
    p.flags = e.flags();
    p.texFormat = e.texFormat();
    p.texCap = e.texCap();
    p.texW = t.width();
    p.texH = t.height();
    p.cropW = e.cropW();
    p.cropH = e.cropH();
    p.levels = t.levels();
    p.vertCounts[0] = e.vertices9().length / 9;
    p.vertCounts[1] = e.lodVertCounts()[1];
    p.vertCounts[2] = e.lodVertCounts()[2];
    p.allVerts = concat(e.vertices9(), e.lod1Verts(), e.lod2Verts());
    p.allIdx = concatIdx(e.lodIndices()[0], e.lodIndices()[1], e.lodIndices()[2]);
    p.idxCounts[0] = e.lodIndices()[0].length;
    p.idxCounts[1] = e.lodIndices()[1].length;
    p.idxCounts[2] = e.lodIndices()[2].length;
    return p;
  }

  static Payload parsePayload(ByteBuffer bb) {
    bb.order(java.nio.ByteOrder.LITTLE_ENDIAN);
    Payload p = new Payload();
    p.flags = bb.getInt();
    bb.position(bb.position() + 72); // bounds (the model recomputes them from the verts)
    for (int i = 0; i < 3; i++) p.vertCounts[i] = bb.getInt();
    for (int i = 0; i < 3; i++) p.idxCounts[i] = bb.getInt();
    int nv = p.vertCounts[0] + p.vertCounts[1] + p.vertCounts[2];
    p.allVerts = new float[nv * 9];
    if (p.allVerts.length > 0) {
      bb.asFloatBuffer().get(p.allVerts);
      bb.position(bb.position() + p.allVerts.length * 4);
    }
    int ni = p.idxCounts[0] + p.idxCounts[1] + p.idxCounts[2];
    p.allIdx = new int[ni];
    if (ni > 0) {
      bb.asIntBuffer().get(p.allIdx);
      bb.position(bb.position() + ni * 4);
    }
    p.texFormat = bb.getInt();
    p.texCap = bb.getInt();
    p.texW = bb.getInt();
    p.texH = bb.getInt();
    p.cropW = bb.getInt();
    p.cropH = bb.getInt();
    p.levels = new byte[4][];
    for (int i = 0; i < 4; i++) {
      int len = bb.getInt();
      p.levels[i] = new byte[len];
      bb.get(p.levels[i]);
    }
    return p;
  }

  static ByteBuffer writePayload(Payload p) {
    ByteBuffer bb = ByteBuffer.allocate(4 + 72 + 24 + p.allVerts.length * 4 + p.allIdx.length * 4 + 24 + 16
        + p.levels[0].length + p.levels[1].length + p.levels[2].length + p.levels[3].length);
    bb.order(java.nio.ByteOrder.LITTLE_ENDIAN);
    bb.putInt(p.flags);
    bb.position(bb.position() + 72); // zeroed bounds placeholder (recomputed from verts)
    for (int i = 0; i < 3; i++) bb.putInt(p.vertCounts[i]);
    for (int i = 0; i < 3; i++) bb.putInt(p.idxCounts[i]);
    if (p.allVerts.length > 0) {
      bb.asFloatBuffer().put(p.allVerts);
      bb.position(bb.position() + p.allVerts.length * 4);
    }
    if (p.allIdx.length > 0) {
      bb.asIntBuffer().put(p.allIdx);
      bb.position(bb.position() + p.allIdx.length * 4);
    }
    bb.putInt(p.texFormat);
    bb.putInt(p.texCap);
    bb.putInt(p.texW);
    bb.putInt(p.texH);
    bb.putInt(p.cropW);
    bb.putInt(p.cropH);
    for (byte[] level : p.levels) {
      bb.putInt(level.length);
      bb.put(level);
    }
    bb.flip();
    return bb;
  }

  private static float[] concat(float[] a, float[] b, float[] c) {
    if (b.length == 0 && c.length == 0) return a;
    float[] out = new float[a.length + b.length + c.length];
    System.arraycopy(a, 0, out, 0, a.length);
    System.arraycopy(b, 0, out, a.length, b.length);
    System.arraycopy(c, 0, out, a.length + b.length, c.length);
    return out;
  }

  private static int[] concatIdx(int[] a, int[] b, int[] c) {
    if (b.length == 0 && c.length == 0) return a;
    int[] out = new int[a.length + b.length + c.length];
    System.arraycopy(a, 0, out, 0, a.length);
    System.arraycopy(b, 0, out, a.length, b.length);
    System.arraycopy(c, 0, out, a.length + b.length, c.length);
    return out;
  }

  static Staging staging() {
    Staging s = STAGING;
    if (s == null) {
      synchronized (VpModelCache.class) {
        if (STAGING == null) STAGING = new Staging((long) stagingMib(VpTiers.ram()) << 20, 96, 25_000);
        s = STAGING;
      }
    }
    return s;
  }

  /** Cache root: <Zomboid cache dir>/pzbutter/vp-model-cache/v1. */
  static Path root() {
    String dir = null;
    try {
      if (zombie.ZomboidFileSystem.instance != null) dir = zombie.ZomboidFileSystem.instance.getCacheDir();
    } catch (Throwable ignored) {
    }
    if (dir == null || dir.isEmpty()) dir = System.getProperty("user.home", ".") + "/Zomboid";
    return Path.of(dir, "pzbutter", "vp-model-cache", "v1");
  }

  public static synchronized void bind() throws ReflectiveOperationException {
    if (bound) return;
    Class<?> modelClass = AddonGate.cls("viewpoint.render.PackModel");
    packDataCls = AddonGate.cls("viewpoint.render.PackData");
    poolSharesCls = AddonGate.cls("viewpoint.platform.PoolShares");
    MethodHandles.Lookup pl = MethodHandles.publicLookup();
    MethodHandles.Lookup priv = MethodHandles.privateLookupIn(modelClass, MethodHandles.lookup());
    indexVH = pl.findVarHandle(modelClass, "index", int.class);
    ownerVH = pl.findVarHandle(modelClass, "owner", int.class);
    firstVertexVH = priv.findVarHandle(modelClass, "firstVertex", int.class);
    verticesVH = priv.findVarHandle(modelClass, "vertices", int.class);
    firstIndexVH = priv.findVarHandle(modelClass, "firstIndex", int.class);
    indicesVH = priv.findVarHandle(modelClass, "indices", int.class);
    meshPageVH = priv.findVarHandle(modelClass, "meshPage", int.class);
    artPageVH = priv.findVarHandle(modelClass, "artPage", int.class);
    artXVH = priv.findVarHandle(modelClass, "artX", int.class);
    artYVH = priv.findVarHandle(modelClass, "artY", int.class);
    artWVH = priv.findVarHandle(modelClass, "artW", int.class);
    artHVH = priv.findVarHandle(modelClass, "artH", int.class);
    artWidthVH = priv.findVarHandle(modelClass, "artWidth", int.class);
    artHeightVH = priv.findVarHandle(modelClass, "artHeight", int.class);
    artFileVH = priv.findVarHandle(modelClass, "artFile", String.class);
    boundsMH = pl.findVirtual(modelClass, "bounds", MethodType.methodType(float[].class));
    MethodHandles.Lookup pd = MethodHandles.privateLookupIn(packDataCls, MethodHandles.lookup());
    dataCtor = pd.findConstructor(packDataCls, MethodType.methodType(void.class, float[].class, int[].class,
        String.class, int.class, int.class, int.class, int.class, byte[][].class));
    dataVerts = pl.findVirtual(packDataCls, "vertices", MethodType.methodType(float[].class));
    dataIdx = pl.findVirtual(packDataCls, "indices", MethodType.methodType(int[].class));
    dataArt = pl.findVirtual(packDataCls, "art", MethodType.methodType(String.class));
    dataArtW = pl.findVirtual(packDataCls, "artWidth", MethodType.methodType(int.class));
    dataArtH = pl.findVirtual(packDataCls, "artHeight", MethodType.methodType(int.class));
    dataW = pl.findVirtual(packDataCls, "width", MethodType.methodType(int.class));
    dataH = pl.findVirtual(packDataCls, "height", MethodType.methodType(int.class));
    dataLevels = pl.findVirtual(packDataCls, "levels", MethodType.methodType(byte[][].class));

    Class<?> arenaCls = AddonGate.cls("viewpoint.render.PackArena");
    Class<?> pageClass = AddonGate.cls("viewpoint.render.PackArena$Page");
    rangesCls = AddonGate.cls("viewpoint.render.Ranges");
    MethodHandles.Lookup ap = MethodHandles.privateLookupIn(arenaCls, MethodHandles.lookup());
    arenaPagesVH = ap.findStaticVarHandle(arenaCls, "pages", ArrayList.class);
    arenaOwnedVH = ap.findStaticVarHandle(arenaCls, "owned", poolSharesCls);
    pageMH = ap.findStatic(arenaCls, "page", MethodType.methodType(pageClass));
    MethodHandles.Lookup pp = MethodHandles.privateLookupIn(pageClass, MethodHandles.lookup());
    pageVertBufVH = pp.findVarHandle(pageClass, "vertices", int.class);
    pageIdxBufVH = pp.findVarHandle(pageClass, "indices", int.class);
    pageVertexRoomVH = pp.findVarHandle(pageClass, "vertexRoom", rangesCls);
    pageIndexRoomVH = pp.findVarHandle(pageClass, "indexRoom", rangesCls);
    MethodHandles.Lookup rp = MethodHandles.privateLookupIn(rangesCls, MethodHandles.lookup());
    rangesTake = rp.findVirtual(rangesCls, "take", MethodType.methodType(int.class, int.class));
    rangesAdd = rp.findVirtual(rangesCls, "add", MethodType.methodType(void.class, int.class, int.class));
    ownedAdd = MethodHandles.privateLookupIn(poolSharesCls, MethodHandles.lookup())
        .findVirtual(poolSharesCls, "add", MethodType.methodType(void.class, int.class, long.class));

    Class<?> artCls = AddonGate.cls("viewpoint.render.PackArt");
    MethodHandles.Lookup aa = MethodHandles.privateLookupIn(artCls, MethodHandles.lookup());
    artTexturesVH = aa.findStaticVarHandle(artCls, "textures", ArrayList.class);
    artOnGpuVH = aa.findStaticVarHandle(artCls, "ON_GPU", Set.class);
    artOwnedVH = aa.findStaticVarHandle(artCls, "owned", poolSharesCls);

    Class<?> gl11 = AddonGate.cls("org.lwjgl.opengl.GL11");
    Class<?> gl15 = AddonGate.cls("org.lwjgl.opengl.GL15");
    Class<?> gl45 = AddonGate.cls("org.lwjgl.opengl.GL45");
    glBindBuffer = pl.unreflect(gl15.getMethod("glBindBuffer", int.class, int.class));
    glBufferSubDataF = pl.unreflect(gl15.getMethod("glBufferSubData", int.class, long.class, FloatBuffer.class));
    glBufferSubDataI = pl.unreflect(gl15.getMethod("glBufferSubData", int.class, long.class, IntBuffer.class));
    glPixelStorei = pl.unreflect(gl11.getMethod("glPixelStorei", int.class, int.class));
    glCreateTextures = pl.unreflect(gl45.getMethod("glCreateTextures", int.class));
    glTextureStorage2D = pl.unreflect(gl45.getMethod("glTextureStorage2D", int.class, int.class, int.class, int.class, int.class));
    glTextureParameteri = pl.unreflect(gl45.getMethod("glTextureParameteri", int.class, int.class, int.class));
    glTextureSubImage2D = pl.unreflect(gl45.getMethod("glTextureSubImage2D", int.class, int.class, int.class, int.class,
        int.class, int.class, int.class, int.class, ByteBuffer.class));
    glCompressedTextureSubImage2D = pl.unreflect(gl45.getMethod("glCompressedTextureSubImage2D", int.class, int.class,
        int.class, int.class, int.class, int.class, int.class, ByteBuffer.class));
    bound = true;
  }

  private static void ensureBound() throws ReflectiveOperationException {
    if (!bound) bind();
  }

  static boolean ours(String artKey) {
    return artKey != null && artKey.startsWith("ucache://");
  }

  /** Cache-hit check: null = stock load must run. A hit returns the placeholder PackData. */
  public static Object onLoadEnter(File obj, Path rootPath) throws Throwable {
    if (!gate.on) return null;
    try {
      ensureBound();
    } catch (ReflectiveOperationException e) {
      gate.off("cannot bind: " + e);
      return null;
    }
    String canonical;
    try {
      canonical = obj.getCanonicalPath();
    } catch (IOException e) {
      return null;
    }
    long key = VpModelCacheFiles.xxh64(canonical.getBytes(StandardCharsets.UTF_8));
    String artKey = "ucache://" + String.format("%016x", key);
    Path meshFile = VpModelCacheFiles.meshPath(root(), canonical);
    List<VpModelCacheFiles.Source> sources = liteSources(obj);
    if (sources == null) return null;
    VpModelCacheFiles.MeshEntry e;
    try {
      e = VpModelCacheFiles.readMesh(meshFile, sources, 0);
    } catch (IOException e2) {
      return null;
    }
    if (e == null) return null;
    Payload p = payloadOf(e, artKey, System.currentTimeMillis());
    if (p == null) {
      // mesh entry is fine but its texture is gone: the entry as a whole is dead
      try {
        Files.deleteIfExists(meshFile);
      } catch (IOException ignored) {
      }
      return null;
    }
    PAYLOADS.put(artKey, p);
    return dataCtor.invoke(p.allVerts, p.allIdx, artKey, p.cropW, p.cropH, p.texW, p.texH, new byte[4][]);
  }

  /** First stock load: build + write the cache entry, stash the payload in staging, return the stock data unchanged. */
  public static Object onLoadExit(File obj, Path rootPath, Object data) {
    if (data == null || !gate.on) return data;
    try {
      ensureBound();
    } catch (ReflectiveOperationException e) {
      gate.off("cannot bind: " + e);
      return data;
    }
    try {
      String artKey = (String) dataArt.invoke(data);
      if (ours(artKey)) return data;
      String canonical = obj.getCanonicalPath();
      if (!eligible(artKey, canonical)) return data;
      buildEntry(obj, canonical, artKey, data);
    } catch (Throwable t) {
      gate.fail(t);
    }
    return data;
  }

  private static void buildEntry(File obj, String canonical, String artKey, Object data) throws Throwable {
    float[] v9 = (float[]) dataVerts.invoke(data);
    int[] idx0 = (int[]) dataIdx.invoke(data);
    byte[][] lvls = (byte[][]) dataLevels.invoke(data);
    int artW = (int) dataArtW.invoke(data);
    int artH = (int) dataArtH.invoke(data);
    int pw = (int) dataW.invoke(data);
    if (lvls == null || lvls.length == 0 || lvls[0] == null) return;
    int finalW = artW > 512 ? artW > 1024 ? 2016 : 1024 : 512; // cap derived from the source art dims
    byte[] level0 = lvls[0];
    int verts = v9.length / 9;
    java.util.function.IntUnaryOperator alphaAt = tri -> {
      int a = idx0[tri * 3], b = idx0[tri * 3 + 1], c = idx0[tri * 3 + 2];
      float u = (v9[a * 9 + 6] + v9[b * 9 + 6] + v9[c * 9 + 6]) / 3f;
      float v = (v9[a * 9 + 7] + v9[b * 9 + 7] + v9[c * 9 + 7]) / 3f;
      int px = Math.max(0, Math.min(artW - 1, (int) (u * artW)));
      int py = Math.max(0, Math.min(artH - 1, (int) (v * artH)));
      return level0[(py * pw + px) * 4 + 3] & 0xFF;
    };
    float[][] vOut = new float[3][];
    int[][] lods = VpLods.build(v9, idx0, alphaAt, vOut);
    int flags = VpLods.flags(v9, idx0, alphaAt);

    // texture build: crop, halve to cap, pad, mips, encode
    VpArtBuild.Rgba img = new VpArtBuild.Rgba(pw, lvls[0].length / pw / 4, level0);
    int[] crop = VpArtBuild.drawnArea(img, v9);
    VpArtBuild.Rgba cur = img;
    int halvings = 0;
    while (cur.w() > finalW || cur.h() > finalW) {
      cur = VpArtBuild.halve(cur);
      halvings++;
    }
    VpArtBuild.Rgba padded = VpArtBuild.pad(cur, 32); // always compressed here: 32 px grain
    VpArtBuild.Rgba[] mips = VpArtBuild.mips(padded, 4);
    int tw = padded.w(), th = padded.h();
    int cx = crop[0] >> halvings, cy = crop[1] >> halvings;
    int cw = ((crop[0] + crop[2]) >> halvings) - cx, ch = ((crop[1] + crop[3]) >> halvings) - cy;
    // remap cached uv from original-image space into the padded cropped texture
    for (float[] v : vOut) {
      for (int i = 6; i < v.length; i += 9) {
        v[i] = (cx + v[i] * cw) / tw;
        v[i + 1] = (cy + v[i + 1] * ch) / th;
      }
    }
    byte[][] encoded = new byte[4][];
    for (int i = 0; i < 4; i++) encoded[i] = VpArtBuild.encode(mips[i], 2);
    int realFormat = VpArtBuild.actualFormat(2);
    ByteArrayOutputStream hashBuf = new ByteArrayOutputStream();
    for (byte[] level : encoded) hashBuf.writeBytes(level);
    long texHash = VpModelCacheFiles.xxh64(hashBuf.toByteArray());
    Path texFile = VpModelCacheFiles.texPath(root(), texHash, realFormat, finalW);
    if (!Files.exists(texFile)) {
      VpModelCacheFiles.writeTex(texFile, new VpModelCacheFiles.TexEntry(realFormat, finalW, tw, th, encoded));
    }

    // mesh entry (cached verts carry the remapped uv)
    float[] b = VpLods.bounds(v9);
    float[] bounds18 = new float[18];
    System.arraycopy(b, 0, bounds18, 0, 6);
    int[] lodVertCounts = {verts, vOut[1].length / 9, vOut[2].length / 9};
    Path meshFile = VpModelCacheFiles.meshPath(root(), canonical);
    VpModelCacheFiles.writeMesh(meshFile, new VpModelCacheFiles.MeshEntry(liteSources(obj), 0, vOut[0], lods, flags,
        bounds18, lodVertCounts, realFormat, finalW, texHash, cw, ch, vOut[1], vOut[2]));

    Payload p = new Payload();
    p.flags = flags;
    System.arraycopy(lodVertCounts, 0, p.vertCounts, 0, 3);
    p.allVerts = concat(vOut[0], vOut[1], vOut[2]);
    p.allIdx = concatIdx(lods[0], lods[1], lods[2]);
    p.idxCounts[0] = lods[0].length;
    p.idxCounts[1] = lods[1].length;
    p.idxCounts[2] = lods[2].length;
    p.texFormat = realFormat;
    p.texCap = finalW;
    p.texW = tw;
    p.texH = th;
    p.cropW = cw;
    p.cropH = ch;
    p.levels = encoded;
    staging().put(artKey, writePayload(p), System.currentTimeMillis());

    if (++writesSincePrune >= VpModelCacheFiles.WRITES_PER_PRUNE) {
      writesSincePrune = 0;
      try {
        VpModelCacheFiles.prune(root(), (long) VpModelCacheFiles.quotaMib(VpTiers.ram()) << 20);
      } catch (IOException ignored) {
      }
    }
  }

  /** Cheap validity scan: the obj, its mtllib and every map_* texture file (stat only, no parse). */
  private static List<VpModelCacheFiles.Source> liteSources(File obj) {
    try {
      List<VpModelCacheFiles.Source> out = new ArrayList<>(4);
      out.add(stat(obj));
      File parent = obj.getParentFile();
      String mtlName = null;
      try (var br = Files.newBufferedReader(obj.toPath(), StandardCharsets.UTF_8)) {
        String l;
        while ((l = br.readLine()) != null) {
          if (l.startsWith("mtllib")) {
            mtlName = l.substring(6).trim();
            break;
          }
        }
      }
      if (mtlName == null) return null;
      File mtl = new File(parent, mtlName);
      out.add(stat(mtl));
      try (var br = Files.newBufferedReader(mtl.toPath(), StandardCharsets.UTF_8)) {
        String l;
        while ((l = br.readLine()) != null) {
          int start = 0, end = l.length();
          while (start < end && l.charAt(start) <= ' ') start++;
          while (end > start && l.charAt(end - 1) <= ' ') end--;
          if (end - start < 5 || !l.regionMatches(start, "map_", 0, 4)) continue;
          int sp = end - 1;
          while (sp >= start && l.charAt(sp) > ' ') sp--;
          String name = l.substring(sp + 1, end);
          if (name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".tga") || name.endsWith(".bmp") || name.endsWith(".dds")) {
            out.add(stat(new File(parent, name)));
          }
        }
      }
      return out;
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  private static VpModelCacheFiles.Source stat(File f) throws IOException {
    java.nio.file.attribute.BasicFileAttributes a = Files.readAttributes(f.toPath(), java.nio.file.attribute.BasicFileAttributes.class);
    return new VpModelCacheFiles.Source(f.getPath(), a.size(), a.lastModifiedTime().toMillis());
  }

  /** Staging expiry rider (PackLoads.frame hook). */
  public static void tick(long nowMs) {
    if (!gate.on || !bound) return;
    staging().expire(nowMs, VpTiers.Vram.pressure(nowMs));
  }

  // ---------------------------------------------------------------- arena takeover (ours = ucache keys)

  /** null = not ours (stock runs); TRUE = placed; FALSE = ours but refused (skip stock, report failure). */
  public static Boolean onArenaPut(Object model, Object data, long cap) throws Throwable {
    if (dataArt == null) return null;   // modelCache is off, its handles were never bound: the stock put runs
    String artKey = (String) dataArt.invoke(data);
    if (!ours(artKey)) return null;
    Payload p = PAYLOADS.get(artKey);
    if (p == null) return Boolean.FALSE;
    float[] verts = (float[]) dataVerts.invoke(data);
    int[] idx = (int[]) dataIdx.invoke(data);
    int nvAll = verts.length / 9, niAll = idx.length;
    int modelIndex = (int) indexVH.get(model);
    ModelDesc d = new ModelDesc();
    d.flags = p.flags;
    d.nvAll = nvAll;
    d.niAll = niAll;
    d.bv3[0] = 0;
    d.bv3[1] = p.vertCounts[0];
    d.bv3[2] = d.bv3[1] + p.vertCounts[1];
    d.fi3[0] = 0;
    d.fi3[1] = p.idxCounts[0];
    d.fi3[2] = d.fi3[1] + p.idxCounts[1];
    d.ic3[0] = p.idxCounts[0];
    d.ic3[1] = p.idxCounts[1];
    d.ic3[2] = p.idxCounts[2];

    List<?> pages = (List<?>) arenaPagesVH.get();
    for (int i = 0; i < pages.size(); i++) {
      if (placeIn(model, pages.get(i), verts, idx, p, d, modelIndex)) return Boolean.TRUE;
    }
    if (cap < 8912896L) return Boolean.FALSE;
    Object page = pageMH.invoke();
    pages = (List<?>) arenaPagesVH.get();
    ((List<Object>) pages).add(page);
    pages = (List<?>) arenaPagesVH.get();
    if (placeIn(model, pages.get(pages.size() - 1), verts, idx, p, d, modelIndex)) return Boolean.TRUE;
    return Boolean.FALSE;
  }

  private static boolean placeIn(Object model, Object page, float[] verts, int[] idx, Payload p, ModelDesc d, int modelIndex) throws Throwable {
    Object vroom = pageVertexRoomVH.get(page);
    int voff = (int) rangesTake.invoke(vroom, d.nvAll);
    if (voff < 0) return false;
    Object iroom = pageIndexRoomVH.get(page);
    int ioff = (int) rangesTake.invoke(iroom, d.niAll);
    if (ioff < 0) {
      rangesAdd.invoke(vroom, voff, d.nvAll);
      return false;
    }
    int vbo = (int) pageVertBufVH.get(page), ibo = (int) pageIdxBufVH.get(page);
    glBindBuffer.invoke(34962, vbo);
    glBufferSubDataF.invoke(34962, voff * 36L, FloatBuffer.wrap(verts));
    glBindBuffer.invoke(34962, ibo);
    glBufferSubDataI.invoke(34962, ioff * 4L, IntBuffer.wrap(idx));
    glBindBuffer.invoke(34962, 0);
    meshPageVH.set(model, indexOfPage(page));
    firstVertexVH.set(model, voff);
    verticesVH.set(model, p.vertCounts[0]); // the stock draw only reads LOD0
    firstIndexVH.set(model, ioff);
    indicesVH.set(model, p.idxCounts[0]);
    Object owned = arenaOwnedVH.get();
    ownedAdd.invoke(owned, (int) ownerVH.get(model), (long) d.nvAll * 36L + (long) d.niAll * 4L);
    MODELS.put(modelIndex, d);
    VpGpuCull.register(modelIndex, d.fi3, d.ic3, d.bv3, d.flags, (float[]) boundsMH.invoke(model));
    return true;
  }

  private static int indexOfPage(Object page) throws Throwable {
    List<?> pages = (List<?>) arenaPagesVH.get();
    for (int i = 0; i < pages.size(); i++) if (pages.get(i) == page) return i;
    return -1;
  }

  public static boolean onArenaFree(Object model) throws Throwable {
    int modelIndex = (int) indexVH.get(model);
    ModelDesc d = MODELS.remove(modelIndex);
    if (d == null) return false;
    int mp = (int) meshPageVH.get(model);
    List<?> pages = (List<?>) arenaPagesVH.get();
    if (mp < 0 || mp >= pages.size()) return true;
    Object page = pages.get(mp);
    rangesAdd.invoke(pageVertexRoomVH.get(page), (int) firstVertexVH.get(model), d.nvAll);
    rangesAdd.invoke(pageIndexRoomVH.get(page), (int) firstIndexVH.get(model), d.niAll);
    Object owned = arenaOwnedVH.get();
    ownedAdd.invoke(owned, (int) ownerVH.get(model), -((long) d.nvAll * 36L + (long) d.niAll * 4L));
    return true;
  }

  // ---------------------------------------------------------------- art takeover (ours = ucache keys)

  /** null = not ours (stock runs); TRUE = placed (or dedup'd); FALSE = ours but refused (skip stock, report failure). */
  public static Boolean onArtPut(Object model, Object data, long cap) throws Throwable {
    if (dataArt == null) return null;   // modelCache is off, its handles were never bound: the stock put runs
    String artKey = (String) dataArt.invoke(data);
    if (!ours(artKey)) return null;
    Art a = ARTS.get(artKey);
    if (a == null) {
      Payload p = PAYLOADS.remove(artKey);
      if (p == null) return Boolean.FALSE;
      int[] pos = null;
      OurPage page = null;
      for (OurPage op : OUR_PAGES) {
        int[] q = op.shelf.place(p.texW + 8, p.texH + 8);
        if (q != null) {
          pos = q;
          page = op;
          break;
        }
      }
      if (page == null) {
        if (cap < pageBytes(p.texFormat != 0)) return Boolean.FALSE;
        int tex = (int) glCreateTextures.invoke(3553);
        int fmt = p.texFormat == 2 ? 0x8E8C : p.texFormat == 1 ? 0x83F3 : 32856;
        glTextureStorage2D.invoke(tex, 4, fmt, 2064, 2064);
        glTextureParameteri.invoke(tex, 33085, 3);
        page = new OurPage(tex, new Shelf(2064, 2064, 32));
        OUR_PAGES.add(page);
        pos = page.shelf.place(p.texW + 8, p.texH + 8);
        if (pos == null) return Boolean.FALSE;
      }
      glPixelStorei.invoke(3317, 4);
      for (int i = 0; i < 4; i++) {
        ByteBuffer mip = ByteBuffer.wrap(p.levels[i]);
        if (p.texFormat == 0) {
          glTextureSubImage2D.invoke(page.tex, i, pos[0] >> i, pos[1] >> i, p.texW >> i, p.texH >> i, 6408, 5121, mip);
        } else {
          glCompressedTextureSubImage2D.invoke(page.tex, i, pos[0] >> i, pos[1] >> i, p.texW >> i, p.texH >> i,
              p.texFormat == 2 ? 0x8E8C : 0x83F3, mip);
        }
      }
      a = new Art();
      a.key = artKey;
      a.tex = page.tex;
      a.x = pos[0];
      a.y = pos[1];
      a.tw = p.texW;
      a.th = p.texH;
      a.cropW = p.cropW;
      a.cropH = p.cropH;
      a.bytes = rectangleBytes(p.texW, p.texH);
      a.shelf = page.shelf;
      ARTS.put(artKey, a);
      // our texture joins the stock list so every page index stays a plain list index
      List<Object> stock = (List<Object>) artTexturesVH.get();
      stock.add(page.tex);
      a.artPage = stock.size() - 1;
    }
    a.users++;
    artPageVH.set(model, a.artPage);
    artXVH.set(model, a.x);
    artYVH.set(model, a.y);
    artWVH.set(model, a.tw);
    artHVH.set(model, a.th);
    artWidthVH.set(model, a.cropW);
    artHeightVH.set(model, a.cropH);
    artFileVH.set(model, a.key);
    if (a.users == 1) {
      ((Set<String>) artOnGpuVH.get()).add(a.key);
    }
    Object owned = artOwnedVH.get();
    ownedAdd.invoke(owned, (int) ownerVH.get(model), a.bytes);
    return Boolean.TRUE;
  }

  public static boolean onArtFree(Object model) throws Throwable {
    String artKey = (String) artFileVH.get(model);
    if (!ours(artKey)) return false;
    Art a = ARTS.get(artKey);
    if (a == null) return false;
    a.users--;
    Object owned = artOwnedVH.get();
    ownedAdd.invoke(owned, (int) ownerVH.get(model), -a.bytes);
    if (a.users <= 0) {
      a.shelf.give(a.x, a.y, a.tw + 8, a.th + 8);
      ARTS.remove(artKey);
      ((Set<String>) artOnGpuVH.get()).remove(artKey);
      // the page texture stays allocated and its list slot stays occupied (page indices must stay stable)
    }
    return true;
  }

  private static long rectangleBytes(int w, int h) {
    long bytes = 0;
    for (int i = 0; i < 4; i++) bytes += (long) Math.max(1, w >> i) * Math.max(1, h >> i) * 4;
    return bytes;
  }

  private static long pageBytes(boolean compressed) {
    long bytes = 0;
    for (int i = 0; i < 4; i++) {
      int d = 2064 >> i;
      bytes += compressed
          ? (long) ((d + 3) / 4) * ((d + 3) / 4) * 16
          : (long) d * d * 4;
    }
    return bytes;
  }
}
