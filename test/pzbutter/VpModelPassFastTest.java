package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** VpModelPassFast: the same shadows, the same samplers gone, the same layout bound at every draw. */
public final class VpModelPassFastTest {
    private static final List<String> calls = new ArrayList<>();
    private static boolean many;

    public static void run() throws Exception {
        var was = VpModelPassFast.driver;
        VpModelPassFast.driver = new VpModelPassFast.Driver() {
            @Override public boolean many() { return many; }
            @Override public void none(int first, int count) { calls.add(first + "+" + count); }
            @Override public void none(int unit) { calls.add("" + unit); }
            @Override public void layout(int vao) { calls.add("vao" + vao); }
            @Override public void instances(int binding, int buffer, long offset, int stride) { calls.add("buffer" + offset); }
        };
        try {
            samplers();
            layouts();
            installedMod();
        } finally { VpModelPassFast.driver = was; }
        System.out.println("VpModelPassFastTest ok");
    }

    static void samplers() {
        calls.clear();
        many = true;
        VpModelPassFast.unbind(64, 16);
        assert calls.equals(List.of("64+16")) : calls;
        calls.clear();
        many = false;   // before OpenGL 4.4
        VpModelPassFast.unbind(64, 16);
        assert calls.size() == 16 && calls.get(0).equals("64") && calls.get(15).equals("79") : calls;
    }

    static void layouts() {
        calls.clear();
        VpModelPassFast.issuing();
        for (int vao : new int[] {1, 1, 2, 2, 1}) { VpModelPassFast.layout(vao); VpModelPassFast.instances(6, 9, 32, 4); }
        assert calls.equals(List.of("vao1", "buffer32", "vao2", "buffer32", "vao1", "buffer32")) : calls;
        VpModelPassFast.issuing();
        VpModelPassFast.layout(1);
        VpModelPassFast.instances(6, 9, 64, 4);
        assert calls.subList(6, 8).equals(List.of("vao1", "buffer64")) : "the next pass binds it again: " + calls;
    }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpModelPassFastTest")) return;
        try (var stock = new VpJar.Loader(); var ours = new VpJar.Loader().with(VpModelPassFast.PASS, VpModelPassFast::rewritePass).with(VpModelPassFast.BATCHES, VpModelPassFast::rewriteBatches)) {
            byte[] pass = ours.own.get(VpModelPassFast.PASS), batches = ours.own.get(VpModelPassFast.BATCHES);
            assert VpJar.calls(pass, "end", "org/lwjgl/opengl/GL33", "glBindSampler") == 1 && VpJar.calls(pass, "end", "pzbutter/VpModelPassFast", "unbind") == 1;
            assert VpJar.calls(batches, "issue", "org/lwjgl/opengl/GL30", "glBindVertexArray") == 1 && VpJar.calls(batches, "issue", "org/lwjgl/opengl/GL43", "glBindVertexBuffer") == 0;
            var r = new Random(10);
            float[] values = new float[200 * 68];
            int[] flags = new int[200];
            for (int i = 0; i < values.length; i++) values[i] = r.nextInt(5) == 0 ? new float[] {0, 13.2f, 22, -22, 64}[r.nextInt(5)] : r.nextFloat() * 160 - 80;
            for (int i = 0; i < 200; i++) flags[i] = r.nextInt(4);
            Object[] draws = new Object[2];
            var casts = new java.lang.reflect.Method[2];
            for (int k = 0; k < 2; k++) {
                var l = k == 0 ? stock : ours;
                Class<?> d = l.load("viewpoint/render/ModelDraws");
                draws[k] = VpJar.blank(d);
                VpJar.field(d, "values").set(draws[k], values);
                VpJar.field(d, "flags").set(draws[k], flags);
                casts[k] = VpJar.method(l.load(VpModelPassFast.PASS), "casts", d, int.class, float.class, float.class);
            }
            int yes = 0;
            for (int i = 0; i < 200; i++) for (float min : new float[] {0, 13.2f}) for (float max : new float[] {22, 64}) {
                Object want = casts[0].invoke(null, draws[0], i, min, max);
                assert casts[1].invoke(null, draws[1], i, min, max).equals(want) : i;
                yes += (boolean) want ? 1 : 0;
            }
            assert yes > 50 : yes;
        }
    }
}
