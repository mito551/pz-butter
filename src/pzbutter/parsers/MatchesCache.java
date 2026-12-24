package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * worldGenRegexCache (audit B-10, the regex part): WorldGenChunk.isProtected and cleanChunk and WorldGenUtils.canPlace test tile names with String.matches,
 * which compiles its pattern on every call (once per protected entry per tile of every generated chunk). Those calls become
 * {@link #matches}: the same answer from a compiled pattern kept per pattern text (at most {@value #MAX} texts; more run stock), and
 * each answer is kept per tile name. The three String.replace calls that make the pattern text go through {@link #replace}.
 */
public final class MatchesCache {
    private MatchesCache() {}

    static final String[] CLASSES = {"zombie/iso/worldgen/WorldGenChunk", "zombie/iso/worldgen/WorldGenUtils"};
    static final int MAX = 4096, MAX_ANSWERS = 1 << 18;
    /** A pattern with the answer for every tile name asked so far. */
    private record Kept(Pattern pattern, ConcurrentHashMap<String, Boolean> answers) {}
    private static final ConcurrentHashMap<String, Kept> patterns = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> dots = new ConcurrentHashMap<>(), stars = new ConcurrentHashMap<>(), marks = new ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger compiled = new java.util.concurrent.atomic.AtomicInteger();   // loader threads compile in parallel
    static final java.util.concurrent.atomic.AtomicInteger answers = new java.util.concurrent.atomic.AtomicInteger();

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("worldGenRegexCache");

    /** s.matches(regex). Public: the rewritten class calls it. */
    public static boolean matches(String s, String regex) {
        Kept k = patterns.get(regex);
        WORK.increment();
        if (k == null) {
            if (patterns.size() >= MAX) return s.matches(regex);
            k = new Kept(Pattern.compile(regex), new ConcurrentHashMap<>());   // a bad pattern throws here exactly as String.matches does
            Kept other = patterns.putIfAbsent(regex, k);
            if (other == null) compiled.incrementAndGet(); else k = other;
        }
        Boolean known = k.answers.get(s);
        if (known != null) return known;
        boolean r = k.pattern.matcher(s).matches();
        if (answers.get() < MAX_ANSWERS && k.answers.putIfAbsent(s, r) == null) answers.incrementAndGet();
        return r;
    }

    /** s.replace(from, to): the game turns the same few name patterns into regular expressions for every tile. Public: the rewritten class calls it. */
    public static String replace(String s, CharSequence from, CharSequence to) {
        ConcurrentHashMap<String, String> m = "\\.".equals(to) && ".".equals(from) ? dots : ".*".equals(to) && "*".equals(from) ? stars
            : ".?".equals(to) && "?".equals(from) ? marks : null;
        if (m == null) return s.replace(from, to);
        String r = m.get(s);
        if (r != null) return r;
        r = s.replace(from, to);
        if (m.size() < MAX) m.putIfAbsent(s, r);
        return r;
    }

    private static boolean isReplace(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/String") && i.name().equalsString("replace")
            && i.type().equalsString("(Ljava/lang/CharSequence;Ljava/lang/CharSequence;)Ljava/lang/String;");
    }

    private static boolean isMatches(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/String") && i.name().equalsString("matches")
            && i.type().equalsString("(Ljava/lang/String;)Z");
    }

    /** Null when the class has no String.matches call (changed game, or already rewritten). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null || Rewrites.count(m, MatchesCache::isMatches) == 0) return pzbutter.Miss.because("MatchesCache.rewrite: m == null || Rewrites.count(m, MatchesCache::isMatches) == 0");
        ClassDesc me = ClassDesc.of("pzbutter.MatchesCache");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String, ConstantDescs.CD_String);
        ClassDesc cs = ClassDesc.of("java.lang.CharSequence");
        MethodTypeDesc r = MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, cs, cs);
        return Rewrites.apply(m, loader, null, (cb, e) -> {
            if (isMatches(e)) cb.invokestatic(me, "matches", t);
            else if (isReplace(e)) cb.invokestatic(me, "replace", r);
            else cb.with(e);
        });
    }
}
