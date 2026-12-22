package pzbutter;

import java.util.List;
import java.util.Set;

/** The one stand-down rule (C-443). */
final class ModCoordsTest {
    static void run() {
        var rows = List.of(row("ours", ModCoords.Winner.OURS), row("theirs", ModCoords.Winner.THEIRS),
            row("both", ModCoords.Winner.BOTH), row("theirsOff", ModCoords.Winner.THEIRS_OFF));
        Set<String> live = Set.of("ours", "theirs");
        assert ModCoords.standDown(rows, r -> true).equals(live) : "their part runs";
        assert ModCoords.standDown(rows, r -> null).equals(live) : "cannot tell: stand down";
        assert ModCoords.standDown(rows, r -> false).isEmpty() : "their part is off: ours runs";
        assert ModCoords.switchOff(rows, k -> true).stream().map(ModCoords.Row::part).toList().equals(List.of("ours", "theirsOff"));
        assert ModCoords.switchOff(rows, k -> false).stream().map(ModCoords.Row::part).toList().equals(List.of("theirsOff"));
        System.out.println("[test] ModCoordsTest ok");
    }

    private static ModCoords.Row row(String part, ModCoords.Winner w) {
        return new ModCoords.Row(part, List.of(part), w, "");
    }
}
