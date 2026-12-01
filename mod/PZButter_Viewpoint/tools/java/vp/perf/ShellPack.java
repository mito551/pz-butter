package vp.perf;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** G7a: 28-byte far-shell vertices (stock 40) + the two shader edits that read them. Held: -Dpzbutter.vp.shellPack=true.
 *  Source vertex = 14 floats (position 0-2, UV 3-4, colour/rect 5-8, normal 9-11, fill 12, raw flags 13). Pure: no Viewpoint types. */
public final class ShellPack {
    private ShellPack() {}

    public static final int BYTES = 28;
    public static final int SRC_FLOATS = 14;

    private static final String ATTRS = """
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec2 aUv;
        layout(location = 2) in vec4 aRect;
        layout(location = 3) in vec3 aNormal;
        layout(location = 4) in float aFill;
        layout(location = 5) in int aFlags;
        layout(location = 6) in int aDraw;
        """;

    private static final String PACKED = """
        layout(location = 0) in vec3 aPosPacked;
        layout(location = 1) in vec2 aUvPacked;
        layout(location = 2) in vec4 aRectPacked;
        layout(location = 3) in vec3 aNormalPacked;
        layout(location = 4) in float aFillPacked;
        layout(location = 5) in int aFlagsPacked;
        layout(location = 6) in int aDraw;
        """;

    private static final String UNPACK = """
            vec3 aPos = aPosPacked * (1.0 / 256.0);
            vec2 aUv = aUvPacked;
            vec4 aRect = aRectPacked;
            vec3 aNormal = aNormalPacked;
            float aFill = aFillPacked;
            int aFlags = aFlagsPacked;
        """;

    public static void pack(float[] src, int off, ByteBuffer out) {
        out.order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 3; i++) out.putShort((short) Math.round(clamp(src[off + i], -127.99f, 127.99f) * 256));
        out.putShort(halfBits(src[off + 12]));
        out.putShort(halfBits(src[off + 3]));
        out.putShort(halfBits(src[off + 4]));
        for (int i = 5; i <= 8; i++) out.putShort((short) Math.round(clamp(src[off + i], 0, 1) * 65535));
        for (int i = 9; i <= 11; i++) out.put((byte) Math.round(clamp(src[off + i], -1, 1) * 127));
        out.put((byte) 0);
        out.putInt(Float.floatToRawIntBits(src[off + 13]));
    }

    public static void unpack(ByteBuffer in, float[] dst, int off) {
        in.order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 3; i++) dst[off + i] = in.getShort() / 256.0f;
        dst[off + 12] = halfFloat(in.getShort());
        dst[off + 3] = halfFloat(in.getShort());
        dst[off + 4] = halfFloat(in.getShort());
        for (int i = 5; i <= 8; i++) dst[off + i] = (in.getShort() & 0xFFFF) / 65535.0f;
        for (int i = 9; i <= 11; i++) dst[off + i] = in.get() / 127.0f;
        in.get();
        dst[off + 13] = Float.intBitsToFloat(in.getInt());
    }

    /** Replaces the stock attribute block with the packed one and inserts the unpack prologue after `anchor`; null when either anchor is missing. */
    public static String patch(String source, String anchor) {
        int attrs = source.indexOf(ATTRS);
        if (attrs < 0) return null;
        int at = source.indexOf(anchor, attrs);
        if (at < 0) return null;
        int lineEnd = source.indexOf('\n', at);
        if (lineEnd < 0) return null;
        return source.substring(0, attrs) + PACKED + source.substring(attrs + ATTRS.length(), lineEnd + 1) + UNPACK + source.substring(lineEnd + 1);
    }

    public static String patchVert(String source) { return patch(source, "void main() {"); }

    public static String patchVertexGlsl(String source) { return patch(source, "void fetchFarShell() {"); }

    public static long cacheKey(long viewpointKey) { return viewpointKey ^ 0x5A17_3D2C_9E4B_8F61L; }

    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

    /** IEEE 754 binary16 encode. */
    static short halfBits(float f) {
        int bits = Float.floatToRawIntBits(f);
        int sign = (bits >> 16) & 0x8000;
        int exp = (bits >> 23) & 0xFF;
        int man = bits & 0x7FFFFF;
        if (exp == 255) return (short) (sign | 0x7C00 | (man != 0 ? 0x200 : 0));
        int e = exp - 127 + 15;
        if (e >= 31) return (short) (sign | 0x7C00);
        if (e <= 0) {
            if (e < -10) return (short) sign;
            man |= 0x800000;
            return (short) (sign | (man >> (14 - e)));
        }
        return (short) (sign | (e << 10) | (man >> 13));
    }

    /** IEEE 754 binary16 decode. */
    static float halfFloat(int h) {
        int sign = (h & 0x8000) << 16;
        int exp = (h >> 10) & 0x1F;
        int man = h & 0x3FF;
        if (exp == 0) {
            if (man == 0) return Float.intBitsToFloat(sign);
            int e = -14;
            while ((man & 0x400) == 0) { man <<= 1; e--; }
            return Float.intBitsToFloat(sign | ((e + 127) << 23) | ((man & 0x3FF) << 13));
        }
        if (exp == 31) return Float.intBitsToFloat(sign | 0x7F800000 | (man << 13));
        return Float.intBitsToFloat(sign | ((exp - 15 + 127) << 23) | (man << 13));
    }
}
