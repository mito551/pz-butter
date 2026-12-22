package pzbutter;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/**
 * missingFileFast (audit B-11, the exception half): the boot reads an optional file once per mod and per folder (fileGuidTable.xml,
 * and the clothing decal, hair, beard and voice style lists) with {@code new FileInputStream(path)} inside a catch of
 * FileNotFoundException; most mods have none, so a few hundred real exceptions with filled-in stack traces are thrown and dropped.
 * The constructor call becomes {@link #open}: a file that exists is opened exactly as before (after one exists() check, a stat
 * per open in these classes), one that does not throws the same exception type and message without the stack trace.
 */
@On(Threads.Kind.ANY)
public final class MissingFileFast {
    private MissingFileFast() {}

    public static final Guard guard = new Guard("missingFileFast");
    static final List<String> CLASSES = List.of("zombie/ZomboidFileSystem", "zombie/core/skinnedmodel/population/ClothingDecals",
        "zombie/core/skinnedmodel/population/HairStyles", "zombie/core/skinnedmodel/population/BeardStyles", "zombie/core/skinnedmodel/population/VoiceStyles");

    /** An FileNotFoundException that costs no stack walk (callers here catch it and move on). */
    static final class Missing extends FileNotFoundException {
        Missing(String m) { super(m); }
        @Override public synchronized Throwable fillInStackTrace() { return this; }
    }

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("missingFileFast");

    /** The JDK's own reason text for a missing file on this OS, probed once ("(No such file or directory)" on Linux, Windows has its own). */
    private static final String REASON = probeReason();

    private static String probeReason() {
        try { new FileInputStream(new File("pzb-no-such-file-" + System.nanoTime())).close(); } catch (FileNotFoundException e) {
            String m = e.getMessage(); int i = m == null ? -1 : m.lastIndexOf(" (");
            if (i >= 0) return m.substring(i);
        } catch (Throwable ignored) { }
        return " (No such file or directory)";
    }

    @Guarded("guard")
    public static void init() { guard.arm(); }

    /** {@code new FileInputStream(path)}; the message of a missing file is the JDK's own. */
    public static FileInputStream open(String path) throws FileNotFoundException { return open(path, null); }

    private static FileInputStream open(String path, File file) throws FileNotFoundException {
        if (guard.on && path != null && path.indexOf('\0') < 0) {
            try {
                File f = new File(path);
                if (!f.exists()) { WORK.increment(); throw new Missing(path + REASON); }
            } catch (Missing m) { throw m; } catch (Throwable t) { guard.fail(t); }
        }
        return file != null ? new FileInputStream(file) : new FileInputStream(path);
    }

    /** {@code new FileInputStream(file)}: same as the String form. */
    public static FileInputStream open(File file) throws FileNotFoundException {
        return open(file == null ? null : file.getPath(), file);
    }

    private static boolean isNew(CodeElement e) { return e instanceof NewObjectInstruction n && n.className().asInternalName().equals("java/io/FileInputStream"); }
    private static boolean isInit(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKESPECIAL && i.owner().asInternalName().equals("java/io/FileInputStream")
            && i.name().equalsString("<init>") && (i.type().equalsString("(Ljava/lang/String;)V") || i.type().equalsString("(Ljava/io/File;)V"));
    }

    /** Null unless the class has the String constructor calls it expects, each created with new + dup, and no other FileInputStream constructor. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null) return pzbutter.Miss.because("MissingFileFast.rewrite: m == null");
        int news = Rewrites.count(m, MissingFileFast::isNew), inits = Rewrites.count(m, MissingFileFast::isInit);
        int allInits = Rewrites.count(m, e -> e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/io/FileInputStream") && i.name().equalsString("<init>"));
        if (news == 0 || news != inits || inits != allInits) return pzbutter.Miss.because("MissingFileFast.rewrite: news == 0 || news != inits || inits != allInits");
        for (var mm : m.methods()) {   // every new is followed by dup: the rewrite drops that dup with the constructor
            if (mm.code().isEmpty()) continue;
            var els = mm.code().get().elementList();
            for (int i = 0; i < els.size(); i++)
                if (isNew(els.get(i)) && !(i + 1 < els.size() && els.get(i + 1) instanceof StackInstruction s && s.opcode() == Opcode.DUP)) return pzbutter.Miss.because("MissingFileFast.rewrite: isNew(els.get(i)) && !(i + 1 < els.size() && els.get(i + 1) instanceof StackInstruction s ");
        }
        ClassDesc fis = ClassDesc.of("java.io.FileInputStream");
        return Rewrites.apply(m, loader, null, new CodeTransform() {
            boolean dropDup;
            @Override public void atStart(CodeBuilder cb) { dropDup = false; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (dropDup) { dropDup = false; if (e instanceof StackInstruction s && s.opcode() == Opcode.DUP) return; cb.with(e); return; }
                if (isNew(e)) { dropDup = true; return; }
                if (isInit(e)) { cb.invokestatic(ClassDesc.of("pzbutter.MissingFileFast"), "open", MethodTypeDesc.of(fis, ClassDesc.of(((InvokeInstruction) e).type().equalsString("(Ljava/io/File;)V") ? "java.io.File" : "java.lang.String"))); return; }
                cb.with(e);
            }
        });
    }
}
