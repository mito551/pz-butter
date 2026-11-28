package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** K12 playerLosParallel: the answer table, the worker split, the failure path and the updateLOS rewrite. */
final class PlayerLosTest {
    private PlayerLosTest() {}

    static void run() throws Exception {
        tableAnswers();
        failureLeavesStock();
        rewriteShape();
        System.out.println("PlayerLosTest ok");
    }

    /** A fake lighting: object i is 'known' unless i % 5 == 0; could = i % 2, can = i % 3 == 0. */
    static final class Fake implements PlayerLos.Peek {
        int throwAt = -1;
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        @Override public int peek(Object sq, int pi) {
            if (throwAt >= 0 && calls.incrementAndGet() == throwAt) throw new IllegalStateException("boom");
            int i = (Integer) ((Object[]) sq)[0];
            return i % 5 == 0 ? 0 : PlayerLos.KNOWN | (i % 2 == 1 ? PlayerLos.COULD : 0) | (i % 3 == 0 ? PlayerLos.CAN : 0);
        }
    }

    static Object[] squares(int n) {
        Object[] c = new Object[n];
        for (int i = 0; i < n; i++) c[i] = new Object[] {i};
        return c;
    }

    static void tableAnswers() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        try {
            for (int n : new int[] {1, 7, 64, 65, 1000}) {
                Object[] c = squares(n), keep = c.clone();
                PlayerLos.run(new Fake(), 2, c, n);
                for (int i = 0; i < n; i++) {
                    int a = PlayerLos.answer(keep[i], 2);
                    if (i % 5 == 0) { assert a == 0 : "unknown stays unanswered: " + i; continue; }
                    int want = PlayerLos.KNOWN | (i % 2 == 1 ? PlayerLos.COULD : 0) | (i % 3 == 0 ? PlayerLos.CAN : 0);
                    assert a == want : n + " " + i + " " + a;
                }
                assert PlayerLos.answer(keep[0], 3) == 0 : "another player's pass has no answer";
                assert PlayerLos.answer(new Object[] {1}, 2) == 0 : "a square that was not asked";
                PlayerLos.finish();
                assert PlayerLos.answer(keep[1 % n == 0 ? 0 : 1], 2) == 0 : "no answers after the pass";
            }
            // the same square many times (many zombies on one square) is asked and stored once per entry, answered the same
            Object sq = new Object[] {3};
            Object[] c = {sq, sq, sq, sq};
            PlayerLos.run(new Fake(), 0, c, 4);
            assert PlayerLos.answer(sq, 0) == (PlayerLos.KNOWN | PlayerLos.COULD | PlayerLos.CAN);
            PlayerLos.finish();
        } finally { FrameBatch.stopForTest(); LuaGate.resetForTest(); }
    }

    /** A peek that throws reaches the caller (prepare latches nothing but runs stock); no table is left active. */
    static void failureLeavesStock() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        try {
            Fake f = new Fake();
            f.throwAt = 3;
            Object[] c = squares(200);
            boolean threw = false;
            try { PlayerLos.run(f, 1, c, 200); } catch (RuntimeException e) { threw = true; }
            assert threw : "the task's throw is rethrown";
            PlayerLos.finish();
            assert PlayerLos.answer(c[1], 1) == 0 : "nothing active after a failed pass";
        } finally { FrameBatch.stopForTest(); LuaGate.resetForTest(); }
    }

    /** The rewrite swaps exactly the three lighting calls of updateLOS and leaves the class verifying. */
    static void rewriteShape() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] in = FastTest.bytes("zombie/characters/IsoPlayer.class");
        byte[] out = ZombieRewrites.losPeek(in, cl);
        assert out != null && ZombieMemoTest.verified(out) : "rewritten and verifies";
        int could = 0, can = 0, stockLeft = 0;
        for (var m : ClassFile.of().parse(out).methods()) {
            if (!m.methodName().equalsString("updateLOS") || !m.methodType().equalsString("()V")) continue;
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i)) continue;
                if (i.owner().asInternalName().equals("pzbutter/PlayerLos")) { if (i.name().equalsString("couldSee")) could++; else if (i.name().equalsString("canSee")) can++; }
                if (i.owner().asInternalName().equals("zombie/iso/IsoGridSquare") && (i.name().equalsString("isCouldSee") || i.name().equalsString("isCanSee") || i.name().equalsString("getCanSee"))) stockLeft++;
            }
        }
        assert could == 1 && can == 2 && stockLeft == 0 : could + " " + can + " " + stockLeft;
        assert ZombieRewrites.losPeek(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null : "only IsoPlayer";
        assert ZombieRewrites.losPeek(out, cl) == null : "a rewritten class has nothing left to rewrite";
    }
}
