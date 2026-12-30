import java.nio.file.Files;
import java.nio.file.Path;
import ws.perf.Gate;

/** Plan 38 T20: a held add-on unit is on with its JVM property or with +<prefix>.<name> in PZButter.properties' overrides line. */
public final class KitGateTest {
    public static void main(String[] a) throws Exception {
        Path dir = Files.createTempDirectory("kitgate");
        Path f = dir.resolve("PZButter.properties");
        Files.writeString(f, "enabled=true\noverrides=+ws.coverCache -ws.other +cutawayFast x=1\n");
        var on = Gate.Overrides.read(f.toFile());
        if (!on.contains("ws.coverCache") || on.contains("ws.other") || !on.contains("cutawayFast")) throw new AssertionError(on);
        if (!Gate.Overrides.read(dir.resolve("absent").toFile()).isEmpty()) throw new AssertionError("no file: nothing on");
        System.setProperty("pzbutter.folder", dir.toString());   // PZ Butter names the game's folder when it is not ~/Zomboid
        Gate.Overrides.resetForTest();
        if (!Gate.heldOn("ws", "coverCache") || Gate.heldOn("ws", "other")) throw new AssertionError("switches from the folder PZ Butter names");
        System.setProperty("pzbutter.ws.viaProperty", "true");
        if (!Gate.heldOn("ws", "viaProperty")) throw new AssertionError("the JVM property still works");
        System.out.println("KitGateTest ok");
    }
}
