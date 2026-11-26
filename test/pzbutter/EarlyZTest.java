package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

/** puddleEarlyZ / fogEarlyZ: the source filter on the game's own shader text, and the ShaderUnit.compile hook. */
final class EarlyZTest {
    private EarlyZTest() {}

    static void run() throws Exception {
        stems();
        vertPatchShape();
        fragPatchShape();
        refusesOtherShapes();
        compileHookVerifies();
        gameShaders();
    }

    static void stems() {
        assert EarlyZ.stem("media/shaders/puddles_hq.vert").equals("puddles_hq") && EarlyZ.stem("fog.frag").equals("fog");
        assert EarlyZ.stem("C:\\pz\\media\\shaders\\puddles_common.frag.glsl").equals("puddles_common");
        assert EarlyZ.guardFor("puddles_mq") == EarlyZ.puddleGuard && EarlyZ.guardFor("fog") == EarlyZ.fogGuard;
        assert EarlyZ.guardFor("fogCircle") == null && EarlyZ.guardFor("water") == null : "only the two programs";
    }

    static void vertPatchShape() {
        String v = "out float vDepth;\nvoid main(void) {\n  gl_Position = M * vec4(a, 0, 1);\n  vDepth = aDepth;\n}\n";
        String out = EarlyZ.patchVert(v);
        assert out != null && out.contains("gl_Position.z = (gl_DepthRange.diff == 0.0 ? 0.0 : (clamp(aDepth,") : out;
        assert out.indexOf("gl_Position.z") > out.indexOf("vDepth = aDepth;") : "after the depth is known";
    }

    static void fragPatchShape() {
        String f = "in float vDepth;\nvoid main() {\n if (x) { gl_FragDepth = vDepth; return; }\n gl_FragDepth = vDepth;\n gl_FragColor = c;\n}\n";
        String out = EarlyZ.patchFrag(f);
        assert out != null && !out.contains("gl_FragDepth") : out;
    }

    static void refusesOtherShapes() {
        assert EarlyZ.patchVert("void main(){ vDepth = a; gl_Position = p; }") == null : "gl_Position after the depth";
        assert EarlyZ.patchVert("void main(){ gl_Position = p; vDepth = a; vDepth = b; }") == null : "two depth writes";
        assert EarlyZ.patchVert("void main(){ gl_Position = p; }") == null : "no depth";
        assert EarlyZ.patchFrag("void main(){ gl_FragDepth = vDepth; gl_FragDepth = 0.5; }") == null : "another depth write stays: untouched";
        assert EarlyZ.patchFrag("void main(){ gl_FragColor = c; }") == null;
    }

    static void compileHookVerifies() {
        byte[] orig = FastTest.bytes(EarlyZ.UNIT + ".class");
        byte[] tr = EarlyZ.compileHook(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr) : "hook fails or does not verify";
        var m = java.lang.classfile.ClassFile.of().parse(tr);
        long n = m.methods().stream().filter(x -> x.methodName().equalsString("compile")).flatMap(x -> x.code().get().elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("source")
                && i.owner().asInternalName().equals("pzbutter/EarlyZ")).count();
        assert n == 1 : n;
        assert EarlyZ.compileHook(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** The game's shader files have the shape the filter expects (a game update that changes them leaves the shaders stock). */
    static void gameShaders() throws Exception {
        String g = System.getProperty("pz.game");
        Path dir = g == null ? null : Path.of(g, "media", "shaders");
        if (dir == null || !Files.isDirectory(dir)) { System.out.println("earlyZ: game shaders not found, skipped"); return; }
        for (String v : new String[] {"puddles_common.vert.glsl", "fog.vert"})
            assert EarlyZ.patchVert(Files.readString(dir.resolve(v))) != null : "vertex shape changed: " + v;
        for (String f : new String[] {"puddles_common.frag.glsl", "fog.frag"})
            assert EarlyZ.patchFrag(Files.readString(dir.resolve(f))) != null : "fragment shape changed: " + f;
    }
}
