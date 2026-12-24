package pzbutter;

import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.Stack;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * playerLosFast: a {@link Stack} for {@code IsoPlayer.lastSpotted} whose {@code contains} / {@code indexOf} ask an identity set instead
 * of searching the vector (the game asks once per seen object and once per spotted object a frame; a horde makes that millions of
 * compares). Same answers as the {@code Stack} for any operation sequence, given that the elements compare by identity (no class under
 * {@code IsoObject} declares {@code equals}).
 *
 * The set is kept in step by the operations the game uses ({@code add}, {@code addElement}, {@code push}, {@code clear},
 * {@code removeAllElements}); every other mutator marks it stale and the next {@code contains} / {@code indexOf} rebuilds it in one
 * pass. As a net for writes through a view created before a rebuild, the set also remembers the {@code modCount} it matches and a
 * mismatch counts as stale. Every override is {@code synchronized}, as {@link java.util.Vector}'s are.
 *
 * A stack made for a player slot keeps {@link Stamped} elements out of the set: an element is in it while its stamp for the slot
 * equals the stack's generation, and emptying the index is a new generation. One stack owns a slot's stamps at a time; a stack that
 * lost the slot stamps again (a rebuild) when it is next read.
 */
final class SpottedStack<E> extends Stack<E> {
    private static final long serialVersionUID = 1L;
    private static final Object PRESENT = new Object();

    /** Set rebuilds since start (a test counts them: the game's own operations never cause one). */
    static long rebuilds;

    private transient IdentityHashMap<Object, Object> set = new IdentityHashMap<>();
    private transient boolean stale;
    private transient int synced;
    /** The player slot whose stamps this stack uses, or -1: the set only. */
    private transient int slot = -1;
    private transient int gen;
    static final int SLOTS = 4;
    private static final SpottedStack<?>[] owners = new SpottedStack<?>[SLOTS];

    static { WorldExit.join("playerLosFast", () -> java.util.Arrays.fill(owners, null)).holds(() -> WorldExit.filled(owners)); }
    private static int lastGen;

    SpottedStack() {}

    SpottedStack(Collection<? extends E> c) { this(c, -1); }

    SpottedStack(Collection<? extends E> c, int playerSlot) {
        slot = playerSlot >= 0 && playerSlot < SLOTS ? playerSlot : -1;
        for (E e : c) super.addElement(e);
        fill();
    }

    private boolean ownsSlot() { return slot < 0 || owners[slot] == this; }

    private void emptyIndex() {
        set.clear();
        if (slot >= 0) {
            gen = ++lastGen;   // never 0, the value of a stamp nobody wrote
            owners[slot] = this;
        }
    }

    private void index(Object e) {
        if (slot >= 0 && e instanceof Stamped s) s.pzb$spotGen()[slot] = gen;
        else set.put(e, PRESENT);
    }

    private boolean indexed(Object o) {
        return slot >= 0 && o instanceof Stamped s ? s.pzb$spotGen()[slot] == gen : set.containsKey(o);
    }

    private void fill() {
        emptyIndex();
        Object[] d = elementData;
        for (int i = 0, n = elementCount; i < n; i++) index(d[i]);
        stale = false;
        synced = modCount;
    }

    /** The set matches the vector: rebuilt when a mutator marked it stale or a view moved modCount behind its back. */
    private void refresh() {
        if (stale || modCount != synced || !ownsSlot()) {
            fill();
            rebuilds++;
        }
    }

    // ---- kept fresh ----

    @Override
    public synchronized boolean add(E e) {
        boolean fresh = !stale && modCount == synced && ownsSlot();
        super.add(e);
        if (fresh) { index(e); synced = modCount; }
        return true;
    }

    @Override
    public synchronized void addElement(E e) {
        boolean fresh = !stale && modCount == synced && ownsSlot();
        super.addElement(e);
        if (fresh) { index(e); synced = modCount; }
    }

    @Override
    public synchronized E push(E e) {
        addElement(e);
        return e;
    }

    @Override
    public synchronized void clear() {
        super.clear();
        emptyIndex();
        stale = false;
        synced = modCount;
    }

    @Override
    public synchronized void removeAllElements() {
        super.removeAllElements();
        emptyIndex();
        stale = false;
        synced = modCount;
    }

    // ---- reads ----

    @Override
    public synchronized boolean contains(Object o) {
        refresh();
        return indexed(o);
    }

    @Override
    public synchronized int indexOf(Object o) {
        refresh();
        return indexed(o) ? super.indexOf(o) : -1;
    }

    // ---- marked stale ----

    @Override
    public synchronized void add(int index, E e) { stale = true; super.add(index, e); }

    @Override
    public synchronized void insertElementAt(E e, int index) { stale = true; super.insertElementAt(e, index); }

    @Override
    public synchronized E set(int index, E e) { stale = true; return super.set(index, e); }

    @Override
    public synchronized void setElementAt(E e, int index) { stale = true; super.setElementAt(e, index); }

    @Override
    public synchronized E remove(int index) { stale = true; return super.remove(index); }

    @Override
    public synchronized boolean remove(Object o) { stale = true; return super.remove(o); }

    @Override
    public synchronized boolean removeElement(Object o) { stale = true; return super.removeElement(o); }

    @Override
    public synchronized void removeElementAt(int index) { stale = true; super.removeElementAt(index); }

    @Override
    public synchronized E pop() { stale = true; return super.pop(); }

    @Override
    public synchronized boolean addAll(Collection<? extends E> c) { stale = true; return super.addAll(c); }

    @Override
    public synchronized boolean addAll(int index, Collection<? extends E> c) { stale = true; return super.addAll(index, c); }

    @Override
    public synchronized boolean removeAll(Collection<?> c) { stale = true; return super.removeAll(c); }

    @Override
    public synchronized boolean retainAll(Collection<?> c) { stale = true; return super.retainAll(c); }

    @Override
    public synchronized boolean removeIf(Predicate<? super E> filter) { stale = true; return super.removeIf(filter); }

    @Override
    public synchronized void replaceAll(UnaryOperator<E> op) { stale = true; super.replaceAll(op); }

    @Override
    public synchronized void sort(Comparator<? super E> c) { stale = true; super.sort(c); }

    @Override
    public synchronized void setSize(int size) { stale = true; super.setSize(size); }

    @Override
    protected synchronized void removeRange(int from, int to) { stale = true; super.removeRange(from, to); }

    @Override
    public synchronized Iterator<E> iterator() { stale = true; return super.iterator(); }

    @Override
    public synchronized ListIterator<E> listIterator() { stale = true; return super.listIterator(); }

    @Override
    public synchronized ListIterator<E> listIterator(int index) { stale = true; return super.listIterator(index); }

    @Override
    public synchronized List<E> subList(int from, int to) { stale = true; return super.subList(from, to); }

    // ---- copies ----

    /** A clone gets a set of its own (Object.clone would share the field). */
    @Override
    @SuppressWarnings("unchecked")
    public synchronized Object clone() {
        SpottedStack<E> c = (SpottedStack<E>) super.clone();
        c.set = new IdentityHashMap<>();
        c.slot = -1;   // a copy never takes the stamps from its original
        c.stale = true;
        return c;
    }

    private void readObject(java.io.ObjectInputStream in) throws java.io.IOException, ClassNotFoundException {
        in.defaultReadObject();
        set = new IdentityHashMap<>();
        slot = -1;
        stale = true;
    }
}
