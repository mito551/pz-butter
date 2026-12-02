package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import zombie.iso.IsoGridSquare;

/** Plan 32 roomSquareIndex: the list's answers equal an ArrayList's over random mutation, and the rewrite finds its one anchor. */
final class RoomSquaresTest {
    private RoomSquaresTest() {}

    static void run() throws Exception {
        roomSquareIndexDefaultsOff();
        containsMatchesScan();
        setMarksStale();
        serverOtherThreadFallsBack();
        sameSizeSwapSeen();
        belowThresholdNoHash();
        verifyMismatchFallsBack();
        cloneHasItsOwnIndex();
        rewriteAnchorsExact();
    }

    private static IsoGridSquare sq() throws Exception {
        return (IsoGridSquare) ModScanTest.unsafe().allocateInstance(IsoGridSquare.class);
    }

    private static List<IsoGridSquare> make(int n) throws Exception {
        List<IsoGridSquare> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add(sq());
        return l;
    }

    static void roomSquareIndexDefaultsOff() throws Exception {
        Settings.load(SelfTest.write("enabled=true\n"));
        RoomSquares.init();
        assert !RoomSquares.guard.on : "roomSquareIndex is off by default";
        assert Keys.BY_NAME.get("roomSquareIndex").dflt().equals("false");
    }

    static void containsMatchesScan() throws Exception {
        for (int size : new int[] {1, 31, RoomSquares.SMALL - 1, RoomSquares.SMALL, RoomSquares.SMALL + 1, 5000}) {
            RoomSquares.guard.on = true;
            RoomSquares fast = new RoomSquares();
            ArrayList<IsoGridSquare> plain = new ArrayList<>();
            List<IsoGridSquare> pool = make(size + 40);
            Random r = new Random(size);
            for (int i = 0; i < size; i++) { fast.add(pool.get(i)); plain.add(pool.get(i)); }   // start full, so the index is in play for the whole run
            for (int step = 0; step < 600; step++) {
                IsoGridSquare a = pool.get(r.nextInt(pool.size()));
                switch (r.nextInt(8)) {
                    case 0, 1 -> { if (!fast.contains(a)) { fast.add(a); plain.add(a); } }
                    case 2 -> { assert fast.remove(a) == plain.remove(a); }
                    case 3 -> { if (r.nextInt(20) == 0) { fast.clear(); plain.clear(); } }
                    case 4 -> { List<IsoGridSquare> some = pool.subList(0, Math.min(pool.size(), 1 + r.nextInt(10))); fast.addAll(some); plain.addAll(some); }
                    case 5 -> { fast.removeIf(x -> x == a); plain.removeIf(x -> x == a); }
                    case 6 -> { var it = fast.iterator(); var it2 = plain.iterator(); if (it.hasNext()) { it.next(); it.remove(); it2.next(); it2.remove(); } }
                    default -> { if (!plain.isEmpty()) { int i = r.nextInt(plain.size()); fast.set(i, a); plain.set(i, a); } }
                }
                assert fast.equals(plain) : "contents agree at step " + step;
                IsoGridSquare q = pool.get(r.nextInt(pool.size()));
                assert fast.contains(q) == plain.contains(q) : "size " + size + " step " + step;
            }
            assert RoomSquares.guard.on : "no mismatch, the guard stays on";
        }
        RoomSquares.guard.on = false;
    }

    /** C-080: on the server a second thread's first call switches that list to the scan; the owner's answers stay right. */
    static void serverOtherThreadFallsBack() throws Exception {
        RoomSquares.guard.on = true;
        RoomSquares.ownerOnly = true;
        try {
            RoomSquares l = new RoomSquares();
            List<IsoGridSquare> p = make(RoomSquares.SMALL + 8);
            l.addAll(p);
            assert l.contains(p.get(3)) && RoomSquares.answered > 0 : "the owner is answered from the hash";
            long before = RoomSquares.answered;
            IsoGridSquare extra = sq();
            boolean[] other = new boolean[1];
            Thread t = new Thread(() -> { l.add(extra); other[0] = l.contains(extra); });
            t.start(); t.join();
            assert other[0] : "the other thread sees its own add";
            assert RoomSquares.answered == before : "the other thread's question did not use the hash";
            assert l.contains(extra) && l.contains(p.get(3)) : "the owner still sees every square, from the scan now";
            assert RoomSquares.answered == before : "and the list stays on the scan";
            RoomSquares fresh = new RoomSquares();
            fresh.addAll(p);
            RoomSquares.ownerOnly = false;
            boolean[] seen = new boolean[1];
            Thread loader = new Thread(() -> seen[0] = fresh.contains(p.get(1)));
            loader.start(); loader.join();
            long mid = RoomSquares.answered;
            assert seen[0] && fresh.contains(p.get(2)) && RoomSquares.answered == mid + 1 : "client rule: a second thread does not switch the list off";
        } finally { RoomSquares.ownerOnly = false; RoomSquares.guard.on = false; }
    }

    static void setMarksStale() throws Exception {
        RoomSquares.guard.on = true;
        RoomSquares l = new RoomSquares();
        List<IsoGridSquare> p = make(RoomSquares.SMALL + 8);
        l.addAll(p);
        assert l.contains(p.get(5));
        IsoGridSquare other = sq();
        l.set(5, other);
        assert !l.contains(p.get(5)) && l.contains(other) : "set does not bump modCount; the index was marked stale";
        l.replaceAll(x -> p.get(0));
        assert !l.contains(other) && l.contains(p.get(0));
        RoomSquares.guard.on = false;
    }

    static void sameSizeSwapSeen() throws Exception {
        RoomSquares.guard.on = true;
        RoomSquares l = new RoomSquares();
        List<IsoGridSquare> p = make(RoomSquares.SMALL + 18);
        l.addAll(p);
        IsoGridSquare a = p.get(10), b = sq();
        assert l.contains(a);
        l.remove(a);
        l.add(b);
        assert !l.contains(a) && l.contains(b) : "remove a, add b: the size is the same, the answer is not";
        RoomSquares.guard.on = false;
    }

    static void belowThresholdNoHash() throws Exception {
        RoomSquares.guard.on = true;
        long before = RoomSquares.rebuilds;
        RoomSquares l = new RoomSquares();
        List<IsoGridSquare> p = make(RoomSquares.SMALL - 1);
        l.addAll(p);
        for (IsoGridSquare s : p) assert l.contains(s);
        assert RoomSquares.rebuilds == before : "a small room never builds the hash";
        RoomSquares.guard.on = false;
    }

    static void verifyMismatchFallsBack() throws Exception {
        RoomSquares.guard.on = true;
        RoomSquares.answered = 0;
        RoomSquares l = new RoomSquares();
        List<IsoGridSquare> p = make(RoomSquares.SMALL + 8);
        l.addAll(p);
        assert l.contains(p.get(3));
        l.corruptIndexForTest(p.get(3));
        long m = RoomSquares.mismatches;
        assert l.contains(p.get(3)) : "the scan's answer is returned when the hash disagrees";
        assert RoomSquares.mismatches == m + 1;
        assert l.contains(p.get(4)) : "that list scans from now on";
        RoomSquares.guard.on = false;
        RoomSquares.guard.rearm();
    }

    static void cloneHasItsOwnIndex() throws Exception {
        RoomSquares.guard.on = true;
        RoomSquares l = new RoomSquares();
        l.addAll(make(RoomSquares.SMALL + 8));
        assert l.contains(l.get(0));
        RoomSquares c = (RoomSquares) l.clone();
        IsoGridSquare extra = sq();
        c.add(extra);
        assert c.contains(extra) && !l.contains(extra) : "the copy does not share the original's index";
        RoomSquares.guard.on = false;
    }

    static void rewriteAnchorsExact() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] room = RoomRewrites.squares(FastTest.bytes(RoomRewrites.ROOM + ".class"), cl);
        assert room != null && ZombieMemoTest.verified(room) : "IsoRoom.<init> rewritten";
        assert RoomRewrites.squares(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert RoomRewrites.squares(room, cl) == null : "a second pass finds no ArrayList anchor";
    }
}
