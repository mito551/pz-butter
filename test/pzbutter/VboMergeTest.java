package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** vboRunMerge: only runs in a row with the same state and adjoining vertices become one; the vertices drawn and their order stay. */
public final class VboMergeTest {
    private VboMergeTest() {}

    private static final class Run {
        final String state; final int mode, vertex, index; int count;
        Run(String state, int mode, int vertex, int index, int count) { this.state = state; this.mode = mode; this.vertex = vertex; this.index = index; this.count = count; }
    }

    private static final class Fake implements VboMerge.Runs {
        final ArrayList<Object> done = new ArrayList<>();
        Run current;
        int queued, finished;
        public ArrayList<Object> done(Object r) { return done; }
        public Object current(Object r) { return current; }
        public int queued(Object r) { return queued; }
        public int finished(Object r) { return finished; }
        public boolean sameState(Object a, Object b) { return ((Run) a).state.equals(((Run) b).state) && ((Run) a).mode == ((Run) b).mode; }
        public int mode(Object r) { return ((Run) r).mode; }
        public int vertex(Object r) { return ((Run) r).vertex; }
        public int index(Object r) { return ((Run) r).index; }
        public int count(Object r) { return ((Run) r).count; }
        public void join(Object r, Object before, Object run, int count) { ((Run) before).count = count; current = null; queued = 0; }

        /** The game's endRun with the hooks around it; {@code extra}: a command queued before the run's start. */
        void end(Run run, int extra) {
            current = run;
            queued = 2 + extra;
            if (!VboMerge.merge(this)) { done.add(run); finished += queued + 2; queued = 0; current = null; }
            VboMerge.ended(this);
        }

        List<String> drawn() { return done.stream().map(o -> (Run) o).map(r -> r.state + r.mode + " " + r.vertex + "+" + r.count).toList(); }
    }

    public static void run() throws Exception {
        boolean was = VboMerge.guard.on;
        VboMerge.Runs game = VboMerge.runs;
        VboMerge.guard.on = true;
        try {
            Fake f = new Fake();
            VboMerge.runs = f;
            VboMerge.reset();
            f.end(new Run("a", 4, 0, 0, 6), 0);
            f.end(new Run("a", 4, 6, 6, 3), 0);
            f.end(new Run("a", 4, 9, 9, 9), 0);        // both join the first
            f.end(new Run("b", 4, 18, 18, 3), 0);      // another state
            f.end(new Run("b", 4, 21, 21, 3), 66);     // a matrix was pushed in between
            f.end(new Run("b", 4, 25, 24, 3), 0);      // a gap in the vertices
            f.end(new Run("b", 4, 28, 27, 0), 0);      // empty
            f.end(new Run("s", 5, 28, 27, 4), 0);      // strips never join
            f.end(new Run("s", 5, 32, 31, 4), 0);
            f.end(new Run("l", 1, 36, 35, 2), 0);
            f.end(new Run("l", 1, 38, 37, 2), 0);      // lines do
            assert f.drawn().equals(List.of("a4 0+18", "b4 18+3", "b4 21+3", "b4 25+3", "b4 28+0", "s5 28+4", "s5 32+4", "l1 36+4")) : f.drawn().toString();
            f.done.clear();                            // a flush
            f.finished = 0;
            f.end(new Run("l", 1, 40, 39, 2), 0);
            assert f.drawn().equals(List.of("l1 40+2")) : "nothing joins a run that is drawn already";
            Fake other = new Fake();
            other.done.addAll(f.done);
            other.finished = f.finished;
            VboMerge.runs = other;
            other.end(new Run("l", 1, 42, 41, 2), 0);
            assert other.drawn().size() == 2 : "another renderer";
            VboMerge.runs = game;
            Class.forName("pzbutter.VboMerge$GameRuns$H");   // every field of the game's class is where the handles look for it
        } finally { VboMerge.runs = game; VboMerge.reset(); VboMerge.guard.on = was; }
    }
}
