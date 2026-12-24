package pzbutter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** R.enabled() answers its contract for every on/off combination of its own key and its alsoBy keys (Arch Task 10: no hand mirror). */
final class RewritesEnabledTest {
    private RewritesEnabledTest() {}

    /**
     * The contract of R.enabled(): GameServer's rewrites follow their own key, read raw; fileInflight follows
     * bootPump or a resolved inflight number; every other rewrite follows its own key or any of its alsoBy keys.
     */
    static boolean expected(Rewrites.R r) {
        if (r.cls().equals(LuaPrecompile.GS)) return Settings.enabled && Settings.bool(Settings.raw(r.key()), false);
        if (LuajitCoord.skips(r.cls())) return false;
        if (r.key().equals("fileInflight"))
            return Settings.enabled && (Settings.flag("bootPump") || FileKnobs.resolveInflight(Settings.num("fileInflight"), Runtime.getRuntime().availableProcessors()) > 0);
        if (Settings.flag(r.key())) return true;
        for (String k : r.alsoBy()) if (Settings.flag(k) || Keys.BY_NAME.get(k).type() == Keys.Type.NUM && Settings.num(k) > 0) return true;
        return r.key().length() > 0 && Keys.BY_NAME.get(r.key()).type() == Keys.Type.NUM && Settings.num(r.key()) > 0;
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
            assert Keys.BY_NAME.containsKey(r.key()) : "unknown key " + r.key();
            for (String k : r.alsoBy()) assert Keys.BY_NAME.containsKey(k) : r.key() + " alsoBy unknown key " + k;
            Set<String> ks = new LinkedHashSet<>();
            ks.add(r.key());
            ks.addAll(r.alsoBy());
            if (r.cls().equals(LuaPrecompile.GS)) ks.add("luaPrecompile");
            List<String> l = new ArrayList<>(ks);
            assert l.size() <= 5 : r.key();
            for (boolean enabled : new boolean[] {true, false})
                for (int bits = 0; bits < 1 << l.size(); bits++) {
                    StringBuilder p = new StringBuilder("enabled=" + enabled + "\n");
                    for (int i = 0; i < l.size(); i++) p.append(l.get(i)).append('=').append((bits >> i & 1) != 0 ? onValue(l.get(i)) : offValue(l.get(i))).append('\n');
                    SelfTest.load(p.toString());
                    assert r.enabled() == expected(r) : r.key() + " " + r.cls() + " " + p;
                    compared++;
                }
        }
        // the class-conflict report names the alsoBy keys too (fastRejoin on GameLoadingState, fogPass on a game class that pops)
        for (Rewrites.R r : Rewrites.ALL) {
            if (r.alsoBy().isEmpty() || r.key().equals("hordeOpen")) continue;
            var hit = ModCompat.rewriteConflicts(Rewrites.ALL, List.of(new ModCompat.Target(r.cls().replace('/', '.'), "m", true, "Other.jar", "replace", "")));
            assert hit.size() == 1 && r.alsoBy().stream().allMatch(k -> hit.get(0)[3].contains(k)) : r.key() + " " + hit.stream().map(java.util.Arrays::toString).toList();
        }
        // these can be loaded before hordeOpen can open them: a private read there is an IllegalAccessError that ends that part of the crowd engine
        for (String c : new String[] {"zombie/GameWindow", "zombie/core/textures/SmartTexture"})
            assert !pzbutter.horde.HordeOpen.plan().containsKey(c) : "horde code uses a non-public member of " + c;
        SelfTest.load("enabled=true\nrenderChunkTopUp=3\n");
        assert Rewrites.on("renderChunkTopUp") && !Rewrites.on("propIdCache");   // a flag that is off by default (cutawayFast is on by default since defaultsRev 3)
        SelfTest.load("enabled=true\n");
        System.out.println("[RewritesEnabledTest] ok, " + compared + " combinations");
    }
}
