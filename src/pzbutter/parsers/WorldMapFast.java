package pzbutter;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.worldMap.WorldMapProperties;

/**
 * worldMapFast (audit B-07): (1) WorldMapBinary and WorldMapXML give every feature a shared copy of its properties by comparing
 * the feature's map with each shared one in turn (features x distinct maps); here a hash map finds the same first equal one.
 * (2) WorldMapBinary reads worldmap.xml.bin one byte at a time through a BufferedInputStream whose every read takes a lock;
 * {@link Buf} is the same stream without the lock. (3) the image pyramid loader opens its file unbuffered; it gets a 32 KB buffer.
 */
@On(Threads.Kind.ANY)
public final class WorldMapFast {
    private WorldMapFast() {}

    public static final Guard guard = new Guard("worldMapFast");
    static final String BINARY = "zombie/worldMap/WorldMapBinary", PYRAMID = "zombie/worldMap/FileTask_LoadImagePyramidTexture";

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExitCleanup.register(() -> { synchronized (WorldMapFast.class) { shared.clear(); } }); }   // intern holds the same lock

    // ---- (1) interning ----
    private static final WeakHashMap<Object, HashMap<Map<String, String>, WorldMapProperties>> shared = new WeakHashMap<>();
    static int scans;

    /** The first shared map equal to p (all share one map per reader), or a new copy that is remembered. */
    static synchronized WorldMapProperties intern(Object reader, WorldMapProperties p) {
        var m = shared.computeIfAbsent(reader, k -> new HashMap<>());
        WorldMapProperties got = m.get(p);
        scans++;
        if (got != null) return got;
        WorldMapProperties copy = new WorldMapProperties();
        copy.putAll(p);
        m.put(copy, copy);
        return copy;
    }

    @Patch(className = "zombie.worldMap.WorldMapBinary", methodName = "getOrCreateProperties", strictMatch = true)
    @Uses({"worldMapFast"})
    public static class Binary {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) WorldMapProperties p, @Patch.Local("r") WorldMapProperties r) { r = answer(self, p); return r != null; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) WorldMapProperties ret, @Patch.Local("r") WorldMapProperties r) { if (r != null) ret = r; }
    }

    @Patch(className = "zombie.worldMap.WorldMapXML", methodName = "getOrCreateProperties", strictMatch = true)
    @Uses({"worldMapFast"})
    public static class Xml {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) WorldMapProperties p, @Patch.Local("r") WorldMapProperties r) { r = answer(self, p); return r != null; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) WorldMapProperties ret, @Patch.Local("r") WorldMapProperties r) { if (r != null) ret = r; }
    }

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("worldMapFast");

    public static WorldMapProperties answer(Object self, WorldMapProperties p) {
        if (!guard.on || p == null) return null;
        try { WorldMapProperties r = intern(self, p); if (r != null) WORK.increment(); return r; } catch (Throwable t) { guard.fail(t); return null; }
    }

    // ---- (2) the unlocked buffered stream ----
    /** A BufferedInputStream (so the game's variable type holds it) that buffers itself and takes no lock. One thread reads it. */
    public static final class Buf extends BufferedInputStream {
        private final InputStream src;
        private final byte[] b = new byte[65536];
        private int pos, lim;

        public Buf(InputStream in) { super(in, 1); src = in; }

        private boolean fill() throws IOException {
            int n = src.read(b, 0, b.length);
            if (n <= 0) return false;
            pos = 0; lim = n;
            return true;
        }

        @Override public int read() throws IOException { return pos < lim || fill() ? b[pos++] & 0xff : -1; }

        @Override public int read(byte[] d, int off, int len) throws IOException {
            if (len == 0) return 0;
            int got = 0;
            while (got < len) {   // like BufferedInputStream: keep reading until len is met or the stream ends (callers ignore the count)
                if (pos >= lim && !fill()) return got == 0 ? -1 : got;
                int n = Math.min(len - got, lim - pos);
                System.arraycopy(b, pos, d, off + got, n);
                pos += n;
                got += n;
            }
            return got;
        }

        @Override public int available() throws IOException { return lim - pos + src.available(); }

        /** The parent's skip, mark and reset work on its own (unused) buffer and would bypass this one. */
        @Override public long skip(long n) throws IOException {
            if (n <= 0) return 0;
            int inBuf = (int) Math.min(n, lim - pos);
            pos += inBuf;
            return inBuf < n ? inBuf + src.skip(n - inBuf) : inBuf;
        }

        @Override public boolean markSupported() { return false; }

        @Override public void mark(int readLimit) { }

        @Override public void reset() throws IOException { throw new IOException("mark/reset not supported"); }

        @Override public void close() throws IOException { src.close(); }
    }

    // ---- (3) the pyramid stream ----
    /** Files.newInputStream(path, options) with a 32 KB buffer. Public: the rewritten class calls it. */
    public static InputStream open(Path path, OpenOption[] options) throws IOException { return new BufferedInputStream(Files.newInputStream(path, options), 32768); }

    private static boolean isBufNew(CodeElement e) { return e instanceof NewObjectInstruction n && n.className().asInternalName().equals("java/io/BufferedInputStream"); }
    private static boolean isBufInit(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/io/BufferedInputStream") && i.name().equalsString("<init>")
            && i.type().equalsString("(Ljava/io/InputStream;)V");
    }
    private static boolean isOpen(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/nio/file/Files") && i.name().equalsString("newInputStream");
    }

    /** WorldMapBinary: its one new BufferedInputStream(in) becomes new Buf(in). Null unless exactly one. */
    static byte[] rewriteBinary(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, BINARY);
        if (m == null || Rewrites.count(m, WorldMapFast::isBufNew) != 1 || Rewrites.count(m, WorldMapFast::isBufInit) != 1) return null;
        ClassDesc buf = ClassDesc.of("pzbutter.WorldMapFast$Buf");
        return Rewrites.apply(m, loader, null, (cb, e) -> {
            if (isBufNew(e)) cb.new_(buf);
            else if (isBufInit(e)) cb.invokespecial(buf, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("java.io.InputStream")));
            else cb.with(e);
        });
    }

    /** The pyramid task: its one Files.newInputStream becomes {@link #open}. Null unless exactly one. */
    static byte[] rewritePyramid(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, PYRAMID);
        if (m == null || Rewrites.count(m, WorldMapFast::isOpen) != 1) return null;
        ClassDesc me = ClassDesc.of("pzbutter.WorldMapFast");
        MethodTypeDesc t = MethodTypeDesc.of(ClassDesc.of("java.io.InputStream"), ClassDesc.of("java.nio.file.Path"), ClassDesc.of("java.nio.file.OpenOption").arrayType());
        return Rewrites.apply(m, loader, null, (CodeBuilder cb, CodeElement e) -> { if (isOpen(e)) cb.invokestatic(me, "open", t); else cb.with(e); });
    }
}
