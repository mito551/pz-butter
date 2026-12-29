package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.ConcurrentHashMap;
import javax.xml.bind.JAXBContext;
import javax.xml.bind.JAXBException;
import me.zed_0xff.zombie_buddy.Patch;
import org.xml.sax.XMLReader;

/**
 * xmlShareFast (audit B-05): PZXmlUtil keeps one Unmarshaller (and one Marshaller) per class per thread, and each of them builds its own
 * JAXBContext (reflection over the class, once for every loader thread); and newXmlReader builds a new SAX factory and parser for
 * every unmarshal. A JAXBContext is thread-safe, so the rewritten allocators ask {@link #context} for one per class; each thread keeps
 * one XML reader for newXmlReader (a SAX reader is reset by its next parse).
 */
@On(Threads.Kind.ANY)
public final class XmlShare {
    private XmlShare() {}

    public static final Guard guard = Guard.auto("xmlShareFast");
    static final String[] CLASSES = {"zombie/util/PZXmlUtil$UnmarshallerAllocator", "zombie/util/PZXmlUtil$MarshallerAllocator"};
    private static final ConcurrentHashMap<Class<?>, JAXBContext> contexts = new ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger created = new java.util.concurrent.atomic.AtomicInteger();   // loader threads build in parallel

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("xmlShareFast");

    /** JAXBContext.newInstance(types) answered once per single class (computeIfAbsent avoids cold-boot stampedes across loader threads). */
    public static JAXBContext context(Class<?>[] types) throws JAXBException {
        if (types.length != 1 || !guard.on) return JAXBContext.newInstance(types);
        JAXBContext c = contexts.get(types[0]);
        if (c != null) { WORK.increment(); return c; }
        JAXBException[] err = new JAXBException[1];
        c = contexts.computeIfAbsent(types[0], k -> {
            try { created.incrementAndGet(); return JAXBContext.newInstance(k); }
            catch (JAXBException e) { err[0] = e; return null; }
        });
        if (err[0] != null) throw err[0];
        return c;
    }

    /** Null unless the class has exactly one JAXBContext.newInstance(Class...) call. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        return Rewrites.swap(cls, null, "javax/xml/bind/JAXBContext.newInstance([Ljava/lang/Class;)Ljavax/xml/bind/JAXBContext;", 1, "pzbutter.XmlShare", "context").apply(bytes, loader);
    }

    // ---- the per-thread reader ----
    private static final ThreadLocal<XMLReader> readers = new ThreadLocal<>();

    /** newXmlReader entry: this thread's reader when it has one, else null (the game builds it, {@link #keep} stores it). */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static XMLReader reader() {
        XMLReader r = readers.get();
        if (r != null) WORK.increment();
        return r;
    }

    @Guarded(value = "guard", check = true)
    public static void keep(XMLReader r) { if (r != null) readers.set(r); }

    @Patch(className = "zombie.util.PZXmlUtil", methodName = "newXmlReader")
    @Uses({"xmlShareFast"})
    public static class Reader {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("r") XMLReader r) { r = XmlShare.reader(); return r != null; }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) XMLReader ret, @Patch.Local("r") XMLReader r) {
            if (r != null) ret = r; else XmlShare.keep(ret);
        }
    }
}
