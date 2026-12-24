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

    /** Encodes a Prototype tree, or returns null if it contains an unsupported constant type. */
    static byte[] encode(Prototype root) {
        if (root == null) return null;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(1024);
            DataOutputStream out = new DataOutputStream(baos);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            if (!writeProto(out, root)) return null;
            out.flush();
            return baos.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean writeProto(DataOutputStream out, Prototype p) throws IOException {
        writeStr(out, p.name);
        out.writeInt(p.numParams);
        out.writeInt(p.numUpvalues);
        out.writeInt(p.maxStacksize);
        out.writeBoolean(p.isVararg);
        writeInts(out, p.code);
        writeInts(out, p.lines);
        if (p.locvars == null) out.writeInt(-1);
        else {
            out.writeInt(p.locvars.length);
            for (String s : p.locvars) writeStr(out, s);
        }
        writeInts(out, p.locvarlines);
        if (p.constants == null) out.writeInt(-1);
        else {
            out.writeInt(p.constants.length);
            for (Object k : p.constants) {
                if (k == null) out.writeByte(K_NULL);
                else if (k instanceof Boolean b) out.writeByte(b ? K_TRUE : K_FALSE);
                else if (k instanceof Double d) { out.writeByte(K_DOUBLE); out.writeLong(Double.doubleToRawLongBits(d)); }
                else if (k instanceof String s) { out.writeByte(K_STRING); writeStr(out, s); }
                else return false;
            }
        }
        if (p.prototypes == null) out.writeInt(-1);
        else {
            out.writeInt(p.prototypes.length);
            for (Prototype q : p.prototypes) if (!writeProto(out, q)) return false;
        }
        return true;
    }

    private static void writeInts(DataOutputStream out, int[] arr) throws IOException {
        if (arr == null) { out.writeInt(-1); return; }
        out.writeInt(arr.length);
        for (int v : arr) out.writeInt(v);
    }

    private static void writeStr(DataOutputStream out, String s) throws IOException {
        if (s == null) { out.writeInt(-1); return; }
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeInt(b.length);
        out.write(b);
    }

    /** Decodes a Prototype tree produced by {@link #encode}, or returns null if malformed. */
    static Prototype decode(byte[] data) {
        if (data == null || data.length < 8) return null;
        try {
            ByteBuffer bb = ByteBuffer.wrap(data);
            if (bb.getInt() != MAGIC || bb.getInt() != VERSION) return null;
            return readProto(bb);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Prototype readProto(ByteBuffer bb) {
        Prototype p = new Prototype();
        p.name = readStr(bb);
        p.numParams = bb.getInt();
        p.numUpvalues = bb.getInt();
        p.maxStacksize = bb.getInt();
        p.isVararg = bb.get() != 0;
        p.code = readInts(bb);
        p.lines = readInts(bb);
        int lvLen = bb.getInt();
        if (lvLen >= 0) {
            String[] lv = new String[lvLen];
            for (int i = 0; i < lvLen; i++) lv[i] = readStr(bb);
            p.locvars = lv;
        }
        p.locvarlines = readInts(bb);
        int kLen = bb.getInt();
        if (kLen >= 0) {
            Object[] ks = new Object[kLen];
            for (int i = 0; i < kLen; i++) {
                ks[i] = switch (bb.get()) {
                    case K_NULL -> null;
                    case K_FALSE -> Boolean.FALSE;
                    case K_TRUE -> Boolean.TRUE;
                    case K_DOUBLE -> KahluaUtil.toDouble(Double.longBitsToDouble(bb.getLong()));
                    case K_STRING -> readStr(bb);
                    default -> throw new IllegalArgumentException("bad constant tag");
                };
            }
            p.constants = ks;
        }
        int pLen = bb.getInt();
        if (pLen >= 0) {
            Prototype[] subs = new Prototype[pLen];
            for (int i = 0; i < pLen; i++) subs[i] = readProto(bb);
            p.prototypes = subs;
        }
        return p;
    }

    private static int[] readInts(ByteBuffer bb) {
        int len = bb.getInt();
        if (len < 0) return null;
        int[] arr = new int[len];
        for (int i = 0; i < len; i++) arr[i] = bb.getInt();
        return arr;
    }

    private static String readStr(ByteBuffer bb) {
        int len = bb.getInt();
        if (len < 0) return null;
        if (len == 0) return "";
        byte[] b = new byte[len];
        bb.get(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
