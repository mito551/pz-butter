// Adapted from pz-horde's core/Patcher.java openClass (MIT License, Copyright (c) 2026 holydrug).
package pzbutter.horde;

import java.io.InputStream;
import java.lang.classfile.AccessFlags;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * hordeOpen: the runtime access widening for the game classes PZ Butter's code touches. Build time generated the list
 * (pzbutter/horde-open.txt, tools/HordeStub open: "C class" | "F class name" | "W class name" (also drop final) |
 * "M class name desc"); the compiled code accesses those members directly, so every line must be applied at the
 * game's first class definition or the touching advice dies of IllegalAccessError into its Guard (feature off).
 */
public final class HordeOpen {
    private HordeOpen() {}

    /** Lines grouped by class: the class's own widening has no prefix, members carry "F "/"W "/"M ". */
    public static Map<String, Set<String>> plan() {
        Map<String, Set<String>> plan = new HashMap<>();
        try (InputStream in = HordeOpen.class.getResourceAsStream("/pzbutter/horde-open.txt")) {
            if (in == null) return plan;
            for (String s : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (s.isBlank()) continue;
                String[] a = s.trim().split(" ", 3);
                plan.computeIfAbsent(a[1], k -> new TreeSet<>()).add(a[0].equals("C") ? "" : a[0] + " " + a[2]);
            }
        } catch (Throwable t) {
            if (System.getProperty("pzb.dbg") != null) t.printStackTrace();
        }
        return plan;
    }

    /** Applies one class's plan lines; returns null when the shape is not the expected one (key shows failed). */
    public static byte[] widen(String cls, Set<String> ops, byte[] bytes, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(bytes);
            if (!m.thisClass().asInternalName().equals(cls)) return null;
            return ClassFile.of().transformClass(m, (cb, e) -> {
                switch (e) {
                    case AccessFlags f -> cb.withFlags(pub(f.flagsMask()));
                    case FieldModel f -> {
                        boolean w = ops.contains("W " + f.fieldName().stringValue());
                        boolean fOpen = ops.contains("F " + f.fieldName().stringValue()) || w;
                        if (!fOpen) { cb.with(e); return; }
                        cb.withField(f.fieldName(), f.fieldType(), fb -> {
                            for (var x : f) if (x instanceof AccessFlags g) fb.withFlags(pub(g.flagsMask()) & (w ? ~ClassFile.ACC_FINAL : -1));
                                else fb.with(x);
                        });
                    }
                    case MethodModel mm -> {
                        if (!ops.contains("M " + mm.methodName().stringValue() + " " + mm.methodType().stringValue())) { cb.with(e); return; }
                        cb.withMethod(mm.methodName(), mm.methodType(), pub(mm.flags().flagsMask()), mb -> {
                            for (var x : mm) if (!(x instanceof AccessFlags)) mb.with(x);
                        });
                    }
                    default -> cb.with(e);
                }
            });
        } catch (Throwable t) {
            if (System.getProperty("pzb.dbg") != null) t.printStackTrace();
            return null;
        }
    }

    static int pub(int f) { return f & ~(ClassFile.ACC_PRIVATE | ClassFile.ACC_PROTECTED) | ClassFile.ACC_PUBLIC; }
}
