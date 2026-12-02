package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * devCompositeCensus (Plan 34 Z-SIGHT Beat, measurement only): how often a clothing texture blend repeats an earlier one exactly.
 * Every composite goes through TextureCombiner.combine(commands), and the commands are all its inputs, so two equal lists give the
 * same texture, unless a shader value is drawn at random between a minimum and a maximum (42.22: combine calls Rand.Next for each).
 * A cache that builds an outfit once could only serve the repeats this counts. Render thread; changes nothing.
 */
public final class CompositeCensus {
    private CompositeCensus() {}

    public static final Guard guard = new Guard("devCompositeCensus");
    private static final int MAX = 100_000;

    private static final HashSet<String> seen = new HashSet<>();
    private static final IdentityHashMap<Object, String> made = new IdentityHashMap<>();   // a blended texture to what made it
    private static String pending;
    static long blends, repeats, random;

    static void init() { guard.on = Settings.enabled && Settings.flag("devCompositeCensus"); }

    public static void before(Object commands) {
        if (!guard.on) return;
        try {
            pending = null;
            if (!(commands instanceof ArrayList<?> list)) return;
            StringBuilder s = new StringBuilder();
            boolean varies = false;
            for (Object o : list) {
                var c = (zombie.core.textures.TextureCombinerCommand) o;
                s.append(name(c.tex)).append('|').append(name(c.mask)).append('|').append(c.x).append(',').append(c.y).append(',')
                        .append(c.w).append(',').append(c.h).append('|').append(c.blendSrc).append(',').append(c.blendDest).append(',')
                        .append(c.blendSrcA).append(',').append(c.blendDestA).append('|').append(c.shader == null ? 0 : System.identityHashCode(c.shader));
                if (c.shaderParams != null)
                    for (var p : c.shaderParams) {
                        s.append('|').append(p.name).append('=').append(p.min).append(':').append(p.max);
                        varies |= p.min != p.max;
                    }
                s.append(';');
            }
            note(s.toString(), varies);
        } catch (Throwable t) { guard.fail(t); }
    }

    /** One blend's description; varies: it holds a value picked at random, so it never repeats. */
    static void note(String signature, boolean varies) {
        blends++;
        if (varies) {
            random++;
            pending = "random#" + blends;
        } else {
            if (seen.size() >= MAX) seen.clear();
            if (!seen.add(signature)) repeats++;
            pending = signature;
        }
        if (blends % 500 == 0) Log.say(line());
    }

    /** The texture the blend returned, so that a later blend using it is described by what made it. */
    public static void after(Object result) {
        if (!guard.on) return;
        try {
            if (result == null || pending == null) return;
            if (made.size() >= MAX) made.clear();
            made.put(result, "(" + Integer.toHexString(pending.hashCode()) + ":" + pending.length() + ")");
            pending = null;
        } catch (Throwable t) { guard.fail(t); }
    }

    private static String name(Object texture) {
        if (texture == null) return "-";
        String m = made.get(texture);
        if (m != null) return m;
        var t = (zombie.core.textures.Texture) texture;
        String n = t.getName();
        return n != null && !n.isEmpty() ? n : "#" + System.identityHashCode(t);
    }

    static String line() {
        return "devCompositeCensus: " + blends + " clothing blends, " + repeats + " repeat an earlier one exactly, " + random + " hold a random value";
    }

    static void reset() {
        seen.clear();
        made.clear();
        pending = null;
        blends = repeats = random = 0;
    }
}
