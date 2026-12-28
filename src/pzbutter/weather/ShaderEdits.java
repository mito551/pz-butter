package pzbutter;

import java.util.regex.Pattern;

/**
 * Plan 5a Task 6: puddle and fog early-Z. The stock shaders write gl_FragDepth, which switches the GPU's early depth test off for
 * every fragment. Here the depth comes from the vertex stage instead (the orthographic projection keeps w at 1), so hidden wet ground
 * and fog are rejected before the costly fragment shader. The text is edited in memory after the game's own file loader returns it.
 *
 * <p>viewConeReads: the shader that lays the view cone over the screen sums the alpha of 25 texels for every pixel. The texture has only a red channel
 * (GL_R8, no swizzle anywhere in the game), so each answers 1 and the sum is always 25: the edge comes from the depth test alone. The sum is written
 * down instead, and the compiler drops the reads with it.
 */
public final class ShaderEdits {
    private ShaderEdits() {}

    public static final Guard puddle = new Guard("puddleEarlyZ");
    public static final Guard fog = new Guard("fogEarlyZ");
    public static final Guard cone = new Guard("viewConeReads");

    private static final Pattern FRAG_DEPTH = Pattern.compile("[ \\t]*gl_FragDepth\\s*=[^;]*;[ \\t]*\\R?");
    private static final Pattern POSITION = Pattern.compile("gl_Position\\s*=[^;]*;");

    /** The two loops around {@code sam = texture2D(tex, ...); alpha += sam.a;}. */
    private static final Pattern CONE_SUM = Pattern.compile("for \\(int y = -BLUR_RANGE;[^{}]*\\{\\s*for \\(int x = -BLUR_RANGE;[^{}]*\\{[^{}]*\\balpha \\+= sam\\.a;\\s*\\}\\s*\\}");

    /** A group's vertex edit has run: its fragment edit may now drop the depth write (a vertex stage left stock would leave the depth wrong). */
    private static volatile boolean puddleVert, fogVert;
    private static final java.util.Set<String> told = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static void init() {
        puddle.arm();
        fog.arm();
        cone.arm();
    }

    static void resetForTest(boolean puddleOn, boolean fogOn) {
        puddle.on = puddleOn;
        fog.on = fogOn;
        puddleVert = false;
        fogVert = false;
        told.clear();
    }

    /** The shader file's text, edited when it is one of ours and its switch is on; otherwise {@code source} itself. Never throws. */
    public static String edit(String fileName, String source) {
        try {
            if (fileName == null || source == null) return source;
            String base = fileName.substring(Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1);
            if (puddle.on) {
                if (base.equals("puddles_common.vert.glsl")) return vertex(source, "aFragDepth", base, "puddleEarlyZ", true);
                if (base.equals("puddles_common.frag.glsl")) return fragment(source, base, "puddleEarlyZ", true);
            }
            if (fog.on) {
                if (base.equals("fog.vert")) return vertex(source, "aDepth", base, "fogEarlyZ", false);
                if (base.equals("fog.frag")) return fragment(source, base, "fogEarlyZ", false);
            }
            if (cone.on && base.equals("visibilityBlur.frag")) {
                var m = CONE_SUM.matcher(source);
                return m.find() ? m.replaceFirst("alpha = BLUR_SAMPLES;") : stock(source, base, "viewConeReads");
            }
            return source;
        } catch (Throwable t) {
            return source;
        }
    }

    private static String vertex(String src, String attr, String file, String key, boolean isPuddle) {
        var m = POSITION.matcher(src);
        if (!src.contains(attr) || !m.find()) return stock(src, file, key);
        String out = src.substring(0, m.end()) + "\n\tgl_Position.z = " + attr + " * 2.0 - 1.0;" + src.substring(m.end());
        if (isPuddle) puddleVert = true; else fogVert = true;
        return out;
    }

    private static String fragment(String src, String file, String key, boolean isPuddle) {
        if (!(isPuddle ? puddleVert : fogVert)) return src;   // the vertex stage is not ours yet: keep the depth write (nothing changes)
        var m = FRAG_DEPTH.matcher(src);
        if (!m.find()) return stock(src, file, key);
        return m.replaceAll("");
    }

    private static String stock(String src, String file, String key) {
        if (told.add(file)) Log.say(key + ": " + file + " not as expected, left stock");
        return src;
    }
}
