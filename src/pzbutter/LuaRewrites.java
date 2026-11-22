package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** FastTransform bodies for the Plan 31 Lua VM features. Each returns null for another class shape. */
final class LuaRewrites {
    private LuaRewrites() {}

    static final String ALLOCS = "se/krka/kahlua/stdlib/StringLib$Allocations";

    /**
     * C1 luaStringFast: allocStringPointer returns a fresh StringPointer (allocations set, so getClone still works) instead of
     * one from the synchronized pool, and it is not added to the per-call release list.
     */
    static byte[] stringFast(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ALLOCS)) return null;
        ClassDesc sp = ClassDesc.of("se.krka.kahlua.stdlib.StringLib$StringPointer"), al = ClassDesc.of("se.krka.kahlua.stdlib.StringLib$Allocations");
        return FastTransform.replaceBody(m, loader, "allocStringPointer", "()Lse/krka/kahlua/stdlib/StringLib$StringPointer;",
            cb -> cb.new_(sp).dup().invokespecial(sp, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void)).astore(1)
                .aload(1).aload(0).putfield(sp, "allocations", al).aload(1).areturn());
    }
}
