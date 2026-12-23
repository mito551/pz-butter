package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.HashMap;
import java.util.Map;

/** F-028 on a class of Viewpoint's name and shape (its jar is not here): the same answers with one look per miss. tools/addon-weave tests the real jar. */
public final class VpTableMissTest {
    public static final class Counted extends HashMap<Object, Object> {
        int second;
        @Override public boolean containsKey(Object k) { second++; return super.containsKey(k); }
    }

    public static void run() throws Exception {
        byte[] in = sample();
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = VpTableMiss.rewrite(in, l);
        assert out != null && ClassFile.of().verify(out).isEmpty();
        assert VpTableMiss.rewrite(out, l) == null : "already rewritten";
        for (byte[] b : new byte[][] {in, out}) {
            var read = new ClassLoader(l) { Class<?> make() { return defineClass(null, b, 0, b.length); } }.make().getMethod("rawget", Map.class, Object.class, Object.class);
            var t = new Counted();
            t.put("a", 1);
            assert read.invoke(null, t, "a", "meta").equals(1) && t.second == 0;
            assert read.invoke(null, t, "b", "meta").equals("meta") && t.second == (b == in ? 1 : 0) : t.second;
        }
        System.out.println("VpTableMissTest ok");
    }

    /** rawget(map, key, meta): v = map.get(key); v != null ? v : map.containsKey(key) ? null : meta. */
    private static byte[] sample() {
        ClassDesc map = ClassDesc.of("java.util.Map"), o = ConstantDescs.CD_Object;
        return ClassFile.of().build(ClassDesc.ofInternalName(VpTableMiss.CLS), cb -> cb.withFlags(ClassFile.ACC_PUBLIC).withMethodBody("rawget", MethodTypeDesc.of(o, map, o, o), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, c -> {
            var miss = c.newLabel();
            var held = c.newLabel();
            c.aload(0).aload(1).invokeinterface(map, "get", MethodTypeDesc.of(o, o)).astore(3).aload(3).ifnull(miss).aload(3).areturn();
            c.labelBinding(miss).aload(0).aload(1).invokeinterface(map, "containsKey", MethodTypeDesc.of(ConstantDescs.CD_boolean, o)).ifne(held).aload(2).areturn();
            c.labelBinding(held).aconst_null().areturn();
        }));
    }
}
