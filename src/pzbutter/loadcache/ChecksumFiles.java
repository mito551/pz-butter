package pzbutter;

import java.io.IOException;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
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

    public static final Guard guard = new Guard("checksumReadOnce");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "zombie/network/NetChecksum$Checksummer";
    static final int MAX_FILES = 12_000, MAX_BYTES = 256 * 1024;

    private record Kept(long size, long time, byte[] bytes) {}
    private static final ConcurrentHashMap<Path, Kept> kept = new ConcurrentHashMap<>();
    static long reused;

    /** In place of Files.readAllBytes. The game strips line ends inside the array it gets, so every answer is a copy. Public: the rewritten class calls it. */
    public static byte[] read(Path p) throws IOException {
        if (!guard.on) return Files.readAllBytes(p);
        if (zombie.network.GameServer.udpEngine != null) { kept.clear(); return Files.readAllBytes(p); }
        return keep(p);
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
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("ChecksumFiles.rewrite: not Checksummer");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/nio/file/Files") && i.name().equalsString("readAllBytes")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.ChecksumFiles"), "read", MethodTypeDesc.ofDescriptor("(Ljava/nio/file/Path;)[B"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("addFile"), ct);
        return hits[0] == 1 ? out : Miss.because("ChecksumFiles.rewrite: expected 1 call(s), found " + hits[0]);
    }
}
