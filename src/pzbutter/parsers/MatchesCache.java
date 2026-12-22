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
 * {@link #matches}: the same answer from a compiled pattern kept per pattern text (at most {@value #MAX} texts; more run stock).
 */
public final class MatchesCache {
    private MatchesCache() {}

    static final String[] CLASSES = {"zombie/iso/worldgen/WorldGenChunk", "zombie/iso/worldgen/WorldGenUtils"};
    static final int MAX = 4096;
    private static final ConcurrentHashMap<String, Pattern> patterns = new ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger compiled = new java.util.concurrent.atomic.AtomicInteger();   // loader threads compile in parallel

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("worldGenRegexCache");

    /** s.matches(regex). Public: the rewritten class calls it. */
    public static boolean matches(String s, String regex) {
        Pattern p = patterns.get(regex);
        WORK.increment();
        if (p == null) {
            if (patterns.size() >= MAX) return s.matches(regex);
            p = Pattern.compile(regex);   // a bad pattern throws here exactly as String.matches does
            if (patterns.putIfAbsent(regex, p) == null) compiled.incrementAndGet();
        }
        return p.matcher(s).matches();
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
        return Rewrites.apply(m, loader, null, (cb, e) -> { if (isMatches(e)) cb.invokestatic(me, "matches", t); else cb.with(e); });
    }
}
