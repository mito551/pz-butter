package pzbutter;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * shaderBinaryCache (C-205): a linked GL program is kept as the driver's own binary, keyed by every attached shader's source,
 * the attribute bindings and the driver, and loaded in place of the compile and link on the next start. Any miss, refusal or
 * failure compiles and links as stock. A compile whose source a saved program holds (sources.idx) is deferred until
 * glLinkProgram (the compile status reads as good meanwhile), so a hit skips the compile too; any other compile runs at once,
 * as stock (VPCOLD 2026-12-19: deferring every compile on a cold cache cost +65 s of loading). Viewpoint keeps its own programs the same way; this covers the game's and every other mod's.
 */
public final class ShaderBinaryCache {
    private ShaderBinaryCache() {}

    public static final Guard guard = new Guard("shaderBinaryCache");

    static final int COMPILE_STATUS = 0x8B81, LINK_STATUS = 0x8B82, INFO_LOG_LENGTH = 0x8B84;
    private static final int MAGIC = 0x50425350;   // "PBSP"
    private static final long MAX_BYTES = 512L << 20;

    /** The GL calls, behind a seam so the state machine runs without a context. */
    interface Gl {
        void compile(int shader);
        /** False while the driver's own threads still compile or link it; asking anything else then blocks. */
        boolean done(int program);
        int programi(int program, int pname);
        /** {format, bytes...} of the linked program; null when the driver gives none. */
        byte[] binary(int program, int[] format);
        boolean load(int program, int format, byte[] data);
        void retrievable(int program);
        String driver();
        boolean usable();
    }

    static Gl gl = new LwjglGl();
    static File dir;

    private static final Map<Integer, String> src = new ConcurrentHashMap<>();
    /** Pre-encoded UTF-8 shader source bytes prefixed with the 0x00 separator byte: zero getBytes() in key(). */
    private static final Map<Integer, byte[]> srcBytes = new ConcurrentHashMap<>();
    private static final Set<Integer> pending = ConcurrentHashMap.newKeySet();
    private static final Map<Integer, List<Integer>> attached = new ConcurrentHashMap<>();
    private static final Map<Integer, StringBuilder> binds = new ConcurrentHashMap<>();
    private static final Map<Integer, byte[]> bindBytes = new ConcurrentHashMap<>();
    private static final Map<Integer, String> saving = new ConcurrentHashMap<>();
    /** Cached UTF-8 header ("v1\n" + driver + "\n") for the active Gl instance so key() avoids 3 GL glGetString JNI calls per link. */
    private static volatile Gl driverGl;
    private static volatile byte[] driverHeader;
    private static final class HashCtx {
        final MessageDigest md;
        final byte[] digest = new byte[32];
        final byte[] hex = new byte[64];
        HashCtx() {
            try { md = MessageDigest.getInstance("SHA-256"); }
            catch (Exception e) { throw new RuntimeException(e); }
        }
    }
    private static final byte[] HEX_DIGITS = "0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private static final ThreadLocal<HashCtx> HASH_CTX = ThreadLocal.withInitial(HashCtx::new);
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pzb-shader-cache-write");
        t.setDaemon(true);
        return t;
    });
    private static long approxFolderBytes = -1L;
    /** String.hashCode of every shader source in a program we linked or loaded; persisted as sources.idx. A collision only defers one compile. */
    private static final Set<Integer> known = ConcurrentHashMap.newKeySet();
    /** F-009: programs waiting DEFER_FRAMES after glLinkProgram before harvesting binary, so driver parallel shader compilers never block synchronously on link. */
    private static final java.util.concurrent.ConcurrentLinkedQueue<PendingSave> pendingSaves = new java.util.concurrent.ConcurrentLinkedQueue<>();
    static final int DEFER_FRAMES = 6;
    /** Test seam: false lets tests exercise immediate harvest; true (default in-game) defers harvest by DEFER_FRAMES swaps. */
    static volatile boolean deferHarvest = true;
    private static long renderFrames;
    private record PendingSave(int program, String key, long dueFrame) {}
    private static final ThreadLocal<Boolean> inside = ThreadLocal.withInitial(() -> false);
    static volatile int hits, misses, refused, deferred;
    /** F-009 timers (render thread): our part of each link, the driver's own link after it, each deferred harvest; slow = calls of ours over SLOW_NS. */
    static final long SLOW_NS = 100_000_000L;
    static volatile int slow, linkSlow;
    static volatile long oursNs, oursMaxNs, linkNs, linkMaxNs, harvestNs, harvestMaxNs;
    private static int lastProgram = -1;
    private static long lastEnd;
    private static boolean printed, usableChecked, usableResult;

    static void init() {
        guard.arm();
        if (!guard.on) return;
        dir = new File(Dirs.zomboid(), "cache/pzbutter-shaders");
        File old = new File(Dirs.zomboid(), "cache/pzbutter-programs");   // the folder's name before 2026-12-18: keep its binaries
        if (old.isDirectory() && !dir.exists()) old.renameTo(dir);
        loadIndex();
    }

    static void loadIndex() {
        try {
            File f = new File(dir, "sources.idx");
            if (!f.isFile()) return;
            ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(f.toPath()));
            while (b.remaining() >= 4) known.add(b.getInt());
        } catch (Throwable t) { known.clear(); }   // unreadable: compile as stock, hits still load
    }

    private static boolean active() {
        if (!guard.on) return false;
        if (!usableChecked) {
            usableChecked = true;
            try { usableResult = gl.usable(); } catch (Throwable t) { usableResult = false; }
            if (!usableResult) { Log.say("shaderBinaryCache: this context has no program binaries, off"); guard.on = false; }
        }
        return usableResult && guard.on;
    }

    // ---- hooks (never throw) ----

    public static void onShaderSource(int shader, CharSequence text) {
        try {
            if (active() && text != null) {
                String s = text.toString();
                src.put(shader, s);
                byte[] utf = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                byte[] prefixed = new byte[utf.length + 1];
                System.arraycopy(utf, 0, prefixed, 1, utf.length);
                srcBytes.put(shader, prefixed);
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    /** True skips the stock compile: the shader waits for glLinkProgram. */
    public static boolean onCompile(int shader) {
        try {
            if (inside.get() || !active()) return false;
            String t = src.get(shader);
            if (t == null || !known.contains(t.hashCode())) return false;
            pending.add(shader);
            deferred++;
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** What glGetShaderi answers: a deferred shader reads as compiled, with an empty log. */
    public static int onShaderi(int shader, int pname, int real) {
        try {
            if (!pending.contains(shader)) return real;
            if (pname == COMPILE_STATUS) return 1;
            if (pname == INFO_LOG_LENGTH) return 0;
        } catch (Throwable t) { guard.fail(t); }
        return real;
    }

    public static void onAttach(int program, int shader) {
        try { if (active()) attached.computeIfAbsent(program, p -> new ArrayList<>()).add(shader); } catch (Throwable t) { guard.fail(t); }
    }

    public static void onBind(int program, int index, CharSequence name) {
        try {
            if (active()) {
                binds.computeIfAbsent(program, p -> new StringBuilder()).append(index).append('=').append(name).append(';');
                bindBytes.remove(program);
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    public static void onDeleteShader(int shader) {
        try { src.remove(shader); srcBytes.remove(shader); pending.remove(shader); } catch (Throwable t) { guard.fail(t); }
    }

    public static void onDeleteProgram(int program) {
        try {
            attached.remove(program); binds.remove(program); bindBytes.remove(program); saving.remove(program);
            pendingSaves.removeIf(p -> p.program == program);
        } catch (Throwable t) { guard.fail(t); }
    }

    /** True skips the stock link: the program came from the cache. */
    public static boolean onLink(int program) {
        long t0 = System.nanoTime();
        boolean hit = false;
        try { return hit = link(program); }
        finally { timed(program, hit ? "from the cache" : "compile and key", t0); }
    }

    private static void timed(int program, String what, long t0) {
        long now = System.nanoTime(), d = now - t0;
        oursNs += d;
        if (d > oursMaxNs) oursMaxNs = d;
        if (d >= SLOW_NS) { slow++; Log.say("shaderBinaryCache: program " + program + " " + what + " held the render thread " + d / 1_000_000 + " ms"); }
        lastProgram = program; lastEnd = now;
    }

    private static boolean link(int program) {
        try {
            if (inside.get() || !active()) return false;
            List<Integer> shaders = attached.get(program);
            if (shaders == null || shaders.isEmpty()) return false;
            String key = key(program, shaders);
            if (key != null) for (int s : shaders) known.add(src.get(s).hashCode());
            if (key != null && hitFor(program, key)) {
                pending.removeAll(shaders);
                hits++;
                return true;
            }
            realize(shaders);
            if (key != null) { gl.retrievable(program); saving.put(program, key); }
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            try { realize(attached.getOrDefault(program, List.of())); } catch (Throwable ignored) { /* stock link follows */ }
            return false;
        }
    }

    /** After the stock link: queue binary harvest for DEFER_FRAMES later so driver background shader compilation finishes asynchronously (F-009). */
    public static void onLinked(int program) {
        if (program == lastProgram) {
            long d = System.nanoTime() - lastEnd;
            linkNs += d;
            if (d > linkMaxNs) linkMaxNs = d;
            if (d >= SLOW_NS) { linkSlow++; Log.say("shaderBinaryCache: the driver's link of program " + program + " took " + d / 1_000_000 + " ms"); }
            lastProgram = -1;
        }
        String key = saving.remove(program);
        if (key == null) return;
        if (!deferHarvest) { harvestOne(program, key); return; }
        pendingSaves.add(new PendingSave(program, key, renderFrames + DEFER_FRAMES));
    }

    /** Render thread (called once per swap from GpuPatches.onSwapDone): harvests at most 2 matured program binaries per frame so no frame stalls. */
    public static void drainPendingSaves() {
        renderFrames++;
        if (!guard.on || pendingSaves.isEmpty()) return;
        int done = 0;
        while (done < 2) {
            PendingSave head = pendingSaves.peek();
            if (head == null || head.dueFrame > renderFrames) break;
            if (pendingSaves.poll() == null) break;
            try {
                if (!gl.done(head.program)) { pendingSaves.add(new PendingSave(head.program, head.key, renderFrames + DEFER_FRAMES)); continue; }
            } catch (Throwable t) { guard.fail(t); return; }
            harvestOne(head.program, head.key);
            done++;
        }
    }

    private static void harvestOne(int program, String key) {
        long t0 = System.nanoTime();
        try { harvest(program, key); }
        finally {
            long d = System.nanoTime() - t0;
            harvestNs += d;
            if (d > harvestMaxNs) harvestMaxNs = d;
            if (d >= SLOW_NS) { slow++; Log.say("shaderBinaryCache: saving program " + program + " held the render thread " + d / 1_000_000 + " ms"); }
        }
    }

    private static void harvest(int program, String key) {
        try {
            if (gl.programi(program, LINK_STATUS) != 1) return;
            int[] format = new int[1];
            byte[] data = gl.binary(program, format);
            if (data == null || data.length == 0) return;
            misses++;
            write(key, format[0], data);
        } catch (Throwable t) { guard.fail(t); }
    }

    // ---- inside ----

    /** The deferred compiles of these shaders, now, as stock would have run them. */
    private static void realize(List<Integer> shaders) {
        inside.set(true);
        try { for (int s : shaders) if (pending.remove(s)) gl.compile(s); }
        finally { inside.set(false); }
    }

    private static boolean hitFor(int program, String key) {
        File f = new File(dir, key + ".bin");
        if (!f.isFile()) return false;
        try {
            ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(f.toPath()));
            if (b.getInt() != MAGIC) throw new IllegalStateException("not a program file");
            int format = b.getInt(), len = b.getInt();
            if (len <= 0 || len != b.remaining()) throw new IllegalStateException("length");
            byte[] data = new byte[len];
            b.get(data);
            if (gl.load(program, format, data)) return true;
        } catch (Throwable t) { /* refused or damaged: delete and compile */ }
        refused++;
        f.delete();
        return false;
    }

    /** SHA-256 over the format tag, driver, attribute bindings and each shader's source in attach order; null when a source is unknown. */
    static String key(int program, List<Integer> shaders) throws Exception {
        HashCtx ctx = HASH_CTX.get();
        MessageDigest d = ctx.md;
        d.reset();
        Gl curGl = gl;
        byte[] hdr = driverHeader;
        if (hdr == null || driverGl != curGl) {
            hdr = ("v1\n" + curGl.driver() + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            driverGl = curGl;
            driverHeader = hdr;
        }
        d.update(hdr);
        byte[] bb = bindBytes.get(program);
        if (bb == null) {
            StringBuilder bs = binds.get(program);
            if (bs != null && bs.length() > 0) {
                bb = bs.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                bindBytes.put(program, bb);
            }
        }
        if (bb != null) d.update(bb);
        for (int i = 0, n = shaders.size(); i < n; i++) {
            byte[] tb = srcBytes.get(shaders.get(i));
            if (tb == null) return null;
            d.update(tb);
        }
        byte[] dig = ctx.digest;
        d.digest(dig, 0, 32);
        byte[] hex = ctx.hex;
        byte[] digits = HEX_DIGITS;
        for (int i = 0; i < 32; i++) {
            int b = dig[i] & 0xFF;
            hex[i << 1] = digits[b >>> 4];
            hex[(i << 1) | 1] = digits[b & 0xF];
        }
        return new String(hex, java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static void write(String key, int format, byte[] data) {
        File targetDir = dir;
        WRITER.execute(() -> {
            try {
                if (approxFolderBytes < 0) approxFolderBytes = folderBytes(targetDir);
                if (approxFolderBytes > MAX_BYTES) return;
                Files.createDirectories(targetDir.toPath());
                File tmp = new File(targetDir, key + ".tmp"), out = new File(targetDir, key + ".bin");
                ByteBuffer b = ByteBuffer.allocate(12 + data.length);
                b.putInt(MAGIC).putInt(format).putInt(data.length).put(data);
                Files.write(tmp.toPath(), b.array());
                Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                approxFolderBytes += 12L + data.length;
                Integer[] hs = known.toArray(new Integer[0]);   // ponytail: whole index rewritten per save (a few KB); racing writers lose at most a deferral
                ByteBuffer ib = ByteBuffer.allocate(4 * hs.length);
                for (Integer h : hs) ib.putInt(h);
                File itmp = new File(targetDir, "sources." + key + ".tmp");
                Files.write(itmp.toPath(), ib.array());
                Files.move(itmp.toPath(), new File(targetDir, "sources.idx").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Throwable ex) { /* a missed save only costs the next start a compile */ }
        });
    }

    private static long folderBytes(File d) {
        long n = 0;
        File[] fs = d == null ? null : d.listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    public static void printSummaryOnce() {
        if (printed || !guard.on) return;
        printed = true;
        Log.say("shaderBinaryCache: " + hits + " programs from the cache, " + misses + " compiled and saved, " + refused + " refused, " + deferred + " compiles deferred"
            + "; render thread: ours " + oursNs / 1_000_000 + " ms (max " + oursMaxNs / 1_000_000 + "), saves " + harvestNs / 1_000_000
            + " ms (max " + harvestMaxNs / 1_000_000 + "), driver links " + linkNs / 1_000_000 + " ms (max " + linkMaxNs / 1_000_000 + "), "
            + slow + " calls of ours over " + SLOW_NS / 1_000_000 + " ms, " + linkSlow + " driver links over it");
    }

    static void resetForTest() {
        src.clear(); srcBytes.clear(); pending.clear(); attached.clear(); binds.clear(); bindBytes.clear(); saving.clear(); pendingSaves.clear(); known.clear();
        hits = misses = refused = deferred = 0;
        slow = linkSlow = 0; oursNs = oursMaxNs = linkNs = linkMaxNs = harvestNs = harvestMaxNs = 0; lastProgram = -1;
        renderFrames = 0;
        printed = false; usableChecked = false; usableResult = false;
        driverGl = null; driverHeader = null; approxFolderBytes = -1L;
    }

    /** The real context. */
    static final class LwjglGl implements Gl {
        @Override public void compile(int shader) { org.lwjgl.opengl.GL20.glCompileShader(shader); }
        @Override public boolean done(int program) {
            var c = org.lwjgl.opengl.GL.getCapabilities();
            if (!c.GL_ARB_parallel_shader_compile && !c.GL_KHR_parallel_shader_compile) return true;
            return org.lwjgl.opengl.GL20.glGetProgrami(program, 0x91B1) != 0;   // COMPLETION_STATUS
        }
        @Override public int programi(int program, int pname) { return org.lwjgl.opengl.GL20.glGetProgrami(program, pname); }
        @Override public byte[] binary(int program, int[] format) {
            int len = org.lwjgl.opengl.GL20.glGetProgrami(program, 0x8741);   // GL_PROGRAM_BINARY_LENGTH
            if (len <= 0) return null;
            java.nio.IntBuffer n = org.lwjgl.BufferUtils.createIntBuffer(1), f = org.lwjgl.BufferUtils.createIntBuffer(1);
            ByteBuffer b = org.lwjgl.BufferUtils.createByteBuffer(len);
            org.lwjgl.opengl.GL41.glGetProgramBinary(program, n, f, b);
            byte[] out = new byte[n.get(0)];
            b.get(out);
            format[0] = f.get(0);
            return out;
        }
        @Override public boolean load(int program, int format, byte[] data) {
            ByteBuffer b = org.lwjgl.BufferUtils.createByteBuffer(data.length);
            b.put(data).flip();
            org.lwjgl.opengl.GL41.glProgramBinary(program, format, b);
            return org.lwjgl.opengl.GL20.glGetProgrami(program, LINK_STATUS) == 1;
        }
        @Override public void retrievable(int program) { org.lwjgl.opengl.GL41.glProgramParameteri(program, 0x8257, 1); }   // PROGRAM_BINARY_RETRIEVABLE_HINT
        @Override public String driver() {
            return org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VENDOR) + "|" + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER)
                + "|" + org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_VERSION);
        }
        @Override public boolean usable() {
            return org.lwjgl.opengl.GL.getCapabilities().OpenGL41 && org.lwjgl.opengl.GL11.glGetInteger(0x87FE) > 0;   // GL_NUM_PROGRAM_BINARY_FORMATS
        }
    }
}
