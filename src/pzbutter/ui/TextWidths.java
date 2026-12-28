package pzbutter;

/**
 * textWidthCache (Undying Optimizer 3.1-3.3): TextManager.MeasureStringX answers for (font object, text) are kept.
 * Context menus re-measure every option on every opening (and each addOption re-measures the whole menu). Keyed by
 * the font object (identity), so reloaded fonts (new objects) never reuse old widths; cleared on TextManager.Init.
 * An open-addressing table (linear probing, at most half full); when full, one random entry is dropped.
 * It only ever stores the game's own answers. Main thread only. (Low-probability variant b of 2026-10-21.)
 */
final class TextWidths {
    static final int MAX = 8192;
    static volatile boolean on;

    private TextWidths() {}

    static void init() { on = Settings.flag("textWidthCache"); UiPatches.widthGuard.on = on; }

    private static final int CAP = MAX * 2, MASK = CAP - 1;
    private static final Object[] fonts = new Object[CAP];
    private static final String[] texts = new String[CAP];
    private static final Integer[] widths = new Integer[CAP];
    private static int size, rng = 0x9E3779B9;

    private static int slot(Object font, String text) {
        return ((System.identityHashCode(font) * 31 + text.hashCode()) * 0x9E3779B1) >>> 18;   // 14 bits = CAP
    }

    static Integer get(Object font, String text) {
        String[] ts = texts;
        Object[] fs = fonts;
        for (int i = slot(font, text); ; i = (i + 1) & MASK) {
            String t = ts[i];
            if (t == null) return null;
            if (fs[i] == font && (t == text || t.equals(text))) return widths[i];
        }
    }

    static int getInt(Object font, String text) {
        Integer w = get(font, text);
        return w == null ? -1 : w.intValue();
    }

    static void put(Object font, String text, int width) {
        String[] ts = texts;
        Object[] fs = fonts;
        int i = slot(font, text);
        for (; ts[i] != null; i = (i + 1) & MASK)
            if (fs[i] == font && (ts[i] == text || ts[i].equals(text))) { widths[i] = width; return; }
        if (size >= MAX) {   // full: drop one random entry (backward-shift delete), then re-find the free slot
            rng ^= rng << 13; rng ^= rng >>> 17; rng ^= rng << 5;
            int d = rng & MASK;
            while (ts[d] == null) d = (d + 1) & MASK;
            remove(d);
            for (i = slot(font, text); ts[i] != null; i = (i + 1) & MASK) { }
        }
        fs[i] = font; ts[i] = text; widths[i] = width; size++;
    }

    private static void remove(int d) {
        String[] ts = texts;
        Object[] fs = fonts;
        Integer[] ws = widths;
        for (int j = d; ; ) {
            j = (j + 1) & MASK;
            String tj = ts[j];
            if (tj == null) break;
            int h = slot(fs[j], tj);
            if (((j - h) & MASK) >= ((j - d) & MASK)) { fs[d] = fs[j]; ts[d] = tj; ws[d] = ws[j]; d = j; }
        }
        fs[d] = null; ts[d] = null; ws[d] = null; size--;
    }

    static int size() { return size; }

    static void clear() {
        java.util.Arrays.fill(fonts, null); java.util.Arrays.fill(texts, null); java.util.Arrays.fill(widths, null);
        size = 0;
    }
}
