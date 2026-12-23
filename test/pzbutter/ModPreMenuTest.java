package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** O8: the enabled mods of default.txt are found under the mod roots, with their common and newest 42 folders. */
final class ModPreMenuTest {
    private ModPreMenuTest() {}

    static void run() throws Exception {
        String list = "VERSION = 1,\n\nmods\n{\n    mod = \\ModA,\n    mod = Authentic Z - Current,\n}\n";
        assert ModReadAhead.enabledIds(list).equals(Set.of("ModA", "Authentic Z - Current")) : ModReadAhead.enabledIds(list);
        Path root = Files.createTempDirectory("pzbmods");
        Path a = root.resolve("mods/A");
        Files.createDirectories(a.resolve("common/media"));
        Files.createDirectories(a.resolve("42.13"));
        Files.createDirectories(a.resolve("42.20"));
        Files.writeString(a.resolve("42.20/mod.info"), "name=A\nid=ModA\n");
        Path b = root.resolve("mods/B/common");
        Files.createDirectories(b);
        Files.writeString(b.resolve("mod.info"), "id=ModB\n");
        Path txt = Files.writeString(root.resolve("default.txt"), list);
        List<File> got = ModReadAhead.modDirs(txt.toFile(), List.of(root.resolve("mods").toFile()));
        assert got.equals(List.of(a.resolve("common").toFile(), a.resolve("42.20").toFile())) : got;
        assert ModReadAhead.modDirs(root.resolve("none.txt").toFile(), List.of()).isEmpty();
    }
}
