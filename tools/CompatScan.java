import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarFile;

/**
 * Which game classes, methods and fields PZ Butter names directly do not exist in another version of the game.
 *   java tools/CompatScan.java <classes dir> <game jar> [more jars or folders of jars]
 * One line per missing member with the PZ Butter classes that name it. Members reached by name at run time (Game.field, patches) are
 * not seen here: WeaveCheck and RewriteLinkTest run with that jar on the class path cover those.
 */
public class CompatScan {
    private record Shape(String superName, java.util.List<String> interfaces, Set<String> members) {}
    private static final Map<String, Shape> shapes = new HashMap<>();
    private static final java.util.List<JarFile> jars = new java.util.ArrayList<>();

    private static Shape shape(String name) throws Exception {
        if (shapes.containsKey(name)) return shapes.get(name);
        Shape s = null;
        for (JarFile j : jars) {
            var e = j.getEntry(name + ".class");
            if (e == null) continue;
            ClassModel m = ClassFile.of().parse(j.getInputStream(e).readAllBytes());
            Set<String> members = new HashSet<>();
            m.methods().forEach(x -> members.add(x.methodName().stringValue() + x.methodType().stringValue()));
            m.fields().forEach(x -> members.add(x.fieldName().stringValue() + ":" + x.fieldType().stringValue()));
            s = new Shape(m.superclass().map(ClassEntry::asInternalName).orElse(null), m.interfaces().stream().map(ClassEntry::asInternalName).toList(), members);
            break;
        }
        shapes.put(name, s);
        return s;
    }

    /** Whether the member is in the class or above it; a class outside the game (the JDK, a library) is taken to have it. */
    private static boolean has(String owner, String member) throws Exception {
        Shape s = shape(owner);
        if (s == null) return !game(owner);
        if (s.members.contains(member)) return true;
        if (s.superName != null && !s.superName.equals("java/lang/Object") && has(s.superName, member)) return true;
        for (String i : s.interfaces) if (has(i, member)) return true;
        return false;
    }

    private static boolean game(String c) { return c.startsWith("zombie/") || c.startsWith("se/krka/") || c.startsWith("fmod/"); }

    public static void main(String[] a) throws Exception {
        for (int i = 1; i < a.length; i++) {
            Path p = Path.of(a[i]);
            if (Files.isDirectory(p)) try (var d = Files.list(p)) { for (Path j : d.filter(x -> x.toString().endsWith(".jar")).toList()) jars.add(new JarFile(j.toFile())); }
            else jars.add(new JarFile(p.toFile()));
        }
        Map<String, Set<String>> missing = new TreeMap<>();
        java.util.List<Path> files;
        try (var w = Files.walk(Path.of(a[0]))) { files = w.filter(x -> x.toString().endsWith(".class")).toList(); }
        for (Path f : files) {
            ClassModel m = ClassFile.of().parse(Files.readAllBytes(f));
            String who = m.thisClass().asInternalName().replaceFirst(".*/", "").replaceFirst("\\$.*", "");
            for (PoolEntry e : m.constantPool()) {
                String gone = null;
                if (e instanceof MemberRefEntry r && game(r.owner().asInternalName())) {
                    String owner = r.owner().asInternalName(), type = r.type().stringValue(), member = r.name().stringValue() + (type.startsWith("(") ? "" : ":") + type;
                    if (shape(owner) == null) gone = "class " + owner; else if (!has(owner, member)) gone = owner + "." + member;
                } else if (e instanceof ClassEntry c && game(c.asInternalName()) && shape(c.asInternalName()) == null) gone = "class " + c.asInternalName();
                if (gone != null) missing.computeIfAbsent(gone, k -> new TreeSet<>()).add(who);
            }
        }
        missing.forEach((k, v) -> System.out.println(k + "   <- " + String.join(" ", v)));
        System.out.println(missing.size() + " missing, " + files.size() + " classes read");
    }
}
