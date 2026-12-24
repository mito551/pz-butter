package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** World Exit: everything that joined is empty after it, also what filled up while the game left the world; one failure stays alone. */
final class WorldExitTest {
    private WorldExitTest() {}

    static void run() throws Exception {
        WorldExit.only(WorldExitTest::emptiesWhatFillsDuringTheGamesExit);
        WorldExit.only(WorldExitTest::aFailureSwitchesOnlyItsFeatureOff);
        System.out.println("[test] WorldExitTest ok");
    }

    /** Two worlds in a row. The cache fills again while the game draws the fade to black; the waiting work must be gone before that. */
    private static void emptiesWhatFillsDuringTheGamesExit() {
        List<String> cache = new ArrayList<>(), work = new ArrayList<>();
        WorldExit.join("treeRebakeLazy", cache::clear).holds(cache::size);
        WorldExit.join("luaMinuteSpread", work::clear).holds(work::size).beforeToo();
        for (int world = 0; world < 2; world++) {
            cache.add("tree"); work.add("handler");
            WorldExit.leaving();
            assert work.isEmpty() && cache.size() == 1 : "before the game's exit only waiting work goes: " + work + cache;
            cache.add("tree drawn in the fade");
            WorldExit.left();
            assert work.isEmpty() && cache.isEmpty() : "nothing left for the next world: " + work + cache;
        }
    }

    private static void aFailureSwitchesOnlyItsFeatureOff() {
        var forced = Settings.forcedSnapshot();
        boolean[] on = {true};
        List<String> next = new ArrayList<>(List.of("x"));
        Guard g = MinuteSpread.guard;
        boolean was = g.on;
        try {
            g.on = true;
            WorldExit.join("luaMinuteSpread", () -> { throw new IllegalStateException("boom"); }).off(() -> { on[0] = false; throw new IllegalStateException("and its switch fails too"); });
            WorldExit.join("treeRebakeLazy", next::clear);
            WorldExit.left();
            assert !on[0] && !g.on && Settings.forced("luaMinuteSpread") : "the feature is off: its own switch, its guard, its key";
            assert next.isEmpty() && !Settings.forced("treeRebakeLazy") : "the next one still ran and stays on";
        } finally {
            g.on = was;
            if (!forced.contains("luaMinuteSpread")) Settings.unforce("luaMinuteSpread");
        }
    }
}
