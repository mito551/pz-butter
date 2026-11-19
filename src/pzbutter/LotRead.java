package pzbutter;

/**
 * lotReadFast: an integer read straight out of the game's own file buffer.
 *
 * <p>The stock reader builds each value from four (or two) {@code RandomAccessFile.read()} calls, one byte at a
 * time; every byte goes through a bounds check and a buffer refill test. {@link #int32}/{@link #int16} produce the
 * same value from bytes already in memory.
 *
 * <p>Byte order is stock's, read off {@code IsoLot.readInt}/{@code readShort}: each byte is masked to 0-255 by
 * {@code BufferedRandomAccessFile.read()}, and the value is {@code b0 | b1<<8 | b2<<16 | b3<<24} — little endian,
 * sign-extended through the int. End of file is a byte of -1, so stock throws {@code EOFException}.
 */
public final class LotRead {
    private LotRead() {}

    /** "No fast value": a Java int widened to long can never equal it. */
    public static final long NONE = Long.MIN_VALUE;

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
}
