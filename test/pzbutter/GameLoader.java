package pzbutter;

import java.io.IOException;
import java.util.function.BiFunction;

/** Defines PZ Butter, its tests and the game itself, so that a test sees or changes each class as it loads. */
final class GameLoader extends ClassLoader {
    private final BiFunction<String, byte[], byte[]> onLoad;

    /** onLoad: internal name and bytes of each class before it is defined; returns the bytes to define. */
    GameLoader(BiFunction<String, byte[], byte[]> onLoad) {
        super(GameLoader.class.getClassLoader());
        this.onLoad = onLoad;
    }

    @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("me.zed_0xff.")) return super.loadClass(name, resolve);
        synchronized (getClassLoadingLock(name)) {
            Class<?> c = findLoadedClass(name);
            if (c != null) return c;
            String path = name.replace('.', '/');
            try (var in = getParent().getResourceAsStream(path + ".class")) {
                if (in == null || getPlatformClassLoader().getResource(path + ".class") != null) return super.loadClass(name, resolve);   // Java's own, or nowhere
                byte[] b = onLoad.apply(path, in.readAllBytes());
                return defineClass(name, b, 0, b.length);
            } catch (IOException e) { throw new ClassNotFoundException(name, e); }
        }
    }
}
