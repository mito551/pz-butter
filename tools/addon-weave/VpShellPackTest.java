package pzbutter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class VpShellPackTest {
    public static void main(String[] args) {
        float[] v = {1.5f, -2.25f, 100.75f, 0, 0, 0.25f, 0.5f, 0.75f, 1.0f, 0, 0, 0, 3.5f, Float.intBitsToFloat(0x1234_5678)};
        ByteBuffer b = ByteBuffer.allocate(VpShellPack.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        VpShellPack.pack(v, 0, b);
        float[] back = new float[VpShellPack.SRC_FLOATS];
        VpShellPack.unpack(b.flip(), back, 0);
        VpT.near(back[0], 1.5, 1 / 256.0, "position at 1/256");
        VpT.near(back[2], 100.75, 1 / 256.0, "large coordinate");
        VpT.check(Float.floatToRawIntBits(back[13]) == 0x1234_5678, "float 13 raw bits kept");
        VpT.near(back[12], 3.5, 1e-3, "half float 12");
        VpT.near(back[5], 0.25, 1 / 65535.0, "unorm16 colour");
        float[] far = v.clone();
        far[0] = 1000f;
        far[1] = -1000f;
        VpShellPack.pack(far, 0, b.clear());
        VpShellPack.unpack(b.flip(), back, 0);
        VpT.near(back[0], 127.99, 1 / 256.0, "clamped at +127.99");
        VpT.near(back[1], -127.99, 1 / 256.0, "and -127.99");
        VpT.check(VpShellPack.patchVert("void main(){}") == null, "unknown shader text: no patch");
        VpT.check(VpShellPack.patchVert(stockVert()) != null && VpShellPack.patchVertexGlsl(stockVertexGlsl()) != null, "patches apply to the 0.1.7 text");
        VpT.check(VpShellPack.cacheKey(1) != 1, "formats never share a cache key");
        String once = VpShellPack.patchVert(stockVert());
        VpT.check(VpShellPack.patchVert(once).equals(once), "patch is idempotent");
        // Task 12: session latch
        VpShellPack.gate.on = true;
        VpShellPack.resetLatch();
        VpShellPack.noteVert("far_shell.vert", stockVert());
        VpT.check(!VpShellPack.active(), "one patch alone never latches on");
        VpShellPack.resetLatch();
        VpShellPack.noteIris("iris/far_shell_vertex.glsl", stockVertexGlsl());
        VpT.check(!VpShellPack.active(), "the other patch alone never latches on");
        VpShellPack.resetLatch();
        VpShellPack.noteVert("far_shell.vert", stockVert());
        VpShellPack.noteIris("iris/far_shell_vertex.glsl", stockVertexGlsl());
        VpT.check(VpShellPack.active(), "both patches latch on");
        VpShellPack.resetLatch();
        VpShellPack.latchIfShell();
        VpT.check(!VpShellPack.active(), "upload before both seen latches off");
        System.out.println("ShellPackTest ok");
    }

    static final String ATTRS = """
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec2 aUv;
        layout(location = 2) in vec4 aRect;
        layout(location = 3) in vec3 aNormal;
        layout(location = 4) in float aFill;
        layout(location = 5) in int aFlags;
        layout(location = 6) in int aDraw;
        """;

    /** Minimal stand-in for the 0.1.7 far_shell.vert (attribute block + anchor + consumers). */
    static String stockVert() {
        return "#version 330\n" + ATTRS +
            "void main() {\n" +
            "    vUv = aUv;\n" +
            "    vLocal = vec3(-aPos.x, aPos.y, -aPos.z);\n" +
            "    vPos = aPos + origin.xyz;\n" +
            "    gl_Position = uViewProjection * vec4(vPos, 1.0);\n" +
            "}\n";
    }

    /** Minimal stand-in for the 0.1.7 iris far_shell_vertex.glsl. */
    static String stockVertexGlsl() {
        return "#version 330\n" + ATTRS +
            "void fetchFarShell() {\n" +
            "    vUv = aUv;\n" +
            "    vLocal = vec3(-aPos.x, aPos.y, -aPos.z);\n" +
            "}\n";
    }
}
