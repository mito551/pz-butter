package pzbutter;

/** VpGlProgramFast: a sampler's unit is only sent when it changed; the program is made current every time. */
public final class VpGlProgramFastTest {
    public static void run() throws Exception {
        if (VpJar.missing("VpGlProgramFastTest")) return;
        try (var l = new VpJar.Loader().with(VpGlProgramFast.CLS, VpGlProgramFast::rewrite)) {
            byte[] was = l.bytes(VpGlProgramFast.CLS), is = l.own.get(VpGlProgramFast.CLS);
            assert VpJar.calls(is, "sampler", "org/lwjgl/opengl/GL20", "glUseProgram") == 1 && VpJar.calls(is, "sampler", "org/lwjgl/opengl/GL20", "glUniform1i") == 0;
            assert VpJar.calls(is, "sampler", "viewpoint/platform/Uniforms", "setInt") == 1 && VpJar.calls(is, "sampler", VpGlProgramFast.CLS, "location") == 1 && VpJar.calls(is, "sampler", "java/util/LinkedHashMap", "put") == 1;
            assert VpJar.calls(is, "adopt", "org/lwjgl/opengl/GL20", "glUniform1i") == VpJar.calls(was, "adopt", "org/lwjgl/opengl/GL20", "glUniform1i") && VpJar.calls(is, "adopt", "viewpoint/platform/Uniforms", "clear") == 1 : "a new program forgets what was sent";
            assert VpGlProgramFast.rewrite(is, l) == null : "already rewritten";
        }
        System.out.println("VpGlProgramFastTest ok");
    }
}
