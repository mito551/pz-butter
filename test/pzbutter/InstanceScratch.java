package pzbutter;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipFile;

/**
 * Offline audit (Plan 8b-2 S2-A): mutable data kept in instance fields of an object there is only one of, read on the calm
 * update path. Two zombies on two workers would share it; ScratchList (static fields) and the census (which cannot see writes
 * inside JDK collections) both miss it.
 *
 * <p>A class is "single" when every {@code new} of it in the jar is in a method that stores it into a static field of that
 * type, in a static initializer, or in a constructor of a single class that stores it into a field of that type (repeated to a
 * fixed point). Enums are left out. A listed field is a {@code getfield}, in a method reached from the roots by ScratchList's
 * walker, of a single class's field whose type is an array, a collection, a vector or matrix, a pool, or a game class that
 * itself keeps one of those.
 *
 * <p>Run: {@code java -cp build/test-classes:<game jars> pzbutter.InstanceScratch <jar> <root>...}; one line per field:
 * {@code kind owner.name:desc readers=N e.g. reader}.
 */
final class InstanceScratch {
    private InstanceScratch() {}

    static List<String> run(Path jar, List<String> roots) throws IOException {
        Map<String, ClassModel> classes = new HashMap<>();
        try (var zip = new ZipFile(jar.toFile())) {
            for (var e : java.util.Collections.list(zip.entries())) {
                if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) continue;
                try {
                    ClassModel m = ClassFile.of().parse(zip.getInputStream(e).readAllBytes());
                    classes.put(m.thisClass().asInternalName(), m);
                } catch (RuntimeException bad) { /* not a parsable class */ }
            }
        }
        Set<String> single = singles(classes);
        Set<String> reached = ScratchList.reach(jar, roots);
        Map<String, List<String>> found = new TreeMap<>();
        for (ClassModel c : classes.values()) {
            String name = c.thisClass().asInternalName();
            for (MethodModel mm : c.methods()) {
                if (mm.code().isEmpty()) continue;
                String who = name.replace('/', '.') + "." + mm.methodName().stringValue() + ":" + mm.methodType().stringValue();
                if (!reached.contains(who) || mm.methodName().equalsString("<init>") || mm.methodName().equalsString("<clinit>")) continue;
                for (var el : mm.code().get()) {
                    if (!(el instanceof FieldInstruction f) || f.opcode() != Opcode.GETFIELD) continue;
                    String desc = f.type().stringValue();
                    String owner = declaring(classes, f.owner().asInternalName(), f.name().stringValue(), desc);
                    if (owner == null || !single.contains(owner)) continue;
                    String kind = kind(classes, desc, true);
                    if (kind == null) continue;
                    String key = kind + " " + owner + "." + f.name().stringValue() + ":" + desc;
                    List<String> readers = found.computeIfAbsent(key, k -> new ArrayList<>());
                    String short_ = name.substring(name.lastIndexOf('/') + 1) + "." + mm.methodName().stringValue();
                    if (!readers.contains(short_)) readers.add(short_);
                }
            }
        }
        List<String> out = new ArrayList<>();
        found.forEach((k, r) -> { java.util.Collections.sort(r); out.add(k + " readers=" + r.size() + " e.g. " + r.get(0)); });
        return out;
    }

    static Set<String> singles(Map<String, ClassModel> classes) {
        // class -> the methods that make one, each with the field types that method stores into (static and instance apart)
        record Maker(String in, String method, Set<String> statics, Set<String> fields) {}
        Map<String, List<Maker>> makers = new HashMap<>();
        for (ClassModel c : classes.values()) {
            for (MethodModel mm : c.methods()) {
                if (mm.code().isEmpty()) continue;
                Set<String> made = new HashSet<>(), statics = new HashSet<>(), fields = new HashSet<>();
                for (var el : mm.code().get()) {
                    if (el instanceof NewObjectInstruction n) made.add(n.className().asInternalName());
                    else if (el instanceof FieldInstruction f && f.opcode() == Opcode.PUTSTATIC) statics.add(f.type().stringValue());
                    else if (el instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD) fields.add(f.type().stringValue());
                }
                for (String t : made) makers.computeIfAbsent(t, k -> new ArrayList<>())
                    .add(new Maker(c.thisClass().asInternalName(), mm.methodName().stringValue(), statics, fields));
            }
        }
        Set<String> single = new HashSet<>();
        for (boolean grew = true; grew; ) {
            grew = false;
            for (var e : makers.entrySet()) {
                String t = e.getKey(), d = "L" + t + ";";
                ClassModel c = classes.get(t);
                if (single.contains(t) || c == null || c.superclass().map(s -> s.asInternalName().equals("java/lang/Enum")).orElse(false)) continue;
                boolean all = e.getValue().stream().allMatch(m -> m.statics.contains(d)
                    || m.method.equals("<init>") && single.contains(m.in) && m.fields.contains(d));
                if (all) { single.add(t); grew = true; }
            }
        }
        return single;
    }

    private static String declaring(Map<String, ClassModel> classes, String owner, String name, String desc) {
        for (String o = owner; o != null && classes.containsKey(o); o = classes.get(o).superclass().map(s -> s.asInternalName()).orElse(null))
            for (FieldModel f : classes.get(o).fields())
                if (f.fieldName().equalsString(name) && f.fieldType().equalsString(desc)) return o;
        return null;
    }

    /** What a field of this type can hold that two threads would trample, or null. {@code deep}: look one level into a game class. */
    static String kind(Map<String, ClassModel> classes, String desc, boolean deep) {
        if (desc.startsWith("[")) return "array";
        if (!desc.startsWith("L")) return null;
        String t = desc.substring(1, desc.length() - 1), simple = t.substring(t.lastIndexOf('/') + 1);
        if (t.startsWith("java/util/concurrent/")) return "concurrent";
        if (t.startsWith("java/util/") && (simple.endsWith("List") || simple.endsWith("Map") || simple.endsWith("Set") || simple.endsWith("Deque")
                || simple.endsWith("Queue") || simple.equals("Stack") || simple.equals("BitSet") || simple.equals("Collection") || simple.equals("Vector"))) return "collection";
        if (t.startsWith("gnu/trove/") || t.startsWith("it/unimi/")) return "collection";
        if (t.startsWith("java/nio/") && simple.endsWith("Buffer")) return "buffer";
        if (simple.matches("(Vector[234]f?|Vector3|Matrix[34]f?|Quaternionf?|Transform)")) return "vector";
        if (simple.endsWith("Pool")) return "pool";
        ClassModel c = deep ? classes.get(t) : null;
        if (c != null) for (FieldModel f : c.fields())
            if ((f.flags().flagsMask() & ClassFile.ACC_STATIC) == 0 && kind(classes, f.fieldType().stringValue(), false) != null) return "holder";
        return null;
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) { System.err.println("usage: InstanceScratch <jar> <owner.name:desc>..."); System.exit(2); }
        run(Path.of(args[0]), List.of(args).subList(1, args.length)).forEach(System.out::println);
    }
}
