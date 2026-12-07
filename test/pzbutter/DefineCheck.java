package pzbutter;

/** Hands rewritten class bytes to the JVM for real (ClassFile.verify accepts classes the JVM refuses to load). */
final class DefineCheck {
    private DefineCheck() {}

    /** The class defined from these bytes, in its own loader with its own copies of its nested classes; the rest comes from the system loader. */
    static Class<?> define(String internalName, byte[] bytes) throws ClassNotFoundException {
        String name = internalName.replace('/', '.');
        return new ClassLoader(ClassLoader.getSystemClassLoader()) {
            @Override protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                if (!n.equals(name) && !n.startsWith(name + "$")) return super.loadClass(n, resolve);
                Class<?> c = findLoadedClass(n);
                if (c != null) return c;
                byte[] b = n.equals(name) ? bytes : FastTest.bytes(n.replace('.', '/') + ".class");
                return defineClass(n, b, 0, b.length);
            }
        }.loadClass(name);
    }

    /**
     * Null when the JVM defines and links the class, else what it said. The class gets a world of its own (every non-JDK class is loaded
     * again from the test classpath), so its types match each other the way they do in the game. Nothing is initialised.
     */
    static String error(String internalName, byte[] bytes) {
        String name = internalName.replace('/', '.');
        // classes are defined from bytes, without the game jar's signers (a signed neighbour next to our unsigned class is refused)
        var world = new ClassLoader(ClassLoader.getPlatformClassLoader()) {
            @Override protected Class<?> findClass(String n) throws ClassNotFoundException {
                if (n.equals(name)) return defineClass(n, bytes, 0, bytes.length);
                try (var in = ClassLoader.getSystemClassLoader().getResourceAsStream(n.replace('.', '/') + ".class")) {
                    if (in == null) throw new ClassNotFoundException(n);
                    byte[] b = in.readAllBytes();
                    return defineClass(n, b, 0, b.length);
                } catch (java.io.IOException e) { throw new ClassNotFoundException(n, e); }
            }
        };
        try {
            world.loadClass(name).getDeclaredMethods();
            return null;
        } catch (Throwable t) { return t.toString(); }
    }
}
