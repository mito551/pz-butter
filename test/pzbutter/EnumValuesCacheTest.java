package pzbutter;

import java.lang.classfile.ClassFile;

/** enumValuesCache: oracle (same constants, one array) and probe (both game classes rewrite, verify, once). */
public final class EnumValuesCacheTest {
    static void run() throws Exception {
        boolean was = EnumValuesCache.guard.on;
        try {
            EnumValuesCache.guard.on = true;
            Object[] a = EnumValuesCache.of(java.util.concurrent.TimeUnit.class);
            assert java.util.Arrays.equals(a, java.util.concurrent.TimeUnit.values()) && a == EnumValuesCache.of(java.util.concurrent.TimeUnit.class);
            assert a instanceof java.util.concurrent.TimeUnit[] : "the call site casts to its own array type";
            EnumValuesCache.guard.on = false;
            Object[] b = EnumValuesCache.of(java.util.concurrent.TimeUnit.class);
            assert b != a && java.util.Arrays.equals(a, b) && b instanceof java.util.concurrent.TimeUnit[] : "guard off: a fresh copy, as values()";
        } finally { EnumValuesCache.guard.on = was; }
        for (String cls : new String[] {EnumValuesCache.ANTI, EnumValuesCache.SERVER}) {
            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { in = s.readAllBytes(); }
            byte[] out = EnumValuesCache.rewrite(in, ClassLoader.getSystemClassLoader(), cls);
            assert out != null : "anchors " + cls;
            assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
            assert EnumValuesCache.rewrite(out, ClassLoader.getSystemClassLoader(), cls) == null : "already rewritten " + cls;
        }
        System.out.println("EnumValuesCacheTest ok");
    }
}
