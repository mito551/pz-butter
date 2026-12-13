package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Unit tests for BootSnapshot: fingerprint stability/change detection, binary save/load round-trip, and BootDirs warm restore. */
final class BootSnapshotTest {
    private BootSnapshotTest() {}

    static void run() throws Exception {
        Path tmp = Files.createTempDirectory("pzb-snap");
        Path root = tmp.resolve("mods");
        Path modA = root.resolve("ModA/media/lua");
        Files.createDirectories(modA);
        Files.writeString(modA.resolve("init.lua"), "return 1\n");
        Path snapFile = tmp.resolve("boot-dirs.snap");
        Path acf = tmp.resolve("appworkshop_108600.acf");
        Files.writeString(acf, "\"timeupdated\" \"100\"\n");

        Path prevSnap = BootSnapshot.snapshotPath;
        Path prevAcf = BootSnapshot.workshopAcfPath;
        boolean prevOn = BootSnapshot.guard.on;
        boolean prevDirsOn = BootDirs.guard.on;
        try {
            String fp1 = BootSnapshot.fingerprint(root, acf);
            assert fp1 != null && fp1.length() == 64 : fp1;
            assert fp1.equals(BootSnapshot.fingerprint(root, acf)) : "stable fingerprint";

            // Changing workshop acf changes fingerprint
            Files.writeString(acf, "\"timeupdated\" \"20000\"\n");
            String fp2 = BootSnapshot.fingerprint(root, acf);
            assert !fp1.equals(fp2) : "acf update invalidates fingerprint";

            // Round-trip save & load
            BootDirs.Table t = new BootDirs.Table();
            t.dirs.put(root.toString(), new BootDirs.Entry[] { new BootDirs.Entry("ModA", true) });
            t.dirs.put(root + "/ModA", new BootDirs.Entry[] { new BootDirs.Entry("media", true) });
            BootSnapshot.save(snapFile, Map.of(root.toString(), new BootSnapshot.SavedRoot(root.toString(), fp2, t)));
            Map<String, BootSnapshot.SavedRoot> loaded = BootSnapshot.load(snapFile);
            assert loaded.size() == 1 && loaded.containsKey(root.toString());
            BootSnapshot.SavedRoot sr = loaded.get(root.toString());
            assert sr.fingerprint().equals(fp2) && sr.table().dirs.size() == 2;
            assert sr.table().dirs.get(root.toString())[0].name().equals("ModA");

            // End-to-end BootDirs warm restore skips walk
            BootSnapshot.snapshotPath = snapFile;
            BootSnapshot.workshopAcfPath = acf;
            BootSnapshot.guard.on = true;
            BootDirs.guard.on = true;
            Files.deleteIfExists(snapFile);
            BootDirs.start(List.of(root.toFile()), 1);
            assert BootDirs.awaitAll(5000);
            // Wait briefly for async snapshot write
            for (int i = 0; i < 40 && !Files.isRegularFile(snapFile); i++) Thread.sleep(25);
            assert Files.isRegularFile(snapFile) : "snapshot written after cold walk";
            BootDirs.end(null);

            // Second start restores immediately from snapshot without blocking on walk
            BootDirs.start(List.of(root.toFile()), 1);
            String[] list = BootDirs.list(root.toFile());
            assert list != null && list.length == 1 && list[0].equals("ModA") : "warm restore answered immediately";
            BootDirs.end(null);
        } finally {
            BootDirs.end(null);
            BootSnapshot.snapshotPath = prevSnap;
            BootSnapshot.workshopAcfPath = prevAcf;
            BootSnapshot.guard.on = prevOn;
            BootDirs.guard.on = prevDirsOn;
            SelfTest.delete(tmp.toFile());
        }
    }
}
