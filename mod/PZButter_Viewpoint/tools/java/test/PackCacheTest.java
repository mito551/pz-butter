import java.nio.file.Files;
import java.nio.file.Path;
import vp.perf.Gate;
import vp.perf.PackCache;
import viewpoint.packs.ModelPacks;
import viewpoint.packs.PackRoots;
import viewpoint.render.PackModels;

/** packCache against fake viewpoint.packs/render classes (no Viewpoint.jar on the test classpath). */
public class PackCacheTest {
    static int fails = 0;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("packcache");
        Path manifest = dir.resolve("package.properties");
        Files.writeString(manifest, "model = x\n");

        ModelPacks.Located located = new ModelPacks.Located(manifest.toFile(), dir);
        ModelPacks.Pack pack1 = new ModelPacks.Pack("ModA", "package.properties", "id1", "Name1", dir);
        ModelPacks.Pack pack2 = new ModelPacks.Pack("ModB", "package.properties", "id2", "Name2", dir);

        // store on the read exit, then a second load of the same pair skips the original
        PackCache.store("ModA", manifest.toFile(), pack1);
        check("stored", PackCache.size() == 1);

        check("second load skips original", PackCache.hit("ModA", located, false));
        check("root re-added", PackRoots.roots.size() == 1 && PackRoots.roots.get(0).equals(dir));
        check("pack re-added", ModelPacks.packs.size() == 1 && ModelPacks.packs.get(0) == pack1);
        check("legacy copied", !pack1.legacy);
        check("published", PackModels.publishes.size() == 1);

        check("legacy flag of the re-registration lands", PackCache.hit("ModA", located, true) && pack1.legacy);

        check("different name, same file -> miss", !PackCache.hit("ModB", located, false) && ModelPacks.packs.size() == 2);   // pack1 re-added twice by the two ModA loads
        PackCache.store("ModB", manifest.toFile(), pack2);
        check("same file, other name -> stored separately", PackCache.size() == 2);
        check("ModB hit re-adds ModB pack", PackCache.hit("ModB", located, true) && ModelPacks.packs.size() == 3 && ModelPacks.packs.get(2) == pack2 && pack2.legacy);

        // a missing manifest file cannot produce a canonical key: the original load keeps its error path
        ModelPacks.Located gone = new ModelPacks.Located(dir.resolve("gone.properties").toFile(), dir);
        check("missing file -> miss", !PackCache.hit("ModA", gone, false));

        // unregister forgets the pair, a later register loads fresh
        PackCache.forget("ModA");
        check("forget drops ModA", PackCache.size() == 1 && !PackCache.hit("ModA", located, false));

        // the A/B isolation knob
        System.setProperty("pzbutter.vp.cacheDiscTest", "false");
        check("explicit =false turns a default-on gate off", !new Gate("cacheDiscTest").on);
        System.setProperty("pzbutter.vp.cacheDiscTest2", "true");
        check("held with =true stays on", Gate.held("cacheDiscTest2").on);

        System.out.println(fails == 0 ? "PackCacheTest ok" : "PackCacheTest FAILED " + fails);
        if (fails > 0) System.exit(1);
    }
}
