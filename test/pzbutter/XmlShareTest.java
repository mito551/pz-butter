package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import javax.xml.bind.annotation.XmlRootElement;

/** xmlShareFast and pathSlashNoRegex: oracle (one shared context per class, the reader kept per thread) and probe (every named game class loses its stock call). */
public final class XmlShareTest {
    @XmlRootElement public static class Thing { public String name; }

    static void run() throws Exception {
        XmlShare.guard.on = true;
        var a = XmlShare.context(new Class<?>[] {Thing.class});
        int made = XmlShare.created.get();
        for (int i = 0; i < 100; i++) assert XmlShare.context(new Class<?>[] {Thing.class}) == a;
        assert XmlShare.created.get() == made : "one context for 100 asks";
        assert XmlShare.context(new Class<?>[] {Thing.class, String.class}) != a;   // several classes: stock
        XmlShare.guard.on = false;
        assert XmlShare.context(new Class<?>[] {Thing.class}) != a;                // guard off: stock
        org.xml.sax.XMLReader r = javax.xml.parsers.SAXParserFactory.newInstance().newSAXParser().getXMLReader();
        XmlShare.keep(r);                                                          // key off: not kept
        XmlShare.guard.on = true;
        assert XmlShare.reader() == null : "a reader handed over with the key off is not kept";
        XmlShare.keep(r);
        assert XmlShare.reader() == r : "this thread's reader is kept";
        XmlShare.guard.on = false;
        assert XmlShare.reader() == null : "guard off: the game builds its reader";

        for (String cls : XmlShare.CLASSES) {
            byte[] out = XmlShare.rewrite(read(cls), ClassLoader.getSystemClassLoader(), cls);
            assert out != null : cls;
            assert count(out, "javax/xml/bind/JAXBContext", "newInstance") == 0 && count(out, "pzbutter/XmlShare", "context") == 1 : cls;
            assert ClassFile.of().verify(out).isEmpty() : cls + ClassFile.of().verify(out);
            RewritesSwapTest.assertMismatch(() -> XmlShare.rewrite(out, ClassLoader.getSystemClassLoader(), cls), "found 0");   // already rewritten
        }
        for (String cls : RegexSwap.PATH_CLASSES) {
            byte[] out = RegexSwap.rewrite(read(cls), ClassLoader.getSystemClassLoader(), cls);
            assert out != null : cls;
            assert count(out, "java/lang/String", "replaceAll") == 0 && count(out, "pzbutter/RegexSwap", "replaceAll") >= 1 : cls;
            assert ClassFile.of().verify(out).isEmpty() : cls + ClassFile.of().verify(out);
        }
        System.out.println("XmlShareTest ok");
    }

    static byte[] read(String cls) throws Exception {
        try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { return s.readAllBytes(); }
    }

    static int count(byte[] b, String owner, String name) {
        int n = 0;
        for (var mm : ClassFile.of().parse(b).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(owner) && i.name().equalsString(name)) n++;
        return n;
    }
}
