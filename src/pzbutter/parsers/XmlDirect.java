package pzbutter;

import java.io.BufferedInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.ZomboidFileSystem;
import zombie.util.PZXmlUtil;

/**
 * xmlDirectUnmarshal (audit B-05, part 2): PZXmlUtil.parse builds a whole DOM of a file and then has JAXB walk it into the
 * data class. A file whose root asks for no x_include / x_extends needs no DOM, so it is unmarshalled straight from the
 * reader (PZXmlUtil.unmarshal). Any other file, and any failure, goes through stock, which then reports as it always did.
 */
@On(Threads.Kind.ANY)
public final class XmlDirect {
    private XmlDirect() {}

    public static final Guard guard = new Guard("xmlDirectUnmarshal");
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("xmlDirectUnmarshal");
    private static final ThreadLocal<XMLInputFactory> PEEK = ThreadLocal.withInitial(() -> {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        return f;
    });

    @Guarded("guard")
    public static void init() {
        try { PZXmlUtil.class.getMethod("unmarshal", Class.class, InputStream.class); }
        catch (NoSuchMethodException before4223) { return; }   // the guard stays off: the game reads its files itself
        guard.arm();
    }

    /** True when the root element carries neither attribute that makes stock merge another file in. */
    static boolean standalone(InputStream in) throws XMLStreamException {
        XMLStreamReader r = PEEK.get().createXMLStreamReader(in);
        try {
            while (r.hasNext()) {
                if (r.next() != XMLStreamConstants.START_ELEMENT) continue;
                return blank(r.getAttributeValue(null, "x_include")) && blank(r.getAttributeValue(null, "x_extends"));
            }
            return false;
        } finally {
            r.close();
        }
    }

    private static boolean blank(String s) { return s == null || s.trim().isEmpty(); }

    /** The object of a standalone file, or null for one stock must build. */
    static <T> T read(Class<T> type, String fileName) throws IOException, XMLStreamException, javax.xml.bind.JAXBException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(fileName))) {
            if (!standalone(in)) return null;
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(fileName))) {
            return PZXmlUtil.unmarshal(type, in);
        }
    }

    /** parse entry: the object, or null when stock runs. */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static Object direct(Class<?> type, String source) {
        try {
            String fileName = ZomboidFileSystem.instance.resolveFileOrGUID(source);
            ZomboidFileSystem.instance.validatePrefix(fileName);
            Object out = read(type, fileName);
            if (out != null) WORK.increment();
            return out;
        } catch (Exception e) {
            return null;   // stock repeats it and raises its own error
        }
    }

    @Patch(className = "zombie.util.PZXmlUtil", methodName = "parse", strictMatch = true)
    @Uses({"xmlDirectUnmarshal"})
    public static class Parse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Class<?> type, @Patch.Argument(1) String source, @Patch.Local("r") Object r) {
            r = direct(type, source);
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret,
                @Patch.Local("r") Object r) {
            if (r != null) ret = r;
        }
    }
}
