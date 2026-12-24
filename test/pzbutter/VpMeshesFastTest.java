package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** VpMeshesFast: every mesh in the round Viewpoint's root puts it in, in the same order, asked about once. */
public final class VpMeshesFastTest {
    public static void run() throws Exception {
        sameRounds();
        installedMod();
        System.out.println("VpMeshesFastTest ok");
    }

    static int stock(float dx, float dz) {
        float d = (float) Math.sqrt(dx * dx + dz * dz), before = -1;
        float[] bands = {12, 32, Float.MAX_VALUE};
        for (int b = 0; b < 3; before = bands[b++]) if (d > before && d <= bands[b]) return b;
        return 3;
    }

    static void sameRounds() {
        // the root's own rounding decides at the edges: every float around 144 and 1024, reached with dz = 0 and with both
        for (float edge : new float[] {12, 32}) for (int i = -3000; i <= 3000; i++) {
            float dx = edge + i * Math.ulp(edge);
            assert VpMeshesFast.bandOf(dx, 0) == stock(dx, 0) : dx;
            float dz = (float) Math.sqrt(edge * edge - 25) + i * Math.ulp(edge) / 4;
            assert VpMeshesFast.bandOf(5, dz) == stock(5, dz) : dz;
        }
        float d2 = Math.nextUp(1024f);
        assert (float) Math.sqrt(d2) == 32 : "the reason for the odd limit";
        assert VpMeshesFast.bandOf(0, 0) == 0 && VpMeshesFast.bandOf(Float.NaN, 0) == 3 && VpMeshesFast.bandOf(1e30f, 0) == stock(1e30f, 0) && VpMeshesFast.bandOf(1e18f, 0) == 2;
        var r = new Random(9);
        float[] at = new float[3 * 2000];
        for (int i = 0; i < at.length; i++) at[i] = i % 7 == 0 ? new float[] {4, 16, 36, 204, -8}[r.nextInt(5)] : r.nextFloat() * 160 - 80;
        List<List<Integer>> want = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>()), got = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        VpMeshesFast.begin();
        for (int i = 0; i < 2000; i++) {
            boolean drawn = r.nextInt(4) > 0;
            assert VpMeshesFast.note(drawn, i, at) == drawn;
            if (drawn) want.get(stock(at[i * 3] - 4, at[i * 3 + 2] - 4)).add(i);
        }
        for (int b = 0; b < 3; b++) for (int i = VpMeshesFast.first(b); i < 2000; i = VpMeshesFast.next()) got.get(b).add(i);
        assert want.equals(got) && got.get(1).size() > 100;
        VpMeshesFast.begin();
        for (int b = 0; b < 3; b++) assert VpMeshesFast.first(b) == Integer.MAX_VALUE : "nothing left of the pass before";
    }

    /** The loop's shape: one question a mesh, no root, one collect. */
    static void installedMod() throws Exception {
        if (VpJar.missing("VpMeshesFastTest")) return;
        try (var l = new VpJar.Loader().with(VpMeshesFast.CLS, VpMeshesFast::rewrite)) {
            byte[] is = l.own.get(VpMeshesFast.CLS);
            assert VpJar.calls(is, "draw", "java/lang/Math", "sqrt") == 0 && VpJar.calls(is, "draw", VpMeshesFast.CLS, "drawn") == 1 && VpJar.calls(is, "draw", VpMeshesFast.CLS, "collect") == 1;
            assert VpMeshesFast.rewrite(is, l) == null : "already rewritten";
            try (var stock = new VpJar.Loader()) { sameCommands(stock, l); }
        }
    }

    /** draw() itself up to its first OpenGL call: 300 meshes, some not drawn, with one to three pages; the draw commands and their pieces are the same. */
    static void sameCommands(VpJar.Loader... both) throws Exception {
        Object[][] seen = new Object[2][];
        for (int k = 0; k < 2; k++) {
            // LWJGL ends the JVM when there is no OpenGL: stop where the drawing begins
            var l = both[k].with("viewpoint/render/MeshArena", (b, loader) -> FastTransform.replaceBody(Rewrites.parseAs(b, "viewpoint/render/MeshArena"), loader, "beginDraws", "()V", cb -> cb.aconst_null().athrow()));
            var r = new Random(12);
            Class<?> scene = l.load("viewpoint/render/SceneData"), mesh = l.load("viewpoint/render/ChunkMeshData"), draws = l.load(VpMeshesFast.CLS), program = l.load("viewpoint/platform/GlProgram");
            var pages = new zombie.core.textures.TextureID[] {(zombie.core.textures.TextureID) VpJar.blank(zombie.core.textures.TextureID.class), (zombie.core.textures.TextureID) VpJar.blank(zombie.core.textures.TextureID.class), null};
            Object s = VpJar.blank(scene);
            int n = 300;
            Object meshes = java.lang.reflect.Array.newInstance(mesh, n);
            float[] at = new float[n * 3];
            byte[] flags = new byte[n];
            int[] plan = new int[n];
            for (int i = 0; i < n; i++) {
                Object m = VpJar.blank(mesh);
                int c = 1 + r.nextInt(3);
                var own = new zombie.core.textures.TextureID[c];
                int[] count = new int[c], first = new int[c];
                for (int j = 0; j < c; j++) { own[j] = pages[r.nextInt(3)]; count[j] = 4 * (1 + r.nextInt(50)); first[j] = r.nextInt(900); }
                VpJar.field(mesh, "pages").set(m, own);
                VpJar.field(mesh, "count").set(m, count);
                VpJar.field(mesh, "first").set(m, first);
                VpJar.field(mesh, "arenaFirst").setInt(m, r.nextInt(9) == 0 ? -1 : r.nextInt(5000));
                VpJar.field(mesh, "floorPage").setInt(m, -1);
                VpJar.field(mesh, "level").setInt(m, r.nextInt(4));
                java.lang.reflect.Array.set(meshes, i, m);
                at[i * 3] = r.nextInt(5) == 0 ? 16 : r.nextFloat() * 120 - 60;
                at[i * 3 + 2] = r.nextInt(5) == 0 ? 4 : r.nextFloat() * 120 - 60;
                flags[i] = (byte) r.nextInt(4);
                plan[i] = -1;
            }
            VpJar.field(scene, "meshCount").setInt(s, n);
            VpJar.field(scene, "meshes").set(s, meshes);
            VpJar.field(scene, "meshOffsets").set(s, at);
            VpJar.field(scene, "meshFlags").set(s, flags);
            VpJar.field(scene, "meshPlan").set(s, plan);
            try { VpJar.method(draws, "draw", scene, program, byte.class, int.class, boolean.class, boolean.class).invoke(null, s, null, (byte) 1, 2, false, false); assert false : "there is no OpenGL here"; }
            catch (java.lang.reflect.InvocationTargetException e) { }
            var commands = ((java.nio.IntBuffer) VpJar.field(l.load("viewpoint/render/MeshArena"), "commands").get(null)).duplicate().flip();
            int[] written = new int[commands.remaining()];
            commands.get(written);
            int segments = VpJar.field(draws, "segmentCount").getInt(null);
            seen[k] = new Object[] {written, segments, VpJar.field(draws, "segmentFirst").get(null), VpJar.field(draws, "segmentLength").get(null)};
        }
        assert ((int[]) seen[0][0]).length > 1000 && (int) seen[0][1] == 9 : seen[0][1];
        assert java.util.Arrays.deepEquals(seen[0], seen[1]);
    }
}
