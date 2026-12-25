package pzbutter;

import java.io.DataInputStream;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;

/**
 * Last Ones Standing speedup (plan LOS-Z): its Camps.readWoods parses every map's objects.lua line by line in Lua on each
 * world load. This reads the stream getGameFilesInput gave it and keeps only the lines readWoods can use; readWoods still
 * parses each kept line itself (PZButter_LastOnesStanding/.../PZB_LOS_Zones.lua).
 */
public final class LosZones {
    private LosZones() {}

    private static final VarHandle LV = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle IV = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final long W_TYPE = 0x22203D2065707974L; // "type = \""
    private static final int W_DEEP = 0x70656544;           // "Deep"
    private static final int W_TOWN = 0x6E776F54;           // "Town"
    private static final int W_ONEQ = 0x22656E6F;           // "one\""
    private static final int W_REST = 0x74736572;           // "rest"

    /** The kept lines as a Lua list (1..n), or nil when input is not the game's file stream (then Lua reads it itself). */
    @LuaMethod(name = "pzbLosZoneLines", global = true)
    public static KahluaTable zoneLines(Object input) {
        if (!(input instanceof DataInputStream in)) return null;
        long t0 = System.nanoTime();
        int[] total = new int[1];
        List<String> kept = keep(in, total);
        Log.say("LOS zone read: kept " + kept.size() + " of " + total[0] + " lines in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        KahluaTable out = LuaManager.platform.newTable();
        for (int i = 0, n = kept.size(); i < n; i++) out.rawset(i + 1, kept.get(i));
        return out;
    }

    /**
     * Single-pass 8-byte SWAR scan over L2-resident 128 KiB chunks: locates 'F' (Forest/DeepForest), 'Z' (TownZone),
     * and '\n'/'\r' simultaneously at 8 bytes per step, validates prefix/suffix via single 64/32-bit word compares,
     * and only allocates Strings for kept lines. Matches BufferedReader.readLine (\n, \r, \r\n; ISO-8859-1). Never throws.
     */
    static List<String> keep(DataInputStream in, int[] total) {
        List<String> kept = new ArrayList<>(16384);
        try {
            byte[] buf = new byte[1 << 17];   // 128 KiB L2-resident buffer
            int len = 0;
            boolean skipLf = false;
            int count = 0;
            while (true) {
                int r = in.read(buf, len, buf.length - len);
                boolean eof = r < 0;
                int end = eof ? len : len + r;
                if (end == 0) break;
                int start = 0;
                if (skipLf) {
                    if (buf[0] == '\n') start = 1;
                    skipLf = false;
                }
                int scanEnd;
                if (eof) {
                    scanEnd = end;
                } else {
                    int nl = end - 1;
                    while (nl >= start && buf[nl] != '\n' && buf[nl] != '\r') nl--;
                    if (nl < start) {   // no line end yet: read on, in a larger buffer once this one is full
                        len = end - start;
                        if (start > 0) System.arraycopy(buf, start, buf, 0, len);
                        if (len == buf.length) buf = java.util.Arrays.copyOf(buf, buf.length << 1);
                        continue;
                    }
                    if (buf[nl] == '\r' && nl == end - 1) skipLf = true;
                    scanEnd = nl + 1;
                }
                if (scanEnd > start) {
                    count += scanChunkSwar(buf, start, scanEnd, eof, kept);
                }
                if (eof) break;
                int rem = end - scanEnd;
                if (rem > 0) System.arraycopy(buf, scanEnd, buf, 0, rem);
                len = rem;
            }
            total[0] = count;
        } catch (Throwable t) {
            Log.say("LOS zone read: stopped after " + kept.size() + " lines: " + t);
        }
        return kept;
    }

    private static int scanChunkSwar(byte[] buf, int from, int to, boolean eof, List<String> kept) {
        int i = from, lim = to - 8;
        int count = 0;
        int lastLineEnd = from - 1;
        final long LF = 0x0A0A0A0A0A0A0A0AL;
        final long CR = 0x0D0D0D0D0D0D0D0DL;
        final long CF = 0x4646464646464646L; // 'F'
        final long CZ = 0x5A5A5A5A5A5A5A5AL; // 'Z'
        final long LO = 0x0101010101010101L;
        final long HI = 0x8080808080808080L;

        while (i <= lim) {
            long w = (long) LV.get(buf, i);
            long xLf = w ^ LF;
            count += Long.bitCount(~((xLf & ~HI) + ~HI | xLf | ~HI));   // exact per byte; the shorter test below also marks the byte after a hit
            long xCr = w ^ CR;
            if (((xCr - LO) & ~xCr & HI) != 0L) {
                for (int k = i, e = i + 8; k < e; k++) {
                    if (buf[k] == '\r' && (k + 1 >= to || buf[k + 1] != '\n')) count++;
                }
            }
            long xF = w ^ CF;
            long xZ = w ^ CZ;
            long mHit = ((xF - LO) & ~xF & HI) | ((xZ - LO) & ~xZ & HI);
            while (mHit != 0L) {
                int p = i + (Long.numberOfTrailingZeros(mHit) >>> 3);
                mHit &= mHit - 1L;
                if (p < lastLineEnd) continue;
                if (matchAt(buf, from, to, p)) {
                    int ls = p - 8;
                    while (ls > from && buf[ls - 1] != '\n' && buf[ls - 1] != '\r') ls--;
                    int le = p + 5;
                    while (le < to && buf[le] != '\n' && buf[le] != '\r') le++;
                    kept.add(new String(buf, ls, le - ls, StandardCharsets.ISO_8859_1));
                    lastLineEnd = le;
                }
            }
            i += 8;
        }
        for (; i < to; i++) {
            byte b = buf[i];
            if (b == '\n') count++;
            else if (b == '\r') { if (i + 1 >= to || buf[i + 1] != '\n') count++; }
            else if ((b == 'F' || b == 'Z') && i >= lastLineEnd && matchAt(buf, from, to, i)) {
                int ls = i - 8;
                while (ls > from && buf[ls - 1] != '\n' && buf[ls - 1] != '\r') ls--;
                int le = i + 5;
                while (le < to && buf[le] != '\n' && buf[le] != '\r') le++;
                kept.add(new String(buf, ls, le - ls, StandardCharsets.ISO_8859_1));
                lastLineEnd = le;
            }
        }
        if (eof && to > from && buf[to - 1] != '\n' && buf[to - 1] != '\r') count++;
        return count;
    }

    private static boolean matchAt(byte[] buf, int from, int to, int p) {
        if (buf[p] == 'F') {
            // Check "Forest\"" -> 'F', 'o', "rest", '"'
            if (p + 7 > to || buf[p + 1] != 'o' || buf[p + 6] != '"' || (int) IV.get(buf, p + 2) != W_REST) return false;
            return (p - from >= 8 && (long) LV.get(buf, p - 8) == W_TYPE)
                || (p - from >= 12 && (int) IV.get(buf, p - 4) == W_DEEP && (long) LV.get(buf, p - 12) == W_TYPE);
        }
        // 'Z' -> "type = \"TownZone\""
        return p - from >= 12 && p + 5 <= to
            && (int) IV.get(buf, p + 1) == W_ONEQ
            && (int) IV.get(buf, p - 4) == W_TOWN
            && (long) LV.get(buf, p - 12) == W_TYPE;
    }
}
