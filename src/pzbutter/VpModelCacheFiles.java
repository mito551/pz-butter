package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.CRC32;

/** G8 model cache files — our own directory and format under &lt;Zomboid cache&gt;/pzbutter/vp-model-cache/v1. */
public final class VpModelCacheFiles {
  private VpModelCacheFiles() {}

  public static final int WRITES_PER_PRUNE = 256;

  /** Cache quota MiB by RAM tier. */
  public static int quotaMib(int ramTier) {
    int[] q = {384, 512, 768, 1280, 2048};
    return q[Math.max(0, Math.min(4, ramTier))];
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
    return (b[i] & 0xFFL) | (b[i + 1] & 0xFFL) << 8 | (b[i + 2] & 0xFFL) << 16 | (b[i + 3] & 0xFFL) << 24
        | (b[i + 4] & 0xFFL) << 32 | (b[i + 5] & 0xFFL) << 40 | (b[i + 6] & 0xFFL) << 48 | (b[i + 7] & 0xFFL) << 56;
  }

  private static int getInt(byte[] b, int i) {
    return (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8 | (b[i + 2] & 0xFF) << 16 | (b[i + 3] & 0xFF) << 24;
  }

  // ---------------------------------------------------------------- paths

  private static Path shard(Path root, String dir, long hash, String name) {
    return root.resolve(dir).resolve(String.format("%02x", hash >>> 56 & 0xFF)).resolve(name);
  }

  /** meshes/&lt;2 hex&gt;/&lt;16 hex&gt;.umesh keyed by xxh64 of the canonical path. */
  public static Path meshPath(Path root, String canonicalPath) {
    long h = xxh64(canonicalPath.getBytes(StandardCharsets.UTF_8));
    return shard(root, "meshes", h, String.format("%016x", h) + ".umesh");
  }

  /** tex/&lt;2 hex&gt;/&lt;16 hex&gt;_f&lt;format&gt;_c&lt;cap&gt;.utex. */
  public static Path texPath(Path root, long contentHash, int format, int cap) {
    return shard(root, "tex", contentHash, String.format("%016x_f%d_c%d.utex", contentHash, format, cap));
  }

  // ---------------------------------------------------------------- write (tmp + atomic move)

  private static void write(Path file, ByteArrayOutputStream body) throws IOException {
    CRC32 crc = new CRC32();
    byte[] raw = body.toByteArray();
    crc.update(raw, 0, raw.length - 4); // everything before the trailer
    raw[(raw.length - 4)] = (byte) crc.getValue();
    raw[(raw.length - 3)] = (byte) (crc.getValue() >>> 8);
    raw[(raw.length - 2)] = (byte) (crc.getValue() >>> 16);
    raw[(raw.length - 1)] = (byte) (crc.getValue() >>> 24);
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
    ByteArrayOutputStream out = new ByteArrayOutputStream(256 + e.vertices9().length * 4);
    writeBytes(out, MESH_MAGIC);
    putInt(out, VERSION);
    putInt(out, e.sources().size());
    for (Source s : e.sources()) {
      putString(out, s.path());
      putLong(out, s.size());
      putLong(out, s.mtime());
    }
    putInt(out, e.lodSetting());
    putInt(out, e.vertices9().length / 9);
    for (float f : e.vertices9()) putFloat(out, f);
    putInt(out, e.lodIndices().length);
    for (int[] lod : e.lodIndices()) {
      putInt(out, lod.length);
      for (int v : lod) putInt(out, v);
    }
    putInt(out, e.flags());
    for (float f : e.bounds18()) putFloat(out, f);
    for (int v : e.lodVertCounts()) putInt(out, v);
    putInt(out, e.texFormat());
    putInt(out, e.texCap());
    putLong(out, e.texHash());
    putInt(out, e.cropW());
    putInt(out, e.cropH());
    putFloats(out, e.lod1Verts());
    putFloats(out, e.lod2Verts());
    putInt(out, 0); // crc trailer placeholder
    write(file, out);
  }

  public static void writeTex(Path file, TexEntry e) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream(64);
    writeBytes(out, TEX_MAGIC);
    putInt(out, VERSION);
    putInt(out, e.format());
    putInt(out, e.sizeCap());
    putInt(out, e.width());
    putInt(out, e.height());
    putInt(out, e.levels().length);
    for (byte[] level : e.levels()) {
      putInt(out, level.length);
      out.writeBytes(level);
    }
    putInt(out, 0);
    write(file, out);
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
      if (lod != lodSetting) return null; // stale, not broken: keep the file for prune
      int nVerts = bb.getInt();
      float[] verts = new float[nVerts * 9];
      for (int i = 0; i < verts.length; i++) verts[i] = bb.getFloat();
      int nLods = bb.getInt();
      int[][] lods = new int[nLods][];
      for (int i = 0; i < nLods; i++) {
        int len = bb.getInt();
        int[] idx = new int[len];
        for (int j = 0; j < len; j++) idx[j] = bb.getInt();
        lods[i] = idx;
      }
      int flags = bb.getInt();
      float[] bounds = new float[18];
      for (int i = 0; i < 18; i++) bounds[i] = bb.getFloat();
      int[] lodVertCounts = new int[3];
      for (int i = 0; i < 3; i++) lodVertCounts[i] = bb.getInt();
      int texFormat = bb.getInt();
      int texCap = bb.getInt();
      long texHash = bb.getLong();
      int cropW = bb.getInt();
      int cropH = bb.getInt();
      float[] lod1Verts = getFloats(bb);
      float[] lod2Verts = getFloats(bb);
      return sources.equals(now)
          ? new MeshEntry(sources, lod, verts, lods, flags, bounds, lodVertCounts, texFormat, texCap, texHash, cropW, cropH, lod1Verts, lod2Verts)
          : null;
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
    ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    if (bb.getInt(4) != VERSION) return null;
    CRC32 crc = new CRC32();
    crc.update(raw, 0, raw.length - 4);
    if ((int) crc.getValue() != getInt(raw, raw.length - 4)) return null;
    bb.position(8);
    return bb;
  }

  // ---------------------------------------------------------------- little-endian byte builder

  private static void writeBytes(ByteArrayOutputStream out, byte[] b) {
    out.write(b, 0, b.length);
  }

  private static void putInt(ByteArrayOutputStream out, int v) {
    out.write(v);
    out.write(v >>> 8);
    out.write(v >>> 16);
    out.write(v >>> 24);
  }

  private static void putLong(ByteArrayOutputStream out, long v) {
    putInt(out, (int) v);
    putInt(out, (int) (v >>> 32));
  }

  private static void putFloat(ByteArrayOutputStream out, float f) {
    putInt(out, Float.floatToRawIntBits(f));
  }

  private static void putFloats(ByteArrayOutputStream out, float[] v) throws IOException {
    putInt(out, v == null ? 0 : v.length);
    if (v != null) for (float f : v) putFloat(out, f);
  }

  private static float[] getFloats(ByteBuffer bb) {
    int n = bb.getInt();
    if (n < 0 || n * 4 > bb.remaining()) throw new IllegalArgumentException("bad float array length " + n);
    float[] v = new float[n];
    for (int i = 0; i < n; i++) v[i] = bb.getFloat();
    return v;
  }

  private static void putString(ByteArrayOutputStream out, String s) throws IOException {
    byte[] u = s.getBytes(StandardCharsets.UTF_8);
    putInt(out, u.length);
    out.write(u);
  }

  private static String getString(ByteBuffer bb) {
    int len = bb.getInt();
    if (len < 0 || len > bb.remaining()) throw new IllegalArgumentException("bad string length " + len);
    byte[] u = new byte[len];
    bb.get(u);
    return new String(u, StandardCharsets.UTF_8);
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
