package pzbutter;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/**
 * VPMC 2, 3 and 5 (spec ViewpointMultiCore_uncovered; TODO 4.30): the quality governor's tier applied to Viewpoint's live settings, never
 * saved. The player's values are the baseline: restored bit for bit at tier 0, adopted when the player edits them, kept in a journal for
 * a crash, and put back around Viewpoint's own save (it writes every setting's current value). Game thread only.
 */
public final class VpKnobs {
    /** One live setting: Viewpoint's LiveSettings.Number, or a fake. set() may round. */
    public interface Num {
        float get();
        void set(float v);
        float min();
        float max();
    }

    public static final int DISTANCE = 0, DETAIL = 1, PACING = 2;

    /** cooker: also dropped to its minimum while the OS is short of commit. eight: never below min(the player's value, 8). */
    public record Spec(String cls, String field, int category, float floor, boolean cooker, boolean eight) {}

    public static final Spec[] SPECS = {
        new Spec("viewpoint.world.ChunkBuilds", "BUILD_MAX", PACING, 0.55f, false, false),
        new Spec("viewpoint.world.ChunkBuilds", "BUILD_MIN", PACING, 0.55f, false, false),
        new Spec("viewpoint.world.ChunkBuilds", "MAX_COOKING", PACING, 0.55f, true, false),
        new Spec("viewpoint.far.FarWorld", "BUDGET", PACING, 0.55f, false, false),
        new Spec("viewpoint.far.FarWorld", "JOBS", PACING, 0.55f, true, false),
        new Spec("viewpoint.far.FarShell", "JOBS", PACING, 0.55f, true, false),
        new Spec("viewpoint.render.FloorBakes", "BUDGET", DETAIL, 0.70f, false, false),
        new Spec("viewpoint.render.ShellGround", "BUDGET", DETAIL, 0.75f, false, false),
        new Spec("viewpoint.models.Corpses", "MOST", DETAIL, 0.50f, false, true),   // how many are 3D (0.1.7.2: 0 to 512, 256); LIMIT is how far, in squares
        new Spec("viewpoint.far.FarWorld", "DETAIL_1", DISTANCE, 0.80f, false, false),
        new Spec("viewpoint.far.FarWorld", "DETAIL_2", DISTANCE, 0.80f, false, false),
        new Spec("viewpoint.far.FarWorld", "DETAIL_4", DISTANCE, 0.80f, false, false),
    };

    /** Rows: distance, detail, pacing; columns: tier 0..5 (the spec's single-tier table, the one our governor matches). */
    private static final float[][] BY_CATEGORY = {
        {1f, 1f, 1f, 0.94f, 0.88f, 0.82f},
        {1f, 1f, 0.88f, 0.78f, 0.68f, 0.55f},
        {1f, 0.85f, 0.75f, 0.68f, 0.60f, 0.55f},
    };

    static final long LOW_MIB = 1536, OK_MIB = 2560;

    // G14 levers: name, {mult1, mult2}, {floor1, floor2} — throttle levels 1 and 2.
    private static final Object[][] LEVERS = {
        {"viewpoint.world.ChunkBuilds.BUILD_MAX", 0.6f, 0.4f, 3.5f, 2f},
        {"viewpoint.world.ChunkBuilds.BUILD_MIN", 0.7f, 0.5f, 1.5f, 1f},
        {"viewpoint.far.FarWorld.BUDGET", 0.6f, 0.35f, 0.5f, 0.25f},
        {"viewpoint.world.ChunkBuilds.MAX_COOKING", 1f, 0.4f, 48f, 48f},
        {"viewpoint.far.FarWorld.JOBS", 1f, 0.5f, 1f, 1f},
    };

    /** A saved value scaled by a throttle level, never raised and never pushed below a lever floor. */
    public static float throttled(float value, float mult, float floorAbs) {
        float v = Math.min(value, value * mult);
        return v < floorAbs ? Math.min(floorAbs, value) : v;
    }

    private static float lever(String name, float v, int level) {
        for (Object[] row : LEVERS) if (row[0].equals(name)) return throttled(v, (Float) row[level], (Float) row[level + 2]);
        return v;
    }

    public static float factor(Spec s, int tier) {
        int t = Math.max(0, Math.min(5, tier));
        return Math.max(s.floor(), Math.min(1f, BY_CATEGORY[s.category()][t]));
    }

    /** A factor is the share of the way from the setting's own minimum up to the baseline. */
    public static float target(float baseline, float min, float max, float factor, boolean eight) {
        if (factor >= 0.999f) return baseline;
        float lo = Math.min(min, baseline);
        float t = Math.max(min, Math.min(max, lo + (baseline - lo) * factor));
        return eight ? Math.max(t, Math.min(baseline, 8f)) : t;
    }

    private static final class Knob {
        final Spec spec;
        final Num num;
        float baseline, lastWritten;
        boolean reduced;
        Knob(Spec spec, Num num) { this.spec = spec; this.num = num; baseline = lastWritten = num.get(); }
        String name() { return "knob." + spec.cls() + "." + spec.field(); }

        void adopt() {
            float live = num.get();
            if (!reduced) {
                if (Math.abs(live - lastWritten) > 0.01f) baseline = lastWritten = live;
            } else if (live > lastWritten + 0.05f) {
                baseline = Math.max(baseline, live);
                lastWritten = live;
            }
        }

        void write(float v) {
            if (num.get() != v) num.set(v);
            lastWritten = num.get();   // read back: the setter rounds to its step, which is not a player's edit
        }
    }

    /** One of Viewpoint's memory pools: its chosen size setting (MiB) and its use and limit in bytes. */
    public static final class Trim {
        final Num chosen;
        final LongSupplier used;
        final LongConsumer limit;
        final LongSupplier found;
        private float stock, written;
        private long stockLimit;   // Viewpoint starts its pools without one (Long.MAX_VALUE)
        private boolean trimmed;

        public Trim(Num chosen, LongSupplier used, LongConsumer limit, LongSupplier found) { this.chosen = chosen; this.used = used; this.limit = limit; this.found = found; }

        void trim() {
            float live = chosen.get();
            if (!trimmed) stockLimit = found.getAsLong();
            if (!trimmed || live != written) stock = live;   // the first time, or the player picked a size meanwhile
            long usedMib = used.getAsLong() >> 20;
            chosen.set(Math.max(chosen.min(), Math.min(stock, usedMib * 1.25f + 16)));
            written = chosen.get();
            limit.accept((long) written << 20);
            trimmed = true;
        }

        void restore() {
            if (!trimmed) return;
            if (chosen.get() == written) chosen.set(stock);   // else the player picked a size meanwhile: it stays
            limit.accept(stockLimit);
            trimmed = false;
        }
    }

    private final File journal;
    private final Properties kept = new Properties();
    private final Map<String, Knob> knobs = new LinkedHashMap<>();
    private final List<Trim> pools = new ArrayList<>();
    private int tier;
    private int throttleLevel;
    private boolean emergency;

    public VpKnobs(File journal) {
        this.journal = journal;
        if (journal.isFile()) {
            try (InputStream in = Files.newInputStream(journal.toPath())) { kept.load(in); }
            catch (IOException | IllegalArgumentException e) { System.out.println("[PZ Butter Viewpoint] knob journal unreadable: " + e); }
        }
    }

    public int bound() { return knobs.size(); }

    public void bind(Spec spec, Num num) {
        Knob k = new Knob(spec, num);
        String was = kept.getProperty(k.name());
        if ("true".equals(kept.getProperty("dirty")) && was != null) {   // the last session died while reduced
            try {
                k.baseline = Float.parseFloat(was);
                k.write(k.baseline);
            } catch (NumberFormatException ignored) { }
        }
        knobs.put(k.name(), k);
    }

    public void pools(Trim... trims) { pools.addAll(List.of(trims)); }

    public void tier(int t) {
        tier = Math.max(0, Math.min(5, t));
        apply();
    }

    /** G14 main-thread throttle: 0 = off, 1 and 2 scale the pacing levers down. */
    public void throttle(int level) {
        throttleLevel = Math.max(0, Math.min(2, level));
        apply();
    }

    /** The OS commit left in MiB; 0 or less is unreadable and changes nothing. */
    public void commit(long leftMib) {
        if (leftMib <= 0) return;
        boolean now = emergency ? leftMib < OK_MIB : leftMib < LOW_MIB;
        boolean changed = now != emergency;
        emergency = now;
        if (changed) {
            System.out.println(now ? "[PZ Butter Viewpoint] low OS commit (" + leftMib + " MiB left): Viewpoint's builders and pools are held down; raise the Windows pagefile"
                : "[PZ Butter Viewpoint] OS commit recovered (" + leftMib + " MiB left)");
            apply();
        }
        for (Trim p : pools) if (now) p.trim(); else p.restore();
    }

    private void apply() {
        boolean any = false;
        for (Knob k : knobs.values()) k.adopt();
        float[] want = new float[knobs.size()];
        int i = 0;
        for (Knob k : knobs.values()) {
            float v = emergency && k.spec.cooker() ? Math.min(k.num.min(), k.baseline)
                : target(k.baseline, k.num.min(), k.num.max(), factor(k.spec, tier), k.spec.eight());
            if (throttleLevel > 0) v = lever(k.name().substring(5), v, throttleLevel);
            want[i++] = v;
            any |= v != k.baseline;
        }
        if (any) save(true);   // the journal is dirty before the first value moves
        i = 0;
        for (Knob k : knobs.values()) {
            float v = want[i++];
            k.write(v);
            k.reduced = v != k.baseline;
        }
        if (!any) save(false);
    }

    /** Everything back to the player's values (main menu, exit). */
    public void restore() {
        tier = 0;
        throttleLevel = 0;
        emergency = false;
        for (Trim p : pools) p.restore();
        apply();
    }

    /** Around Viewpoint's own save: it must write the player's values, not ours. */
    public void beforeSave() {
        for (Knob k : knobs.values()) {
            k.adopt();
            k.write(k.baseline);
            k.reduced = false;
        }
    }

    public void afterSave() { apply(); }

    /** Cap one knob at max (never above the player's baseline); used by the ladder assist. */
    public void cap(String cls, String field, float max) {
        Knob k = knobs.get("knob." + cls + "." + field);
        if (k == null) return;
        float v = Math.min(k.baseline, max);
        if (k.num.get() != v) { k.write(v); k.reduced = v != k.baseline; }
    }

    /** Re-apply tier + throttle after an assist cap. */
    public void reapply() { apply(); }

    private void save(boolean dirty) {
        if (knobs.isEmpty()) return;
        kept.setProperty("schema", "2");
        kept.setProperty("dirty", Boolean.toString(dirty));
        for (Knob k : knobs.values()) kept.setProperty(k.name(), Float.toString(k.baseline));
        try {
            File dir = journal.getAbsoluteFile().getParentFile();
            dir.mkdirs();
            File tmp = new File(dir, journal.getName() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp.toPath())) { kept.store(out, "PZ Butter: Viewpoint settings held by the quality governor"); }
            Files.move(tmp.toPath(), journal.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            System.out.println("[PZ Butter Viewpoint] knob journal not written: " + e);
        }
    }
}
