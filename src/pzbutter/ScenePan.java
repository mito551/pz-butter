package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Dev: a camera pan path for benchmarks. A pan file has one waypoint per line,
 * {@code x y zoom seconds}, where seconds is the travel time from the previous
 * waypoint. Seamed so the tests (no game world) can watch the camera writes.
 */
public final class ScenePan implements SceneDriver.Action {
    public interface Camera { void set(double x, double y, double zoom); }

    private final List<double[]> path;
    private final Camera camera;
    private long startMs;
    private boolean writeFailed;   // one line, not one per frame

    /** Settings constructor used by SceneDriver. */
    public ScenePan() {
        this(load(Settings.text("devRoute", "")), new GameCamera());
    }

    ScenePan(List<double[]> path, Camera camera) {
        this.path = path;
        this.camera = camera;
    }

    private static List<double[]> load(String file) {
        if (file.isEmpty()) {
            Log.say("pan: no devRoute file");
            return List.of();
        }
        try {
            return parse(Files.readString(Path.of(file)));
        } catch (Throwable t) {
            Log.say("pan: cannot read " + file + ": " + t);
            return List.of();
        }
    }

    public static List<double[]> parse(String text) {
        List<double[]> out = new ArrayList<>();
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split("\\s+");
            if (f.length != 4) throw new IllegalArgumentException("line " + (i + 1) + ": expected 4 fields");
            try {
                double[] p = {Double.parseDouble(f[0]), Double.parseDouble(f[1]),
                        Double.parseDouble(f[2]), Double.parseDouble(f[3])};
                for (double v : p) if (!Double.isFinite(v)) throw new IllegalArgumentException("line " + (i + 1) + ": not a finite number");
                if (p[2] <= 0 || p[3] < 0) throw new IllegalArgumentException("line " + (i + 1) + ": bad zoom or time");
                out.add(p);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("line " + (i + 1) + ": not a number");
            }
        }
        return out;
    }

    /** Position at t seconds: linear between waypoints, held before the first and after the last. */
    public static double[] at(List<double[]> path, double t) {
        if (path.isEmpty()) return new double[] {0, 0, 1};
        double[] first = path.get(0);
        if (t <= 0) return new double[] {first[0], first[1], first[2]};
        double elapsed = 0;
        for (int i = 1; i < path.size(); i++) {
            double[] a = path.get(i - 1), b = path.get(i);
            double dur = b[3];
            if (t <= elapsed + dur) {
                double f = dur == 0 ? 1 : (t - elapsed) / dur;
                return new double[] {a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f};
            }
            elapsed += dur;
        }
        double[] last = path.get(path.size() - 1);
        return new double[] {last[0], last[1], last[2]};
    }

    @Override public void start() { startAt(System.currentTimeMillis()); }

    void startAt(long nowMs) {
        startMs = nowMs;
    }

    @Override public void frame(long nowMs) { apply((nowMs - startMs) / 1000.0); }

    void apply(double seconds) {
        if (path.isEmpty()) return;
        double[] p = at(path, seconds);
        try { camera.set(p[0], p[1], p[2]); } catch (Throwable t) { if (!writeFailed) { writeFailed = true; Log.say("pan: camera write failed: " + t); } }
    }

    @Override public void stop() { }

    /** The game's camera: the player's camera offsets and zoom, written directly. */
    static final class GameCamera implements Camera {
        private static boolean logged;

        private static void unbound() {
            if (!logged) { logged = true; Log.say("pan: camera not bound"); }
        }

        @Override public void set(double x, double y, double zoom) {
            zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.getInstance();
            if (p == null) { unbound(); return; }
            int n = p.getPlayerNum();
            if (zombie.iso.IsoCamera.cameras == null || n < 0 || n >= zombie.iso.IsoCamera.cameras.length
                    || zombie.iso.IsoCamera.cameras[n] == null) {
                unbound();
                return;
            }
            zombie.iso.PlayerCamera c = zombie.iso.IsoCamera.cameras[n];
            c.offX = (float) x;
            c.offY = (float) y;
            c.zoom = (float) zoom;
        }
    }
}
