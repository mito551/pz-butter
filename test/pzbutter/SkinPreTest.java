package pzbutter;

/** K11 skinTransformsPrecompute: the per-player loop, its cap and its failure path (the matrices are the game's own getSkinTransforms). */
final class SkinPreTest {
    private SkinPreTest() {}

    static final class Fake implements SkinPre.Pool {
        final java.util.List<Object> computed = new java.util.ArrayList<>();
        int avail, throwAt = -1;
        @Override public int sets(Object player, Object[] into) {
            for (int i = 0; i < Math.min(avail, into.length + 4); i++) if (i < into.length) into[i] = "sd" + i;
            return avail;   // a pool longer than the array: the caller must clamp
        }
        @Override public void compute(Object player, Object sd) {
            if (throwAt >= 0 && computed.size() == throwAt) throw new IllegalStateException("boom");
            computed.add(sd);
        }
    }

    private record Node(Object transforms, Node next) {}

    /** C-197: the set stamped with a palette is the one that owns the returned array, not the one listed first. */
    static void owner() {
        Object a = new Object(), b = new Object(), c = new Object();
        Node n3 = new Node(c, null), n2 = new Node(b, n3), n1 = new Node(a, n2);
        assert SkinPre.owner(n1, Node::next, Node::transforms, b) == n2 : "the second node owns b";
        assert SkinPre.owner(n1, Node::next, Node::transforms, c) == n3 : "the third node owns c";
        assert SkinPre.owner(n1, Node::next, Node::transforms, new Object()) == null : "an unknown array has no owner";
        assert SkinPre.owner((Node) null, Node::next, Node::transforms, a) == null : "an empty list has no owner";
    }

    static void run() {
        owner();
        boolean on = SkinPre.guard.on;
        SkinPre.Pool was = SkinPre.pool;
        try {
            Fake f = new Fake();
            SkinPre.pool = f;
            SkinPre.guard.on = false;
            f.avail = 3;
            SkinPre.after("p");
            assert f.computed.isEmpty() : "off: nothing computed";
            SkinPre.guard.on = true;
            SkinPre.after("p");
            assert f.computed.equals(java.util.List.of("sd0", "sd1", "sd2")) : f.computed;
            f.computed.clear();
            f.avail = 40;
            SkinPre.after("p");
            assert f.computed.size() == SkinPre.MAX && f.computed.get(15).equals("sd15") : "at most 16 sets: " + f.computed.size();
            f.computed.clear();
            f.avail = 5; f.throwAt = 2;
            SkinPre.after("p");
            assert f.computed.size() == 2 : "a throw ends that player's loop and is swallowed";
            for (int i = 0; i < 5; i++) { f.computed.clear(); SkinPre.after("p"); }
            assert !SkinPre.guard.on : "five failures switch the key off";
            f.throwAt = -1;
            f.computed.clear();
            SkinPre.after("p");
            assert f.computed.isEmpty();
        } finally { SkinPre.guard.on = on; SkinPre.guard.rearm(); SkinPre.pool = was; }
        System.out.println("SkinPreTest ok");
    }
}
