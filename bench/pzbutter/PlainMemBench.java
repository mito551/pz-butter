package pzbutter;

import java.io.IOException;

/**
 * nativeMemPlain (F-017): decoding work on 256 x 256 textures with LWJGL's MemoryUtil as the game loads it (stock) or rewritten (plain).
 * One mode per process, since the JIT state is what differs: PlainMemBench stock|plain. "first" is the time of the first 200 textures.
 */
public final class PlainMemBench {
    public static final class Work {
        static void premultiply(long p, int n) {
            for (int i = 0; i < n; i++) {
                long q = p + 4L * i;
                int c = org.lwjgl.system.MemoryUtil.memGetInt(q), a = c >>> 24;
                org.lwjgl.system.MemoryUtil.memPutInt(q, a << 24 | (c >> 16 & 255) * a / 255 << 16 | (c >> 8 & 255) * a / 255 << 8 | (c & 255) * a / 255);
            }
        }
        static void bytes(long p, int n) { for (int i = 0; i < n; i++) org.lwjgl.system.MemoryUtil.memPutByte(p + i, (byte) (org.lwjgl.system.MemoryUtil.memGetByte(p + i) + 1)); }

        public static void main(String[] x) {
            int n = 256 * 256;
            long p = org.lwjgl.system.MemoryUtil.nmemAlloc(4L * n);
            org.lwjgl.system.MemoryUtil.memSet(p, 0x7f, 4L * n);
            var tb = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
            long a = tb.getCurrentThreadAllocatedBytes(), t = System.nanoTime();
            for (int i = 0; i < 200; i++) { premultiply(p, n); bytes(p, 4 * n); }
            long first = System.nanoTime() - t, garbage = tb.getCurrentThreadAllocatedBytes() - a;
            for (int i = 0; i < 2000; i++) { premultiply(p, n); bytes(p, 4 * n); }
            long[] w = new long[9];
            for (int k = 0; k < w.length; k++) { t = System.nanoTime(); for (int i = 0; i < 200; i++) { premultiply(p, n); bytes(p, 4 * n); } w[k] = System.nanoTime() - t; }
            java.util.Arrays.sort(w);
            long h = 0;
            for (int i = 0; i < n; i++) h = h * 31 + org.lwjgl.system.MemoryUtil.memGetInt(p + 4L * i);
            System.out.printf("%s: first %.1f ms, garbage %.2f MB, warm %.1f us a texture, hash %x%n", x[0], first / 1e6, garbage / 1e6, w[4] / 2e5, h);
        }
    }

    public static void main(String[] x) throws Exception {
        boolean plain = x[0].equals("plain");
        var l = new ClassLoader(PlainMemBench.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                if (!n.startsWith("org.lwjgl.") && !n.startsWith("pzbutter.PlainMemBench$")) return super.loadClass(n, resolve);
                synchronized (getClassLoadingLock(n)) {
                    Class<?> c = findLoadedClass(n);
                    if (c != null) return c;
                    try (var s = getResourceAsStream(n.replace('.', '/') + ".class")) {
                        byte[] b = s.readAllBytes();
                        if (plain && n.equals("org.lwjgl.system.MemoryUtil") && (b = PlainMem.rewrite(b, this)) == null) throw new IllegalStateException("not rewritten: " + Miss.take("?"));
                        return defineClass(n, b, 0, b.length);
                    } catch (IOException e) { throw new ClassNotFoundException(n, e); }
                }
            }
        };
        l.loadClass("pzbutter.PlainMemBench$Work").getMethod("main", String[].class).invoke(null, (Object) x);
    }
}
