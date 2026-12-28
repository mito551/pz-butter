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

        Path prevSnap = BootSnapshot.snapshotPath;
        boolean prevOn = BootSnapshot.guard.on;
        boolean prevDirsOn = BootDirs.guard.on;
        try {
            old(root);
            BootDirs.Table all = new BootDirs.Table();
            try (var w = Files.walk(root)) { w.filter(Files::isDirectory).forEach(d -> all.dirs.put(d.toString(), new BootDirs.Entry[0])); }
            String fp1 = BootSnapshot.fingerprint(all, Long.MAX_VALUE);
            assert fp1 != null && fp1.length() == 64 : fp1;
            assert fp1.equals(BootSnapshot.fingerprint(all, Long.MAX_VALUE)) : "stable fingerprint";
            assert BootSnapshot.fingerprint(all, 1_600_000_000_000L) == null : "a folder changed since the walk began is not kept";
            Files.writeString(modA.resolve("deep.lua"), "return 2\n");
            String fp2 = BootSnapshot.fingerprint(all, Long.MAX_VALUE);
            assert !fp1.equals(fp2) : "a file added three folders down changes the fingerprint";
            Files.delete(modA.resolve("deep.lua"));
            old(root);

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
            BootSnapshot.guard.on = true;
            BootDirs.guard.on = true;
            Files.deleteIfExists(snapFile);
            BootDirs.start(List.of(root.toFile()), 1);
            assert BootDirs.awaitAll(5000);
            // Wait briefly for async snapshot write
            for (int i = 0; i < 40 && !Files.isRegularFile(snapFile); i++) Thread.sleep(25);
            assert Files.isRegularFile(snapFile) : "snapshot written after cold walk";
            BootDirs.end(null);

            // Second start restores from the snapshot
            BootDirs.start(List.of(root.toFile()), 1);
            assert BootDirs.awaitAll(5000);
            String[] list = BootDirs.list(root.toFile());
            assert list != null && list.length == 1 && list[0].equals("ModA") : "warm restore";
            BootDirs.end(null);

            // A mod update between two starts adds a file deep inside the mod (PZMagReload_Hidden.lua, 2026-12-28)
            Files.writeString(modA.resolve("hidden.lua"), "return 3\n");
            BootDirs.start(List.of(root.toFile()), 1);
            assert BootDirs.awaitAll(5000);
            list = BootDirs.list(modA.toFile());
            assert list != null && list.length == 2 : "the new file is listed: " + java.util.Arrays.toString(list);
            BootDirs.end(null);
        } finally {
            BootDirs.end(null);
            BootSnapshot.snapshotPath = prevSnap;
            BootSnapshot.guard.on = prevOn;
            BootDirs.guard.on = prevDirsOn;
            SelfTest.delete(tmp.toFile());
        }
    }

    /** Dates in the past, children first: a folder changed within the last two seconds is never kept. */
    private static void old(Path root) throws Exception {
        try (var w = Files.walk(root)) {
            for (Path p : (Iterable<Path>) w.sorted(java.util.Comparator.reverseOrder())::iterator)
                Files.setLastModifiedTime(p, java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L));
        }
    }
}
