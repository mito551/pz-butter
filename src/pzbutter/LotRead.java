package pzbutter;

import java.lang.invoke.VarHandle;
import java.io.RandomAccessFile;

import zombie.util.BufferedRandomAccessFile;

/**
 * lotReadFast: take a lot integer out of the buffer already in memory, and let stock return it.
 *
 * <p>{@link #take32}/{@link #take16} run inside the {@code IsoLot.readInt}/{@code readShort} advice; a fast value is
 * handed back to the method's own return through {@link LoadPatches.LotReadInt}/{@link LoadPatches.LotReadShort} and
 * the stock body is skipped. Every other case — the window does not hold the whole value, the file is not the game's
 * buffered class, the key is off, a field failed to bind — returns {@link LotRead#NONE} and stock runs unchanged.
 */
public final class LotRead {
    private LotRead() {}

    /** "No fast value": a Java int widened to long can never equal it. */
    public static final long NONE = Long.MIN_VALUE;

    public static final Guard guard = new Guard("lotReadFast");

    /** Fast reads taken since boot: the tests assert this is not zero, so an inert feature cannot pass. */
    static long fastTakes;

    /** The buffered file's own fields; null when a name is gone, which leaves the guard off. */
    private static final class Fields {
        static final VarHandle BUFFER = Game.field(BufferedRandomAccessFile.class, "buffer", byte[].class);
        static final VarHandle BUF_POS = Game.field(BufferedRandomAccessFile.class, "bufPos", int.class);
        static final VarHandle BUF_END = Game.field(BufferedRandomAccessFile.class, "bufEnd", int.class);
    }

    static void init() {
        // the key first: with it off the field names are never looked up, so Game.field logs nothing at boot
        if (!Settings.flag("lotReadFast")) { guard.on = false; return; }
        boolean bound = bind(BufferedRandomAccessFile.class);
        guard.on = bound && guard.arm();
        if (!guard.on) Log.say("lotReadFast: the file buffer did not bind; lot reads stay stock");
    }

    /** The one binding path, used by init and by the tests; false leaves the guard off. */
    static boolean bind(Class<?> buffered) {
        try {
            return Game.field(buffered, "buffer", byte[].class) != null
                && Game.field(buffered, "bufPos", int.class) != null
                && Game.field(buffered, "bufEnd", int.class) != null;
        } catch (Throwable t) { return false; }
    }

    private static int b(byte[] buf, int i) { return buf[i] & 0xFF; }

    /** The int stock's {@code IsoLot.readInt} builds from these four bytes, or NONE when they straddle the window. */
    public static long int32(byte[] buf, int pos, int end) {
        if (buf == null || pos < 0) return NONE;
        if (end - pos < 4) return NONE;
        if (end > buf.length) end = buf.length;
        if (end - pos < 4) return NONE;
        return b(buf, pos) | b(buf, pos + 1) << 8 | b(buf, pos + 2) << 16 | b(buf, pos + 3) << 24;
    }

    /** The int stock's {@code IsoLot.readShort} builds — two bytes joined little endian, not sign-extended, or NONE. */
    public static long int16(byte[] buf, int pos, int end) {
        if (buf == null || pos < 0) return NONE;
        if (end - pos < 2) return NONE;
        if (end > buf.length) end = buf.length;
        if (end - pos < 2) return NONE;
        return b(buf, pos) | b(buf, pos + 1) << 8;
    }

    /** Four bytes from the window and bufPos advanced by four, or NONE. */
    public static long take32(RandomAccessFile f) {
        return take(f, 4);
    }

    /** Two bytes from the window and bufPos advanced by two, or NONE. */
    public static long take16(RandomAccessFile f) {
        return take(f, 2);
    }

    /** The value taken on this thread, waiting for the advice's exit to hand it back; one cell per thread, never allocates per call. */
    private static final ThreadLocal<long[]> TAKEN = ThreadLocal.withInitial(() -> new long[1]);

    /** readInt entry: true skips stock with the value taken. */
    public static boolean onReadInt(RandomAccessFile f) {
        long[] cell = TAKEN.get();
        cell[0] = NONE;   // anything an exit never delivered is dead: a later call must not hand it back
        long v = take32(f);
        if (v == NONE) return false;
        cell[0] = v;
        return true;
    }

    /** readShort entry: true skips stock with the value taken. */
    public static boolean onReadShort(RandomAccessFile f) {
        long[] cell = TAKEN.get();
        cell[0] = NONE;
        long v = take16(f);
        if (v == NONE) return false;
        cell[0] = v;
        return true;
    }

    /** readInt/readShort exit: the taken value replaces the method's return, or stock's own answer stands. */
    public static int onTakenExit(int ret) {
        long[] cell = TAKEN.get();
        if (cell[0] == NONE) return ret;
        int v = (int) cell[0];
        cell[0] = NONE;   // a skip that never reached its exit must not leak into the next call on this thread
        return v;
    }

    private static long take(RandomAccessFile f, int n) {
        if (!guard.on) return NONE;
        try {
            if (!(f instanceof BufferedRandomAccessFile bf)) return NONE;
            byte[] buf = (byte[]) Fields.BUFFER.get(bf);
            int pos = (int) Fields.BUF_POS.get(bf);
            int end = (int) Fields.BUF_END.get(bf);
            long v = n == 4 ? int32(buf, pos, end) : int16(buf, pos, end);
            if (v == NONE) return NONE;
            Fields.BUF_POS.set(bf, pos + n);
            fastTakes++;
            return v;
        } catch (Throwable t) { guard.fail(t); return NONE; }
    }
}
