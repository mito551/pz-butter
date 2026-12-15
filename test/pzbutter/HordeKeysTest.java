package pzbutter;

/** horde keys: Full defaults (master and the five modules on, RAW bits off), alias resolution, one template line per key. */
public final class HordeKeysTest {
    static void run() throws Exception {
        try { runAll(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void runAll() throws Exception {
        defaults();
        masterSwitch();
        aliasResolution();
        templateLines();
        rewriteEntries();
    }

    /** The horde rewrite entries are keyed on real settings keys; the field add declares itself. */
    private static void rewriteEntries() {
        boolean field = false, ecs = false;
        for (Rewrites.R r : Rewrites.forClass("zombie/characters/IsoZombie")) {
            if (r.key().equals("hordeZState")) { field = true; assert r.addsFields() : "hordeZState declares addsFields"; }
        }
        for (Rewrites.R r : Rewrites.forClass("zombie/iso/IsoMovingObject")) if (r.key().equals("hordeSched")) ecs = true;
        assert field : "hordeZState registered";
        assert ecs : "the separate() ecs swap registered";
    }

    private static void load(String props) throws java.io.IOException { Settings.load(SelfTest.write(props)); }

    private static void defaults() throws java.io.IOException {
        load("enabled=true\ndefaultsRev=2\n");
        assert !Settings.flag("horde") : "master off by default until the in-game check on 42.23";
        load("enabled=true\ndefaultsRev=2\nhorde=true\n");
        for (String m : new String[]{"hordeSched", "hordeAnim", "hordeRender", "hordePerf", "hordeTune"})
            assert Settings.flag(m) : m + " on by default";
        for (String r : new String[]{"hordeNear", "hordeFar", "hordeGibs", "hordeMdl", "hordeHzLow"})
            assert !Settings.flag(r) : r + " RAW bit off by default";
    }

    private static void masterSwitch() throws java.io.IOException {
        load("enabled=true\ndefaultsRev=2\nhorde=false\nhordeSched=true\nzombieAnimDistantSkip=true\n");
        for (String m : new String[]{"hordeSched", "hordeAnim"})
            assert !Settings.hordeArmed(m) : "master off: " + m + " unarmed";
    }

    private static void aliasResolution() throws java.io.IOException {
        load("enabled=true\ndefaultsRev=2\nhorde=true\nentityUpdatePipeline=false\nhordeSched=true\n");
        assert Settings.hordeArmed("hordeSched") : "an explicit module key wins over an explicit old key";
        load("enabled=true\ndefaultsRev=2\nhorde=true\nzombieAnimDistantSkip=true\n");
        assert Settings.hordeArmed("hordeAnim") : "an explicitly set old key arms the module";
        load("enabled=true\ndefaultsRev=2\nhorde=true\nentityUpdateParallel=false\n");
        assert !Settings.hordeArmed("hordeSched") : "an explicitly set old key false keeps the module off";
        load("enabled=true\ndefaultsRev=2\nhorde=true\n");
        assert Settings.hordeArmed("hordeSched") : "no explicit module key: the module default (on under the master)";
        load("enabled=true\ndefaultsRev=2\n");
        assert !Settings.hordeArmed("hordeSched") : "master off by default: nothing armed";
    }

    private static void templateLines() {
        String t = Keys.template();
        for (String k : new String[]{"horde", "hordeSched", "hordeAnim", "hordeRender", "hordePerf", "hordeTune",
                "hordePanels", "hordeCars", "hordeMask", "hordeTab", "hordeBlood", "hordeDolls", "hordeMips",
                "hordeBeasts", "hordeEarly", "hordeAtlas", "hordeNear", "hordeFar", "hordeGibs", "hordeMdl",
                "hordeHzLow"})
            assert occurrences(t, k) == 1 : k + " in the template exactly once, found " + occurrences(t, k);
    }

    private static int occurrences(String s, String k) {
        int n = 0, i = 0;
        while ((i = s.indexOf(k + "=", i)) >= 0) { n++; i += k.length(); }
        return n;
    }
}
