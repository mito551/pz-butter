// Adapted from pz-horde's core/tool/Tool.java (MIT License, Copyright (c) 2026 holydrug).
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.AccessFlags;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.InnerClassesAttribute;
import java.lang.classfile.attribute.PermittedSubclassesAttribute;
import java.lang.classfile.attribute.SourceDebugExtensionAttribute;
import java.lang.classfile.attribute.SourceFileAttribute;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Opcode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Build-time access widening for the horde code (build.sh only, never shipped).
 * stub: writes a compile-time jar whose every class has public members (method bodies dropped), so the adapted
 * pz-horde code compiles against the real game shapes without access errors.
 * open: scans the compiled classes of PZ Butter for members they touch and writes the runtime widening list
 * pzbutter/horde-open.txt ("C class" | "F class name" | "W class name" (also drop final) | "M class name desc").
 * FastTransform applies those lines at the game's first class definition (HordeOpen), which makes the
 * compiled direct accesses legal at runtime; a missing member or a subclass-clashing private method fails the build.
 */
public class HordeStub {
    static ZipFile z;
    static final ClassFile cf = ClassFile.of();
    static final Map<String, ClassModel> mc = new HashMap<>();

    static byte[] game(String n) {
        try {
            var e = z.getEntry(n + ".class");
            if (e == null) return null;
            try (var s = z.getInputStream(e)) { return s.readAllBytes(); }
        } catch (IOException x) { throw new UncheckedIOException(x); }
    }

    static ClassModel gm(String n) { return mc.computeIfAbsent(n, k -> { byte[] b = game(k); return b == null ? null : cf.parse(b); }); }

    public static void main(String[] a) throws Exception {
        if (a[0].equals("stub")) stub(a[1], a[2]);
        else if (a[0].equals("open")) open(Path.of(a[1]), Path.of(a[2]), Path.of(a[3]));
        else throw new IllegalArgumentException("usage: stub <pz.jar> <out.jar> | open <pz.jar> <classesDir> <out.txt>");
    }

    static int pub(int f) { return f & ~(ClassFile.ACC_PRIVATE | ClassFile.ACC_PROTECTED) | ClassFile.ACC_PUBLIC; }

    static void stub(String in, String out) throws Exception {
        Path o = Path.of(out);
        if (Files.exists(o) && Files.getLastModifiedTime(o).toMillis() >= Files.getLastModifiedTime(Path.of(in)).toMillis()) {
            System.out.println("hordeStub: cached " + out);
            return;
        }
        z = new ZipFile(in);
        int n = 0;
        Files.createDirectories(o.getParent());
        try (ZipOutputStream zo = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
            zo.setLevel(1);
            for (var en = z.entries(); en.hasMoreElements(); ) {
                var e = en.nextElement();
                String nm = e.getName();
                if (!nm.endsWith(".class") || nm.startsWith("META-INF") || nm.equals("module-info.class")) continue;
                byte[] b = z.getInputStream(e).readAllBytes();
                byte[] r = b;
                // widen only the packages the horde code touches directly; the rest ships stock so real access
                // errors elsewhere stay visible (and classes pz-butter extends, e.g. JNA Structure, stay overridable)
                if (nm.startsWith("zombie/") || nm.startsWith("se/")) {
                    try { r = strip(b); } catch (Exception x) { r = b; }
                }
                zo.putNextEntry(new ZipEntry(nm));
                zo.write(r);
                n++;
            }
        }
        System.out.println("hordeStub: " + n + " classes -> " + out);
    }

    /** A compile-time shape of the class with every member public; method bodies are dropped (javac needs signatures only). */
    static byte[] strip(byte[] b) {
        ClassModel m = cf.parse(b);
        boolean itf = (m.flags().flagsMask() & ClassFile.ACC_INTERFACE) != 0;
        return cf.build(m.thisClass().asSymbol(), cb -> {
            for (ClassElement e : m) switch (e) {
                case AccessFlags f -> cb.withFlags(pub(f.flagsMask()) & ~ClassFile.ACC_FINAL);
                case PermittedSubclassesAttribute p -> {}
                case InnerClassesAttribute ic -> cb.with(InnerClassesAttribute.of(ic.classes().stream().map(i ->
                    InnerClassInfo.of(i.innerClass(), i.outerClass(), i.innerName(), pub(i.flagsMask()) & ~ClassFile.ACC_FINAL)).toList()));
                case FieldModel f -> cb.withField(f.fieldName(), f.fieldType(), fb -> {
                    boolean keep = f.findAttribute(Attributes.constantValue()).isPresent()
                        || (f.flags().flagsMask() & ClassFile.ACC_ENUM) != 0 || itf;
                    for (var x : f) if (x instanceof AccessFlags g) fb.withFlags(pub(g.flagsMask()) & (keep ? -1 : ~ClassFile.ACC_FINAL));
                        else if (x instanceof java.lang.classfile.attribute.ConstantValueAttribute
                            || x instanceof java.lang.classfile.attribute.SignatureAttribute) fb.with(x);
                });
                case MethodModel t -> cb.withMethod(t.methodName().stringValue(), t.methodTypeSymbol(), pub(t.flags().flagsMask()) & ~ClassFile.ACC_FINAL, mb -> {
                    for (var x : t) if (x instanceof java.lang.classfile.attribute.ExceptionsAttribute
                        || x instanceof java.lang.classfile.attribute.SignatureAttribute
                        || x instanceof java.lang.classfile.attribute.AnnotationDefaultAttribute) mb.with(x);
                });
                case SourceFileAttribute s -> {}
                case SourceDebugExtensionAttribute s -> {}
                default -> cb.with(e);
            }
        });
    }

    // ---- open-list derivation ----
    static final Set<String> open = new TreeSet<>();
    static final List<String> err = new ArrayList<>();
    static final Set<String> clash = new TreeSet<>();

    static void cls(String n) {
        if (n.startsWith("[")) { n = n.replaceAll("^\\[+", ""); if (!n.startsWith("L")) return; n = n.substring(1, n.length() - 1); }
        ClassModel m = gm(n);
        if (m != null && (m.flags().flagsMask() & ClassFile.ACC_PUBLIC) == 0) open.add("C " + n);
    }

    static void field(String o, String n, boolean put, String from) {
        if (n.equals("horde$")) return;
        for (String c = o; c != null; ) {
            ClassModel m = gm(c);
            if (m == null) return;
            for (var f : m.fields()) if (f.fieldName().equalsString(n)) {
                int fl = f.flags().flagsMask();
                if ((fl & ClassFile.ACC_PUBLIC) == 0 || put && (fl & ClassFile.ACC_FINAL) != 0)
                    open.add((put && (fl & ClassFile.ACC_FINAL) != 0 ? "W " : "F ") + c + " " + n);
                cls(c);
                return;
            }
            c = m.superclass().map(x -> x.asInternalName()).orElse(null);
        }
        err.add(from + ": no field " + o + "." + n);
    }

    static boolean method(String o, String n, String d, String from) {
        ClassModel m = gm(o);
        if (m == null) return true;
        for (var t : m.methods()) if (t.methodName().equalsString(n) && t.methodType().equalsString(d)) {
            int fl = t.flags().flagsMask();
            if ((fl & ClassFile.ACC_PUBLIC) == 0) {
                open.add("M " + o + " " + n + " " + d);
                if ((fl & (ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC)) == ClassFile.ACC_PRIVATE && !n.startsWith("<")) clash.add(o + " " + n + " " + d);
            }
            cls(o);
            return true;
        }
        boolean r = false;
        var s = m.superclass();
        if (s.isPresent()) r = gm(s.get().asInternalName()) == null ? false : method(s.get().asInternalName(), n, d, from);
        if (!r) for (var i : m.interfaces()) if (gm(i.asInternalName()) != null && method(i.asInternalName(), n, d, from)) return true;
        return r;
    }

    static boolean lib(String o, String n) {
        for (String c = o; c != null; ) {
            ClassModel m = gm(c);
            if (m == null) return true;
            if (!m.interfaces().isEmpty()) for (var i : m.interfaces()) if (gm(i.asInternalName()) == null) return true;
            c = m.superclass().map(x -> x.asInternalName()).orElse(null);
        }
        try { for (var x : Object.class.getDeclaredMethods()) if (x.getName().equals(n)) return true; } catch (Exception e) {}
        return false;
    }

    static void open(Path jar, Path dir, Path out) throws Exception {
        z = new ZipFile(jar.toFile());
        List<Path> cl;
        try (var s = Files.walk(dir)) { cl = s.filter(x -> x.toString().replace('\\', '/').contains("/pzbutter/") && x.toString().endsWith(".class")).sorted().toList(); }
        for (Path p : cl) {
            ClassModel m = cf.parse(Files.readAllBytes(p));
            String from = m.thisClass().asInternalName();
            for (PoolEntry e : m.constantPool()) switch (e) {
                case ClassEntry c -> cls(c.asInternalName());
                case FieldRefEntry f -> field(f.owner().asInternalName(), f.name().stringValue(), false, from);
                case MemberRefEntry r when !(r instanceof FieldRefEntry) -> {
                    String n = r.name().stringValue(), o = r.owner().asInternalName();
                    if (gm(o) != null && !o.startsWith("[") && !method(o, n, r.type().stringValue(), from)) {
                        if (!lib(o, n)) err.add(from + ": no method " + o + "." + n + r.type().stringValue());
                    }
                }
                default -> {}
            }
            for (var t : m.methods()) t.code().ifPresent(c -> {
                for (CodeElement e : c) if (e instanceof FieldInstruction f && (f.opcode() == Opcode.PUTFIELD || f.opcode() == Opcode.PUTSTATIC))
                    field(f.owner().asInternalName(), f.name().stringValue(), true, from);
            });
        }
        open.removeIf(s -> s.startsWith("F ") && open.contains("W" + s.substring(1)));
        open.removeIf(s -> !s.substring(2).startsWith("zombie/") && !s.substring(2).startsWith("se/krka/"));   // a library's protected constructor, called by a subclass
        if (!clash.isEmpty()) for (var en = z.entries(); en.hasMoreElements(); ) {
            String n = en.nextElement().getName();
            if (!n.endsWith(".class") || n.startsWith("META-INF")) continue;
            n = n.substring(0, n.length() - 6);
            for (String c : clash) {
                String[] q = c.split(" ");
                if (n.equals(q[0])) continue;
                ClassModel m = gm(n);
                if (m == null) continue;
                boolean has = false;
                for (var t : m.methods()) if (t.methodName().equalsString(q[1]) && t.methodType().equalsString(q[2]) && (t.flags().flagsMask() & ClassFile.ACC_PRIVATE) == 0) has = true;
                if (!has) continue;
                for (String s = n; s != null; ) {
                    ClassModel x = gm(s);
                    if (x == null) break;
                    s = x.superclass().map(y -> y.asInternalName()).orElse(null);
                    if (q[0].equals(s)) err.add("private method " + c + " cannot be opened: subclass " + n + " has the same one");
                }
            }
        }
        if (!err.isEmpty()) {
            err.forEach(x -> System.err.println("HORDESTUB ERROR " + x));
            System.exit(1);
        }
        Files.createDirectories(out.getParent());
        Files.writeString(out, String.join("\n", open) + (open.isEmpty() ? "" : "\n"));
        System.out.println("hordeStub: " + open.size() + " open lines -> " + out);
    }
}
