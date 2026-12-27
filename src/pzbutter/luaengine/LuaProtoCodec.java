package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import se.krka.kahlua.vm.KahluaUtil;
import se.krka.kahlua.vm.Prototype;

/**
 * Compact binary serializer/deserializer for Kahlua {@link Prototype} trees so cached Lua files
 * skip {@code LexState} lexing and parsing completely on warm boots.
 * {@code origin} is not persisted; callers stamp the live {@code ChunkOrigin} via {@link GameCompat#stamp}.
 */
final class LuaProtoCodec {
    private LuaProtoCodec() {}

    private static final int MAGIC = 0x505A4C50;   // "PZLP"
    private static final int VERSION = 1;
    private static final byte K_NULL = 0, K_FALSE = 1, K_TRUE = 2, K_DOUBLE = 3, K_STRING = 4;
    private static final java.lang.invoke.VarHandle INT_BE = java.lang.invoke.MethodHandles.byteArrayViewVarHandle(int[].class, java.nio.ByteOrder.BIG_ENDIAN);
    private static final java.lang.invoke.VarHandle LONG_BE = java.lang.invoke.MethodHandles.byteArrayViewVarHandle(long[].class, java.nio.ByteOrder.BIG_ENDIAN);

    private static final class Buf {
        byte[] b = new byte[2048];
        int pos;
        void ensure(int n) {
            if (pos + n > b.length) b = java.util.Arrays.copyOf(b, Math.max(b.length << 1, pos + n));
        }
        void putByte(int v) { ensure(1); b[pos++] = (byte) v; }
        void putInt(int v) { ensure(4); INT_BE.set(b, pos, v); pos += 4; }
        void putLong(long v) { ensure(8); LONG_BE.set(b, pos, v); pos += 8; }
        void putInts(int[] arr) {
            if (arr == null) { putInt(-1); return; }
            int n = arr.length;
            ensure(4 + (n << 2));
            INT_BE.set(b, pos, n); pos += 4;
            for (int i = 0; i < n; i++) { INT_BE.set(b, pos, arr[i]); pos += 4; }
        }
        void putStr(String s) {
            if (s == null) { putInt(-1); return; }
            int slen = s.length();
            if (slen == 0) { putInt(0); return; }
            // Fast ASCII path (almost all Lua identifiers/strings) without String.getBytes() allocation
            ensure(4 + slen);
            int base = pos + 4;
            for (int i = 0; i < slen; i++) {
                char c = s.charAt(i);
                if (c >= 0x80) {
                    byte[] utf = s.getBytes(StandardCharsets.UTF_8);
                    ensure(4 + utf.length);
                    INT_BE.set(b, pos, utf.length); pos += 4;
                    System.arraycopy(utf, 0, b, pos, utf.length); pos += utf.length;
                    return;
                }
                b[base + i] = (byte) c;
            }
            INT_BE.set(b, pos, slen);
            pos = base + slen;
        }
    }

    private static final ThreadLocal<Buf> WRITER = ThreadLocal.withInitial(Buf::new);

    /** Encodes a Prototype tree, or returns null if it contains an unsupported constant type. */
    static byte[] encode(Prototype root) {
        if (root == null) return null;
        Buf out = WRITER.get();
        out.pos = 0;
        out.putInt(MAGIC);
        out.putInt(VERSION);
        if (!writeProto(out, root)) return null;
        return java.util.Arrays.copyOf(out.b, out.pos);
    }

    private static boolean writeProto(Buf out, Prototype p) {
        out.putStr(p.name);
        out.putInt(p.numParams);
        out.putInt(p.numUpvalues);
        out.putInt(p.maxStacksize);
        out.putByte(p.isVararg ? 1 : 0);
        out.putInts(p.code);
        out.putInts(p.lines);
        if (p.locvars == null) out.putInt(-1);
        else {
            out.putInt(p.locvars.length);
            for (String s : p.locvars) out.putStr(s);
        }
        out.putInts(p.locvarlines);
        if (p.constants == null) out.putInt(-1);
        else {
            out.putInt(p.constants.length);
            for (Object k : p.constants) {
                if (k == null) out.putByte(K_NULL);
                else if (k instanceof Boolean b) out.putByte(b ? K_TRUE : K_FALSE);
                else if (k instanceof Double d) { out.putByte(K_DOUBLE); out.putLong(Double.doubleToRawLongBits(d)); }
                else if (k instanceof String s) { out.putByte(K_STRING); out.putStr(s); }
                else return false;
            }
        }
        if (p.prototypes == null) out.putInt(-1);
        else {
            out.putInt(p.prototypes.length);
            for (Prototype q : p.prototypes) if (!writeProto(out, q)) return false;
        }
        return true;
    }

    /** Decodes a Prototype tree produced by {@link #encode}, or returns null if malformed. */
    static Prototype decode(byte[] data) {
        if (data == null || data.length < 8) return null;
        try {
            if ((int) INT_BE.get(data, 0) != MAGIC || (int) INT_BE.get(data, 4) != VERSION) return null;
            int[] pos = {8};
            return readProto(data, pos);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Prototype readProto(byte[] data, int[] pos) {
        Prototype p = new Prototype();
        p.name = readStr(data, pos);
        int o = pos[0];
        p.numParams = (int) INT_BE.get(data, o);
        p.numUpvalues = (int) INT_BE.get(data, o + 4);
        p.maxStacksize = (int) INT_BE.get(data, o + 8);
        p.isVararg = data[o + 12] != 0;
        pos[0] = o + 13;
        p.code = readInts(data, pos);
        p.lines = readInts(data, pos);
        int lvLen = readInt(data, pos);
        if (lvLen >= 0) {
            String[] lv = new String[lvLen];
            for (int i = 0; i < lvLen; i++) lv[i] = readStr(data, pos);
            p.locvars = lv;
        }
        p.locvarlines = readInts(data, pos);
        int kLen = readInt(data, pos);
        if (kLen >= 0) {
            Object[] ks = new Object[kLen];
            for (int i = 0; i < kLen; i++) {
                byte tag = data[pos[0]++];
                ks[i] = switch (tag) {
                    case K_NULL -> null;
                    case K_FALSE -> Boolean.FALSE;
                    case K_TRUE -> Boolean.TRUE;
                    case K_DOUBLE -> {
                        long bits = (long) LONG_BE.get(data, pos[0]);
                        pos[0] += 8;
                        yield KahluaUtil.toDouble(Double.longBitsToDouble(bits));
                    }
                    case K_STRING -> readStr(data, pos);
                    default -> throw new IllegalArgumentException("bad constant tag");
                };
            }
            p.constants = ks;
        }
        int pLen = readInt(data, pos);
        if (pLen >= 0) {
            Prototype[] subs = new Prototype[pLen];
            for (int i = 0; i < pLen; i++) subs[i] = readProto(data, pos);
            p.prototypes = subs;
        }
        return p;
    }

    private static int readInt(byte[] data, int[] pos) {
        int v = (int) INT_BE.get(data, pos[0]);
        pos[0] += 4;
        return v;
    }

    private static int[] readInts(byte[] data, int[] pos) {
        int len = readInt(data, pos);
        if (len < 0) return null;
        int o = pos[0];
        if (len > (data.length - o) >>> 2) throw new IllegalArgumentException("truncated ints");
        int[] arr = new int[len];
        for (int i = 0; i < len; i++, o += 4) arr[i] = (int) INT_BE.get(data, o);
        pos[0] = o;
        return arr;
    }

    private static String readStr(byte[] data, int[] pos) {
        int len = readInt(data, pos);
        if (len < 0) return null;
        if (len == 0) return "";
        int o = pos[0];
        if (o + len > data.length) throw new IllegalArgumentException("truncated string");
        pos[0] = o + len;
        return new String(data, o, len, StandardCharsets.UTF_8);
    }
}
