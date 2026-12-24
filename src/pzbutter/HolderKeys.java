package pzbutter;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The settings Keys a Patch Holder's advice reaches, read from its bytecode (never from a table that can drift): a constant string handed to
 * Settings.flag / num / text / mode / raw / active / hordeArmed, and the name of every Guard the code reads (getstatic of a Guard field whose
 * owner's static initializer constructs it from a constant). Calls into other pzbutter classes are followed down to depth 3.
 * One reader serves both ModCompat.apply (lazily, only when another mod overlaps) and UsesScanTest (is @Uses complete?).
 */
final class HolderKeys {
    private HolderKeys() {}

    private static final Set<String> READERS = Set.of("flag", "num", "text", "mode", "raw", "active", "hordeArmed");
    private static final int DEPTH = 3;

    /** Keys read by the holder class (its advice methods and what they call), registry keys only, never enabled or frameLog. */
    static Set<String> reads(Class<?> holder) { return reads(holder, false); }

    private static Set<String> reads(Class<?> holder, boolean followBooleans) {
        Set<String> out = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>();
        ClassModel m = model(holder.getName().replace('.', '/'));
        if (m == null) return out;
        for (MethodModel mm : m.methods()) scan(m, mm, DEPTH, followBooleans, seen, out);
        out.removeIf(k -> k.equals("enabled") || k.equals("frameLog") || !(Keys.BY_NAME.containsKey(k) || k.startsWith("mod:")));
        return out;
    }

    /**
     * The keys modCompat=auto forces for a holder: its @Uses narrowed to the parts its bytecode reads (a unit key becomes the part keys read
     * under it), never widened; an entry nothing narrowed stays as given.
     */
    static String[] narrow(String where, String[] uses) {
        Class<?> c = holderClass(where);
        if (c == null || uses == null) return uses;
        Set<String> r = reads(c, true), u = Set.of(uses), out = new LinkedHashSet<>();
        for (String k : r) {
            Keys.Key key = Keys.BY_NAME.get(k);
            if (u.contains(k) || key != null && key.unit() != null && u.contains(key.unit().key())) out.add(k);
        }
        for (String e : uses) {
            boolean narrowed = false;
            for (String k : out) {
                Keys.Key key = Keys.BY_NAME.get(k);
                if (k.equals(e) || key != null && key.unit() != null && key.unit().key().equals(e)) { narrowed = true; break; }
            }
            if (!narrowed) out.add(e);
        }
        return out.toArray(new String[0]);
    }

    private static Class<?> holderClass(String where) {
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses())
                if (where.equals(outer.getSimpleName() + "." + c.getSimpleName())) return c;
        return null;
    }

    private static void scan(ClassModel owner, MethodModel mm, int depth, boolean followBooleans, Set<String> seen, Set<String> out) {
        if (!seen.add(owner.thisClass().asInternalName() + "." + mm.methodName().stringValue() + mm.methodType().stringValue())) return;
        CodeModel code = mm.code().orElse(null);
        if (code == null) return;
        String pending = null;
        for (CodeElement e : code) {
            if (e instanceof ConstantInstruction.LoadConstantInstruction ldc && ldc.constantValue() instanceof String s) { pending = s; continue; }
            if (e instanceof InvokeInstruction inv) {
                String o = inv.owner().asInternalName(), n = inv.name().stringValue();
                if (o.equals("pzbutter/Settings") && READERS.contains(n) && pending != null) out.add(pending);
                else if (depth > 0 && o.startsWith("pzbutter/") && !o.equals("pzbutter/Settings")
                        && (inv.opcode() == java.lang.classfile.Opcode.INVOKESTATIC || inv.opcode() == java.lang.classfile.Opcode.INVOKESPECIAL)) {
                    ClassModel t = o.equals(owner.thisClass().asInternalName()) ? owner : model(o);
                    if (t != null)
                        for (MethodModel callee : t.methods())
                            if (callee.methodName().equalsString(n) && callee.methodType().equalsString(inv.type().stringValue())) scan(t, callee, depth - 1, followBooleans, seen, out);
                }
                pending = null;
            } else if (e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.typeSymbol().descriptorString().equals("Lpzbutter/Guard;")) {
                String g = guardName(f.owner().asInternalName(), f.name().stringValue());
                if (g != null) out.add(g);
            } else if (followBooleans && e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && f.typeSymbol().descriptorString().equals("Z") && f.owner().asInternalName().startsWith("pzbutter/")) {
                // Follow cached boolean switches (e.g. LuaIndex.on, KahluaRuntime.skipEmpty, AnimSkip.skipFor) to their owner's single Guard key
                String g = singleGuardOf(f.owner().asInternalName());
                if (g != null) out.add(g);
            } else if (e instanceof java.lang.classfile.instruction.LineNumber || e instanceof java.lang.classfile.instruction.LabelTarget) {
                // pseudo elements sit between an ldc and its call
            } else pending = null;
        }
    }

    private static final Map<String, Map<String, String>> GUARDS = new HashMap<>();

    /** When owner declares exactly one Guard with a constant key, returns that key; null otherwise. */
    private static String singleGuardOf(String owner) {
        Map<String, String> m = GUARDS.computeIfAbsent(owner, HolderKeys::guardsOf);
        if (m.size() == 1) return m.values().iterator().next();
        return null;
    }

    /** The constant name given to {@code new Guard(...)} or {@code Guard.auto(...)} that is stored into owner.field; null when it is computed. */
    private static String guardName(String owner, String field) {
        return GUARDS.computeIfAbsent(owner, HolderKeys::guardsOf).get(field);
    }

    private static Map<String, String> guardsOf(String owner) {
        Map<String, String> out = new HashMap<>();
        ClassModel m = model(owner);
        if (m == null) return out;
        for (MethodModel mm : m.methods()) {
            if (!mm.methodName().equalsString("<clinit>") || mm.code().isEmpty()) continue;
            String name = null, text = null;
            boolean afterNew = false;
            for (CodeElement e : mm.code().get()) {
                if (e instanceof ConstantInstruction.LoadConstantInstruction ldc && ldc.constantValue() instanceof String s) text = s;
                if (e instanceof NewObjectInstruction n && n.className().asInternalName().equals("pzbutter/Guard")) { afterNew = true; name = null; }
                else if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/Guard") && i.name().equalsString("auto")) { afterNew = true; name = text; }
                else if (afterNew && name == null && e instanceof ConstantInstruction.LoadConstantInstruction ldc && ldc.constantValue() instanceof String s) name = s;
                else if (e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTSTATIC && afterNew) {
                    if (f.typeSymbol().descriptorString().equals("Lpzbutter/Guard;") && name != null) out.put(f.name().stringValue(), name);
                    afterNew = false; name = null;
                }
            }
        }
        return out;
    }

    /** The keys of every guard handed to {@link FrameEnd#join}, anywhere in the mod: what stops working when another mod replaces the frame step. */
    static Set<String> frameEnd() {
        Set<String> out = new java.util.TreeSet<>();
        for (String cls : ownClasses()) {
            ClassModel m = model(cls);
            if (m == null) continue;
            for (MethodModel mm : m.methods()) {
                if (!mm.methodName().equalsString("<clinit>") || mm.code().isEmpty()) continue;
                Set<String> guards = new HashSet<>();
                for (CodeElement e : mm.code().get()) {
                    if (e instanceof FieldInstruction f && f.typeSymbol().descriptorString().equals("Lpzbutter/Guard;")) {
                        if (f.opcode() == java.lang.classfile.Opcode.PUTSTATIC) guards.clear();
                        else guards.add(String.valueOf(guardName(f.owner().asInternalName(), f.name().stringValue())));
                    } else if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().startsWith("pzbutter/") && !i.owner().asInternalName().equals("pzbutter/Guard")) {
                        if (i.owner().asInternalName().equals("pzbutter/FrameEnd")) out.addAll(guards.stream().filter(Keys.BY_NAME::containsKey).toList());
                        guards.clear();
                    }
                }
            }
        }
        return out;
    }

    /** Internal names of the mod's own classes. */
    private static java.util.List<String> ownClasses() {
        java.nio.file.Path own = ModCompat.ownJar();
        if (own == null) return java.util.List.of();
        java.util.List<String> names;
        try {
            if (java.nio.file.Files.isDirectory(own)) {
                try (var w = java.nio.file.Files.walk(own.resolve("pzbutter"))) { names = w.map(p -> own.relativize(p).toString().replace('\\', '/')).toList(); }
            } else {
                try (var j = new java.util.jar.JarFile(own.toFile())) { names = j.stream().map(java.util.zip.ZipEntry::getName).toList(); }
            }
        } catch (java.io.IOException e) {
            Log.say("modCompat: cannot read " + own + ": " + e);
            return java.util.List.of();
        }
        return names.stream().filter(n -> n.startsWith("pzbutter/") && n.endsWith(".class")).map(n -> n.substring(0, n.length() - 6)).toList();
    }

    private static ClassModel model(String internal) {
        try (InputStream in = HolderKeys.class.getClassLoader().getResourceAsStream(internal + ".class")) {
            return in == null ? null : ClassFile.of().parse(in.readAllBytes());
        } catch (Throwable t) {
            return null;
        }
    }
}
