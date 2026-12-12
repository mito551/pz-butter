package pzbutter;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * bootSnapshot: persists walked BootDirs tables in a compact binary file (boot-dirs.snap) keyed by a fast
 * Merkle-like fingerprint of each root's top-level mtimes + Steam workshop manifest (appworkshop_108600.acf).
 * Warm boots validate in milliseconds and populate BootDirs immediately without walking 40k+ files under Wine/Proton.
 */
public final class BootSnapshot {
    private BootSnapshot() {}

    static final Guard guard = new Guard("bootSnapshot");

    private static final int MAGIC = 0x505A4253; // "PZBS"
    private static final int VERSION = 1;

    static volatile Path snapshotPath;
    static volatile Path workshopAcfPath;

    record SavedRoot(String rootKey, String fingerprint, BootDirs.Table table) {}

    static void init() {
        guard.arm();
    }

    static Path defaultPath() {
        Path p = snapshotPath;
        if (p != null) return p;
        return Dirs.out("cache").toPath().resolve("boot-dirs.snap");
    }

    /** Computes a fast fingerprint of a mod root (root mtime + immediate child names/mtimes + optional workshop acf). */
    static String fingerprint(Path root, Path acf) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            BasicFileAttributes ra = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!ra.isDirectory() || ra.isSymbolicLink()) return null;
            updateStr(sha, "root:" + ra.lastModifiedTime().toMillis());
            List<String> kids = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
                for (Path e : ds) {
                    BasicFileAttributes a = Files.readAttributes(e, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    kids.add(e.getFileName().toString() + "|" + (a.isDirectory() ? 'D' : 'F') + "|" + a.lastModifiedTime().toMillis() + "|" + a.size());
                }
            }
            kids.sort(Comparator.naturalOrder());
            for (String k : kids) updateStr(sha, k);
            if (acf != null && Files.isRegularFile(acf)) {
                BasicFileAttributes aa = Files.readAttributes(acf, BasicFileAttributes.class);
                updateStr(sha, "acf:" + aa.lastModifiedTime().toMillis() + ":" + aa.size());
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (Throwable t) {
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
            if (rootCount < 0 || rootCount > 256) return out;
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
