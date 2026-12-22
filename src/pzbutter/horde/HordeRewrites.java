package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ConstantDescs;

/** hordeZState: the public field {@code IsoZombie.horde$} (the per-zombie state's slot) is added at the class's first definition. */
public final class HordeRewrites {
    private HordeRewrites() {}

    public static final String ZOMBIE = "zombie/characters/IsoZombie";

    /** Returns the class with the field, or null when the shape is not the expected one (the key shows failed in FastTransform.status). */
    public static byte[] hordeField(byte[] cf, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(ZOMBIE)) return pzbutter.Miss.because("HordeRewrites.hordeField: !m.thisClass().asInternalName().equals(ZOMBIE)");
            for (var f : m.fields()) if (f.fieldName().stringValue().equals("horde$")) return pzbutter.Miss.because("HordeRewrites.hordeField: for (var f : m.fields()) if (f.fieldName().stringValue().equals(\"horde$\"))");   // already added
            return ClassFile.of().transformClass(m, ClassTransform.endHandler(cb ->
                cb.withField("horde$", ConstantDescs.CD_Object, ClassFile.ACC_PUBLIC)));
        } catch (Throwable t) {
            if (System.getProperty("pzb.dbg") != null) t.printStackTrace();
            return pzbutter.Miss.because("HordeRewrites.hordeField: catch (Throwable t)");
        }
    }
}
