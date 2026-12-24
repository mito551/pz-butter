package pzbutter;

import java.util.Locale;

/**
 * Viewpoint answers the game's getRelativeFile from the name alone: it lower-cases the name, splits it with a regular expression, resolves "." and
 * ".." on a deque and joins it again, and does all of that twice per call. Here one pass over the characters says whether the name is in that form
 * already (then it is the answer, without any allocation), otherwise a second pass writes it. The last written name is kept for the second call.
 * Held (off): {@code -Dpzbutter.vp.relativePathsFast=true} or {@code overrides=+vp.relativePathsFast}.
 */
public final class VpRelativePaths {
    private VpRelativePaths() {}

    static final String CLS = "viewpoint/game/RelativePaths";

    /** Immutable and swapped whole: threads may overwrite each other's, never see half of one. */
    private record Last(String raw, String result) {}
    private static Last last;
    /** Test probe: names written by the second pass. */
    static int written;

    /** RelativePaths.relative(String): null when the name is no relative file name or leads out of its folder. */
    public static String normalize(String path) {
        if (path == null || path.isEmpty()) return null;
        char first = path.charAt(0);
        if (first == '/' || first == '\\') return null;
        int n = path.length();
        boolean asIs = true, ascii = true, dot = false, other = false;   // dot, other: what the last segment has
        char before = '/';
        for (int i = 0; i < n; i++) {
            char c = path.charAt(i);
            if (c == ':') return null;
            if (c == '/' || c == '\\') {
                asIs &= c == '/' && before != '/';
                dot = other = false;
            } else if (c == '.') {
                dot = true;
                asIs &= before != '/';   // ".", ".." or a hidden file: the second pass sorts them out
            } else {
                other = true;
                if (c >= 128) asIs = ascii = false;
                else if (c >= 'A' && c <= 'Z') asIs = false;
            }
            before = c;
        }
        if (!dot || !other) return null;
        if (asIs) return path;
        Last l = last;
        if (l != null && l.raw == path) return l.result;
        String r = write(ascii ? path : path.toLowerCase(Locale.ENGLISH));
        last = new Last(path, r);
        return r;
    }

    private static String write(String s) {
        written++;
        int n = s.length();
        var out = new StringBuilder(n);
        for (int from = 0; from < n; ) {
            int to = from;
            while (to < n && s.charAt(to) != '/' && s.charAt(to) != '\\') to++;
            int length = to - from;
            if (length == 2 && s.charAt(from) == '.' && s.charAt(from + 1) == '.') {
                if (out.isEmpty()) return null;
                out.setLength(Math.max(0, out.lastIndexOf("/")));
            } else if (length > 1 || length == 1 && s.charAt(from) != '.') {
                if (!out.isEmpty()) out.append('/');
                for (int i = from; i < to; i++) {
                    char c = s.charAt(i);
                    out.append(c >= 'A' && c <= 'Z' ? (char) (c + 32) : c);
                }
            }
            from = to + 1;
        }
        return out.toString();
    }

    /** relative(String); its namesake with the file system stays, and asks this one. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        var m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("VpRelativePaths: not " + CLS);
        var s = java.lang.constant.ConstantDescs.CD_String;
        return FastTransform.replaceBody(m, loader, "relative", "(Ljava/lang/String;)Ljava/lang/String;",
            cb -> cb.aload(0).invokestatic(java.lang.constant.ClassDesc.of("pzbutter.VpRelativePaths"), "normalize", java.lang.constant.MethodTypeDesc.of(s, s)).areturn());
    }
}
