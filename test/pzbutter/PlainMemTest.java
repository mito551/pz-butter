package pzbutter;

import java.io.File;
import java.lang.classfile.ClassFile;
import java.util.Random;

/** nativeMemPlain: the rewritten MemoryUtil verifies, holds no slow access any more, and reads and writes the same bytes as raw memory (own process: it needs the launcher's export). */
public final class PlainMemTest {
    /** LWJGL from the game's jar in a loader of its own, MemoryUtil rewritten. */
    static final class Lwjgl extends ClassLoader {
        Lwjgl() { super(PlainMemTest.class.getClassLoader()); }
        @Override protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
            if (!n.startsWith("org.lwjgl.")) return super.loadClass(n, resolve);
            synchronized (getClassLoadingLock(n)) {
                Class<?> c = findLoadedClass(n);
                if (c != null) return c;
                try (var s = getResourceAsStream(n.replace('.', '/') + ".class")) {
                    if (s == null) throw new ClassNotFoundException(n);
                    byte[] b = s.readAllBytes();
                    if (n.replace('.', '/').equals(PlainMem.CLS) && (b = PlainMem.rewrite(b, this)) == null) throw new ClassNotFoundException("not rewritten: " + Miss.take("?"));
                    return defineClass(n, b, 0, b.length);
                } catch (java.io.IOException e) { throw new ClassNotFoundException(n, e); }
            }
        }
    }

    static void run() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(PlainMem.CLS + ".class")) { in = s.readAllBytes(); }
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = PlainMem.rewriteBody(in, l);
        assert out != null : Miss.take("?");
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert PlainMem.rewriteBody(out, l) == null : "nothing left to rewrite";
        if (!PlainMem.exported(l)) assert PlainMem.rewrite(in, l) == null : "without the export the class stays stock";
        Process p = new ProcessBuilder(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java", "-Xmx256m", "-ea", "--enable-native-access=ALL-UNNAMED",
            "--add-exports=java.base/" + PlainMem.PKG + "=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"), "pzbutter.PlainMemTest").redirectErrorStream(true).start();
        String said = new String(p.getInputStream().readAllBytes());
        assert p.waitFor() == 0 && said.contains("same memory") : said;
        System.out.println("PlainMemTest ok");
    }

    public static void main(String[] x) throws Exception {
        Class<?> m = Class.forName("org.lwjgl.system.MemoryUtil", true, new Lwjgl());
        var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var u = (sun.misc.Unsafe) f.get(null);
        long at = u.allocateMemory(64);
        Random r = new Random(17);
        Object[][] types = {{"Byte", byte.class}, {"Short", short.class}, {"Int", int.class}, {"Long", long.class}, {"Float", float.class}, {"Double", double.class}};
        for (int n = 0; n < 2000; n++) for (Object[] t : types) {
            long q = at + 8 + r.nextInt(40);   // unaligned too
            for (int i = 0; i < 64; i++) u.putByte(at + i, (byte) r.nextInt());
            Object raw = raw(u, (String) t[0], q), got = m.getMethod("memGet" + t[0], long.class).invoke(null, q);
            assert raw.equals(got) : t[0] + " " + raw + " " + got;
            assert (u.getByte(q) != 0) == (boolean) m.getMethod("memGetBoolean", long.class).invoke(null, q);
            byte[] before = bytes(u, at);
            long to = at + 8 + r.nextInt(40);
            int size = switch ((String) t[0]) { case "Byte" -> 1; case "Short" -> 2; case "Int", "Float" -> 4; default -> 8; };
            m.getMethod("memPut" + t[0], long.class, (Class<?>) t[1]).invoke(null, to, got);
            assert raw(u, (String) t[0], to).equals(got) : "put " + t[0];
            byte[] after = bytes(u, at);
            for (int i = 0; i < 64; i++) assert before[i] == after[i] || i >= to - at && i < to - at + size : "wrote outside";
        }
        u.putLong(at, 0x7f12_3456_789aL);
        assert (long) m.getMethod("memGetAddress", long.class).invoke(null, at) == 0x7f12_3456_789aL;
        m.getMethod("memPutAddress", long.class, long.class).invoke(null, at + 8, 0x1234_5678_9abcL);
        assert u.getLong(at + 8) == 0x1234_5678_9abcL;
        System.out.println("same memory");
    }

    private static byte[] bytes(sun.misc.Unsafe u, long at) { byte[] b = new byte[64]; for (int i = 0; i < 64; i++) b[i] = u.getByte(at + i); return b; }

    private static Object raw(sun.misc.Unsafe u, String t, long q) {
        return switch (t) { case "Byte" -> u.getByte(q); case "Short" -> u.getShort(q); case "Int" -> u.getInt(q); case "Long" -> u.getLong(q); case "Float" -> u.getFloat(q); default -> u.getDouble(q); };
    }
}
