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
        if (!GameCompat.HAS_ORIGIN) { assert !ModPorts.fileRule : "nothing to map before 42.23"; return; }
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

        // C-449: square.getObjects() typed as the removed PZArrayList, then get/size on it
        assert ModPorts.listRule : "42.23 returns List";
        out = ModPorts.rewrite(listClass("test/OldWalk"));
        assert out != null && FastTransform.verifyError(out, ClassLoader.getSystemClassLoader()) == null;
        for (var mm : ClassFile.of().parse(out).methods())
            for (var e : mm.code().orElseThrow())
                assert !(e instanceof InvokeInstruction i && ModPorts.isPzList(i)) : "nothing names PZArrayList";

        // the repackaged jar: invokevirtual on the List interface throws until it is an invokeinterface
        byte[] bad = sizeClass("test/Repacked");
        assert ModPorts.classRefOnList(bad) && !ModPorts.classRefOnList(listClass("test/OldWalk2"));
        out = ModPorts.rewrite(bad);
        assert out != null && load("test.Repacked", out).getMethod("size", java.util.List.class).invoke(null, java.util.List.of(1, 2)).equals(2);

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

    /** public class {name} { public static int count(IsoGridSquare s) { var l = s.getObjects(); l.get(0); return l.size(); } } */
    static byte[] listClass(String name) {
        ClassDesc square = ClassDesc.ofInternalName(ModPorts.SQUARE), list = ClassDesc.ofInternalName(ModPorts.PZ_LIST);
        return ClassFile.of().build(ClassDesc.ofInternalName(name), cb -> cb.withFlags(ClassFile.ACC_PUBLIC)
            .withMethodBody("count", MethodTypeDesc.of(ConstantDescs.CD_int, square), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.aload(0).invokevirtual(square, "getObjects", MethodTypeDesc.of(list)).astore(1)
                    .aload(1).iconst_0().invokevirtual(list, "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int)).pop()
                    .aload(1).invokevirtual(list, "size", MethodTypeDesc.of(ConstantDescs.CD_int)).ireturn()));
    }

    /** public class {name} { public static int size(List l) { invokevirtual List.size } } : not expressible in Java */
    static byte[] sizeClass(String name) {
        ClassDesc list = ClassDesc.of("java.util.List");
        return ClassFile.of().build(ClassDesc.ofInternalName(name), cb -> cb.withFlags(ClassFile.ACC_PUBLIC)
            .withMethodBody("size", MethodTypeDesc.of(ConstantDescs.CD_int, list), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.aload(0).invokevirtual(list, "size", MethodTypeDesc.of(ConstantDescs.CD_int)).ireturn()));
    }

    /** public class {name} { public static ArrayList list() { return IsoPlayer.getPlayers(); } } */
    static byte[] playersClass(String name) {
        ClassDesc list = ClassDesc.of("java.util.ArrayList");
        return ClassFile.of().build(ClassDesc.ofInternalName(name), cb -> cb.withFlags(ClassFile.ACC_PUBLIC)
            .withMethodBody("list", MethodTypeDesc.of(list), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                code -> code.invokestatic(ClassDesc.ofInternalName(ModPorts.PLAYER), "getPlayers", MethodTypeDesc.of(list)).areturn()));
    }
}
