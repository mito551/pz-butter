package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

/** The floorBc compute shader compiles (checked where glslangValidator is installed). Run with -ea. */
final class VpFloorBcShaderTest {
    private VpFloorBcShaderTest() {}

    static void run() throws Exception {
        Path f = Files.createTempFile("floorbc", ".comp");
        try {
            Files.writeString(f, VpFloorBc.SOURCE);
            Process p;
            try { p = new ProcessBuilder("glslangValidator", f.toString()).redirectErrorStream(true).start(); }
            catch (java.io.IOException none) { return; }
            String out = new String(p.getInputStream().readAllBytes());
            assert p.waitFor() == 0 : out;
        } finally { Files.delete(f); }
    }
}
