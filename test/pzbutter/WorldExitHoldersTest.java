package pzbutter;

import java.io.InputStream;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A static field that can reach a game object keeps the world it is from in memory: one zombie leads to its square, its chunk and the whole cell.
 * So every class with such a field joins the {@link WorldExit}, or golden/world-exit-reasons.txt says why it need not.
 */
final class WorldExitHoldersTest {
    private WorldExitHoldersTest() {}

    private static final Pattern TYPE = Pattern.compile("L([\\w/$]+)");
    private static final Map<String, ClassModel> own = new TreeMap<>();
    private static final Map<String, Boolean> plain = new HashMap<>();

    static void run() throws Exception {
        Set<String> sources = new HashSet<>();
        try (var files = Files.walk(Path.of("src/pzbutter"))) { files.forEach(f -> sources.add(f.getFileName().toString())); }
        try (var files = Files.walk(Path.of(WorldExit.class.getProtectionDomain().getCodeSource().getLocation().toURI()))) {
            for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                ClassModel m = ClassFile.of().parse(p);
                // the build puts the tests' classes in the same folder
                if (m.findAttribute(Attributes.sourceFile()).filter(f -> sources.contains(f.sourceFile().stringValue())).isPresent()) own.put(m.thisClass().asInternalName(), m);
            }
        }
        Map<String, String> holders = new TreeMap<>();   // class -> the first field that can hold something
        Set<String> joined = new HashSet<>();
        own.forEach((name, m) -> {
            String top = name.split("\\$")[0].replaceFirst("pzbutter/", "");
            for (var method : m.methods()) method.code().ifPresent(code -> {
                for (var e : code) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/WorldExit") && i.name().equalsString("join")) joined.add(top);
            });
            for (FieldModel f : m.fields()) {
                String type = type(f);
                if (!f.flags().has(AccessFlag.STATIC) || type.equals("Ljava/lang/Object;") && f.flags().has(AccessFlag.FINAL)) continue;   // a lock
                String held = reaches(type, new HashSet<>());
                if (held != null) holders.putIfAbsent(top, f.fieldName().stringValue() + " can hold " + held);
            }
        });
        Set<String> excused = new TreeSet<>();
        try (InputStream in = SelfTest.class.getResourceAsStream("golden/world-exit-reasons.txt")) {
            for (String line : new String(in.readAllBytes()).split("\n"))
                if (!line.isBlank() && !line.startsWith("#")) for (String c : line.substring(line.lastIndexOf(": ") + 2).split(" ")) assert excused.add(c) : c + " is excused twice";
        }
        StringBuilder bad = new StringBuilder();
        holders.forEach((c, field) -> {
            if (!joined.contains(c) && !excused.contains(c)) bad.append("\n  ").append(c).append('.').append(field).append(": empty it with WorldExit.join, or add its reason to test/pzbutter/golden/world-exit-reasons.txt");
        });
        // a class that is not there at all is a developer class in the player version
        for (String c : excused) if (own.containsKey("pzbutter/" + c) && (!holders.containsKey(c) || joined.contains(c))) bad.append("\n  ").append(c).append(": needs no line in world-exit-reasons.txt");
        assert joined.size() > 40 && holders.size() > 100 : "the scan found too little: " + joined.size() + " joined, " + holders.size() + " holders";
        assert bad.isEmpty() : bad.toString();
        System.out.println("[test] WorldExitHoldersTest ok: " + holders.size() + " classes can hold game objects, " + joined.size() + " joined, " + excused.size() + " excused");
    }

    private static String type(FieldModel f) {
        return f.findAttribute(Attributes.signature()).map(a -> a.signature().stringValue()).orElse(f.fieldType().stringValue());
    }

    /** The game class (or untyped Object) this type leads to through type arguments and our own classes' fields, or null. A lambda type is no store. */
    private static String reaches(String type, Set<String> seen) {
        if (type.startsWith("Ljava/util/function/") || type.startsWith("Ljava/util/Comparator")) return null;
        Matcher t = TYPE.matcher(type.replaceAll("Ljava/util/function/\\w+<[^>]*>;", ""));
        while (t.find()) {
            String n = t.group(1);
            if (n.equals("java/lang/Object")) return "any object";
            if (n.startsWith("zombie/") || n.startsWith("se/krka/") || n.startsWith("fmod/")) {
                Boolean p = plain.get(n);
                if (p == null) plain.put(n, p = plain(n));
                if (!p) return n;
            } else if (own.containsKey(n) && seen.add(n) && !superOf(own.get(n)).equals("java/lang/Enum")) {
                for (FieldModel f : own.get(n).fields()) {
                    String r = f.flags().has(AccessFlag.STATIC) ? null : reaches(type(f), seen);
                    if (r != null) return r;
                }
            }
        }
        return null;
    }

    /** A game enum, or a class that holds only numbers and text (Vector2, ColorInfo): it leads nowhere. */
    private static boolean plain(String name) {
        try (InputStream in = ClassLoader.getSystemResourceAsStream(name + ".class")) {
            if (in == null) return false;
            ClassModel m = ClassFile.of().parse(in.readAllBytes());
            if (superOf(m).equals("java/lang/Enum")) return true;
            if (m.flags().has(AccessFlag.INTERFACE) || !superOf(m).equals("java/lang/Object")) return false;
            for (FieldModel f : m.fields()) {
                String d = f.fieldType().stringValue();
                if (!f.flags().has(AccessFlag.STATIC) && d.matches("\\[*L.*") && !d.equals("Ljava/lang/String;")) return false;
            }
            return true;
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private static String superOf(ClassModel m) { return m.superclass().map(c -> c.asInternalName()).orElse(""); }
}
