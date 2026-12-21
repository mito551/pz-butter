package pzbutter;

import java.lang.classfile.ClassFile;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** downloadDeflateFast: probe (the worker's constructor is rewritten once and verifies) and oracle (level-1 output inflates to the input). */
public final class DownloadDeflateTest {
    static void run() throws Exception {
        byte[] data = new byte[20_000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i % 37);
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        d.setInput(data); d.finish();
        byte[] z = new byte[30_000];
        int n = d.deflate(z, 0, z.length, 3);
        Inflater in = new Inflater();
        in.setInput(z, 0, n);
        byte[] back = new byte[data.length];
        assert in.inflate(back) == data.length && java.util.Arrays.equals(back, data) : "inflates to the input";
        byte[] cls;
        try (var s = ClassLoader.getSystemResourceAsStream(DownloadDeflate.CLS + ".class")) { cls = s.readAllBytes(); }
        byte[] out = DownloadDeflate.rewrite(cls, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert DownloadDeflate.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("DownloadDeflateTest ok");
    }
}
