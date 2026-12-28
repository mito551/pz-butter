package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;

/** chunkIdleSkip: a piece is passed over only while its update would do nothing, whatever changes, moves or is used again. */
final class ChunkIdleTest {
    /** A piece and how often it was asked. */
    static final class Piece {
        IsoChunk c;
        int asked;
    }

    static final java.util.IdentityHashMap<IsoChunk, Piece> BY_CHUNK = new java.util.IdentityHashMap<>();

    static Piece piece() throws Exception {
        Piece p = new Piece();
        p.c = (IsoChunk) ModScanTest.unsafe().allocateInstance(IsoChunk.class);
        BY_CHUNK.put(p.c, p);
        Game.poke(IsoChunk.class, "blendingModified", p.c, new boolean[4]);
        done(p);
        return p;
    }

    /** As after the game's update with nothing left. */
    static void done(Piece p) {
        Game.poke(IsoChunk.class, "blendingDoneFull", p.c, true);
        Game.poke(IsoChunk.class, "attachmentsDoneFull", p.c, true);
        Game.poke(IsoChunk.class, "minLevelPhysics", p.c, p.c.minLevel);
        Game.poke(IsoChunk.class, "maxLevelPhysics", p.c, p.c.maxLevel);
        Game.poke(IsoChunk.class, "loadedPhysics", p.c, true);
        p.c.ragdollControllersForAddToWorld = null;
        p.c.vehicleStorySpawnData = null;
    }

    static void round(IsoChunkMap m, List<Piece> pieces) { ChunkIdle.begin(m); for (Piece p : pieces) ChunkIdle.update(p.c); }

    static void run() throws Exception {
        byte[] map = StreamRewrites.idleMap(FastTest.bytes(StreamRewrites.CHUNKMAP + ".class"), ChunkIdleTest.class.getClassLoader());
        byte[] chunk = StreamRewrites.idleChunk(FastTest.bytes(ChunkIdle.CHUNK + ".class"), ChunkIdleTest.class.getClassLoader());
        ZombieMemoTest.verified(map);
        ZombieMemoTest.verified(chunk);
        assert XmlShareTest.count(map, "pzbutter/ChunkIdle", "begin") == 1 && XmlShareTest.count(map, "pzbutter/ChunkIdle", "update") == 1;
        assert XmlShareTest.count(map, ChunkIdle.CHUNK, "update") == 0 && XmlShareTest.count(chunk, "pzbutter/ChunkIdle", "changed") >= 6;
        everyWriterReports(chunk);

        IsoChunkMap m = (IsoChunkMap) ModScanTest.unsafe().allocateInstance(IsoChunkMap.class), other = (IsoChunkMap) ModScanTest.unsafe().allocateInstance(IsoChunkMap.class);
        other.playerId = 1;
        boolean on = ChunkIdle.guard.on;
        try {
            ChunkIdle.guard.on = true;
            ChunkIdle.reports = true;
            ChunkIdle.game = c -> BY_CHUNK.get(c).asked++;
            List<Piece> all = new ArrayList<>(), second = new ArrayList<>();
            for (int i = 0; i < 100; i++) all.add(piece());
            for (int i = 0; i < 30; i++) second.add(all.get(i));
            round(m, all); round(other, second); round(m, all); round(other, second);
            assert all.get(50).asked == 1 && all.get(5).asked == 2 : all.get(50).asked + " " + all.get(5).asked;

            // each kind of work left: asked every time until it is done
            for (int kind = 0; kind < 6; kind++) {
                Piece p = all.get(10 + kind);
                switch (kind) {
                    case 0 -> Game.poke(IsoChunk.class, "blendingDoneFull", p.c, false);
                    case 1 -> Game.poke(IsoChunk.class, "attachmentsDoneFull", p.c, false);
                    case 2 -> p.c.maxLevel = 3;
                    case 3 -> Game.poke(IsoChunk.class, "loadedPhysics", p.c, false);
                    case 4 -> p.c.ragdollControllersForAddToWorld = new ArrayList<>();
                    default -> p.c.vehicleStorySpawnData = (zombie.randomizedWorld.randomizedVehicleStory.VehicleStorySpawnData) ModScanTest.unsafe()
                        .allocateInstance(zombie.randomizedWorld.randomizedVehicleStory.VehicleStorySpawnData.class);
                }
                ChunkIdle.changed();
                int before = p.asked, idle = all.get(80).asked;
                round(m, all); round(m, all); round(m, all);
                assert p.asked == before + 3 : kind;
                assert all.get(80).asked == idle + 1 : "a change makes every piece asked once";
                done(p);
                round(m, all); round(m, all);
                assert p.asked == before + 4 : kind;
            }

            assert !ChunkIdle.hooked(List.of()) && ChunkIdle.hooked(List.of(new ModCompat.Target("zombie.iso.IsoChunk", "update", false, "other.jar", "enter", null))) : "steps aside for another mod's hook";
            assert !ChunkIdle.idle(null) && ChunkIdle.guard.on : "a piece that cannot be read counts as one with work left";
            ChunkIdle.guard.rearm();

            // against a plain model: pieces come, go, move and are used again
            Random r = new Random(11);
            for (int i = 0; i < 3_000; i++) {
                if (r.nextInt(3) == 0) all.remove(r.nextInt(all.size()));
                if (r.nextInt(3) == 0) all.add(r.nextInt(all.size() + 1), piece());
                if (r.nextInt(9) == 0) { Piece p = all.get(r.nextInt(all.size())); Game.poke(IsoChunk.class, "loadedPhysics", p.c, false); ChunkIdle.changed(); }
                int[] was = all.stream().mapToInt(p -> p.asked).toArray();
                round(m, all);
                for (int k = 0; k < all.size(); k++) {
                    Piece p = all.get(k);
                    assert p.asked > was[k] || ChunkIdle.idle(p.c) : "work left, not asked";
                    if (r.nextInt(4) != 0 && !ChunkIdle.idle(p.c)) { done(p); }
                }
            }
        } finally {
            ChunkIdle.guard.on = on;
            ChunkIdle.reports = false;
            ChunkIdle.game = IsoChunk::update;
            BY_CHUNK.clear();
        }
    }

    /** Every method that writes a field the update looks at reports, or is the update itself, a constructor or the loading of a piece not in the map yet. */
    static void everyWriterReports(byte[] chunk) {
        var fields = java.util.Set.of("blendingDoneFull", "blendingModified", "attachmentsDoneFull", "minLevelPhysics", "maxLevelPhysics", "loadedPhysics", "minLevel", "maxLevel",
            "ragdollControllersForAddToWorld", "vehicleStorySpawnData");
        var silent = new java.util.TreeSet<String>();
        for (var m : java.lang.classfile.ClassFile.of().parse(chunk).methods()) {
            if (m.code().isEmpty()) continue;
            boolean writes = false, reports = false;
            for (var e : m.code().get()) {
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD && f.owner().asInternalName().equals(ChunkIdle.CHUNK)
                    && fields.contains(f.name().stringValue())) writes = true;
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/ChunkIdle")) reports = true;
            }
            if (writes && !reports) silent.add(m.methodName().stringValue());
        }
        assert silent.equals(new java.util.TreeSet<>(java.util.List.of("<init>", "LoadFromDiskOrBufferInternal", "update"))) : silent;
    }
}
