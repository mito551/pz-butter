package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/** The observables check names what a woven class answers differently (C-349 step 5). */
final class WovenObserveTest {
    private static final String NAME = "pzbutter/Side.class";

    static void run() throws Exception {
        byte[] stock;
        try (var in = WovenObserveTest.class.getClassLoader().getResourceAsStream(NAME)) { stock = in.readAllBytes(); }
        ClassFile cf = ClassFile.of();
        byte[] changed = cf.transformClass(cf.parse(stock), ClassTransform.endHandler(b -> b.withField("added", java.lang.constant.ConstantDescs.CD_int, 0)));
        Path dir = Files.createTempDirectory("observe").toRealPath();
        Path original = jar(dir.resolve("game.jar"), stock), woven = jar(dir.resolve("woven.jar"), changed);
        try (var asGame = new URLClassLoader(new URL[] {original.toUri().toURL()}, null)) {
            var same = WovenResources.differences(woven, List.of(original), asGame, 10);
            assert same.isEmpty() : same;
        }
        try (var asWoven = new URLClassLoader(new URL[] {woven.toUri().toURL()}, null)) {
            var out = WovenResources.differences(woven, List.of(original), asWoven, 10);
            assert out.size() == 2 && out.get(0).contains("resource bytes") && out.get(1).contains("code source") : out;
        }
    }

    private static Path jar(Path to, byte[] bytes) throws Exception {
        try (var out = new JarOutputStream(Files.newOutputStream(to))) {
            out.putNextEntry(new JarEntry(NAME));
            out.write(bytes);
            out.closeEntry();
        }
        return to;
    }
}
