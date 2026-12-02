package pzbutter;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import zombie.iso.IsoGridSquare;

/**
 * Plan 32 roomSquareIndex. IsoRoom.addSquare is {@code if (!squares.contains(sq)) squares.add(sq)} and removeSquare is {@code squares.remove(sq)}:
 * two linear scans per square, so loading the chunks of a warehouse-sized room is quadratic. A rewrite of IsoRoom's constructor makes {@code squares}
 * one of these. From SMALL elements up, {@link #contains} answers from an identity hash that is valid while its stamp equals the list's modCount
 * (every structural change, bulk ones included, bumps it, so a stale hash is rebuilt on the next question). add and remove keep the hash current and
 * re-stamp it, so the usual path never rebuilds. set and replaceAll do not bump modCount and mark the hash stale; subList (a view that can write
 * past us) switches the list to the plain scan for good. IsoGridSquare overrides neither equals nor hashCode, so identity is the stock answer.
 * The first VERIFY hashed answers and every VERIFY_EVERY-th after are compared with the scan; a difference fails the guard and that list scans.
 * C-080 (server): the server's RecalcAllThread changes room lists off the main thread, and an identity hash is not safe to share. On the server
 * a list is indexed only for the one thread that first used it; the first call from another thread switches that list to the plain scan for good
 * (its own call never touches the hash). The client keeps the old rule: its loader and game threads both use a room, one after the other.
 */
public final class RoomSquares extends ArrayList<IsoGridSquare> {
    static final Guard guard = new Guard("roomSquareIndex");
    /** Below this many squares the scan is cheaper than the hash: at 256 squares the contains-then-add pattern was 0.5x stock with SMALL = 32 (bench.sh . roomsquares), 1.0x or better with 512. */
    static final int SMALL = 512;
    static final int VERIFY = 1000, VERIFY_EVERY = 4096;
    static long answered, rebuilds, mismatches;
    /** True in a server process: a list belongs to the first thread that touches it. Set by init (Side is known once the settings are loaded). */
    static volatile boolean ownerOnly;

    static void init() {
        try { guard.arm(); }
        catch (Throwable t) { guard.on = false; }
        try { ownerOnly = Side.server(); } catch (Throwable t) { ownerOnly = true; }   // unsure: take the safe side
        answered = 0; rebuilds = 0; mismatches = 0;
    }

    private IdentityHashMap<Object, Boolean> idx;   // built on the first hashed question: almost no room reaches SMALL
    private boolean valid, dup;
    private volatile boolean plain;   // volatile: another thread may switch the list to the scan while the owner is between calls
    private int stamp;
    private volatile Thread owner;

    /** False when the hash must not be used or kept current by this call. The other thread only sets plain; it never touches idx. */
    private boolean mine() {
        if (plain) return false;
        if (!ownerOnly) return true;
        Thread t = Thread.currentThread(), o = owner;
        if (o == t) return true;
        if (o == null) { owner = t; return true; }
        plain = true;
        return false;
    }

    public RoomSquares() { super(); }

    @Override public boolean contains(Object o) {
        if (plain || !guard.on || size() < SMALL || !mine()) return super.contains(o);
        try {
            if (!valid || stamp != modCount) rebuild();
            boolean r = idx.containsKey(o);
            long n = ++answered;
            if ((n <= VERIFY || n % VERIFY_EVERY == 0) && r != super.contains(o)) {
                mismatches++;
                plain = true;
                guard.fail(new IllegalStateException("room square index disagrees with the scan"));
                return super.contains(o);
            }
            return r;
        } catch (Throwable t) {
            plain = true;
            guard.fail(t);
            return super.contains(o);
        }
    }

    /** Test seam: drops one square from the index only (the list keeps it), so the next hashed answer for it disagrees with the scan. */
    void corruptIndexForTest(Object square) { if (idx != null) idx.remove(square); }

    private void rebuild() {
        if (idx == null) idx = new IdentityHashMap<>(); else idx.clear();
        for (int i = 0, n = size(); i < n; i++) idx.put(get(i), Boolean.TRUE);
        dup = idx.size() != size();
        stamp = modCount;
        valid = true;
        rebuilds++;
    }

    @Override public boolean add(IsoGridSquare e) {
        if (!mine()) return super.add(e);
        boolean fresh = valid && stamp == modCount;
        boolean r = super.add(e);
        if (fresh && r) {
            if (idx.put(e, Boolean.TRUE) != null) dup = true;
            stamp = modCount;
        }
        return r;
    }

    @Override public boolean remove(Object o) {
        if (!mine()) return super.remove(o);
        boolean fresh = valid && stamp == modCount;
        boolean r = super.remove(o);
        if (fresh && r) {
            if (dup) valid = false;   // the other occurrence stays: let the next question rebuild
            else { idx.remove(o); stamp = modCount; }
        }
        return r;
    }

    @Override public IsoGridSquare set(int i, IsoGridSquare e) { if (mine()) valid = false; return super.set(i, e); }

    @Override public void replaceAll(java.util.function.UnaryOperator<IsoGridSquare> op) { if (mine()) valid = false; super.replaceAll(op); }

    @Override public List<IsoGridSquare> subList(int from, int to) { plain = true; valid = false; idx = null; return super.subList(from, to); }

    /** A copy answers by its own list: it must not share this list's hash. */
    @Override public Object clone() {
        RoomSquares c = (RoomSquares) super.clone();
        c.idx = null;
        c.valid = false;
        return c;
    }
}
