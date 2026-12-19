package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** C-378: a mod class reading Prototype.filename (gone in 42.23) is rewritten to GameCompat.fullName and then runs. */
final class ModPortsTest {
    private ModPortsTest() {}

    static void run() throws Exception {
        assert !ModPorts.hasField() : "the 42.23 jar keeps the file name in Prototype.origin";
        byte[] mod = modClass("test/OldMod", ModPorts.PROTO);
        byte[] out = ModPorts.rewrite(mod);
        assert out != null : "the read is found";
        long reads = 0, calls = 0;
        for (var mm : ClassFile.of().parse(out).methods())
            for (var e : mm.code().orElseThrow()) {
                if (ModPorts.isRead(e)) reads++;
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/GameCompat") && i.name().equalsString("fullName")) calls++;
            }
        assert reads == 0 && calls == 1 : "reads " + reads + ", calls " + calls;
        assert FastTransform.verifyError(out, ClassLoader.getSystemClassLoader()) == null;
        // it runs: stock bytes throw NoSuchFieldError on 42.23, the rewrite answers through origin (null here)
        Class<?> c = new ClassLoader(ModPortsTest.class.getClassLoader()) {
            Class<?> def(byte[] b) { return defineClass("test.OldMod", b, 0, b.length); }
        }.def(out);
        Object r = c.getMethod("name", se.krka.kahlua.vm.Prototype.class).invoke(null, new se.krka.kahlua.vm.Prototype());
        assert r == null : "no origin, no name: " + r;
        // another owner's field named filename is not touched
        assert ModPorts.rewrite(modClass("test/Other", "test/NotPrototype")) == null;
        assert GlPops.modClass("trippingzombies/reallimbs/Skullys") && !GlPops.modClass("zombie/Lua/LuaManager");
        System.out.println("ModPortsTest ok");
    }

    /** public class {name} { public static String name({owner} p) { return p.filename; } } */
    static byte[] modClass(String name, String owner) {
        ClassDesc o = ClassDesc.ofInternalName(owner);
        return ClassFile.of().build(ClassDesc.ofInternalName(name), cb -> cb
            .withFlags(ClassFile.ACC_PUBLIC)
            .withMethodBody("name", MethodTypeDesc.of(ConstantDescs.CD_String, o), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.aload(0).getfield(o, "filename", ConstantDescs.CD_String).areturn()));
    }
}
