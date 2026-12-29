package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.zip.CRC32C;

/**
 * C-301, on by default: Viewpoint reads a car's lamp texture back from the graphics card into a new byte array (4 to 16 MB) for every request, and an
 * add-on asks once per part of a car, 20 times a second, always for the same texture. Its one worker is slower than that, so 1 to 1.7 GB of equal
 * copies waited in its line and the heap ran full: a stop of about a second, five times in 4 of 8 drives on the full mod list (2026-12-26, stock too).
 * An equal copy that is still in use is handed out again: same length, same 17 sampled words, same checksum over all bytes, so nothing depends on
 * texture numbers; no reader writes into them. A checksum and not a byte by byte comparison, because the first requests come right after loading, when
 * Java still runs this uncompiled: comparing 16 MB took 240 ms there (the longest frame of every start, 2026-12-29), CRC32C has a machine-code path
 * even then (3 ms) and is no slower later.
 * The references are weak: this keeps no memory. Off: {@code overrides=-vp.lampCopies}.
 */
public final class VpLampCopies {
    private VpLampCopies() {}

    public static final AddonGate gate = AddonGate.shipped(Addons.VP, "lampCopies");
    static final int MIN_BYTES = 1 << 18;   // smaller ones do not hurt the heap
    private static final VarHandle LONG_BE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private static final long MUL = 0x9E3779B97F4A7C15L;

    private static final class Entry {
        final WeakReference<byte[]> ref;
        final int len;
        final long fp;
        long crc = -1;   // worked out when a request first looks like this one
        Entry(byte[] b) { this.ref = new WeakReference<>(b); this.len = b.length; this.fp = fingerprint(b); }
    }

    private static final ArrayList<Entry> made = new ArrayList<>();
    static long shared, sharedBytes, fresh;

    private static long mix(long h, long v) {
        h ^= v;
        h *= MUL;
        return Long.rotateLeft(h, 27);
    }

    /** 64-bit sampled fingerprint over 16 evenly spaced 8-byte words + tail; identical byte sequences always match. */
    private static long fingerprint(ByteBuffer buf, int off, int len) {
        int last = len - 8;
        int step = last >>> 4;
        long h = len * MUL;
        ByteOrder orig = buf.order();
        if (orig != ByteOrder.BIG_ENDIAN) {
            ByteBuffer dup = buf.duplicate().order(ByteOrder.BIG_ENDIAN);
            for (int k = 0; k < 16; k++) h = mix(h, dup.getLong(off + k * step));
            return mix(h, dup.getLong(off + last));
        }
        for (int k = 0; k < 16; k++) h = mix(h, buf.getLong(off + k * step));
        return mix(h, buf.getLong(off + last));
    }

    private static long fingerprint(byte[] b) {
        int len = b.length, last = len - 8, step = last >>> 4;
        long h = len * MUL;
        for (int k = 0; k < 16; k++) h = mix(h, (long) LONG_BE.get(b, k * step));
        return mix(h, (long) LONG_BE.get(b, last));
    }

    private static long crc(ByteBuffer b) {
        CRC32C c = new CRC32C();
        c.update(b);
        return c.getValue();
    }

    /** LampReadbacks.copy entry: an earlier array equal to bytes from..to, or null (Viewpoint makes a new one). */
    public static synchronized byte[] same(ByteBuffer bytes, long from, long to) {
        long n = to - from;
        if (!gate.on || n < MIN_BYTES) return null;
        int sz = made.size();
        if (sz == 0) return null;
        int off = (int) from, len = (int) n;
        long fp = fingerprint(bytes, off, len);
        long crc = -1;
        for (int i = sz - 1; i >= 0; i--) {
            Entry e = made.get(i);
            byte[] b = e.ref.get();
            if (b == null) {
                made.remove(i);
            } else if (e.len == len && e.fp == fp) {
                if (crc < 0) crc = crc(bytes.slice(off, len));
                if (e.crc < 0) e.crc = crc(ByteBuffer.wrap(b));
                if (e.crc == crc) {
                    sharedBytes += n;
                    if (++shared % 100 == 0) Log.say("lampCopies: " + shared + " copies shared (" + (sharedBytes >> 20) + " MB not taken from the heap), " + fresh + " made");
                    return b;
                }
            }
        }
        return null;
    }

    /** LampReadbacks.copy exit: Viewpoint's own new array. */
    public static synchronized void made(byte[] b) {
        if (!gate.on || b == null || b.length < MIN_BYTES) return;
        fresh++;
        made.add(new Entry(b));
    }

    static void reset() { made.clear(); shared = sharedBytes = fresh = 0; }
}
