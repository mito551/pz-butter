package pzbutter;

/** chunkEdgeSlack: when the loaded area waits. */
public final class ChunkEdgeTest {
    private ChunkEdgeTest() {}

    public static void run() {
        assert !ChunkEdge.wait(84, 84, 10, 10, 2) : "same chunk: stock does nothing anyway";
        assert ChunkEdge.wait(88.5f, 84, 10, 10, 2) && !ChunkEdge.wait(90, 84, 10, 10, 2) : "east";
        assert ChunkEdge.wait(79.5f, 84, 10, 10, 2) && !ChunkEdge.wait(78, 84, 10, 10, 2) : "west";
        assert ChunkEdge.wait(84, 79.5f, 10, 10, 2) && !ChunkEdge.wait(84, 78, 10, 10, 2) : "north";
        assert !ChunkEdge.wait(88.5f, 90, 10, 10, 2) : "one axis is far enough";
        assert !ChunkEdge.wait(96, 84, 10, 10, 2) : "two chunks away: never wait";
        assert !ChunkEdge.wait(88.5f, 84, 10, 10, 0) : "off";
    }
}
