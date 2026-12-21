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

    public static final Guard guard = new Guard("xmlShareFast");
    static final String[] CLASSES = {"zombie/util/PZXmlUtil$UnmarshallerAllocator", "zombie/util/PZXmlUtil$MarshallerAllocator"};
    private static final ConcurrentHashMap<Class<?>, JAXBContext> contexts = new ConcurrentHashMap<>();
    static final java.util.concurrent.atomic.AtomicInteger created = new java.util.concurrent.atomic.AtomicInteger();   // loader threads build in parallel

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExitCleanup.register(contexts::clear); }

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("xmlShareFast");

    /** JAXBContext.newInstance(types) answered once per single class; several classes build as stock. */
    public static JAXBContext context(Class<?>[] types) throws JAXBException {
        if (types.length != 1 || !guard.on) return JAXBContext.newInstance(types);
        JAXBContext c = contexts.get(types[0]);
        if (c != null) WORK.increment();
        if (c == null) { c = JAXBContext.newInstance(types); created.incrementAndGet(); JAXBContext old = contexts.putIfAbsent(types[0], c); if (old != null) c = old; }
        return c;
    }

    private static boolean isNew(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("javax/xml/bind/JAXBContext") && i.name().equalsString("newInstance")
            && i.type().equalsString("([Ljava/lang/Class;)Ljavax/xml/bind/JAXBContext;");
    }

    /** Null unless the class has exactly one JAXBContext.newInstance(Class...) call. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null || Rewrites.count(m, XmlShare::isNew) != 1) return null;
        ClassDesc me = ClassDesc.of("pzbutter.XmlShare"), ctx = ClassDesc.of("javax.xml.bind.JAXBContext");
        MethodTypeDesc t = MethodTypeDesc.of(ctx, ConstantDescs.CD_Class.arrayType());
        return Rewrites.apply(m, loader, null, (cb, e) -> { if (isNew(e)) cb.invokestatic(me, "context", t); else cb.with(e); });
    }

    // ---- the per-thread reader ----
    private static final ThreadLocal<XMLReader> readers = new ThreadLocal<>();

    /** newXmlReader entry: this thread's reader when it has one, else null (the game builds it, {@link #keep} stores it). */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static XMLReader reader() { return readers.get(); }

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
