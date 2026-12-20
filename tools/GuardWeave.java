import java.io.IOException;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Label;
import java.lang.classfile.MethodElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.TypeKind;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Plan 38b D2: weaves {@code @pzbutter.Guarded} methods in compiled class folders, in place.
 * Usage: java tools/GuardWeave.java <classpath for type resolution> <classes dir>...
 * A method gets: [check: if (!G.on) return orElse;] then its whole body under a catch-all whose handler calls G.fail(t) and
 * returns orElse. Prints one line per folder: woven methods. Exits 1 on any method it cannot weave (bad guard, bad orElse).
 */
public final class GuardWeave {
    static final ClassDesc GUARD = ClassDesc.of("pzbutter.Guard");
    static final String ANN = "Lpzbutter/Guarded;";

    record Spec(String guard, String orElse, boolean check) {}

    public static void main(String[] a) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (String p : a[0].split(java.io.File.pathSeparator)) if (!p.isBlank()) urls.add(Path.of(p).toUri().toURL());
        for (int i = 1; i < a.length; i++) urls.add(Path.of(a[i]).toUri().toURL());
        ClassLoader cl = new URLClassLoader(urls.toArray(URL[]::new), GuardWeave.class.getClassLoader());
        ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
            ClassHierarchyResolver.defaultResolver().orElse(ClassHierarchyResolver.ofClassLoading(cl))));
        int bad = 0;
        for (int i = 1; i < a.length; i++) {
            int woven = 0;
            List<Path> files;
            try (Stream<Path> s = Files.walk(Path.of(a[i]))) { files = s.filter(p -> p.toString().endsWith(".class")).toList(); }
            for (Path f : files) {
                byte[] in = Files.readAllBytes(f);
                ClassModel cm = cf.parse(in);
                if (cm.methods().stream().noneMatch(m -> spec(m) != null)) continue;
                int[] n = {0};
                String[] err = {null};
                byte[] out = cf.transformClass(cm, (cb, ce) -> {
                    if (ce instanceof MethodModel mm && spec(mm) != null) {
                        Spec sp = spec(mm);
                        try {
                            if (mm.code().isEmpty()) throw new IllegalStateException("abstract or native: nothing to weave");
                            Target t = target(cm, sp.guard(), cl);
                            checkField(cf, cl, cm, t.owner(), t.field(), GUARD, "guard");
                            checkOrElse(cm, mm.methodTypeSymbol().returnType(), sp.orElse());
                            cb.withMethod(mm.methodName(), mm.methodType(), mm.flags().flagsMask(), mb -> {
                                for (MethodElement me : mm) {
                                    if (me instanceof CodeModel code) mb.withCode(c -> weave(c, code, cm, mm, t, sp));
                                    else if (me instanceof RuntimeInvisibleAnnotationsAttribute ra) {
                                        // drop @Guarded once woven: a second run leaves the method alone
                                        List<Annotation> rest = ra.annotations().stream().filter(x -> !x.className().stringValue().equals(ANN)).toList();
                                        if (!rest.isEmpty()) mb.with(RuntimeInvisibleAnnotationsAttribute.of(rest));
                                    }
                                    else mb.with(me);
                                }
                            });
                            n[0]++;
                        } catch (RuntimeException e) {
                            err[0] = cm.thisClass().asInternalName() + "." + mm.methodName().stringValue() + ": " + e.getMessage();
                            cb.with(ce);
                        }
                    } else cb.with(ce);
                });
                if (err[0] == null) {
                    var verify = cf.verify(out);   // a woven class must still verify (the weave must never make the game fail to load it)
                    if (!verify.isEmpty()) err[0] = cm.thisClass().asInternalName() + ": woven class does not verify: " + verify.get(0).getMessage();
                }
                if (err[0] != null) { System.err.println("GuardWeave: " + err[0]); bad++; continue; }
                Files.write(f, out);
                woven += n[0];
            }
            System.out.println("GuardWeave: " + woven + " method(s) in " + a[i]);
        }
        if (bad > 0) System.exit(1);
    }

    static Spec spec(MethodModel m) {
        Optional<RuntimeInvisibleAnnotationsAttribute> at = m.findAttribute(java.lang.classfile.Attributes.runtimeInvisibleAnnotations());
        if (at.isEmpty()) return null;
        for (Annotation an : at.get().annotations()) {
            if (!an.className().stringValue().equals(ANN)) continue;
            String g = null, orElse = "";
            boolean check = false;
            for (AnnotationElement e : an.elements()) {
                switch (e.name().stringValue()) {
                    case "value" -> g = ((AnnotationValue.OfString) e.value()).stringValue();
                    case "orElse" -> orElse = ((AnnotationValue.OfString) e.value()).stringValue();
                    case "check" -> check = ((AnnotationValue.OfBoolean) e.value()).booleanValue();
                    default -> { }
                }
            }
            return new Spec(g, orElse, check);
        }
        return null;
    }

    record Target(ClassDesc owner, String field) {}

    /** The named field must exist on owner, be static and have the given type: javac cannot see the annotation's strings. */
    static void checkField(ClassFile cf, ClassLoader cl, ClassModel self, ClassDesc owner, String name, ClassDesc type, String what) {
        ClassModel m = owner.equals(self.thisClass().asSymbol()) ? self : null;
        if (m == null) {
            String res = owner.descriptorString().substring(1, owner.descriptorString().length() - 1) + ".class";
            try (var in = cl.getResourceAsStream(res)) {
                if (in == null) throw new IllegalStateException(what + " class not found: " + res);
                m = cf.parse(in.readAllBytes());
            } catch (IOException e) { throw new IllegalStateException(e); }
        }
        for (FieldModel f : m.fields())
            if (f.fieldName().stringValue().equals(name)) {
                if (!f.flags().has(java.lang.reflect.AccessFlag.STATIC)) throw new IllegalStateException(what + " " + name + " is not static");
                if (!f.fieldTypeSymbol().equals(type)) throw new IllegalStateException(what + " " + name + " is " + f.fieldTypeSymbol().displayName() + ", not " + type.displayName());
                return;
            }
        throw new IllegalStateException(what + " field " + owner.displayName() + "." + name + " does not exist");
    }

    /** A named orElse must be a static field of this class whose type is the method's return type. */
    static void checkOrElse(ClassModel cm, ClassDesc rt, String v) {
        if (v.isEmpty() || v.equals("null") || v.equals("true") || v.equals("false") || v.matches("-?\\d+")) return;
        for (FieldModel f : cm.fields())
            if (f.fieldName().stringValue().equals(v)) {
                if (!f.flags().has(java.lang.reflect.AccessFlag.STATIC)) throw new IllegalStateException("orElse " + v + " is not static");
                if (!f.fieldTypeSymbol().equals(rt)) throw new IllegalStateException("orElse " + v + " is " + f.fieldTypeSymbol().displayName() + ", the method returns " + rt.displayName());
                return;
            }
        throw new IllegalStateException("orElse " + v + ": no such field in " + cm.thisClass().asInternalName());
    }

    /**
     * "guard" (this class) or "A.guard" / "A.B.guard": the class is looked up in this class's own package first (pzbutter.horde code
     * names its own Guards), then in pzbutter (pzbutter.A, pzbutter.A$B).
     */
    static Target target(ClassModel cm, String g, ClassLoader cl) {
        int dot = g.lastIndexOf('.');
        if (dot < 0) return new Target(cm.thisClass().asSymbol(), g);
        String cls = g.substring(0, dot).replace('.', '$');
        String pkg = cm.thisClass().asSymbol().packageName();
        if (!pkg.isEmpty() && !pkg.equals("pzbutter") && cl.getResource((pkg + "." + cls).replace('.', '/') + ".class") != null)
            return new Target(ClassDesc.of(pkg + "." + cls), g.substring(dot + 1));
        return new Target(ClassDesc.of("pzbutter." + cls), g.substring(dot + 1));
    }

    static void weave(CodeBuilder c, CodeModel code, ClassModel cm, MethodModel mm, Target t, Spec sp) {
        MethodTypeDesc mt = mm.methodTypeSymbol();
        ClassDesc rt = mt.returnType();
        if (sp.check()) {
            Label body = c.newLabel();
            c.getstatic(t.owner(), t.field(), GUARD);
            c.getfield(GUARD, "on", ConstantDescs.CD_boolean);
            c.ifne(body);
            orElse(c, cm, rt, sp.orElse());
            c.labelBinding(body);
        }
        c.trying(b -> { for (CodeElement e : code) b.with(e); },
            cat -> cat.catchingAll(h -> {
                h.getstatic(t.owner(), t.field(), GUARD);
                h.swap();
                h.invokevirtual(GUARD, "fail", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Throwable));
                orElse(h, cm, rt, sp.orElse());
            }));
    }

    /** Pushes the fallback value for the return type and returns. */
    static void orElse(CodeBuilder c, ClassModel cm, ClassDesc rt, String v) {
        TypeKind k = TypeKind.from(rt);
        if (k == TypeKind.VOID) {
            if (!v.isEmpty()) throw new IllegalStateException("orElse on a void method");
            c.return_();
            return;
        }
        if (!v.isEmpty() && !v.equals("null") && !v.equals("true") && !v.equals("false") && !v.matches("-?\\d+")) {
            FieldModel f = cm.fields().stream().filter(x -> x.fieldName().stringValue().equals(v)).findFirst()
                .orElseThrow(() -> new IllegalStateException("orElse " + v + ": no such static field"));
            c.getstatic(cm.thisClass().asSymbol(), v, f.fieldTypeSymbol());
        } else switch (k) {
            case BOOLEAN -> c.loadConstant(v.equals("true") ? 1 : 0);
            case INT, SHORT, BYTE, CHAR -> c.loadConstant(v.isEmpty() ? 0 : Integer.parseInt(v));
            case LONG -> c.loadConstant(v.isEmpty() ? 0L : Long.parseLong(v));
            case FLOAT -> c.loadConstant(v.isEmpty() ? 0f : Float.parseFloat(v));
            case DOUBLE -> c.loadConstant(v.isEmpty() ? 0d : Double.parseDouble(v));
            default -> {
                if (!v.isEmpty() && !v.equals("null")) throw new IllegalStateException("orElse " + v + " on a reference return");
                c.aconst_null();
            }
        }
        c.return_(k);
    }
}
