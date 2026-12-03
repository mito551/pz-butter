import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Plan 38b F1: what a game method reads and writes (its footprint), from bytecode only.
 * Usage: java tools/Footprints.java <game jar> <methods file: one "pkg/Cls.method" or "pkg/Cls.method(desc)" per line> > out.tsv
 *        java tools/Footprints.java --selftest
 * Row: method <TAB> reads <TAB> writes <TAB> unknown(yes/no) <TAB> why <TAB> calls outside the jar.
 * Reads/writes are "owner.field"; "[]" is a store into some array. A call is followed: static/special exactly, virtual and
 * interface into every implementation in the jar when there are at most MAX_TARGETS, to MAX_DEPTH. UNKNOWN (may touch
 * anything): a native method, reflection, Lua (se/krka/kahlua), too many targets, depth exceeded, a method not found.
 * A known footprint can still change game state through an external call (ArrayList.add or a Trove put on a game field): a
 * consumer that relies on writes (memo invalidation) must count every listed external call as a possible write to its receiver.
 * Calls into the JDK and Trove (gnu/trove) are listed, not followed; java/lang/{String,Math,StringBuilder,Integer,Long,Float,Double,Boolean,
 * Objects} are treated as pure.
 */
public final class Footprints {
    static final int MAX_TARGETS = 8, MAX_DEPTH = 6;
    static final Set<String> PURE = Set.of("java/lang/String", "java/lang/Math", "java/lang/StringBuilder", "java/lang/Integer",
        "java/lang/Long", "java/lang/Float", "java/lang/Double", "java/lang/Boolean", "java/lang/Objects", "java/lang/Object");

    record Fp(Set<String> reads, Set<String> writes, Set<String> why, Set<String> external) {
        Fp() { this(new TreeSet<>(), new TreeSet<>(), new TreeSet<>(), new TreeSet<>()); }
        void add(Fp o) { reads.addAll(o.reads); writes.addAll(o.writes); why.addAll(o.why); external.addAll(o.external); }
        boolean unknown() { return !why.isEmpty(); }
    }

    final Map<String, byte[]> bytes = new HashMap<>();
    final Map<String, ClassModel> models = new HashMap<>();
    final Map<String, String> superOf = new HashMap<>();
    final Map<String, List<String>> subs = new HashMap<>();
    final Map<String, Fp> memo = new HashMap<>();

    Footprints(Map<String, byte[]> classes) {
        bytes.putAll(classes);
        for (var e : classes.entrySet()) {
            ClassModel cm = model(e.getKey());
            List<String> sups = new ArrayList<>();
            cm.superclass().ifPresent(s -> { superOf.put(e.getKey(), s.asInternalName()); sups.add(s.asInternalName()); });
            cm.interfaces().forEach(i -> sups.add(i.asInternalName()));
            for (String s : sups) subs.computeIfAbsent(s, k -> new ArrayList<>()).add(e.getKey());
        }
    }

    ClassModel model(String cls) {
        return models.computeIfAbsent(cls, c -> bytes.containsKey(c) ? ClassFile.of().parse(bytes.get(c)) : null);
    }

    MethodModel find(String cls, String name, String desc) {
        ClassModel cm = model(cls);
        if (cm == null) return null;
        for (MethodModel m : cm.methods())
            if (m.methodName().stringValue().equals(name) && (desc == null || m.methodType().stringValue().equals(desc))) return m;
        return null;
    }

    /** The declaring class of name+desc seen from cls (walks superclasses). */
    String declaring(String cls, String name, String desc) {
        for (String c = cls; c != null; c = superOf.get(c)) if (find(c, name, desc) != null) return c;
        return null;
    }

    /** Every class in the jar that implements name+desc for a receiver of type cls. */
    List<String> implementations(String cls, String name, String desc) {
        Set<String> out = new LinkedHashSet<>();
        String d = declaring(cls, name, desc);
        if (d != null) out.add(d);
        ArrayDeque<String> q = new ArrayDeque<>(List.of(cls));
        Set<String> seen = new HashSet<>();
        while (!q.isEmpty()) {
            String c = q.pop();
            if (!seen.add(c)) continue;
            for (String s : subs.getOrDefault(c, List.of())) { if (find(s, name, desc) != null) out.add(s); q.add(s); }
        }
        return new ArrayList<>(out);
    }

    Fp of(String cls, String name, String desc) { return visit(cls, name, desc, 0, new HashSet<>()); }

    Fp visit(String cls, String name, String desc, int depth, Set<String> stack) {
        String key = cls + "." + name + desc;
        Fp done = memo.get(key);
        if (done != null) return done;
        Fp fp = new Fp();
        if (cls.startsWith("se/krka/kahlua")) { fp.why.add("lua"); return fp; }
        if (!bytes.containsKey(cls) || cls.startsWith("gnu/trove/")) {   // the JDK, another jar, or a bundled collection library: listed, not followed
            if (!PURE.contains(cls)) fp.external.add(cls + "." + name);
            return fp;
        }
        if (depth > MAX_DEPTH) { fp.why.add("depth"); return fp; }
        if (!stack.add(key)) return fp;   // recursion: the outer visit collects the rest
        String decl = declaring(cls, name, desc);
        MethodModel m = decl == null ? null : find(decl, name, desc);
        if (m == null) {
            String top = cls;   // inherited from a class outside the jar (a JDK superclass): an external call, listed
            while (superOf.containsKey(top) && bytes.containsKey(superOf.get(top))) top = superOf.get(top);
            if (superOf.containsKey(top) && !bytes.containsKey(superOf.get(top))) fp.external.add(superOf.get(top) + "." + name);
            else fp.why.add("not found " + key);
        }
        else if (m.flags().has(AccessFlag.NATIVE)) {
            // OpenGL, OpenAL and FMOD bindings do not write Java fields; the game's own natives (lighting JNI) may: unknown
            if (decl.startsWith("org/lwjgl/") || decl.startsWith("fmod/")) fp.external.add(decl + "." + name);
            else fp.why.add("native " + key);
        }
        else if (m.flags().has(AccessFlag.ABSTRACT)) { /* reached only through implementations */ }
        else m.code().ifPresent(code -> walk((CodeModel) code, fp, depth, stack));
        stack.remove(key);
        if (depth == 0 || fp.unknown()) memo.put(key, fp);   // inner results depend on the depth budget left; keep only the safe ones
        return fp;
    }

    void walk(CodeModel code, Fp fp, int depth, Set<String> stack) {
        for (CodeElement e : code) {
            if (e instanceof FieldInstruction f) {
                String id = f.owner().asInternalName() + "." + f.name().stringValue();
                Opcode op = f.opcode();
                if (op == Opcode.GETFIELD || op == Opcode.GETSTATIC) fp.reads.add(id); else fp.writes.add(id);
            } else if (e instanceof ArrayStoreInstruction) {
                fp.writes.add("[]");
            } else if (e instanceof InvokeInstruction inv) {
                String owner = inv.owner().asInternalName(), n = inv.name().stringValue(), d = inv.type().stringValue();
                if (owner.equals("java/lang/reflect/Method") || owner.equals("java/lang/reflect/Field") || owner.startsWith("java/lang/invoke/MethodHandle")) {
                    fp.why.add("reflection");
                    continue;
                }
                Opcode op = inv.opcode();
                List<String> targets;
                if (op == Opcode.INVOKESTATIC || op == Opcode.INVOKESPECIAL) {
                    String decl = declaring(owner, n, d);
                    targets = List.of(decl != null ? decl : owner);
                } else {
                    targets = bytes.containsKey(owner) ? implementations(owner, n, d) : List.of(owner);
                    if (targets.size() > MAX_TARGETS) { fp.why.add("targets>" + MAX_TARGETS + " " + owner + "." + n); continue; }
                    if (targets.isEmpty()) targets = List.of(owner);
                }
                for (String t : targets) fp.add(visit(t, n, d, depth + 1, stack));
            } else if (e instanceof InvokeDynamicInstruction indy) {
                // a lambda's body is a method of this jar: follow it; string concatenation is pure
                for (var arg : indy.bootstrapArgs())
                    if (arg instanceof DirectMethodHandleDesc mh) {
                        String owner = mh.owner().descriptorString();
                        owner = owner.substring(1, owner.length() - 1);
                        fp.add(visit(owner, mh.methodName(), mh.lookupDescriptor(), depth + 1, stack));
                    }
            }
        }
    }

    // ---- command line ----

    public static void main(String[] a) throws Exception {
        if (a.length == 1 && a[0].equals("--selftest")) { selftest(); return; }
        Map<String, byte[]> classes = new HashMap<>();
        try (JarFile j = new JarFile(a[0])) {
            for (JarEntry e : java.util.Collections.list(j.entries()))
                if (e.getName().endsWith(".class")) classes.put(e.getName().substring(0, e.getName().length() - 6), j.getInputStream(e).readAllBytes());
        }
        Footprints f = new Footprints(classes);
        int unknown = 0, rows = 0;
        Map<String, Integer> whyCount = new HashMap<>();
        for (String line : Files.readAllLines(Path.of(a[1]))) {
            line = line.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int p = line.indexOf('('), dot = line.lastIndexOf('.', p < 0 ? line.length() : p);
            String cls = line.substring(0, dot).replace('.', '/'), name = line.substring(dot + 1, p < 0 ? line.length() : p), desc = p < 0 ? null : line.substring(p);
            List<String> descs = new ArrayList<>();
            if (desc != null) descs.add(desc);
            else if (f.model(cls) != null) for (MethodModel m : f.model(cls).methods()) if (m.methodName().stringValue().equals(name)) descs.add(m.methodType().stringValue());
            if (descs.isEmpty()) { System.out.println(line + "\t\t\tyes\tnot found\t"); unknown++; rows++; continue; }
            for (String d : descs) {
                Fp fp = f.of(cls, name, d);
                rows++;
                if (fp.unknown()) { unknown++; for (String w : fp.why) whyCount.merge(w.replaceAll(" .*", ""), 1, Integer::sum); }
                System.out.println(cls + "." + name + d + "\t" + String.join(",", fp.reads) + "\t" + String.join(",", fp.writes) + "\t"
                    + (fp.unknown() ? "yes" : "no") + "\t" + String.join("; ", fp.why) + "\t" + String.join(",", fp.external));
            }
        }
        System.err.println("footprints: " + rows + " methods, " + unknown + " unknown " + whyCount);
    }

    // ---- self test on synthetic classes ----

    static void selftest() throws Exception {
        ClassDesc a = ClassDesc.ofInternalName("t/A"), b = ClassDesc.ofInternalName("t/B");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void), i = MethodTypeDesc.of(ConstantDescs.CD_int);
        byte[] ab = ClassFile.of().build(a, cb -> {
            cb.withField("x", ConstantDescs.CD_int, 0);
            cb.withField("s", ConstantDescs.CD_int, ClassFile.ACC_STATIC);
            cb.withMethodBody("<init>", v, 0, c -> c.aload(0).invokespecial(ConstantDescs.CD_Object, "<init>", v).return_());
            cb.withMethodBody("getX", i, 0, c -> c.aload(0).getfield(a, "x", ConstantDescs.CD_int).ireturn());
            cb.withMethodBody("setX", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int), 0,
                c -> c.aload(0).iload(1).putfield(a, "x", ConstantDescs.CD_int).return_());
            cb.withMethodBody("both", v, 0, c -> c.aload(0).aload(0).invokevirtual(a, "getX", i).invokevirtual(a, "setX",
                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int)).return_());
            cb.withMethodBody("rec", v, ClassFile.ACC_STATIC, c -> c.invokestatic(a, "rec", v).getstatic(a, "s", ConstantDescs.CD_int).pop().return_());
            cb.withMethod("nat", v, ClassFile.ACC_STATIC | ClassFile.ACC_NATIVE, mb -> { });
            cb.withMethodBody("callNat", v, ClassFile.ACC_STATIC, c -> c.invokestatic(a, "nat", v).return_());
        });
        // B extends A and overrides getX with a read of its own field: a virtual call through A reaches both
        byte[] bb = ClassFile.of().build(b, cb -> {
            cb.withSuperclass(a);
            cb.withField("y", ConstantDescs.CD_int, 0);
            cb.withMethodBody("getX", i, 0, c -> c.aload(0).getfield(b, "y", ConstantDescs.CD_int).ireturn());
        });
        Footprints f = new Footprints(Map.of("t/A", ab, "t/B", bb));
        Fp g = f.of("t/A", "getX", "()I");
        check(g.reads.equals(Set.of("t/A.x")) && g.writes.isEmpty() && !g.unknown(), "getter reads one field " + g);
        Fp s = f.of("t/A", "setX", "(I)V");
        check(s.writes.equals(Set.of("t/A.x")) && s.reads.isEmpty(), "setter writes one field " + s);
        Fp both = f.of("t/A", "both", "()V");
        check(both.reads.equals(Set.of("t/A.x", "t/B.y")) && both.writes.equals(Set.of("t/A.x")), "calls union, virtual reaches the override " + both);
        Fp r = f.of("t/A", "rec", "()V");
        check(r.reads.equals(Set.of("t/A.s")) && !r.unknown(), "recursion ends " + r);
        Fp n = f.of("t/A", "callNat", "()V");
        check(n.unknown() && n.why.iterator().next().startsWith("native"), "native is unknown " + n);
        System.out.println("Footprints selftest ok");
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
