package pzbutter;

import java.lang.classfile.AccessFlags;
import java.lang.classfile.ClassFile;
import java.lang.classfile.MethodModel;
import java.util.Set;

/**
 * Atmospheric Light (Workshop 3847720099) patches Viewpoint's render classes with inline advice, and that advice calls three of the
 * mod's own package-private classes. Inlined, the call sits in package viewpoint.render, so each one throws IllegalAccessError
 * (18,200 in one R-303 launch) and the mod's dust, fire-ember and far-lamp passes never run. Here the three classes and their
 * non-private methods become public as they load. Nothing happens without the mod; overrides=-al.publicTypes switches it off (C-311).
 */
final class AtmoLightAccess {
    private AtmoLightAccess() {}

    static final Set<String> CLASSES = Set.of("atmolight/FrameSnapshot", "atmolight/DustPass", "atmolight/StreetLampPlacer");

    static final ModPremain.Rule RULE = new ModPremain.Rule() {
        @Override public String tag() { return "atmosphericLight"; }
        @Override public byte[] apply(String name, byte[] bytes, ClassLoader loader) {
            if (!CLASSES.contains(name)) return null;
            byte[] out = open(bytes);
            Log.say("atmosphericLight: " + name + " made public for its Viewpoint patches");
            return out;
        }
    };

    /** The class and its non-private methods, public; code untouched. */
    static byte[] open(byte[] bytes) {
        ClassFile cf = ClassFile.of();
        return cf.transformClass(cf.parse(bytes), (cb, e) -> {
            if (e instanceof AccessFlags f) cb.withFlags(open(f.flagsMask()));
            else if (e instanceof MethodModel m && (m.flags().flagsMask() & ClassFile.ACC_PRIVATE) == 0 && !m.methodName().equalsString("<clinit>"))
                cb.transformMethod(m, (mb, me) -> { if (me instanceof AccessFlags f) mb.withFlags(open(f.flagsMask())); else mb.with(me); });
            else cb.with(e);
        });
    }

    private static int open(int flags) { return flags & ~ClassFile.ACC_PROTECTED | ClassFile.ACC_PUBLIC; }
}
