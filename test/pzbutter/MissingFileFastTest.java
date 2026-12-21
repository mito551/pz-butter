package pzbutter;

import java.io.FileNotFoundException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;

/** missingFileFast: oracle (open = new FileInputStream, same exception type and message, no stack) and probe (the five classes rewrite, verify, and a second pass finds nothing). */
public final class MissingFileFastTest {
    static void run() throws Exception {
        MissingFileFast.guard.on = true;
        java.io.File tmp = java.io.File.createTempFile("mff", ".xml");
        try (var in = MissingFileFast.open(tmp.getPath())) { assert in.read() == -1; }
        tmp.delete();
        String miss = tmp.getPath();
        FileNotFoundException stock = null, fast = null;
        try { new java.io.FileInputStream(miss); } catch (FileNotFoundException e) { stock = e; }
        try { MissingFileFast.open(miss); } catch (FileNotFoundException e) { fast = e; }
        assert stock != null && fast != null && stock.getMessage().equals(fast.getMessage()) : "same message";
        assert fast.getStackTrace().length == 0 : "no stack walk";
        MissingFileFast.guard.on = false;
        try { MissingFileFast.open(miss); assert false; } catch (FileNotFoundException e) { assert e.getStackTrace().length > 0 : "guard off: stock exception"; }
        for (String cls : MissingFileFast.CLASSES) {
            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { in = s.readAllBytes(); }
            byte[] out = MissingFileFast.rewrite(in, ClassLoader.getSystemClassLoader(), cls);
            assert out != null : cls;
            int opens = 0, news = 0;
            for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
                for (var e : mm.code().get().elementList()) {
                    if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/MissingFileFast")) opens++;
                    if (e instanceof NewObjectInstruction n && n.className().asInternalName().equals("java/io/FileInputStream")) news++;
                }
            assert opens > 0 && news == 0 : cls + " " + opens + "," + news;
            assert ClassFile.of().verify(out).isEmpty() : cls + ClassFile.of().verify(out);
            assert MissingFileFast.rewrite(out, ClassLoader.getSystemClassLoader(), cls) == null : cls + " second pass";
        }
        System.out.println("MissingFileFastTest ok");
    }
}
