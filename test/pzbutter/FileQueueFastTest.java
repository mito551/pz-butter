package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** Unit tests for FileQueueFast: O(1) priority-bucketed FIFO order, clamping, and O(1) id lookup. */
final class FileQueueFastTest {
    private FileQueueFastTest() {}

    static void run() {
        FileQueueFast.Queue<String> q = new FileQueueFast.Queue<>();
        assert q.isEmpty() && q.size() == 0 && q.pollHighest() == null;

        // Interleaved priorities; highest priority pops first, FIFO preserved within same band.
        q.add(1, 5, "p5-a");
        q.add(2, 9, "p9-a");
        q.add(3, 5, "p5-b");
        q.add(4, 9, "p9-b");
        q.add(5, 0, "p0-a");
        q.add(6, 99, "p99-clamped");
        q.add(7, -5, "pneg-clamped");

        assert q.size() == 7 && !q.isEmpty();
        assert "p5-b".equals(q.takeById(3));

        List<String> out = new ArrayList<>();
        String s;
        while ((s = q.pollHighest()) != null) out.add(s);
        assert out.equals(List.of("p9-a", "p9-b", "p99-clamped", "p5-a", "p5-b", "p0-a", "pneg-clamped")) : out;
        assert q.isEmpty() && q.size() == 0;

        q.forgetId(3);
        assert q.takeById(3) == null;
    }
}
