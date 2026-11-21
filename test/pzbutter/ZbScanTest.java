package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

/** Plan 30 Task 5: zbScanCache keeps collectPatches' scan result per jar hash and replays its effects on a hit. */
final class ZbScanTest {
    private ZbScanTest() {}

    static void run() throws Exception {
        missThenHitSameOrder();
        classGoneFallsBack();
        jarChangeMisses();
        zbHashChangeMisses();
        keyOff();
        loaderGivenIsStock();
        prefixSitesVerify();
    }

    static Path jar(String... classes) throws Exception {
        Path j = Files.createTempFile("zbs", ".jar");
        rewrite(j, classes);
        return j;
    }

    static void rewrite(Path j, String... classes) throws Exception {
        try (var out = new JarOutputStream(Files.newOutputStream(j))) {
            for (String c : classes) {
                out.putNextEntry(new JarEntry(c.replace('.', '/') + ".class"));
                out.write(ClassFile.of().build(ClassDesc.of(c), cb -> cb.withFlags(ClassFile.ACC_PUBLIC)));
                out.closeEntry();
            }
        }
    }

    /** One scenario: the jar on the "classpath", a fake collectPatches that counts, and recorders for the replayed effects. */
    static final class Rig {
        final Path jar;
        final URLClassLoader loader;
        final List<String> events = new ArrayList<>();
        int calls;
        List<String> returns = List.of("t.p.C", "t.p.A");

        Rig(String... classes) throws Exception {
            jar = jar(classes);
            loader = new URLClassLoader(new URL[] { jar.toUri().toURL() }, null);
            ZbScan.classpath = () -> List.of(jar);
            String sha = "zb-" + System.nanoTime();   // a store of its own per scenario
            ZbScan.zbSha = () -> sha;
            ZbScan.exposeFn = (c, n) -> events.add("expose " + c.getName() + " " + n);
            ZbScan.globalFn = c -> events.add("global " + c.getName());
            ZbScan.hitLoader = () -> loader;
            ZbScan.original = (pkg, l) -> {
                calls++;
                ZbScan.onExpose(load("t.p.B"), "LuaB");   // what the stock scan does through the exposeClass site
                ZbScan.onGlobal(load("t.p.C"));
                List<Class<?>> out = new ArrayList<>();
                for (String n : returns) out.add(load(n));
                return out;
            };
        }

        Class<?> load(String n) {
            try { return Class.forName(n, false, loader); } catch (ClassNotFoundException e) { throw new RuntimeException(e); }
        }

        @SuppressWarnings("unchecked") List<Class<?>> patches() { return (List<Class<?>>) ZbScan.patches("t.p", null); }   // ZombieBuddy passes a null loader: the classpath scan

        void close() throws Exception {
            loader.close();
            ZbScan.classpath = ZbScan::realClasspath;
            ZbScan.zbSha = ZbScan::realZbSha;
            ZbScan.exposeFn = ZbScan::realExpose;
            ZbScan.globalFn = ZbScan::realGlobal;
            ZbScan.original = ZbScan::realOriginal;
            ZbScan.hitLoader = ZbScan::realHitLoader;
            Settings.load(SelfTest.write("enabled=true\n"));
            ZbScan.guard.arm();
        }
    }

    static Rig on(String... classes) throws Exception {
        Settings.load(SelfTest.write("enabled=true\nzbScanCache=true\n"));
        assert ZbScan.guard.arm();
        return new Rig(classes);
    }

    static void missThenHitSameOrder() throws Exception {
        Rig r = on("t.p.A", "t.p.B", "t.p.C");
        try {
            var first = r.patches();
            assert r.calls == 1 && first.size() == 2 && first.get(0).getName().equals("t.p.C") && r.events.isEmpty() : "miss runs the scan once; the fake did the effects";
            var hit = r.patches();
            assert r.calls == 1 : "hit: no second scan";
            assert hit.size() == 2 && hit.get(0) == r.load("t.p.C") && hit.get(1) == r.load("t.p.A") : "same classes, same order, from that loader: " + hit;
            assert r.events.equals(List.of("expose t.p.B LuaB", "global t.p.C")) : "effects replayed in the stock order: " + r.events;
        } finally { r.close(); }
    }

    static void classGoneFallsBack() throws Exception {
        Rig r = on("t.p.A", "t.p.B", "t.p.C");
        try {
            r.patches();
            String key = ZbScan.keyOf("t.p");
            ZbScan.write(key, new ZbScan.Entry(List.of("t.p.Z"), List.of(), List.of()));
            r.returns = List.of("t.p.A");
            var out = r.patches();
            assert r.calls == 2 && out.size() == 1 && out.get(0).getName().equals("t.p.A") : "a missing class falls back to the scan";
            assert r.events.isEmpty() : "nothing replayed from a broken entry";
            assert ZbScan.read(key).patches().equals(List.of("t.p.A")) : "the entry was rewritten";
        } finally { r.close(); }
    }

    static void jarChangeMisses() throws Exception {
        Rig r = on("t.p.A", "t.p.B", "t.p.C");
        try {
            r.patches();
            rewrite(r.jar, "t.p.A", "t.p.B", "t.p.C", "t.p.D");
            r.patches();
            assert r.calls == 2 : "other jar bytes, other key";
        } finally { r.close(); }
    }

    static void zbHashChangeMisses() throws Exception {
        Rig r = on("t.p.A", "t.p.B", "t.p.C");
        try {
            r.patches();
            ZbScan.zbSha = () -> "zb2";
            r.patches();
            assert r.calls == 2 : "another ZombieBuddy jar, another key";
        } finally { r.close(); }
    }

    static void keyOff() throws Exception {
        Rig r = on("t.p.A", "t.p.B", "t.p.C");
        try {
            Settings.load(SelfTest.write("enabled=true\n"));
            ZbScan.guard.arm();
            int files = Dirs.out("zbscan").list() == null ? 0 : Dirs.out("zbscan").list().length;
            assert ZbScan.patches("t.p", null) == null : "off: the original runs";
            assert r.calls == 0;
            String[] after = Dirs.out("zbscan").list();
            assert (after == null ? 0 : after.length) == files : "no disk touched";
        } finally { r.close(); }
    }

    /** A given loader scans that loader's own URLs, which the key does not cover: stock, nothing read or written. */
    static void loaderGivenIsStock() throws Exception {
        Rig r = on("t.p.A", "t.p.B", "t.p.C");
        try {
            assert ZbScan.patches("t.p", r.loader) == null && r.calls == 0;
            assert Dirs.out("zbscan").list() == null || !new java.io.File(Dirs.out("zbscan"), ZbScan.keyOf("t.p") + ".txt").exists();
        } finally { r.close(); }
    }

    static void prefixSitesVerify() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nzbScanCache=true\n"));
        int n = 0;
        for (ZbTransform.Site s : ZbTransform.SITES) {
            if (!s.key().contains("zbScanCache")) continue;
            String cls = s.cls().replace('.', '/');
            byte[] out = new ZbTransform(List.of(s)).transform(null, ClassLoader.getSystemClassLoader(), cls, null, null, ZbTransformTest.bytes(cls));
            assert out != null && ClassFile.of().verify(out).isEmpty() : s.id() + " " + ZbTransform.status;
            n++;
        }
        assert n == 3 : n;
    }
}
