package pzbutter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Plan 38 Task 3: R.enabled() from ALSO_BY data answers as the hand-written switch did, for every on/off combination. */
final class RewritesEnabledTest {
    private RewritesEnabledTest() {}

    // the switch as it stood before Plan 38 T3 (num reads already in their one-argument form, T2)
    static boolean oldEnabled(Rewrites.R r) {
        String key = r.key();
        if (r.cls().equals(BootRewrites.GS)) return Settings.enabled && "true".equalsIgnoreCase(String.valueOf(Settings.raw("luaPrecompile")).trim());
        return switch (key) {
            case "lightingBudget" -> Settings.enabled && Settings.num("lightingBudget") > 0 || Settings.flag("lightInfoChunkGate");
            case "renderChunkTopUp", "lightingNewChunkBudget", "lightSwitchCheckMs" -> Settings.enabled && Settings.num(key) > 0;
            case "fileInflight" -> Settings.enabled && (Settings.flag("bootPump") || FileKnobs.resolveInflight(Settings.num("fileInflight"), Runtime.getRuntime().availableProcessors()) > 0);
            case "texCompress" -> Settings.flag("texCompress") || Settings.flag("texCompressDiskCache");
            case "hotsaveStaged" -> Settings.flag(key) || Settings.flag("hotsaveSlack");
            case "vehicleSmooth" -> Settings.enabled && (Settings.flag(key) || Settings.num("physicsStepHz") > 0) || Settings.flag("devPhysicsStepLog");
            case "handoffLinkDefer" -> Settings.flag(key) || Settings.flag("devRecalcDeferCheck");
            case "handoffPairMemo" -> Settings.flag(key) || Settings.flag("devPairMemoCheck");
            case "handoffBorderBits" -> Settings.flag(key) || Settings.flag("devBorderBitsCheck");
            case "separateEdgeBits" -> Settings.flag(key) || Settings.flag("devEdgeBitsCheck");
            case "zombieStatsFold" -> Settings.flag(key) || Settings.flag("entityUpdateParallel");
            case "noClickToStart" -> Settings.flag(key) || Settings.flag("fastRejoin");
            case "puddleEarlyZ" -> Settings.flag("puddleEarlyZ") || Settings.flag("fogEarlyZ");
            case "glCounters" -> Settings.flag(key) || Settings.flag("fogPass") || Settings.flag("rainTilesInstanced") || Settings.flag("bakeNoSyncState") || Settings.flag("texParamCache");
            default -> Settings.flag(key);
        };
    }

    static String onValue(String k) {
        return switch (Keys.BY_NAME.get(k).type()) {
            case NUM -> "5";
            case TEXT -> "on";
            default -> "true";
        };
    }

    static String offValue(String k) {
        return switch (Keys.BY_NAME.get(k).type()) {
            case NUM -> "0";
            case TEXT, MODE -> "off";
            default -> "false";
        };
    }

    static void run() {
        int compared = 0;
        for (Rewrites.R r : Rewrites.ALL) {
            Set<String> ks = new LinkedHashSet<>();
            ks.add(r.key());
            ks.addAll(r.alsoBy());
            if (r.cls().equals(BootRewrites.GS)) ks.add("luaPrecompile");
            List<String> l = new ArrayList<>(ks);
            assert l.size() <= 5 : r.key();
            for (boolean enabled : new boolean[] {true, false})
                for (int bits = 0; bits < 1 << l.size(); bits++) {
                    StringBuilder p = new StringBuilder("enabled=" + enabled + "\n");
                    for (int i = 0; i < l.size(); i++) p.append(l.get(i)).append('=').append((bits >> i & 1) != 0 ? onValue(l.get(i)) : offValue(l.get(i))).append('\n');
                    Settings.load(SelfTest.write(p.toString()));
                    assert r.enabled() == oldEnabled(r) : r.key() + " " + r.cls() + " " + p;
                    compared++;
                }
        }
        Settings.load(SelfTest.write("enabled=true\nrenderChunkTopUp=3\n"));
        assert Rewrites.on("renderChunkTopUp") && !Rewrites.on("propIdCache");   // a flag that is off by default (cutawayFast is on by default since defaultsRev 3)
        Settings.load(SelfTest.write("enabled=true\n"));
        System.out.println("[RewritesEnabledTest] ok, " + compared + " combinations");
    }
}
