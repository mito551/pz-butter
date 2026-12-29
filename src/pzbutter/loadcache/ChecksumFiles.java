package pzbutter;

import java.io.IOException;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.ConcurrentHashMap;

/** checksumReadOnce: the mod check reads every Lua and script file again on each pass. Until the server is up the files are kept in memory; a file whose size or time changed is read again. */
@On(Threads.Kind.ANY)
public final class ChecksumFiles {
    private ChecksumFiles() {}

    public static final Guard guard = Guard.auto("checksumReadOnce");

    static final String CLS = "zombie/network/NetChecksum$Checksummer";
    static final int MAX_FILES = 12_000, MAX_BYTES = 256 * 1024;

    private record Kept(long size, long time, byte[] bytes) {}
    private static final ConcurrentHashMap<Path, Kept> kept = new ConcurrentHashMap<>();
    static volatile long reused;

    static { WorldExit.join("checksumReadOnce", kept::clear).holds(kept::size); }

    /** In place of Files.readAllBytes. The game strips line ends inside the array it gets, so every answer is a copy. Public: the rewritten class calls it. */
    public static byte[] read(Path p) throws IOException {
        if (!guard.on) return Files.readAllBytes(p);
        if (zombie.network.GameServer.udpEngine != null) { kept.clear(); return Files.readAllBytes(p); }
        return keep(p);
    }

    /** Releases the boot-time cache once the server's checksum pass ends or UDP starts, preventing permanent heap retention. */
    public static void finishPass() {
        if (zombie.network.GameServer.udpEngine != null && !kept.isEmpty()) kept.clear();
    }

    static byte[] keep(Path p) throws IOException {
        BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
        Kept k = kept.get(p);
        if (k != null && k.size == a.size() && k.time == a.lastModifiedTime().toMillis()) { reused++; return k.bytes.clone(); }
        byte[] b = Files.readAllBytes(p);
        if (b.length <= MAX_BYTES && b.length == a.size() && (k != null || kept.size() < MAX_FILES)) kept.put(p, new Kept(a.size(), a.lastModifiedTime().toMillis(), b.clone()));
        return b;
    }

    static void resetForTest() { kept.clear(); reused = 0; }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, CLS, "addFile", Edit.at(1, Edit.call("java/nio/file/Files", "readAllBytes", null),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.ChecksumFiles"), "read", MethodTypeDesc.ofDescriptor("(Ljava/nio/file/Path;)[B"))));
    }
}
