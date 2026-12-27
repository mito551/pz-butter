package pzbutter;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.CRC32;

/** G8 model cache files — our own directory and format under &lt;Zomboid cache&gt;/pzbutter/vp-model-cache/v1. */
public final class VpModelCacheFiles {
  private VpModelCacheFiles() {}

  private static final VarHandle INT_LE = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
  private static final VarHandle LONG_LE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  public static final int WRITES_PER_PRUNE = 256;

  private static final int[] QUOTAS = {384, 512, 768, 1280, 2048};

  /** Cache quota MiB by RAM tier. */
  public static int quotaMib(int ramTier) {
    return QUOTAS[Math.max(0, Math.min(4, ramTier))];
  }

  public record Source(String path, long size, long mtime) {}

  public record MeshEntry(List<Source> sources, int lodSetting, float[] vertices9, int[][] lodIndices, int flags, float[] bounds18,
      int[] lodVertCounts, int texFormat, int texCap, long texHash, int cropW, int cropH, float[] lod1Verts, float[] lod2Verts) {}

  public record TexEntry(int format, int sizeCap, int width, int height, byte[][] levels) {}

  private static final byte[] MESH_MAGIC = {'P', 'Z', 'B', 'M'};
  private static final byte[] TEX_MAGIC = {'P', 'Z', 'B', 'T'};
  private static final int VERSION = 1;

  // ---------------------------------------------------------------- xxh64 (seed 0)

  private static final long P1 = 0x9E3779B185EBCA87L, P2 = 0xC2B2AE3D27D4EB4FL,
      P3 = 0x165667B19E3779F9L, P4 = 0x85EBCA77C2B2AE63L, P5 = 0x27D4EB2F165667C5L;

  public static long xxh64(byte[] b) {
    long h;
    int i = 0, len = b.length;
    if (len >= 32) {
      long h1 = P1, h2 = P2, h3 = P3, h4 = P4;
      int limit = len - 32;
      do {
        h1 = round(h1, getLong(b, i));
        h2 = round(h2, getLong(b, i + 8));
        h3 = round(h3, getLong(b, i + 16));
        h4 = round(h4, getLong(b, i + 24));
        i += 32;
      } while (i <= limit);
      h = Long.rotateLeft(h1, 1) + Long.rotateLeft(h2, 7) + Long.rotateLeft(h3, 12) + Long.rotateLeft(h4, 18);
      h = mergeRound(h, h1);
      h = mergeRound(h, h2);
      h = mergeRound(h, h3);
      h = mergeRound(h, h4);
    } else {
      h = P5;
    }
    h += len;
    while (i + 8 <= len) {
      h ^= round(0, getLong(b, i));
      h = Long.rotateLeft(h, 27) * P1 + P4;
      i += 8;
    }
    if (i + 4 <= len) {
      h ^= (getInt(b, i) & 0xFFFFFFFFL) * P1;
      h = Long.rotateLeft(h, 23) * P2 + P3;
      i += 4;
    }
    while (i < len) {
      h ^= (b[i] & 0xFFL) * P5;
      h = Long.rotateLeft(h, 11) * P1;
      i++;
    }
    h ^= h >>> 33;
    h *= P2;
    h ^= h >>> 29;
    h *= P3;
    h ^= h >>> 32;
    return h;
  }

  private static long round(long acc, long input) {
    acc += input * P2;
    acc = Long.rotateLeft(acc, 31);
    return acc * P1;
  }

  private static long mergeRound(long h, long acc) {
    acc = round(0, acc);
    h ^= acc;
    return h * P1 + P4;
  }

  private static long getLong(byte[] b, int i) {
    return (long) LONG_LE.get(b, i);
  }

  private static int getInt(byte[] b, int i) {
    return (int) INT_LE.get(b, i);
  }

  // ---------------------------------------------------------------- paths

  private static String hex2(long hash) {
    int b = (int) (hash >>> 56) & 0xFF;
    return new String(new char[]{HEX[b >>> 4], HEX[b & 0xF]});
  }

  private static String hex16(long v) {
    char[] c = new char[16];
    for (int i = 15; i >= 0; i--) {
      c[i] = HEX[(int) v & 0xF];
      v >>>= 4;
    }
    return new String(c);
  }

  private static Path shard(Path root, String dir, long hash, String name) {
    return root.resolve(dir).resolve(hex2(hash)).resolve(name);
  }

  /** meshes/&lt;2 hex&gt;/&lt;16 hex&gt;.umesh keyed by xxh64 of the canonical path. */
  public static Path meshPath(Path root, String canonicalPath) {
    long h = xxh64(canonicalPath.getBytes(StandardCharsets.UTF_8));
    return shard(root, "meshes", h, hex16(h) + ".umesh");
  }

  /** tex/&lt;2 hex&gt;/&lt;16 hex&gt;_f&lt;format&gt;_c&lt;cap&gt;.utex. */
  public static Path texPath(Path root, long contentHash, int format, int cap) {
    return shard(root, "tex", contentHash, hex16(contentHash) + "_f" + format + "_c" + cap + ".utex");
  }

  // ---------------------------------------------------------------- write (tmp + atomic move)

  private static void writeRaw(Path file, byte[] raw) throws IOException {
    CRC32 crc = new CRC32();
    crc.update(raw, 0, raw.length - 4);
    INT_LE.set(raw, raw.length - 4, (int) crc.getValue());
    Files.createDirectories(file.getParent());
    Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
    try {
      Files.write(tmp, raw);
      if (Files.exists(file)) Files.delete(file);
      Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  public static void writeMesh(Path file, MeshEntry e) throws IOException {
    List<Source> sources = e.sources();
    int nSrc = sources.size();
    byte[][] srcUtf = new byte[nSrc][];
    int size = 12; // magic(4) + version(4) + nSrc(4)
    for (int i = 0; i < nSrc; i++) {
      byte[] u = sources.get(i).path().getBytes(StandardCharsets.UTF_8);
      srcUtf[i] = u;
      size += 4 + u.length + 16;
    }
    float[] verts = e.vertices9();
    int[][] lods = e.lodIndices();
    float[] bounds = e.bounds18();
    int[] lodVertCounts = e.lodVertCounts();
    float[] lod1 = e.lod1Verts(), lod2 = e.lod2Verts();
    int n1 = lod1 == null ? 0 : lod1.length, n2 = lod2 == null ? 0 : lod2.length;
    size += 8 + verts.length * 4 + 4;
    for (int[] lod : lods) size += 4 + lod.length * 4;
    size += 4 + bounds.length * 4 + lodVertCounts.length * 4 + 24 + 4 + n1 * 4 + 4 + n2 * 4 + 4;

    byte[] raw = new byte[size];
    ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    bb.put(MESH_MAGIC).putInt(VERSION).putInt(nSrc);
    for (int i = 0; i < nSrc; i++) {
      Source s = sources.get(i);
      bb.putInt(srcUtf[i].length).put(srcUtf[i]).putLong(s.size()).putLong(s.mtime());
    }
    bb.putInt(e.lodSetting()).putInt(verts.length / 9);
    putFloatArray(bb, verts);
    bb.putInt(lods.length);
    for (int[] lod : lods) {
      bb.putInt(lod.length);
      putIntArray(bb, lod);
    }
    bb.putInt(e.flags());
    putFloatArray(bb, bounds);
    putIntArray(bb, lodVertCounts);
    bb.putInt(e.texFormat()).putInt(e.texCap()).putLong(e.texHash()).putInt(e.cropW()).putInt(e.cropH());
    bb.putInt(n1);
    if (n1 > 0) putFloatArray(bb, lod1);
    bb.putInt(n2);
    if (n2 > 0) putFloatArray(bb, lod2);
    writeRaw(file, raw);
  }

  public static void writeTex(Path file, TexEntry e) throws IOException {
    byte[][] levels = e.levels();
    int size = 28 + 4; // magic + ver + fmt + cap + w + h + nLevels + crc
    for (byte[] level : levels) size += 4 + level.length;
    byte[] raw = new byte[size];
    ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    bb.put(TEX_MAGIC).putInt(VERSION).putInt(e.format()).putInt(e.sizeCap()).putInt(e.width()).putInt(e.height()).putInt(levels.length);
    for (byte[] level : levels) bb.putInt(level.length).put(level);
    writeRaw(file, raw);
  }

  // ---------------------------------------------------------------- read (bad file deleted)

  public static MeshEntry readMesh(Path file, List<Source> now, int lodSetting) throws IOException {
    byte[] raw = Files.readAllBytes(file);
    ByteBuffer bb = header(raw, MESH_MAGIC);
    if (bb == null) {
      Files.deleteIfExists(file);
      return null;
    }
    try {
      int n = bb.getInt();
      List<Source> sources = new ArrayList<>(n);
      for (int i = 0; i < n; i++) sources.add(new Source(getString(bb), bb.getLong(), bb.getLong()));
      int lod = bb.getInt();
      if (lod != lodSetting || !sources.equals(now)) return null; // stale, not broken: keep the file for prune
      int nVerts = bb.getInt();
      float[] verts = getFloatArray(bb, nVerts * 9);
      int nLods = bb.getInt();
      int[][] lods = new int[nLods][];
      for (int i = 0; i < nLods; i++) {
        int len = bb.getInt();
        lods[i] = getIntArray(bb, len);
      }
      int flags = bb.getInt();
      float[] bounds = getFloatArray(bb, 18);
      int[] lodVertCounts = getIntArray(bb, 3);
      int texFormat = bb.getInt();
      int texCap = bb.getInt();
      long texHash = bb.getLong();
      int cropW = bb.getInt();
      int cropH = bb.getInt();
      float[] lod1Verts = getFloats(bb);
      float[] lod2Verts = getFloats(bb);
      return new MeshEntry(sources, lod, verts, lods, flags, bounds, lodVertCounts, texFormat, texCap, texHash, cropW, cropH, lod1Verts, lod2Verts);
    } catch (RuntimeException broken) {
      Files.deleteIfExists(file);
      return null;
    }
  }

  public static TexEntry readTex(Path file, int format, int sizeCap) throws IOException {
    byte[] raw = Files.readAllBytes(file);
    ByteBuffer bb = header(raw, TEX_MAGIC);
    if (bb == null) {
      Files.deleteIfExists(file);
      return null;
    }
    try {
      int f = bb.getInt();
      int cap = bb.getInt();
      if (f != format || cap != sizeCap) return null;
      int width = bb.getInt();
      int height = bb.getInt();
      int nLevels = bb.getInt();
      byte[][] levels = new byte[nLevels][];
      for (int i = 0; i < nLevels; i++) {
        int len = bb.getInt();
        byte[] level = new byte[len];
        bb.get(level);
        levels[i] = level;
      }
      return new TexEntry(f, cap, width, height, levels);
    } catch (RuntimeException broken) {
      Files.deleteIfExists(file);
      return null;
    }
  }

  /** magic + version + CRC32 trailer check; null when the file is bad. */
  private static ByteBuffer header(byte[] raw, byte[] magic) {
    if (raw.length < 16) return null;
    for (int i = 0; i < 4; i++) if (raw[i] != magic[i]) return null;
    if (getInt(raw, 4) != VERSION) return null;
    CRC32 crc = new CRC32();
    crc.update(raw, 0, raw.length - 4);
    if ((int) crc.getValue() != getInt(raw, raw.length - 4)) return null;
    ByteBuffer bb = ByteBuffer.wrap(raw, 8, raw.length - 12).order(ByteOrder.LITTLE_ENDIAN);
    return bb;
  }

  // ---------------------------------------------------------------- bulk little-endian helpers

  private static void putFloatArray(ByteBuffer bb, float[] a) {
    if (a.length == 0) return;
    bb.asFloatBuffer().put(a);
    bb.position(bb.position() + a.length * 4);
  }

  private static void putIntArray(ByteBuffer bb, int[] a) {
    if (a.length == 0) return;
    bb.asIntBuffer().put(a);
    bb.position(bb.position() + a.length * 4);
  }

  private static float[] getFloatArray(ByteBuffer bb, int n) {
    if (n < 0 || (long) n * 4L > bb.remaining()) throw new IllegalArgumentException("bad float array length " + n);
    float[] v = new float[n];
    if (n > 0) {
      bb.asFloatBuffer().get(v);
      bb.position(bb.position() + n * 4);
    }
    return v;
  }

  private static int[] getIntArray(ByteBuffer bb, int n) {
    if (n < 0 || (long) n * 4L > bb.remaining()) throw new IllegalArgumentException("bad int array length " + n);
    int[] v = new int[n];
    if (n > 0) {
      bb.asIntBuffer().get(v);
      bb.position(bb.position() + n * 4);
    }
    return v;
  }

  private static float[] getFloats(ByteBuffer bb) {
    return getFloatArray(bb, bb.getInt());
  }

  private static String getString(ByteBuffer bb) {
    int len = bb.getInt();
    if (len < 0 || len > bb.remaining()) throw new IllegalArgumentException("bad string length " + len);
    int pos = bb.position();
    String s = new String(bb.array(), bb.arrayOffset() + pos, len, StandardCharsets.UTF_8);
    bb.position(pos + len);
    return s;
  }

  // ---------------------------------------------------------------- prune

  /** Oldest mtime first until the tree is at 85 % of the quota. */
  public static void prune(Path root, long quotaBytes) throws IOException {
    if (!Files.isDirectory(root)) return;
    long target = quotaBytes * 85 / 100;
    record FileRec(Path path, long size, long mtime) {}
    List<FileRec> files = new ArrayList<>();
    long[] total = {0};
    Files.walkFileTree(root, new SimpleFileVisitor<>() {
      @Override
      public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
        files.add(new FileRec(file, attrs.size(), attrs.lastModifiedTime().toMillis()));
        total[0] += attrs.size();
        return FileVisitResult.CONTINUE;
      }
    });
    if (total[0] <= target) return;
    files.sort(Comparator.comparingLong(FileRec::mtime));
    for (FileRec f : files) {
      if (total[0] <= target) break;
      try {
        if (Files.deleteIfExists(f.path())) total[0] -= f.size();
      } catch (IOException ignored) {
        // another prune in flight or a read racing the delete: leave the file to the next round
      }
    }
  }
}
