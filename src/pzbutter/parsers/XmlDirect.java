package pzbutter;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import javax.xml.bind.JAXBException;
import javax.xml.bind.Unmarshaller;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import javax.xml.transform.sax.SAXSource;
import me.zed_0xff.zombie_buddy.Patch;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;
import zombie.ZomboidFileSystem;
import zombie.util.PZXmlUtil;

/**
 * xmlDirectUnmarshal (audit B-05, part 2): PZXmlUtil.parse builds a whole DOM of a file and then has JAXB walk it into the
 * data class. A file whose root asks for no x_include / x_extends needs no DOM, so it is read ONCE into a reusable thread-local
 * buffer, checked with a raw byte scan of the root tag (zero StAX overhead), and unmarshalled through a per-thread cached
 * XMLReader (independent of xmlShareFast). Any merged file or error falls back to stock.
 */
@On(Threads.Kind.ANY)
public final class XmlDirect {
    private XmlDirect() {}

    public static final Guard guard = new Guard("xmlDirectUnmarshal");
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("xmlDirectUnmarshal");
    private static final ThreadLocal<byte[]> BUF = ThreadLocal.withInitial(() -> new byte[16384]);
    private static final ThreadLocal<XMLReader> READER = new ThreadLocal<>();
    private static final ThreadLocal<XMLInputFactory> PEEK = ThreadLocal.withInitial(() -> {
        XMLInputFactory f = XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        return f;
    });

    private static final class H {
        static final MethodHandle ALLOC_GET = allocGet();
        private static MethodHandle allocGet() {
            try {
                Class<?> c = Class.forName("zombie.util.PZXmlUtil$UnmarshallerAllocator", false, PZXmlUtil.class.getClassLoader());
                var m = c.getDeclaredMethod("get", Class.class);
                m.setAccessible(true);
                return java.lang.invoke.MethodHandles.lookup().unreflect(m);
            } catch (Throwable t) { return null; }
        }
    }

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

    /**
     * Fast raw byte scan of the root start tag for UTF-8/ASCII XML.
     * Returns 1 = standalone, 0 = has non-blank x_include/x_extends (or DOCTYPE), -1 = fall back to StAX.
     */
    static int standaloneBytes(byte[] b, int len) {
        int i = 0;
        if (len >= 2) {
            int b0 = b[0] & 0xFF, b1 = b[1] & 0xFF;
            if ((b0 == 0xFE && b1 == 0xFF) || (b0 == 0xFF && b1 == 0xFE)) return -1;   // UTF-16 BOM
            if (len >= 3 && b0 == 0xEF && b1 == 0xBB && (b[2] & 0xFF) == 0xBF) i = 3;   // UTF-8 BOM
        }
        while (i < len) {
            while (i < len && isWs(b[i])) i++;
            if (i >= len || b[i] != '<') return -1;
            if (i + 1 >= len) return -1;
            byte next = b[i + 1];
            if (next == '?') {
                i += 2;
                while (i + 1 < len && !(b[i] == '?' && b[i + 1] == '>')) i++;
                if (i + 1 >= len) return -1;
                i += 2;
                continue;
            }
            if (next == '!') {
                if (i + 3 < len && b[i + 2] == '-' && b[i + 3] == '-') {
                    i += 4;
                    while (i + 2 < len && !(b[i] == '-' && b[i + 1] == '-' && b[i + 2] == '>')) i++;
                    if (i + 2 >= len) return -1;
                    i += 3;
                    continue;
                }
                return -1;   // DOCTYPE or CDATA -> let StAX/stock decide
            }
            if (next == '/') return -1;
            // Inside root start tag: scan until unquoted '>'
            i++;
            while (i < len && !isWs(b[i]) && b[i] != '>' && b[i] != '/') i++;   // skip tag name
            while (i < len) {
                while (i < len && isWs(b[i])) i++;
                if (i >= len) return -1;
                byte c = b[i];
                if (c == '>' || (c == '/' && i + 1 < len && b[i + 1] == '>')) return 1;
                int nameStart = i;
                while (i < len && !isWs(b[i]) && b[i] != '=' && b[i] != '>' && b[i] != '/') i++;
                int nameLen = i - nameStart;
                while (i < len && isWs(b[i])) i++;
                if (i >= len || b[i] != '=') return -1;
                i++;
                while (i < len && isWs(b[i])) i++;
                if (i >= len) return -1;
                byte q = b[i];
                if (q != '"' && q != '\'') return -1;
                int valStart = ++i;
                while (i < len && b[i] != q) i++;
                if (i >= len) return -1;
                int valEnd = i++;
                if (nameLen == 9 && (eq(b, nameStart, X_INCLUDE) || eq(b, nameStart, X_EXTENDS))) {
                    for (int k = valStart; k < valEnd; k++) if (!isWs(b[k])) return 0;
                }
            }
            return -1;
        }
        return -1;
    }

    private static final byte[] X_INCLUDE = {'x', '_', 'i', 'n', 'c', 'l', 'u', 'd', 'e'};
    private static final byte[] X_EXTENDS = {'x', '_', 'e', 'x', 't', 'e', 'n', 'd', 's'};

    private static boolean isWs(byte c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n'; }

    private static boolean eq(byte[] b, int off, byte[] target) {
        for (int j = 0; j < target.length; j++) if (b[off + j] != target[j]) return false;
        return true;
    }

    private static XMLReader xmlReader() throws Exception {
        XMLReader r = READER.get();
        if (r == null) READER.set(r = PZXmlUtil.newXmlReader());
        return r;
    }

    /** The object of a standalone file, or null for one stock must build. */
    static <T> T read(Class<T> type, String fileName) throws Exception {
        byte[] buf = BUF.get();
        int len = 0;
        try (FileInputStream in = new FileInputStream(fileName)) {
            for (int n; (n = in.read(buf, len, buf.length - len)) >= 0; ) {
                len += n;
                if (len == buf.length) {
                    buf = Arrays.copyOf(buf, buf.length * 2);
                    if (buf.length <= (1 << 20)) BUF.set(buf);
                }
            }
        }
        int st = standaloneBytes(buf, len);
        if (st == 0) return null;
        if (st < 0 && !standalone(new ByteArrayInputStream(buf, 0, len))) return null;
        ByteArrayInputStream bin = new ByteArrayInputStream(buf, 0, len);
        if (H.ALLOC_GET != null) {
            try {
                Unmarshaller u = (Unmarshaller) H.ALLOC_GET.invokeExact(type);
                return type.cast(u.unmarshal(new SAXSource(xmlReader(), new InputSource(bin))));
            } catch (Throwable t) {
                if (t instanceof JAXBException je) throw je;
                if (t instanceof Exception e) throw e;
                throw new JAXBException(t);
            }
        }
        return PZXmlUtil.unmarshal(type, bin);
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
