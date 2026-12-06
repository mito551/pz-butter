package pzbutter;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class VpModelCacheFilesTest {
  static void run() throws Exception {
        VpGateConfig.CFG.resetForTest();
    VpT.check(VpModelCacheFiles.xxh64("".getBytes(StandardCharsets.UTF_8)) == 0xEF46DB3751D8E999L
        && VpModelCacheFiles.xxh64("abc".getBytes(StandardCharsets.UTF_8)) == 0x44BC2CF5AD770999L, "xxh64 seed 0 test vectors");

    Path root = Files.createTempDirectory("vp-mc-test");
    Path meshFile = VpModelCacheFiles.meshPath(root, "/games/steam/steamapps/workshop/pack/models/house.obj");
    VpT.check(meshFile.toString().matches(".*meshes\\\\[0-9a-f]{2}\\\\[0-9a-f]{16}\\\\.umesh")
        || meshFile.toString().matches(".*meshes/[0-9a-f]{2}/[0-9a-f]{16}\\.umesh"), "mesh path shape");
    VpT.check(meshFile.equals(VpModelCacheFiles.meshPath(root, "/games/steam/steamapps/workshop/pack/models/house.obj")), "mesh key deterministic");
    Path texFile = VpModelCacheFiles.texPath(root, 0x123456789ABCDEFL, 0, 512);
    VpT.check(texFile.toString().matches(".*tex/[0-9a-f]{2}/[0-9a-f]{16}_f0_c512\\.utex"), "tex path shape");

    List<VpModelCacheFiles.Source> sources = new ArrayList<>();
    sources.add(new VpModelCacheFiles.Source("house.obj", 12345L, 1000L));
    sources.add(new VpModelCacheFiles.Source("house.mtl", 999L, 1001L));
    sources.add(new VpModelCacheFiles.Source("wall.png", 4567L, 1002L));
    float[] verts = {1, 2, 3, 4, 5, 6, 7, 8, 9, -1, -2, -3, 0.5f, 1.5f, -2.5f, 3, 4, 5};
    int[][] lods = {{0, 1, 2}, {0, 1}, {}};
    float[] bounds = new float[18];
    for (int i = 0; i < 18; i++) bounds[i] = i * 1.5f;
    VpModelCacheFiles.MeshEntry e = new VpModelCacheFiles.MeshEntry(sources, 3, verts, lods, 5, bounds, new int[] {18, 6, 2}, 2, 1024,
        0xABCDEF12345L, 800, 600, new float[] {9, 8, 7, 6, 5, 4, 3, 2, 1}, new float[] {-1, -2, -3, -4, -5, -6, -7, -8, -9});
    VpModelCacheFiles.writeMesh(meshFile, e);
    VpModelCacheFiles.MeshEntry back = VpModelCacheFiles.readMesh(meshFile, sources, 3);
    VpT.check(back != null && back.lodSetting() == 3 && back.flags() == 5
        && Arrays.equals(back.vertices9(), verts)
        && Arrays.equals(back.bounds18(), bounds)
        && back.lodIndices().length == 3
        && Arrays.equals(back.lodIndices()[0], lods[0]) && Arrays.equals(back.lodIndices()[1], lods[1])
        && Arrays.equals(back.lodIndices()[2], lods[2])
        && back.sources().equals(sources)
        && Arrays.equals(back.lodVertCounts(), new int[] {18, 6, 2})
        && back.texFormat() == 2 && back.texCap() == 1024 && back.texHash() == 0xABCDEF12345L
        && back.cropW() == 800 && back.cropH() == 600
        && Arrays.equals(back.lod1Verts(), new float[] {9, 8, 7, 6, 5, 4, 3, 2, 1})
        && Arrays.equals(back.lod2Verts(), new float[] {-1, -2, -3, -4, -5, -6, -7, -8, -9}), "mesh round trip");
    try (DirectoryStream<Path> s = Files.newDirectoryStream(meshFile.getParent(), "*.tmp")) {
      VpT.check(!s.iterator().hasNext(), "atomic write leaves no tmp file");
    }

    List<VpModelCacheFiles.Source> sized = new ArrayList<>(sources);
    sized.set(0, new VpModelCacheFiles.Source("house.obj", 12346L, 1000L));
    List<VpModelCacheFiles.Source> timed = new ArrayList<>(sources);
    timed.set(1, new VpModelCacheFiles.Source("house.mtl", 999L, 1005L));
    VpT.check(VpModelCacheFiles.readMesh(meshFile, sized, 3) == null, "changed size: miss");
    VpT.check(VpModelCacheFiles.readMesh(meshFile, timed, 3) == null, "changed mtime: miss");
    VpT.check(VpModelCacheFiles.readMesh(meshFile, sources, 2) == null, "other lod setting: miss");
    VpT.check(Files.exists(meshFile), "stale entry kept");

    byte[] raw = Files.readAllBytes(meshFile);
    raw[raw.length / 2] ^= 0x40;
    Files.write(meshFile, raw);
    VpT.check(VpModelCacheFiles.readMesh(meshFile, sources, 3) == null && !Files.exists(meshFile), "flip one byte: null and gone");

    byte[] texLevel0 = new byte[64];
    byte[] texLevel1 = new byte[16];
    for (int i = 0; i < 64; i++) texLevel0[i] = (byte) i;
    for (int i = 0; i < 16; i++) texLevel1[i] = (byte) (i + 100);
    VpModelCacheFiles.TexEntry te = new VpModelCacheFiles.TexEntry(0, 512, 8, 8, new byte[][]{texLevel0, texLevel1});
    Path tFile = VpModelCacheFiles.texPath(root, 777L, 0, 512);
    VpModelCacheFiles.writeTex(tFile, te);
    VpModelCacheFiles.TexEntry tBack = VpModelCacheFiles.readTex(tFile, 0, 512);
    VpT.check(tBack != null && tBack.format() == 0 && tBack.sizeCap() == 512 && tBack.width() == 8 && tBack.height() == 8
        && tBack.levels().length == 2 && Arrays.equals(tBack.levels()[0], texLevel0) && Arrays.equals(tBack.levels()[1], texLevel1), "tex round trip");
    byte[] traw = Files.readAllBytes(tFile);
    traw[10] ^= 0x20;
    Files.write(tFile, traw);
    VpT.check(VpModelCacheFiles.readTex(tFile, 0, 512) == null && !Files.exists(tFile), "tex flip one byte: null and gone");
    Path tStale = VpModelCacheFiles.texPath(root, 778L, 0, 512);
    VpModelCacheFiles.writeTex(tStale, te);
    VpT.check(VpModelCacheFiles.readTex(tStale, 0, 1024) == null, "tex other sizeCap: miss");

    // prune: 10 files of 1 MiB, quota 8 MiB -> remove oldest until <= 85 % of 8 MiB
    Path proot = Files.createTempDirectory("vp-mc-prune");
    Path pdir = proot.resolve("meshes/ab");
    Files.createDirectories(pdir);
    for (int i = 0; i < 10; i++) {
      Path f = pdir.resolve(String.format("%016x.prune", i));
      byte[] one = new byte[1 << 20];
      one[0] = (byte) i;
      Files.write(f, one);
      Files.setLastModifiedTime(f, FileTime.fromMillis(1_000_000L + i * 1_000L));
    }
    VpModelCacheFiles.prune(proot, 8L << 20);
    int kept = 0;
    try (DirectoryStream<Path> s = Files.newDirectoryStream(pdir)) {
      for (Path p : s) if (!p.toString().endsWith(".tmp")) kept++;
    }
    VpT.check(kept == 6 && !Files.exists(pdir.resolve(String.format("%016x.prune", 0)))
        && !Files.exists(pdir.resolve(String.format("%016x.prune", 3)))
        && Files.exists(pdir.resolve(String.format("%016x.prune", 4))), "prune removes oldest until 85 % of quota");
    System.out.println("ModelCacheFilesTest ok");
  }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
