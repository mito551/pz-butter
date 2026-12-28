package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;

/**
 * chunkIdleSkip: every frame the game asks each loaded map piece whether it has work left from loading: borders to blend, decorations, new levels
 * for the physics, a story for its vehicles. Nearly always there is none, and reading several hundred pieces to learn that is 0.7 % of the game
 * thread in a crowd and 1.6 % in a drive. A piece that had nothing left is not asked again until any piece changes in one of these ways, all of
 * which happen in six methods of IsoChunk. Game thread, but for {@link #changed}.
 */
public final class ChunkIdle {
    private ChunkIdle() {}

    static final String CHUNK = "zombie/iso/IsoChunk";
    public static final Guard guard = Guard.auto("chunkIdleSkip");
    static { WorldExit.join("chunkIdleSkip", ChunkIdle::forget); }
    private static final AtomicInteger changes = new AtomicInteger();
    static final LongAdder skipped = Work.counter("mapPiecesIdle");

    private static final VarHandle PHYSICS_MIN = Game.field(IsoChunk.class, "minLevelPhysics", int.class), PHYSICS_MAX = Game.field(IsoChunk.class, "maxLevelPhysics", int.class),
        PHYSICS = Game.field(IsoChunk.class, "loadedPhysics", boolean.class);

    /** The pieces of one player's map in the order the game asks them; null where one has work left. */
    private static final class Seen {
        IsoChunk[] idle = {};
        int end, changes;
    }
    private static final Seen[] maps = {new Seen(), new Seen(), new Seen(), new Seen()};
    private static Seen map = maps[0];
    private static int next, idleNow;
    /** Set once IsoChunk really reports its changes and no other mod hooks its update; without that nothing is skipped. */
    static boolean reports;
    /** The game's update. Tests swap it: IsoChunk is final. */
    static java.util.function.Consumer<IsoChunk> game = IsoChunk::update;

    private static void forget() {
        for (Seen s : maps) { Arrays.fill(s.idle, null); s.end = 0; }
        next = 0;
    }

    /** One of the six methods ran, on any thread. Public (all three): the rewritten classes call them. */
    public static void changed() { changes.incrementAndGet(); }

    /** IsoChunkMap.updateInternal starts. */
    @Guarded(value = "guard", check = true)
    public static void begin(IsoChunkMap m) {
        if (!reports && !(reports = FastTransform.applied.contains("chunkIdleSkip|" + CHUNK) && !hooked(ModCompat.theirs()))) return;
        Threads.assertMain("chunkIdleSkip");
        if (next < map.end) Arrays.fill(map.idle, next, map.end, null);   // the last round had fewer pieces than the one before
        map.end = next;
        if (idleNow > 0) { skipped.add(idleNow); idleNow = 0; }
        map = maps[m.playerId];
        next = 0;
        int size = IsoChunkMap.chunkGridWidth * IsoChunkMap.chunkGridWidth, now = changes.get();
        if (map.idle.length != size) { map.idle = new IsoChunk[size]; map.end = 0; }
        else if (map.changes != now) Arrays.fill(map.idle, 0, map.end, null);
        map.changes = now;
    }

    /** Another mod's code on IsoChunk.update wants to run for every piece. */
    static boolean hooked(java.util.List<ModCompat.Target> theirs) { return ModCompat.hooks(theirs, "zombie.iso.IsoChunk", "update"); }

    /** IsoChunk.update, once for each piece of the map. */
    public static void update(IsoChunk c) {
        if (!guard.on || !reports || next >= map.idle.length) { game.accept(c); return; }
        int i = next++;
        if (map.idle[i] == c) { idleNow++; return; }
        game.accept(c);
        map.idle[i] = idle(c) ? c : null;
    }

    /** Whether update() would do nothing: its conditions, one by one. Not when it cannot be told: then the piece is asked again. */
    @Guarded(value = "guard", orElse = "false")
    static boolean idle(IsoChunk c) {
        return (!IsoChunk.doAttachments || c.isAttachmentsDoneFull()
                && (c.isBlendingDoneFull() || c.isBlendingDone(0) && c.isBlendingDone(1) && c.isBlendingDone(2) && c.isBlendingDone(3)))
            && (int) PHYSICS_MIN.get(c) == c.minLevel && (int) PHYSICS_MAX.get(c) == c.maxLevel && (boolean) PHYSICS.get(c)
            && c.ragdollControllersForAddToWorld == null && c.vehicleStorySpawnData == null;
    }

    static byte[] rewriteMap(byte[] bytes, ClassLoader loader) {
        ClassDesc self = ClassDesc.of("pzbutter.ChunkIdle"), chunk = ClassDesc.ofInternalName(CHUNK), v = ConstantDescs.CD_void;
        return Edit.in(bytes, loader, StreamRewrites.CHUNKMAP, "updateInternal",
            Edit.start(b -> b.aload(0).invokestatic(self, "begin", MethodTypeDesc.of(v, ClassDesc.ofInternalName(StreamRewrites.CHUNKMAP)))),
            Edit.at(1, Edit.call(CHUNK, "update", null), (b, e, n) -> b.invokestatic(self, "update", MethodTypeDesc.of(v, chunk))));
    }

    /** The six methods report after their change. */
    static byte[] rewriteChunk(byte[] bytes, ClassLoader loader) {
        for (String m : new String[] {"setMinMaxLevel", "setBlendingDoneFull", "setBlendingModified", "setAttachmentsDoneFull", "setRandomVehicleStoryToSpawnLater", "resetForStore"}) {
            if (bytes == null) return null;
            bytes = Edit.in(bytes, loader, CHUNK, m, Edit.at(Edit.atLeast(1), new Edit.Spot("return", e -> e instanceof java.lang.classfile.Instruction i && i.opcode() == Opcode.RETURN),
                (b, e, n) -> b.invokestatic(ClassDesc.of("pzbutter.ChunkIdle"), "changed", ConstantDescs.MTD_void).return_()));
        }
        return bytes;
    }
}
