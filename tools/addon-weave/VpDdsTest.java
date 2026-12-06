package pzbutter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class VpDdsTest {
    public static void main(String[] args) throws IOException {
        VpT.check(VpDds.parse(dx10(64, 64, 4, 98)).equals(new VpDds.Info(64, 64, 4, 148)), "BC7 DX10 header");
        VpT.check(VpDds.parse(dx10(64, 64, 4, 99)).mips() == 4, "sRGB BC7");
        VpT.check(fails(legacy(64, 64, 4, "DXT1"), "not BC7") && fails(dx10(64, 64, 4, 71), "not BC7"), "BC1 refused");
        VpT.check(fails(dx10(64, 64, 2, 98), "missing mips"), "fewer than min(4, full chain) mips refused");
        VpT.check(fails(truncate(dx10(64, 64, 4, 98), 200), "truncated") && fails(ByteBuffer.wrap("PNG!".getBytes()), "not DDS"), "bad files");
        VpT.check(VpDds.levelBytes(64, 64) == 4096 && VpDds.levelBytes(2, 2) == 16, "BC7 block size");

        int[] px = new int[16];
        // mode 6: black -> white, every color index 0: uniform endpoint A.
        // Raw A = (0,0,0,127), P0=1 -> A = (1,1,1,255); raw B = (127,127,127,127), P1=1 -> B = (255,255,255,255).
        VpDds.decodeBlock(block6(0, 0, 0, 127, 127, 127, 127, 127, 1, 1, new int[16]), px);
        VpT.check(px[0] == rgba(1, 1, 1, 255) && px[9] == rgba(1, 1, 1, 255), "mode 6 uniform endpoint A");

        // mode 6: pixel 1 (non-anchor) index 1: one step toward endpoint B (weight 4/64)
        int[] idx = new int[16];
        idx[1] = 1;
        VpDds.decodeBlock(block6(0, 0, 0, 127, 127, 127, 127, 127, 1, 1, idx), px);
        VpT.check(px[1] == rgba(17, 17, 17, 255) && px[0] == rgba(1, 1, 1, 255), "mode 6 index 1");

        // mode 3, shape 0 checkerboard: subset A black->white, subset B solid red
        VpDds.decodeBlock(block3(new int[16]), px);
        VpT.check(px[1] == rgba(0, 0, 0, 255) && px[2] == rgba(254, 0, 0, 255) && px[15] == rgba(254, 0, 0, 255), "mode 3 partitions");

        // mode 5, rotation 1 (r <-> a): opaque black endpoints decode to (255,0,0,0)
        VpDds.decodeBlock(block5(new int[16]), px);
        VpT.check(px[0] == rgba(255, 0, 0, 0) && px[5] == rgba(255, 0, 0, 0), "mode 5 rotation");

        System.out.println("DdsTest ok");
    }

    static int rgba(int r, int g, int b, int a) { return a << 24 | r << 16 | g << 8 | b; }

    /** LSB-first bit writer, mirrors the decoder's stream order. */
    static class W {
        final byte[] d = new byte[16];
        int pos;

        void w(int value, int n) {
            for (int k = 0; k < n; k++) {
                if ((value >>> k & 1) != 0) d[pos >> 3] |= 1 << (pos & 7);
                pos++;
            }
        }
    }

    static byte[] block6(int r0, int g0, int b0, int a0, int r1, int g1, int b1, int a1, int p0, int p1, int[] idx) {
        W w = new W();
        w.w(0, 6); w.w(1, 1); // marker: mode 6
        w.w(r0, 7); w.w(r1, 7); // R
        w.w(g0, 7); w.w(g1, 7); // G
        w.w(b0, 7); w.w(b1, 7); // B
        w.w(a0, 7); w.w(a1, 7); // A
        w.w(p0, 1); w.w(p1, 1);
        for (int i = 0; i < 16; i++) w.w(idx[i], i == 0 ? 3 : 4); // pixel 0 is the fixup
        return w.d;
    }

    static byte[] block3(int[] idx) {
        W w = new W();
        w.w(0, 3); w.w(1, 1); // marker: mode 3
        w.w(0, 6); // shape 0
        w.w(0, 7); w.w(127, 7); // R: A0 black, B0 white
        w.w(127, 7); w.w(127, 7); // R: A1, B1 red
        w.w(0, 7); w.w(127, 7); // G: subset A
        w.w(0, 7); w.w(0, 7); // G: subset B
        w.w(0, 7); w.w(127, 7); // B: subset A
        w.w(0, 7); w.w(0, 7); // B: subset B
        w.w(0, 4); // P bits
        for (int i = 0; i < 16; i++) w.w(idx[i], i == 0 || i == 15 ? 1 : 2); // fixups at 0 and 15
        return w.d;
    }

    static byte[] block5(int[] idx) {
        W w = new W();
        w.w(0, 5); w.w(1, 1); // marker: mode 5
        w.w(1, 2); // rotation 1
        w.w(0, 7); w.w(0, 7); // R
        w.w(0, 7); w.w(0, 7); // G
        w.w(0, 7); w.w(0, 7); // B
        w.w(255, 8); w.w(0, 8); // A: A0 opaque, B1 transparent
        for (int i = 0; i < 16; i++) w.w(idx[i], i == 0 ? 1 : 2); // color indices
        for (int i = 0; i < 16; i++) w.w(0, i == 0 ? 1 : 2); // alpha indices
        return w.d;
    }

    static int dataBytes(int w, int h, int mips) {
        int n = 0;
        for (int i = 0; i < mips; i++) n += VpDds.levelBytes(Math.max(1, w >> i), Math.max(1, h >> i));
        return n;
    }

    static ByteBuffer dx10(int w, int h, int mips, int fmt) {
        ByteBuffer b = ByteBuffer.allocate(148 + dataBytes(w, h, mips)).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x20534444); // "DDS "
        b.putInt(4, 124);        // header size
        b.putInt(12, h);
        b.putInt(16, w);
        b.putInt(28, mips);
        b.putInt(76, 32);        // pixel format size
        b.putInt(84, cc("DX10"));
        b.putInt(124, fmt);      // dxgiFormat
        b.putInt(128, 2);        // TEXTURE2D
        return b;
    }

    static ByteBuffer legacy(int w, int h, int mips, String fourCC) {
        ByteBuffer b = ByteBuffer.allocate(128 + dataBytes(w, h, mips)).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x20534444);
        b.putInt(4, 124);
        b.putInt(12, h);
        b.putInt(16, w);
        b.putInt(28, mips);
        b.putInt(76, 32);
        b.putInt(84, cc(fourCC));
        return b;
    }

    static int cc(String s) { return s.charAt(0) | s.charAt(1) << 8 | s.charAt(2) << 16 | s.charAt(3) << 24; }

    static ByteBuffer truncate(ByteBuffer src, int n) {
        ByteBuffer t = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
        t.put(((ByteBuffer) src.duplicate().position(0).limit(n)).slice());
        t.position(0);
        return t;
    }

    static boolean fails(ByteBuffer b, String reason) {
        try {
            VpDds.parse(b);
            return false;
        } catch (IOException e) {
            return e.getMessage().contains(reason);
        }
    }
}
