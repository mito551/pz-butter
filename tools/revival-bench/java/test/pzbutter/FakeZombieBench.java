package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import pzbutter.fakes.FakeTable;
import se.krka.kahlua.vm.KahluaTable;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoMovingObject;
import zombie.network.GameServer;

/**
 * Offline evaluator for pzbutter.RevivalZombies.update: runs the REAL RevivalZombies.class (compiled against the
 * game jar) with fake zombie.* classes shadowing the real ones on the classpath.
 * Mode 1: equivalence checks (assertions). Mode 2: weighted-scenario bench, clock-seeded shuffle.
 */
public final class FakeZombieBench {
    private FakeZombieBench() {}

    private static final int N = 4000;
    private static final int PASSES = 7;

    // scenario weights: rough mix of real zombie states (S6 roam: mostly clear/keep decisions)
    private static final String[] SCEN = {
        "noTarget", "noTarget", // 20 %
        "keepNull", "keepNull", "keepNull", // 30 %
        "keepFalse", // 10 %
        "clearTrue", "clearTrue", // 15 %
        "clearString", // 5 %
        "clearZombie", "clearZombie", // 20 %
    };

    public static void main(String[] a) {
        check();
        bench();
    }

    private static void check() {
        KahluaTable tNull = FakeTable.empty();
        KahluaTable tFalse = FakeTable.flag(Boolean.FALSE);
        KahluaTable tTrue = FakeTable.flag(Boolean.TRUE);
        KahluaTable tStr = FakeTable.flag("x");

        // keep: player target, flag null / FALSE → target untouched, no clear calls
        IsoZombie k1 = new IsoZombie();
        k1.setTarget(new IsoPlayer(tNull));
        RevivalZombies.update(k1);
        assert k1.target != null : "flag null must keep target";
        IsoZombie k2 = new IsoZombie();
        k2.setTarget(new IsoPlayer(tFalse));
        RevivalZombies.update(k2);
        assert k2.target != null : "flag FALSE must keep target";

        // clear: TRUE flag, string flag, non-player target, no target
        // pre-set eatBody to a nonnull dummy so the asserts prove setEatBodyTarget(null, true) RAN
        IsoZombie c1 = new IsoZombie();
        c1.setTarget(new IsoPlayer(tTrue));
        c1.eatBody = new IsoZombie();
        RevivalZombies.update(c1);
        assert c1.target == null && c1.eatBody == null && c1.eatBodyFull : "flag TRUE must clear (both calls)";
        IsoZombie c2 = new IsoZombie();
        c2.setTarget(new IsoPlayer(tStr));
        c2.eatBody = new IsoZombie();
        RevivalZombies.update(c2);
        assert c2.target == null && c2.eatBody == null && c2.eatBodyFull : "flag \"x\" must clear (Lua truthiness, both calls)";
        IsoZombie c3 = new IsoZombie();
        c3.setTarget(new IsoZombie());
        RevivalZombies.update(c3);
        assert c3.target == null : "zombie target must clear";
        IsoZombie c4 = new IsoZombie();
        c4.eatBody = new IsoZombie();
        RevivalZombies.update(c4);
        assert c4.target == null && c4.eatBody == null && c4.eatBodyFull : "no target still runs the clear calls";

        // server-side early return: nothing happens
        IsoZombie s1 = new IsoZombie();
        s1.setTarget(new IsoPlayer(tTrue));
        GameServer.server = true;
        RevivalZombies.update(s1);
        GameServer.server = false;
        assert s1.target != null : "GameServer.server must early-return";

        // non-zombie argument ignored; broken stays false through everything
        RevivalZombies.update(new Object());
        RevivalZombies.update(null);
        assert !RevivalZombies.broken() : "no fake scenario may set broken";

        System.out.println("equivalence ok");
    }

    private static void bench() {
        long seed = System.currentTimeMillis();
        Random rnd = new Random(seed);
        List<IsoZombie> zs = new ArrayList<>(N);
        List<KahluaTable> tables = new ArrayList<>(N);
        long[] med = new long[PASSES];
        for (int p = 0; p < 3; p++) runPass(rnd, zs, tables, false); // warm-up, untimed
        for (int p = 0; p < PASSES; p++) med[p] = runPass(rnd, zs, tables, true);
        java.util.Arrays.sort(med);
        double per = med[PASSES / 2] / (double) N;
        System.out.printf("bench seed=%d ns/update: med=%.1f min=%.1f max=%.1f (N=%d, %d passes)%n",
                seed, per, med[0] / (double) N, med[PASSES - 1] / (double) N, N, PASSES);
    }

    private static long runPass(Random rnd, List<IsoZombie> zs, List<KahluaTable> tables, boolean time) {
            zs.clear();
            tables.clear();
            for (int i = 0; i < N; i++) zs.add(new IsoZombie());
            String[] scen = SCEN.clone();
            // Fisher-Yates with the clock seed (printed so runs are reproducible)
            for (int i = scen.length - 1; i > 0; i--) {
                int j = rnd.nextInt(i + 1);
                String t = scen[i]; scen[i] = scen[j]; scen[j] = t;
            }
            // fresh state per pass: assign scenario + targets before timing
            for (int i = 0; i < N; i++) {
                String s = scen[i % scen.length];
                switch (s) {
                    case "keepNull" -> { tables.add(FakeTable.empty()); zs.get(i).setTarget(new IsoPlayer(tables.get(tables.size() - 1))); }
                    case "keepFalse" -> { tables.add(FakeTable.flag(Boolean.FALSE)); zs.get(i).setTarget(new IsoPlayer(tables.get(tables.size() - 1))); }
                    case "clearTrue" -> { tables.add(FakeTable.flag(Boolean.TRUE)); zs.get(i).setTarget(new IsoPlayer(tables.get(tables.size() - 1))); }
                    case "clearString" -> { tables.add(FakeTable.flag("x")); zs.get(i).setTarget(new IsoPlayer(tables.get(tables.size() - 1))); }
                    case "clearZombie" -> zs.get(i).setTarget(new IsoZombie());
                    default -> zs.get(i).setTarget(null);
                }
            }
            long t0 = System.nanoTime();
            for (IsoZombie z : zs) RevivalZombies.update(z);
            if (!time) return 0;
            return System.nanoTime() - t0;
        }
}
