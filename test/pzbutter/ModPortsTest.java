package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** C-378 / C-380: mod classes using members 42.23 removed are rewritten to GameCompat calls and then run. */
final class ModPortsTest {
    private ModPortsTest() {}

    static void run() throws Exception {
        assert ModPorts.fileRule : "the 42.23 jar keeps the file name in Prototype.origin";
        assert ModPorts.playersRule : "the 42.23 jar has no IsoPlayer.getPlayers() returning ArrayList";
        assert ModPorts.has(ModPorts.PLAYER, "getPlayers", "()Ljava/util/List;", true) : "42.23 kept the name with a List return";
        assert ModPorts.has(ModPorts.PROTO, "origin", "Lse/krka/kahlua/vm/ChunkOrigin;", false) : "the class-file check finds present members";

        // C-378: getfield Prototype.filename
        byte[] out = ModPorts.rewrite(fileClass("test/OldMod", ModPorts.PROTO));
        assert out != null && calls(out, "fullName") == 1 : "the read becomes GameCompat.fullName";
        Object r = load("test.OldMod", out).getMethod("name", se.krka.kahlua.vm.Prototype.class).invoke(null, new se.krka.kahlua.vm.Prototype());
        assert r == null : "no origin, no name: " + r;
        assert ModPorts.rewrite(fileClass("test/Other", "test/NotPrototype")) == null : "another owner's field named filename stays";

        // C-380: invokestatic IsoPlayer.getPlayers()
        out = ModPorts.rewrite(playersClass("test/OldSeat"));
        assert out != null && calls(out, "players") == 1 : "the call becomes GameCompat.players";
        Object list = load("test.OldSeat", out).getMethod("list").invoke(null);
        assert list instanceof java.util.ArrayList<?> l && l.size() == zombie.characters.IsoPlayer.players.length : "one entry per local slot, as 42.22: " + list;

        assert ModPremain.isModClass("trippingzombies/reallimbs/Skullys") && ModPremain.isModClass("vpp/Seat") && !ModPremain.isModClass("zombie/Lua/LuaManager");
        System.out.println("ModPortsTest ok");
    }

    static long calls(byte[] cf, String method) {
        long n = 0;
        for (var mm : ClassFile.of().parse(cf).methods())
            for (var e : mm.code().orElseThrow())
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/GameCompat") && i.name().equalsString(method)) n++;
        assert FastTransform.verifyError(cf, ClassLoader.getSystemClassLoader()) == null;
        return n;
    }

    static Class<?> load(String name, byte[] b) {
        return new ClassLoader(ModPortsTest.class.getClassLoader()) {
            Class<?> def() { return defineClass(name, b, 0, b.length); }
        }.def();
    }

    /** public class {name} { public static String name({owner} p) { return p.filename; } } */
    static byte[] fileClass(String name, String owner) {
        ClassDesc o = ClassDesc.ofInternalName(owner);
        return ClassFile.of().build(ClassDesc.ofInternalName(name), cb -> cb.withFlags(ClassFile.ACC_PUBLIC)
            .withMethodBody("name", MethodTypeDesc.of(ConstantDescs.CD_String, o), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.aload(0).getfield(o, "filename", ConstantDescs.CD_String).areturn()));
    }

    /** public class {name} { public static ArrayList list() { return IsoPlayer.getPlayers(); } } */
    static byte[] playersClass(String name) {
        ClassDesc list = ClassDesc.of("java.util.ArrayList");
        return ClassFile.of().build(ClassDesc.ofInternalName(name), cb -> cb.withFlags(ClassFile.ACC_PUBLIC)
            .withMethodBody("list", MethodTypeDesc.of(list), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.invokestatic(ClassDesc.ofInternalName(ModPorts.PLAYER), "getPlayers", MethodTypeDesc.of(list)).areturn()));
    }
}
