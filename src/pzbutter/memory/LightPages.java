package pzbutter;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;

import org.lwjgl.system.MemoryUtil;

/**
 * lightPagesBack (Linux, C-573): the game's lighting library keeps two copies of 64 floor levels per player and fills two blocks of each with
 * zeros, 851 MB at the usual map size, although most levels stay empty for good. Right after a state is made these blocks hold nothing but
 * zeros, and nobody else touches them: the lighting thread takes a state only once stateEndUpdate has marked it. So their pages go back to
 * the system there. A page given back reads as zeros again, and only the levels in use take memory.
 * <p>The places inside the library are those of one file (its SHA-256); with any other file the part stays off.
 */
public final class LightPages {
    private LightPages() {}

    static final Guard guard = Guard.auto("lightPagesBack");

    static final String LIB = "libLighting64.so", SHA = "6675426d721c66cd303ec79307367eb7b37a1dafce651cce178efeb04a6bfd50";
    /** In the library: the state pointers of the four players. In a state: its width and height in squares, then 2 x 64 levels. In a level: its size again, its two big blocks. */
    private static final long STATES = 0x2c5e0, WIDTH = 0xc, HEIGHT = 0x10, LEVELS = 0x138908;
    private static final int COUNT = 128, LEVEL = 0xf0, BLOCK_A = 0xc8, BLOCK_B = 0xd0, SQUARE = 144;
    private static final int MADV_DONTNEED = 4;

    /** Address of the state pointers; 0: not looked up yet. */
    private static long states;
    private static MethodHandle madvise;

    /** LightingJNI.update calls this instead of the library's stateBeginUpdate; w and h in chunks. */
    public static void begin(int player, int x, int y, int w, int h) {
        long before = 0;
        boolean made = false;
        if (guard.on && player >= 0 && player < 4) try {
            if (states != 0 || find()) {
                before = state(player);
                made = before == 0 || MemoryUtil.memGetInt(before + WIDTH) != w * 8 || MemoryUtil.memGetInt(before + HEIGHT) != h * 8;   // the library's own condition
            }
        } catch (Throwable t) { guard.fail(t); }
        zombie.iso.LightingJNI.stateBeginUpdate(player, x, y, w, h);
        if (made) try {
            long start = System.nanoTime(), mb = release(state(player), w * 8, h * 8) >> 20;
            Log.say("lightPagesBack: " + mb + " MB of empty light levels given back in " + (System.nanoTime() - start) / 1_000_000 + " ms");
        } catch (Throwable t) { guard.fail(t); }
    }

    static long state(int player) { return MemoryUtil.memGetLong(states + 8L * player); }

    /** The addresses of a state's big blocks, all checked, or null when it does not look as expected. */
    static long[] blocks(long state, int w, int h) {
        long bytes = (long) w * h * SQUARE;
        long[] out = new long[COUNT * 2];
        for (int i = 0; i < COUNT; i++) {
            long l = state + LEVELS + (long) i * LEVEL;
            if (MemoryUtil.memGetInt(l) != w || MemoryUtil.memGetInt(l + 4) != h) return null;
            for (int k = 0; k < 2; k++) {
                long b = out[2 * i + k] = MemoryUtil.memGetLong(l + (k == 0 ? BLOCK_A : BLOCK_B));
                if (b == 0 || (b & 15) != 0 || MemoryUtil.memGetLong(b) != 0 || MemoryUtil.memGetLong(b + bytes - 8) != 0) return null;
            }
        }
        return out;
    }

    /** Bytes given back of a state that was made just now. */
    static long release(long state, int w, int h) throws Throwable {
        long[] blocks = blocks(state, w, h);
        if (blocks == null) { guard.on = false; throw new IllegalStateException("the light levels do not look as expected"); }
        long bytes = (long) w * h * SQUARE, sum = 0;
        for (long b : blocks) {
            long from = (b + 4095) & -4096L, to = (b + bytes) & -4096L;   // whole pages inside the block only
            if (to > from && (int) madvise.invokeExact(from, to - from, MADV_DONTNEED) == 0) sum += to - from;
        }
        return sum;
    }

    /** Looks the library up in this process; switches the part off where it is another one. */
    static boolean find() throws Throwable {
        if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux"))
            for (String s : Files.readAllLines(Path.of("/proc/self/maps"))) {
                String[] p = s.split("\\s+", 6);
                if (p.length < 6 || !p[5].endsWith("/" + LIB) || Long.parseLong(p[2], 16) != 0) continue;
                byte[] sha = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(p[5])));
                if (!java.util.HexFormat.of().formatHex(sha).equals(SHA)) { Log.say("lightPagesBack: another version of the game's lighting library, off"); break; }
                Linker l = Linker.nativeLinker();
                madvise = l.downcallHandle(l.defaultLookup().find("madvise").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));
                states = Long.parseUnsignedLong(p[0].substring(0, p[0].indexOf('-')), 16) + STATES;
                return true;
            }
        guard.on = false;
        return false;
    }

    /** LightingJNI.update: its one call of stateBeginUpdate goes through {@link #begin}. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        String cls = "zombie/iso/LightingJNI";
        return Edit.in(bytes, loader, cls, "update()V", Edit.at(1, Edit.call(cls, "stateBeginUpdate", "(IIIII)V"),
            (cb, e, _) -> cb.invokestatic(java.lang.constant.ClassDesc.of("pzbutter.LightPages"), "begin", ((java.lang.classfile.instruction.InvokeInstruction) e).typeSymbol())));
    }
}
