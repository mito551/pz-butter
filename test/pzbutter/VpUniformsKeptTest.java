package pzbutter;

import java.lang.reflect.Method;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** VpUniformsKept: Viewpoint's own classes keep what was sent, and Trauma's shareUnits asks there instead of the driver. */
public final class VpUniformsKeptTest {
    static final Path TRAUMA = Path.of(System.getenv().getOrDefault("PZ_WORKSHOP", ""), "3841167886/mods/ViewpointTrauma/42/media/java/client/Trauma.jar");

    public static void run() throws Exception {
        if (VpJar.missing("VpUniformsKeptTest")) return;
        try (var l = new VpJar.Loader()) { answers(l.load("viewpoint/platform/GlProgram")); }
        finally { VpUniformsKept.resetForTest(); VpUniformsKept.gate.on = true; }
        rewrites();
        System.out.println("VpUniformsKeptTest ok");
    }

    /** The driver as a table, counting its questions. */
    static final class Fake implements VpUniformsKept.Driver {
        int asked;
        float[] value = {7, 8, 9};
        int unit = 3;
        @Override public void floats(int program, int location, float[] out) { asked++; System.arraycopy(value, 0, out, 0, value.length); }
        @Override public int integer(int program, int location) { asked++; return unit; }
    }

    @SuppressWarnings("unchecked")
    static void answers(Class<?> type) throws Exception {
        Object a = program(type, 11), b = program(type, 12), pass = program(type, 13);
        ((List<Object>) VpJar.field(type, "all").get(null)).addAll(List.of(a, b));
        ((Map<String, Object>) VpJar.field(type, "passes").get(null)).put("p", pass);
        Object kept = VpJar.field(type, "values").get(b);
        VpJar.field(kept.getClass(), "floats").set(kept, new float[][] {null, {1, 2, 3}, matrix()});
        VpJar.field(kept.getClass(), "ints").set(kept, new Integer[] {null, null, null, 5});
        Object inPass = VpJar.field(type, "values").get(pass);
        VpJar.field(inPass.getClass(), "floats").set(inPass, new float[][] {{4, 5, 6}});
        VpUniformsKept.resetForTest();
        VpUniformsKept.viewpointForTest(type);
        Fake d = new Fake();
        VpUniformsKept.driver = d;
        float[] out = new float[16];
        VpUniformsKept.floats(12, 1, out);
        assert out[0] == 1 && out[2] == 3 && out[3] == 0 && d.asked == 0 : "a kept vector";
        VpUniformsKept.floats(12, 2, out);
        assert java.util.Arrays.equals(out, matrix()) && d.asked == 0 : "a kept matrix";
        VpUniformsKept.floats(13, 0, out);
        assert out[0] == 4 && d.asked == 0 : "a shader pack's program";
        assert VpUniformsKept.integer(12, 3) == 5 && d.asked == 0 : "a kept unit";
        VpUniformsKept.floats(12, 0, out);
        assert out[0] == 7 && d.asked == 1 : "not kept: the driver";
        VpUniformsKept.floats(12, 40, out);
        VpUniformsKept.floats(99, 1, out);
        VpUniformsKept.floats(12, -1, out);
        assert VpUniformsKept.integer(11, 3) == 3 && VpUniformsKept.integer(12, 1) == 3 && d.asked == 6 : "beyond what is kept, another program, no such uniform: the driver";
        VpUniformsKept.floats(12, 2, new float[16]);
        d.asked = 0;
        d.value = new float[] {1, 2, 3};
        for (int i = 0; i < 1024; i++) VpUniformsKept.floats(12, 1, out);
        assert d.asked == 4 && VpUniformsKept.gate.on : "one in 256 is compared: " + d.asked;
        d.value = new float[] {1, 2, 4};
        for (int i = 0; i < 256; i++) VpUniformsKept.floats(12, 1, out);
        assert !VpUniformsKept.gate.on && out[2] == 4 : "somebody else wrote it: off, and the driver is right";
        int before = d.asked;
        VpUniformsKept.floats(12, 1, out);
        assert d.asked == before + 1 : "off: always the driver";
    }

    static float[] matrix() { float[] m = new float[16]; for (int i = 0; i < 16; i++) m[i] = i * 0.5f; return m; }

    static Object program(Class<?> type, int id) throws Exception {
        Object p = VpJar.blank(type);
        VpJar.field(type, "id").setInt(p, id);
        var values = VpJar.field(type, "values");
        var make = values.getType().getDeclaredConstructor();
        make.setAccessible(true);
        var u = ModScanTest.unsafe();
        u.putObject(p, u.objectFieldOffset(values), make.newInstance());
        return p;
    }

    static void rewrites() throws Exception {
        if (!Files.isRegularFile(TRAUMA)) { System.out.println("VpUniformsKeptTest: no Trauma.jar, its class not checked"); return; }
        try (var l = new java.net.URLClassLoader(new URL[] {TRAUMA.toUri().toURL(), VpJar.JAR.toUri().toURL()}, VpUniformsKeptTest.class.getClassLoader()); var in = l.getResourceAsStream(VpUniformsKept.CLS + ".class")) {
            byte[] was = in.readAllBytes(), is = VpUniformsKept.rewrite(was, l);
            assert is != null : "left stock: " + Miss.take("no reason given");
            String bad = FastTransform.verifyError(is, l);
            assert bad == null : bad;
            assert VpJar.calls(is, "shareUnits", VpUniformsKept.GL, "glGetUniformfv") == 0 && VpJar.calls(is, "shareUnits", VpUniformsKept.GL, "glGetUniformi") == 0
                && VpJar.calls(is, "shareUnits", "pzbutter/VpUniformsKept", "floats") == 2 && VpJar.calls(is, "shareUnits", "pzbutter/VpUniformsKept", "integer") == 1;
            assert VpJar.calls(is, null, VpUniformsKept.GL, "glUniform3f") == VpJar.calls(was, null, VpUniformsKept.GL, "glUniform3f") : "the rest stays";
            assert VpUniformsKept.rewrite(is, l) == null : "already rewritten";
        }
    }
}
