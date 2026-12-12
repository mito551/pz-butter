package pzbutter;

/** Unit tests for GhostChunk: geometric corridor classifier and guard lifecycle. */
final class GhostChunkTest {
    private GhostChunkTest() {}

    static void run() {
        // Below 25 km/h -> never ghost
        assert !GhostChunk.isGhostCandidate(15f, 100f, 100f, 1f, 0f, 20, 20);

        // Moving east (+x) from (100, 100): chunk straight ahead on corridor (wx=16 -> cx=132, wy=12 -> cy=100) is NOT ghost
        assert !GhostChunk.isGhostCandidate(50f, 100f, 100f, 1f, 0f, 16, 12) : "corridor chunk hydrates immediately";

        // Moving east (+x) from (100, 100): chunk far laterally (wx=16 -> cx=132, wy=16 -> cy=132, perp=32 > 16) IS ghost
        assert GhostChunk.isGhostCandidate(50f, 100f, 100f, 1f, 0f, 16, 16) : "off-corridor chunk defers Phase-B";

        // Chunk behind vehicle (wx=8 -> cx=68, along=-32 < -8) IS ghost
        assert GhostChunk.isGhostCandidate(50f, 100f, 100f, 1f, 0f, 8, 12) : "chunk behind vehicle defers Phase-B";

        // Chunk within 16 tiles of player (wx=13 -> cx=108, wy=13 -> cy=108) is NEVER ghost
        assert !GhostChunk.isGhostCandidate(80f, 100f, 100f, 1f, 0f, 13, 13);

        GhostChunk.init();
        assert GhostChunk.pendingCount() == 0;
    }
}
