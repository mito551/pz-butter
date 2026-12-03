package pzbutter;

import java.util.Arrays;
import java.util.List;

/** Plan 38 Task 1: every key carries a group, a kind, its range, its stock value and the keys it needs, from one META table. */
final class KeysMetaTest {
    private KeysMetaTest() {}

    static void run() throws Exception {
        for (Keys.Key k : Keys.BY_NAME.values()) {
            assert k.group() != null && k.kind() != null : k.name();
            assert (k.kind() == Keys.Kind.DEV) == k.name().startsWith("dev") : k.name();
            assert (k.kind() == Keys.Kind.DEV) == (k.group() == Keys.Group.DEV) : k.name();
            assert (k.kind() == Keys.Kind.DIAG) == (k.group() == Keys.Group.DIAG) : k.name();
            for (String n : k.needs()) assert Keys.BY_NAME.containsKey(n) : k.name() + " needs " + n;
        }
        assert Keys.BY_NAME.get("enabled").kind() == Keys.Kind.TOP;
        assert Keys.BY_NAME.get("treesInChunkTexture").kind() == Keys.Kind.TRADEOFF;
        assert Keys.BY_NAME.get("cutawayFast").kind() == Keys.Kind.SPEEDUP;
        assert Keys.BY_NAME.get("bakeFrameBudget").needs().equals(List.of("bakeScheduler"));
        assert Keys.BY_NAME.get("gpuMaxFrames").stockValue().equals("0");
        assert Keys.BY_NAME.get("driveTreeCutaway").stockValue().equals("true");
        // every old range survives exactly
        for (String line : ArchTest.golden("ranges-before-38.txt").split("\n")) {
            if (line.isBlank()) continue;
            String[] p = line.split(" ");
            assert Arrays.equals(Keys.RANGE.get(p[0]), new int[] { Integer.parseInt(p[1]), Integer.parseInt(p[2]) }) : p[0];
        }
        assert Keys.RANGE.size() == ArchTest.golden("ranges-before-38.txt").split("\n").length : "range count";
    }
}
