package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;

/**
 * chunkIdleSkip: IsoChunkMap.updateInternal calls update() on every loaded chunk (~169) every frame. Once a chunk has finished blending,
 * attachments, physics, ragdolls and vehicle story spawning, update() only checks those fields and returns. While none of the six setters
 * that write those fields has run, the chunk is skipped; one setter call queues only that chunk for re-check (overflowing to a global bump).
 * A sequential cursor array gives single-array-load hits while standing still; an open-addressed identity set backs it on map scrolls so
 * shifted chunks stay skipped without running update().
 */
public final class ChunkIdle {
    private ChunkIdle() {}

    static final String CHUNK = "zombie/iso/IsoChunk";
    public static final Guard guard = Guard.auto("chunkIdleSkip");
    private static final AtomicInteger changes = new AtomicInteger();
    private static final LongAdder skipped = Work.counter("chunkIdleSkip");
    private static final VarHandle BLEND_DONE = Game.field(IsoChunk.class, "blendingDoneFull", boolean.class), BLEND_MOD = Game.field(IsoChunk.class, "blendingModified", boolean[].class),
        ATTACH_DONE = Game.field(IsoChunk.class, "attachmentsDoneFull", boolean.class);
    private static final VarHandle PHYSICS_MIN = Game.field(IsoChunk.class, "minLevelPhysics", int.class), PHYSICS_MAX = Game.field(IsoChunk.class, "maxLevelPhysics", int.class),
        PHYSICS = Game.field(IsoChunk.class, "loadedPhysics", boolean.class);

    private static final int CAP = 512, MASK = CAP - 1, MAX_LOAD = 384;
    private static final IsoChunk[] EMPTY_SEQ = new IsoChunk[0];

    private static final class Seen {
        IsoChunk[] seq = EMPTY_SEQ;
        final IsoChunk[] idle = new IsoChunk[CAP];
        int count, changes;
    }

    private static final Seen[] maps = {new Seen(), new Seen(), new Seen(), new Seen()};
    private static Seen map = maps[0];
    private static IsoChunk[] curSeq = EMPTY_SEQ;
    private static IsoChunk[] curIdle = map.idle;
    private static int next, ran;

    private static final int DIRTY_MAX = 16;
    private static final IsoChunk[] dirty = new IsoChunk[DIRTY_MAX];
    private static final IsoChunk[] drainBuf = new IsoChunk[DIRTY_MAX];
    private static volatile int dirtyCount;
    private static final Object dirtyLock = new Object();

    /** Set once IsoChunk really reports its changes and no other mod hooks its update; without that nothing is skipped. */
    static boolean reports;
    private static final java.util.function.Consumer<IsoChunk> STOCK = IsoChunk::update;
    /** The game's update. Tests swap it: IsoChunk is final. */
    static java.util.function.Consumer<IsoChunk> game = STOCK;

    static void init() {
        WorldExit.join("chunkIdleSkip", ChunkIdle::clear).holds(() -> {
            int n = 0;
            for (Seen s : maps) n += s.count;
            return n;
        });
    }

    private static void clear() {
        for (Seen s : maps) { Arrays.fill(s.seq, null); Arrays.fill(s.idle, null); s.count = 0; }
        synchronized (dirtyLock) { Arrays.fill(dirty, null); dirtyCount = 0; }
        curSeq = EMPTY_SEQ;
        next = ran = 0;
    }

    /** Global invalidation: every chunk is asked once again. */
    public static void changed() { changes.incrementAndGet(); }

    /** Per-chunk invalidation called from IsoChunk's six setters: evicts only the modified chunk instead of wiping all ~169. */
    public static void changed(IsoChunk c) {
        if (c == null) { changes.incrementAndGet(); return; }
        synchronized (dirtyLock) {
            int n = dirtyCount;
            for (int i = 0; i < n; i++) if (dirty[i] == c) return;
            if (n < DIRTY_MAX) { dirty[n] = c; dirtyCount = n + 1; return; }
            Arrays.fill(dirty, 0, n, null);
            dirtyCount = 0;
        }
        changes.incrementAndGet();
    }

    private static int slot(IsoChunk c) {
        int h = System.identityHashCode(c);
        return (h ^ (h >>> 16)) & MASK;
    }

    private static void evict(Seen s, IsoChunk c) {
        IsoChunk[] seq = s.seq;
        for (int i = 0, n = seq.length; i < n; i++) if (seq[i] == c) seq[i] = null;
        IsoChunk[] a = s.idle;
        for (int i = slot(c); ; i = (i + 1) & MASK) {
            IsoChunk x = a[i];
            if (x == null) return;
            if (x == c) {
                s.count--;
                int hole = i;
                for (int j = (i + 1) & MASK; (x = a[j]) != null; j = (j + 1) & MASK) {
                    int want = slot(x);
                    if (((hole - want) & MASK) < ((j - want) & MASK)) {
                        a[hole] = x;
                        hole = j;
                    }
                }
                a[hole] = null;
                return;
            }
        }
    }

    private static void put(Seen s, IsoChunk c) {
        IsoChunk[] a = s.idle;
        if (s.count >= MAX_LOAD) { Arrays.fill(a, null); s.count = 0; }
        for (int i = slot(c); ; i = (i + 1) & MASK) {
            IsoChunk x = a[i];
            if (x == null) { a[i] = c; s.count++; return; }
            if (x == c) return;
        }
    }

    /** IsoChunkMap.updateInternal starts. */
    @Guarded(value = "guard", check = true)
    public static void begin(IsoChunkMap m) {
        if (!reports && !(reports = FastTransform.applied.contains("chunkIdleSkip|" + CHUNK) && !hooked(ModCompat.theirs()))) {
            curSeq = EMPTY_SEQ;
            return;
        }
        Threads.assertMain("chunkIdleSkip");
        int sk = next - ran;
        if (sk > 0) skipped.add(sk);
        next = 0;
        ran = 0;
        if (dirtyCount > 0) {
            int n;
            synchronized (dirtyLock) {
                n = dirtyCount;
                for (int i = 0; i < n; i++) { drainBuf[i] = dirty[i]; dirty[i] = null; }
                dirtyCount = 0;
            }
            for (Seen s : maps) if (s.count > 0) for (int i = 0; i < n; i++) evict(s, drainBuf[i]);
            Arrays.fill(drainBuf, 0, n, null);
        }
        Seen s = maps[m.playerId];
        int size = IsoChunkMap.chunkGridWidth * IsoChunkMap.chunkGridWidth;
        if (s.seq.length != size) s.seq = new IsoChunk[size];
        int now = changes.get();
        if (s.changes != now) {
            Arrays.fill(s.seq, null);
            if (s.count > 0) { Arrays.fill(s.idle, null); s.count = 0; }
            s.changes = now;
        }
        map = s;
        curSeq = s.seq;
        curIdle = s.idle;
    }

    /** Another mod's code on IsoChunk.update wants to run for every piece. */
    static boolean hooked(List<ModCompat.Target> theirs) { return ModCompat.hooks(theirs, "zombie.iso.IsoChunk", "update"); }

    /** IsoChunk.update, once for each piece of the map. */
    public static void update(IsoChunk c) {
        int i = next;
        IsoChunk[] seq = curSeq;
        if (guard.on && i < seq.length && seq[i] == c) {
            next = i + 1;
            return;
        }
        updateSlow(c, i);
    }

    private static void updateSlow(IsoChunk c, int i) {
        if (!guard.on || !reports) {
            if (game == STOCK) c.update(); else game.accept(c);
            return;
        }
        IsoChunk[] a = curIdle;
        int h = slot(c);
        IsoChunk x = a[h];
        if (x == c) {
            next = i + 1;
            if (i < curSeq.length) curSeq[i] = c;
            return;
        }
        if (x != null) {
            for (int k = (h + 1) & MASK; (x = a[k]) != null; k = (k + 1) & MASK) {
                if (x == c) {
                    next = i + 1;
                    if (i < curSeq.length) curSeq[i] = c;
                    return;
                }
            }
        }
        next = i + 1;
        ran++;
        if (game == STOCK) c.update(); else game.accept(c);
        if (idle(c)) {
            put(map, c);
            if (i < curSeq.length) curSeq[i] = c;
        } else if (i < curSeq.length && curSeq[i] != null) {
            curSeq[i] = null;
        }
    }

    /** Whether update() would do nothing: its conditions, one by one. Not when it cannot be told: then the piece is asked again. */
    static boolean idle(IsoChunk c) {
        try {
            if (c.ragdollControllersForAddToWorld != null || c.vehicleStorySpawnData != null) return false;
            if (!(boolean) BLEND_DONE.get(c) || !(boolean) ATTACH_DONE.get(c)) return false;
            if ((int) PHYSICS_MIN.get(c) != c.minLevel || (int) PHYSICS_MAX.get(c) != c.maxLevel || !(boolean) PHYSICS.get(c)) return false;
            for (boolean b : (boolean[]) BLEND_MOD.get(c)) if (b) return false;
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** IsoChunkMap.updateInternal: begin(this) at the start, ChunkIdle.update in place of IsoChunk.update. */
    static byte[] rewriteMap(byte[] bytes, ClassLoader loader) {
        ClassDesc self = ClassDesc.of("pzbutter.ChunkIdle"), chunk = ClassDesc.ofInternalName(CHUNK), map = ClassDesc.ofInternalName(StreamRewrites.CHUNKMAP);
        ClassDesc v = ConstantDescs.CD_void;
        return Edit.in(bytes, loader, StreamRewrites.CHUNKMAP, "updateInternal",
            Edit.start(b -> b.aload(0).invokestatic(self, "begin", MethodTypeDesc.of(v, map))),
            Edit.at(1, Edit.call(CHUNK, "update", null), (b, e, n) -> b.invokestatic(self, "update", MethodTypeDesc.of(v, chunk))));
    }

    /** The six methods report their piece after their change. */
    static byte[] rewriteChunk(byte[] bytes, ClassLoader loader) {
        ClassDesc self = ClassDesc.of("pzbutter.ChunkIdle"), chunk = ClassDesc.ofInternalName(CHUNK);
        MethodTypeDesc mt = MethodTypeDesc.of(ConstantDescs.CD_void, chunk);
        for (String m : new String[] {"setMinMaxLevel", "setBlendingDoneFull", "setBlendingModified", "setAttachmentsDoneFull", "setRandomVehicleStoryToSpawnLater", "resetForStore"}) {
            if (bytes == null) return null;
            bytes = Edit.in(bytes, loader, CHUNK, m, Edit.at(Edit.atLeast(1), new Edit.Spot("return", e -> e instanceof java.lang.classfile.Instruction i && i.opcode() == Opcode.RETURN),
                (b, e, n) -> b.aload(0).invokestatic(self, "changed", mt).return_()));
        }
        return bytes;
    }
}
