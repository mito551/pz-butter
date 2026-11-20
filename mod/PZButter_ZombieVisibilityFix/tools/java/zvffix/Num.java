package zvffix;

/** Kahlua number rules for the ZombieVisibilityFix port. Every Lua number is a double. */
public final class Num {
    private Num() {}

    /**
     * Kahlua's % (bytecode of KahluaThread.primitiveMath): truncation towards zero, NaN on a zero
     * divisor. Not Java % and not Math.floorMod.
     */
    public static double luaMod(double a, double b) {
        return b == 0 ? Double.NaN : a - (double) (int) (a / b) * b;
    }

    /**
     * The mod's encodeCoords key (line 519): exact in Lua's 53-bit doubles, held in a long because
     * the Java cache is long-keyed.
     */
    public static long key(int x, int y, int z) {
        return (long) x * 0x20000000L + (long) y * 0x40L + z + 0x10000010000020L;
    }
}
