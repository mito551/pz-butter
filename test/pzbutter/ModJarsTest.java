package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Plan 38c M2: which mod jars go on the launcher class path, in which order, and what the start-up recheck leaves out. */
final class ModJarsTest {
    private ModJarsTest() {}

    static void run() throws Exception {
        Path dir = Files.createTempDirectory("modjars");
        Path a = Files.writeString(dir.resolve("a.jar"), "A"), b = Files.writeString(dir.resolve("b.jar"), "B"),
             c = Files.writeString(dir.resolve("c.jar"), "C"), d = Files.writeString(dir.resolve("d.jar"), "D");
        List<ModJars.State> states = List.of(
            new ModJars.State("modB", b, "hb", true, false),
            new ModJars.State("modA", a, "ha", true, false),
            new ModJars.State("pre", c, "hc", true, true),        // a preload mod: appended first, at premain
            new ModJars.State("refused", d, "hd", false, false),  // refused: never listed
            new ModJars.State("asked", d, "hd", null, false));    // undecided: never listed
        List<ModJars.Entry> es = ModJars.ordered(states, List.of("modA", "pre", "modB"), ModJars::sha256);
        List<String> ids = new ArrayList<>();
        for (ModJars.Entry e : es) ids.add(e.id());
        assert ids.equals(List.of("pre", "modA", "modB")) : ids;   // preload first, then the game's mod list order
        assert es.get(1).sha256().equals(ModJars.sha256(a)) && es.get(1).zbHash().equals("ha");

        Path f = ModJars.file(dir);
        ModJars.write(f, es);
        assert ModJars.read(f).equals(es) : "mods.txt round trip";

        List<String> dropped = new ArrayList<>();
        assert ModJars.recheck(es, Set.of("modA", "pre", "modB"), (id, h) -> true, ModJars::sha256, dropped).equals(es) && dropped.isEmpty();
        // a preload mod missing from the game's mod list is still run by ZombieBuddy
        assert ModJars.withPreload(Set.of("modA"), states).equals(Set.of("modA", "pre")) : ModJars.withPreload(Set.of("modA"), states);
        assert ModJars.withPreload(null, states) == null;
        // a disabled mod, a changed jar, a revoked approval: each is left out and named
        Files.writeString(b, "B2");
        List<ModJars.Entry> ok = ModJars.recheck(es, Set.of("modA", "modB"), (id, h) -> !id.equals("modA"), ModJars::sha256, dropped);
        assert ok.isEmpty() : ok;
        assert dropped.size() == 3 && dropped.get(0).startsWith("pre") && dropped.get(0).endsWith("mod not active")
            && dropped.get(1).startsWith("modA") && dropped.get(1).endsWith("not approved in ZombieBuddy")
            && dropped.get(2).startsWith("modB") && dropped.get(2).endsWith("jar changed or missing") : dropped;
        dropped.clear();
        Files.delete(a);
        assert ModJars.recheck(es, Set.of("modA"), (id, h) -> true, ModJars::sha256, dropped).isEmpty()
            && dropped.stream().anyMatch(x -> x.startsWith("modA") && x.endsWith("jar changed or missing")) : dropped;   // a deleted jar
        // an unreadable mod set keeps nothing
        dropped.clear();
        assert ModJars.recheck(es, null, (id, h) -> true, ModJars::sha256, dropped).isEmpty() && dropped.size() == 3;

        assert ModJars.appendTo("w.jar:game.jar", List.of(c, b), ":").equals("w.jar:game.jar:" + c + ":" + b);   // after the game
        assert ModJars.read(dir.resolve("absent.txt")).isEmpty();
        // R-310 native: a signed mod's jar has no stored decision (the store holds other hashes of the id): approved; only a stored "no" for this jar is not
        var ap = ZbAccess.approvalFrom(Set.of("noMod\th1"));
        assert ap.test("signedMod", "any") && ap.test("noMod", "h2") && !ap.test("noMod", "h1");
        System.out.println("[ModJarsTest] ok");
    }
}
