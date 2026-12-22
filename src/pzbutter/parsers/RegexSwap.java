package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * cutawayNoRegex (audit S-09): IsoGridSquare.DoCutawayShaderSprite takes the number after the last '_' of a tile name with
 * String.replaceAll("(.*)_", ""), which compiles a Pattern on every medical or roof cutaway tile. Its replaceAll calls become
 * {@link #replaceAll}, which answers that one pattern with lastIndexOf and hands every other pattern to the stock call.
 */
public final class RegexSwap {
    private RegexSwap() {}

    static final String CLS = "zombie/iso/IsoGridSquare";
    /** Classes that turn backslashes to slashes with replaceAll("\\\\", "/"). */
    static final String[] PATH_CLASSES = {"zombie/iso/worldgen/WorldGenUtils", "zombie/core/textures/Texture", "zombie/core/skinnedmodel/population/PopTemplateManager",
        "zombie/core/skinnedmodel/population/ClothingItemAssetManager", "zombie/core/skinnedmodel/advancedanimation/AnimatedModel"};

    private static final java.util.concurrent.atomic.LongAdder SLASH = Work.counter("pathSlashNoRegex");

    /** Same result as s.replaceAll(regex, repl). Public: the rewritten class calls it. */
    public static String replaceAll(String s, String regex, String repl) {
        if (repl.isEmpty() && "(.*)_".equals(regex) && s.indexOf('\n') < 0 && s.indexOf('\r') < 0
            && s.indexOf('\u0085') < 0 && s.indexOf('\u2028') < 0 && s.indexOf('\u2029') < 0) {
            int i = s.lastIndexOf('_');
            return i < 0 ? s : s.substring(i + 1);   // greedy (.*)_ ends at the last '_'; the rest of the string is kept
        }
        if ("/".equals(repl) && "\\\\".equals(regex)) { SLASH.increment(); return s.replace('\\', '/'); }   // the regex \\ is one backslash; the replacement has no $ or \
        return s.replaceAll(regex, repl);
    }

    /** worldGenGlobCache (audit B-10, glob half): world generation calls String.matches per square, compiling the same few globs each time. */
    static final String[] GLOB_CLASSES = {"zombie/iso/worldgen/WorldGenChunk", "zombie/iso/worldgen/WorldGenUtils"};

    private static final java.util.Map<String, java.util.regex.Pattern> GLOBS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Same result as s.matches(regex). Public: the rewritten class calls it. The regexes come from the worldgen config: a small, fixed set. */
    public static boolean matches(String s, String regex) {
        return GLOBS.computeIfAbsent(regex, java.util.regex.Pattern::compile).matcher(s).matches();
    }

    private static boolean isMatches(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL && i.owner().asInternalName().equals("java/lang/String")
            && i.name().equalsString("matches") && i.type().equalsString("(Ljava/lang/String;)Z");
    }

    /** Null when the class has no String.matches call (changed game, or already rewritten). */
    static byte[] rewriteMatches(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null || Rewrites.count(m, RegexSwap::isMatches) == 0) return pzbutter.Miss.because("RegexSwap.rewriteMatches: m == null || Rewrites.count(m, RegexSwap::isMatches) == 0");
        ClassDesc me = ClassDesc.of("pzbutter.RegexSwap");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String, ConstantDescs.CD_String);
        return Rewrites.apply(m, loader, null, (cb, e) -> { if (isMatches(e)) cb.invokestatic(me, "matches", t); else cb.with(e); });
    }

    private static boolean isReplaceAll(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL && i.owner().asInternalName().equals("java/lang/String")
            && i.name().equalsString("replaceAll");
    }

    /** Null when the class has no replaceAll call (changed game). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) { return rewrite(bytes, loader, CLS); }

    /** The same swap for any class that calls String.replaceAll (pathSlashNoRegex: backslash to slash in file names). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null || Rewrites.count(m, RegexSwap::isReplaceAll) == 0) return pzbutter.Miss.because("RegexSwap.rewrite: m == null || Rewrites.count(m, RegexSwap::isReplaceAll) == 0");
        ClassDesc me = ClassDesc.of("pzbutter.RegexSwap");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String);
        return Rewrites.apply(m, loader, null, (cb, e) -> { if (isReplaceAll(e)) cb.invokestatic(me, "replaceAll", t); else cb.with(e); });
    }
}
