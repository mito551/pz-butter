package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** FastTransform bodies for the Plan 31 phase D features. Each returns null for another class shape. */
final class StreamRewrites {
    private StreamRewrites() {}

    static final String WGU = "zombie/iso/worldgen/WorldGenUtils";

    /** D8 worldgenPatternCache: canPlace(List, String) answers from StreamFast.canPlace. */
    static byte[] canPlace(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WGU)) return null;
        ClassDesc sf = ClassDesc.of("pzbutter.StreamFast"), list = ClassDesc.of("java.util.List");
        return FastTransform.replaceBody(m, loader, "canPlace", "(Ljava/util/List;Ljava/lang/String;)Z",
            cb -> cb.aload(1).aload(2).invokestatic(sf, "canPlace", MethodTypeDesc.of(ConstantDescs.CD_boolean, list, ConstantDescs.CD_String)).ireturn());
    }
}
