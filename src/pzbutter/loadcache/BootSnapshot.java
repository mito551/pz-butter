package pzbutter;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * bootSnapshot: persists walked BootDirs tables in a compact binary file (boot-dirs.snap), each with a fingerprint of all its
 * folders' dates. A warm boot asks only for the folders' dates instead of listing 40k+ files.
 */
public final class BootSnapshot {
    private BootSnapshot() {}

    static final Guard guard = Guard.auto("bootSnapshot");

    private static final int MAGIC = 0x505A4253; // "PZBS"
    private static final int VERSION = 2;   // 2: the fingerprint covers every folder

    static volatile Path snapshotPath;

    record SavedRoot(String rootKey, String fingerprint, BootDirs.Table table) {}

    static Path defaultPath() {
        Path p = snapshotPath;
        if (p != null) return p;
        return Dirs.out("cache").toPath().resolve("boot-dirs.snap");
    }

    /**
     * Hash of every listed folder's date: a folder's date moves when a name in it is added, removed or renamed, at any depth. Null when a
     * folder is gone or changed after {@code before} (ms): such a listing is not kept. Until 2026-12-28 only the mod's top folder and its direct
     * children counted, so a Workshop update that added files deeper down was not seen and the Lua reload stopped at the new file.
     */
    static String fingerprint(BootDirs.Table t, long before) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (String dir : new java.util.TreeSet<>(t.dirs.keySet())) {
                BasicFileAttributes a = Files.readAttributes(Path.of(dir), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                long date = a.lastModifiedTime().toMillis();
                if (!a.isDirectory() || date >= before) return null;
                updateStr(sha, dir + "|" + date);
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (Throwable t2) {
            return null;
        }
    }

    private static void updateStr(MessageDigest sha, String s) {
        sha.update(s.getBytes(StandardCharsets.UTF_8));
        sha.update((byte) '\n');
    }

    /** Loads saved roots from disk; returns empty map on missing/corrupt file. Never throws. */
    static Map<String, SavedRoot> load(Path file) {
        Map<String, SavedRoot> out = new HashMap<>();
        if (file == null || !Files.isRegularFile(file)) return out;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 65536))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) return out;
            int rootCount = in.readInt();
            if (rootCount < 0 || rootCount > 65_536) return out;
            for (int r = 0; r < rootCount; r++) {
                String rootKey = in.readUTF();
                String fp = in.readUTF();
                int dirCount = in.readInt();
                if (dirCount < 0 || dirCount > 500_000) return new HashMap<>();
                BootDirs.Table t = new BootDirs.Table();
                for (int d = 0; d < dirCount; d++) {
                    String dk = in.readUTF();
                    int n = in.readInt();
                    if (n < 0 || n > 200_000) return new HashMap<>();
                    BootDirs.Entry[] es = new BootDirs.Entry[n];
                    for (int i = 0; i < n; i++) {
                        String name = in.readUTF();
                        boolean dir = in.readBoolean();
                        es[i] = new BootDirs.Entry(name, dir);
                    }
                    t.dirs.put(dk, es);
                }
                out.put(rootKey, new SavedRoot(rootKey, fp, t));
            }
        } catch (Throwable t) {
            out.clear();
        }
        return out;
    }

    /** Atomically writes the snapshot map to disk. */
    static void save(Path file, Map<String, SavedRoot> roots) {
        if (file == null || roots == null || roots.isEmpty()) return;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp), 65536))) {
                out.writeInt(MAGIC);
                out.writeInt(VERSION);
                int valid = 0;
                for (SavedRoot sr : roots.values()) if (sr != null && sr.table() != null && !sr.table().tainted && sr.fingerprint() != null) valid++;
                out.writeInt(valid);
                for (SavedRoot sr : roots.values()) {
                    if (sr == null || sr.table() == null || sr.table().tainted || sr.fingerprint() == null) continue;
                    out.writeUTF(sr.rootKey());
                    out.writeUTF(sr.fingerprint());
                    out.writeInt(sr.table().dirs.size());
                    for (var e : sr.table().dirs.entrySet()) {
                        out.writeUTF(e.getKey());
                        BootDirs.Entry[] es = e.getValue();
                        out.writeInt(es.length);
                        for (BootDirs.Entry en : es) {
                            out.writeUTF(en.name());
                            out.writeBoolean(en.dir());
                        }
                    }
                }
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {}
    }

    /** Deletes the snapshot file (called if BootDirs 1-in-64 live verification ever sees a mismatch). */
    static void invalidate() {
        try { Files.deleteIfExists(defaultPath()); }
        catch (Throwable ignored) {}
    }
}
