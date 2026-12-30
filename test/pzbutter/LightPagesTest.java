package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

import org.lwjgl.system.MemoryUtil;
import zombie.iso.LightingJNI;

/** lightPagesBack against the game's own lighting library: the memory goes down, the content stays, a state in use is never touched. */
public class LightPagesTest {
    static void run() throws Exception {
        byte[] b = LightPages.rewrite(FastTest.bytes("zombie/iso/LightingJNI.class"), ClassLoader.getSystemClassLoader());
        assert b != null && ZombieMemoTest.verified(b);
        Path jar = Path.of(LightingJNI.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path lib = jar.resolveSibling("natives").resolve(LightPages.LIB);
        if (!System.getProperty("os.name").toLowerCase().contains("linux") || !Files.exists(lib)) { System.out.println("LightPagesTest: no Linux lighting library here, only the rewrite checked"); return; }
        boolean on = LightPages.guard.on;
        try {
            System.load(lib.toString());
            LightPages.guard.on = false;
            long r0 = heldMb();
            LightPages.begin(1, 1000, 1000, 10, 10);
            long stock = heldMb() - r0;
            LightingJNI.stateEndUpdate();
            LightPages.guard.on = true;
            long r1 = heldMb();
            LightPages.begin(0, 1000, 1000, 10, 10);
            if (!LightPages.guard.on) { System.out.println("LightPagesTest: another library version, the part is off"); return; }
            long ours = heldMb() - r1;
            System.out.println("LightPagesTest: a new light state takes " + stock + " MB, with lightPagesBack " + ours + " MB");
            assert stock > 150 && ours < stock / 5 : stock + " " + ours;
            int side = 10 * 8, bytes = side * side * 144;
            long s = LightPages.state(0);
            long[] blocks = LightPages.blocks(s, side, side);
            assert blocks != null && blocks.length == 256;
            for (int i = 0; i < blocks.length; i += 17) for (long at = blocks[i], end = at + bytes; at < end; at += 8) assert MemoryUtil.memGetLong(at) == 0;
            // a state in use: neither the next update nor another player's changes what is in it
            long mark = blocks[70] + 5 * 4096 + 16;
            MemoryUtil.memPutLong(mark, 42);
            LightingJNI.stateEndUpdate();
            LightPages.begin(0, 1001, 1000, 10, 10);
            assert LightPages.state(0) == s && MemoryUtil.memGetLong(mark) == 42 : "kept";
            LightingJNI.stateEndUpdate();
            // another map size: the library makes a new state
            LightPages.begin(0, 1000, 1000, 8, 8);
            assert LightPages.blocks(LightPages.state(0), 8 * 8, 8 * 8) != null : "a new one, empty";
            LightingJNI.stateEndUpdate();
            LightingJNI.destroy();
        } finally { LightPages.guard.on = on; }
    }

    /** Memory of this process in RAM and in swap: on a PC short of memory Linux moves part of it out while the test measures. */
    private static long heldMb() throws Exception {
        long kb = 0;
        for (String l : Files.readAllLines(Path.of("/proc/self/status"))) if (l.startsWith("VmRSS:") || l.startsWith("VmSwap:")) kb += Long.parseLong(l.replaceAll("\\D", ""));
        return kb / 1024;
    }
}
