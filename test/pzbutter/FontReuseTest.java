package pzbutter;

import java.util.HashMap;
import java.util.Map;

/** fontReuse: oracle (the signature changes with any language, option or font-file change and with nothing else) and probe (the second pass is skipped only when equal). */
public final class FontReuseTest {
    static void run() {
        Map<String, String> a = new HashMap<>();
        for (int i = 0; i < 50; i++) a.put("media/fonts/EN/f" + i + ".fnt", "/game/media/fonts/EN/f" + i + ".fnt");
        a.put("media/lua/x.lua", "/game/x.lua");   // not a font file
        Object base = FontReuse.signature("EN", false, 1, a);
        assert FontReuse.signature("EN", false, 1, new HashMap<>(a)).equals(base) : "same content, same signature";
        Map<String, String> b = new HashMap<>(a);
        b.put("media/lua/y.lua", "/mod/y.lua");
        assert FontReuse.signature("EN", false, 1, b).equals(base) : "other files do not count";
        b.put("media/fonts/EN/f3.fnt", "/mod/media/fonts/EN/f3.fnt");
        assert !FontReuse.signature("EN", false, 1, b).equals(base) : "a mod replaced one font";
        Map<String, String> c = new HashMap<>(a);
        c.put("media/fonts/FR/g.fnt", "/mod/g.fnt");
        assert !FontReuse.signature("EN", false, 1, c).equals(base) : "a mod added one font";
        assert !FontReuse.signature("FR", false, 1, a).equals(base) && !FontReuse.signature("EN", true, 1, a).equals(base) && !FontReuse.signature("EN", false, 2, a).equals(base);
        // C-552: the log names what differs
        assert FontReuse.differs(base, FontReuse.signature("EN", false, 1, b)).equals("font files [media/fonts/EN/f3.fnt]") : FontReuse.differs(base, FontReuse.signature("EN", false, 1, b));
        assert FontReuse.differs(base, FontReuse.signature("FR", false, 2, a)).equals("language EN -> FR, font size 1 -> 2") : FontReuse.differs(base, FontReuse.signature("FR", false, 2, a));
        FontReuse.guard.on = false;
        assert !FontReuse.unchanged() : "guard off: always load";
        System.out.println("FontReuseTest ok");
    }
}
