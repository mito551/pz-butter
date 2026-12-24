package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

/** The installed Viewpoint, for the tests that run its own classes against the rewritten ones. Not installed (GitHub): they say so and stop. */
final class VpJar {
    private VpJar() {}

    static final Path JAR = Path.of(System.getenv().getOrDefault("PZ_WORKSHOP", System.getProperty("user.home") + "/.steam/steam/steamapps/workshop/content/108600"),
        "3809306528/mods/Viewpoint/42/media/java/client/Viewpoint.jar");

    static boolean missing(String test) {
        if (Files.isRegularFile(JAR)) return false;
        System.out.println(test + ": skipped (no Viewpoint.jar)");
        return true;
    }

    /** Viewpoint's classes, its own copy per loader; the given ones replaced. */
    static final class Loader extends URLClassLoader {
        final Map<String, byte[]> own = new HashMap<>();

        Loader() throws Exception { super(new URL[] {JAR.toUri().toURL()}, VpJar.class.getClassLoader()); }

        byte[] bytes(String internal) throws Exception {
            try (var in = findResource(internal + ".class").openStream()) { return in.readAllBytes(); }
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] b = own.get(name.replace('.', '/'));
            return b == null ? super.findClass(name) : defineClass(name, b, 0, b.length);
        }

        /** The class with the rewrite applied and verified; every class that loads after this sees it. */
        Loader with(String internal, BiFunction<byte[], ClassLoader, byte[]> rewrite) throws Exception {
            Miss.take(null);
            byte[] out = rewrite.apply(own.containsKey(internal) ? own.get(internal) : bytes(internal), this);
            if (out == null) throw new AssertionError(internal + " left stock: " + Miss.take("no reason given"));
            String bad = FastTransform.verifyError(out, this);
            if (bad != null) throw new AssertionError(internal + ": " + bad);
            own.put(internal, out);
            return this;
        }

        Class<?> load(String internal) throws Exception { return Class.forName(internal.replace('/', '.'), true, this); }
    }

    /** Calls of owner.name in the class's method (null: in all of them). */
    static int calls(byte[] cls, String method, String owner, String name) {
        int n = 0;
        for (var m : ClassFile.of().parse(cls).methods()) if ((method == null || m.methodName().equalsString(method)) && m.code().isPresent())
            for (var e : m.code().get().elementList())
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(owner) && i.name().equalsString(name)) n++;
        return n;
    }

    static Method method(Class<?> c, String name, Class<?>... types) throws Exception { var m = c.getDeclaredMethod(name, types); m.setAccessible(true); return m; }

    static Field field(Class<?> c, String name) throws Exception { var f = c.getDeclaredField(name); f.setAccessible(true); return f; }

    static Object blank(Class<?> c) throws Exception {
        var u = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        u.setAccessible(true);
        return ((sun.misc.Unsafe) u.get(null)).allocateInstance(c);
    }
}
