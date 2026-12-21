package pzbutter;

import java.io.ByteArrayInputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.Random;
import zombie.worldMap.WorldMapProperties;

/** worldMapFast: oracle (intern = first equal in a list; Buf = the same bytes as a BufferedInputStream) and probe (each rewritten class loses its stock call). */
public final class WorldMapFastTest {
    static void run() throws Exception {
        Random r = new Random(9);
        Object reader = new Object();
        ArrayList<WorldMapProperties> list = new ArrayList<>();
        for (int n = 0; n < 5000; n++) {
            var p = new WorldMapProperties();
            p.put("k", "v" + r.nextInt(200));
            if (r.nextBoolean()) p.put("x", String.valueOf(r.nextInt(3)));
            WorldMapProperties want = null;
            for (var s : list) if (s.equals(p)) { want = s; break; }
            if (want == null) { want = new WorldMapProperties(); want.putAll(p); list.add(want); }
            var got = WorldMapFast.intern(reader, p);
            assert got.equals(want) : n;
        }
        byte[] data = new byte[200_000];
        r.nextBytes(data);
        var buf = new WorldMapFast.Buf(new ByteArrayInputStream(data));
        var ref = new ByteArrayInputStream(data);
        for (int i = 0; i < 70_000; i++) assert buf.read() == ref.read();
        byte[] a = new byte[5000], b = new byte[5000];
        int n1, n2;
        while ((n1 = buf.read(a, 0, a.length)) > 0) { n2 = ref.read(b, 0, n1); assert n1 == n2 && java.util.Arrays.equals(a, 0, n1, b, 0, n1); }
        assert buf.read() == -1 && buf.read(a, 0, 1) == -1;
        // a read that crosses the 64 KB refill returns the whole len, as BufferedInputStream does (readStringTable ignores the count)
        var drip = new WorldMapFast.Buf(new java.io.FilterInputStream(new ByteArrayInputStream(data)) {
            @Override public int read(byte[] d, int o, int l) throws java.io.IOException { return super.read(d, o, Math.min(l, 40_000)); }
        });
        byte[] big = new byte[100_000];
        assert drip.read(big, 0, big.length) == big.length && java.util.Arrays.equals(big, 0, big.length, data, 0, big.length) : "short read across the refill";
        var sk = new WorldMapFast.Buf(new ByteArrayInputStream(data));
        sk.read();
        assert sk.skip(100_000) == 100_000 && sk.read() == (data[100_001] & 0xff) && !sk.markSupported() : "skip goes through this buffer, not around it";

        byte[] out = WorldMapFast.rewriteBinary(read(WorldMapFast.BINARY), ClassLoader.getSystemClassLoader());
        assert out != null && count(out, "java/io/BufferedInputStream") == 0 && ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        byte[] py = WorldMapFast.rewritePyramid(read(WorldMapFast.PYRAMID), ClassLoader.getSystemClassLoader());
        assert py != null && count(py, "java/nio/file/Files") == 0 && ClassFile.of().verify(py).isEmpty() : ClassFile.of().verify(py);
        assert WorldMapFast.rewriteBinary(out, ClassLoader.getSystemClassLoader()) == null;
        System.out.println("WorldMapFastTest ok");
    }

    static byte[] read(String cls) throws Exception {
        try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { return s.readAllBytes(); }
    }

    static int count(byte[] b, String owner) {
        int n = 0;
        for (var mm : ClassFile.of().parse(b).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(owner) && i.name().stringValue().matches("<init>|newInputStream")) n++;
        return n;
    }
}
