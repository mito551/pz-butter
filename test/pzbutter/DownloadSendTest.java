package pzbutter;

import java.lang.classfile.ClassFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.BiFunction;
import zombie.network.ClientChunkRequest;

/** downloadDedupeFast and downloadOneCopy: both rewrites fit the game, alone and together; the short cut drops the same requests as the full comparison. */
public final class DownloadSendTest {
    public static void run() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(DownloadDedupe.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] a = fits(in, DownloadDedupe::rewrite), b = fits(in, DownloadOneCopy::rewrite);
        fits(a, DownloadOneCopy::rewrite);
        fits(b, DownloadDedupe::rewrite);
        assert DownloadOneCopy.buffer(8).isDirect() && DownloadOneCopy.buffer(8).order() == java.nio.ByteOrder.BIG_ENDIAN;
        sameAsGame();
        System.out.println("DownloadSendTest ok");
    }

    private static byte[] fits(byte[] in, BiFunction<byte[], ClassLoader, byte[]> rewrite) {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] out = rewrite.apply(in, cl);
        assert out != null : "anchors";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert rewrite.apply(out, cl) == null : "already rewritten";
        return out;
    }

    private static void sameAsGame() {
        Random r = new Random(24);
        int skipped = 0;
        for (int round = 0; round < 2000; round++) {
            int requests = r.nextInt(8), area = 1 + r.nextInt(12);
            List<ClientChunkRequest> game = new ArrayList<>(), ours = new ArrayList<>();
            int number = 0;
            for (int i = 0; i < requests; i++) {
                var x = new ClientChunkRequest();
                var y = new ClientChunkRequest();
                for (int j = r.nextInt(6); j > 0; j--) {
                    int wx = r.nextInt(area) - area / 2, wy = r.nextInt(area) - area / 2;
                    x.chunks.add(chunk(++number, wx, wy));
                    y.chunks.add(chunk(number, wx, wy));
                }
                game.add(x);
                ours.add(y);
            }
            List<Integer> droppedByGame = new ArrayList<>(), dropped = new ArrayList<>();
            dedupe(game, droppedByGame, false);
            DownloadDedupe.index(ours);
            skipped += dedupe(ours, dropped, true);
            assert droppedByGame.equals(dropped) : round + ": " + droppedByGame + " " + dropped;
            assert numbers(game).equals(numbers(ours)) : round + ": " + numbers(game) + " " + numbers(ours);
        }
        assert skipped > 1000 : "comparisons skipped: " + skipped;
    }

    /** The game's removeOlderDuplicateRequests without the cancelled ones; returns how many chunks were compared with nothing. */
    private static int dedupe(List<ClientChunkRequest> waiting, List<Integer> dropped, boolean fast) {
        int skipped = 0;
        for (int i = waiting.size() - 1; i >= 0; i--) {
            var newer = waiting.get(i);
            for (int j = 0; j < newer.chunks.size(); j++) {
                var c = newer.chunks.get(j);
                int first = fast ? DownloadDedupe.first(i, c) : i - 1;
                if (first < i - 1) skipped++;
                for (int k = first; k >= 0; k = fast ? DownloadDedupe.step(k) : k - 1) {
                    var older = waiting.get(k).chunks;
                    for (int n = 0; n < older.size(); n++) if (older.get(n).wx == c.wx && older.get(n).wy == c.wy) { dropped.add(older.remove(n).requestNumber); break; }
                }
            }
            if (newer.chunks.isEmpty()) waiting.remove(i);
        }
        return skipped;
    }

    private static List<List<Integer>> numbers(List<ClientChunkRequest> l) { return l.stream().map(q -> q.chunks.stream().map(c -> c.requestNumber).toList()).toList(); }

    private static ClientChunkRequest.Chunk chunk(int number, int wx, int wy) {
        var c = new ClientChunkRequest.Chunk();
        c.requestNumber = number;
        c.wx = wx;
        c.wy = wy;
        return c;
    }
}
