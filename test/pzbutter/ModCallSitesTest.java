package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.net.URL;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;

/** Plan 38c M4: a mod's own component lookup gets the same rewrite as the game's, only from a mod jar and only with both keys on. */
final class ModCallSitesTest {
    private ModCallSitesTest() {}

    static byte[] modClass() {
        ClassDesc entity = ClassDesc.of("zombie.characters.ecs.ECSEntity"), comp = ClassDesc.of("zombie.characters.ecs.ECSComponent");
        return ClassFile.of().build(ClassDesc.of("t.ModUser"), cb -> cb.withMethodBody("f", MethodTypeDesc.of(comp, entity),
            ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, c -> c.aload(0)
                .ldc(ClassDesc.of("zombie.characters.component.StateMachineComponent"))
                .invokeinterface(entity, "getECSComponent", MethodTypeDesc.of(comp, ClassDesc.of("java.lang.Class")))
                .areturn()));
    }

    static boolean hasIndy(byte[] b) {
        return ClassFile.of().parse(b).methods().stream().flatMap(m -> m.code().stream()).flatMap(c -> c.elementStream())
            .anyMatch(e -> e instanceof InvokeDynamicInstruction);
    }

    static void run() throws Exception {
        var seam = ModCallSites.modJar;
        try {
            ProtectionDomain pd = new ProtectionDomain(new CodeSource(new URL("file:/tmp/some-mod.jar"), (java.security.cert.Certificate[]) null), null);
            ClassLoader l = ModCallSitesTest.class.getClassLoader();
            byte[] in = modClass();
            ModCallSites.modJar = p -> p.getFileName().toString().equals("some-mod.jar");
            Settings.load(SelfTest.write("enabled=true\noverrides=+modCallSites +ecsLookupFast\n"));
            ModCallSites.guard.arm();
            byte[] out = ModCallSites.transform(l, "t/ModUser", pd, in);
            assert out != null && hasIndy(out) && !hasIndy(in) : "the mod's lookup becomes the cached call";
            assert FastTransform.verifyError(out, l) == null;
            ModCallSites.modJar = p -> false;
            assert ModCallSites.transform(l, "t/ModUser", pd, in) == null : "not a mod jar: untouched";
            ModCallSites.modJar = p -> true;
            Settings.load(SelfTest.write("enabled=true\noverrides=+modCallSites\n"));
            ModCallSites.guard.arm();
            assert ModCallSites.transform(l, "t/ModUser", pd, in) == null : "ecsLookupFast off: its swap does not run";
            Settings.load(SelfTest.write("enabled=true\noverrides=+ecsLookupFast\n"));
            ModCallSites.guard.arm();
            assert ModCallSites.transform(l, "t/ModUser", pd, in) == null : "modCallSites off: nothing runs";
            assert ModCallSites.transform(l, "t/ModUser", null, in) == null;
        } finally {
            ModCallSites.modJar = seam;
            Settings.load(SelfTest.write("enabled=true\n"));
            ModCallSites.guard.arm();
        }
        atmoLightOpens();
        System.out.println("[ModCallSitesTest] ok");
    }

    /** AtmoLightAccess: a package-private class and its callable methods become public, private ones stay private, other classes are left alone. */
    static void atmoLightOpens() {
        var v = java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void);
        int st = java.lang.classfile.ClassFile.ACC_STATIC, priv = java.lang.classfile.ClassFile.ACC_PRIVATE, pub = java.lang.classfile.ClassFile.ACC_PUBLIC;
        byte[] in = java.lang.classfile.ClassFile.of().build(java.lang.constant.ClassDesc.of("atmolight.DustPass"), cb -> cb
            .withFlags(java.lang.classfile.ClassFile.ACC_FINAL | java.lang.classfile.ClassFile.ACC_SUPER)
            .withMethodBody("upload", v, st, c -> c.return_())
            .withMethodBody("own", v, st | priv, c -> c.return_()));
        byte[] out = new ModPremain(java.util.List.of(AtmoLightAccess.RULE), l -> { }).transform(null, null, "atmolight/DustPass", null, null, in);
        var m = java.lang.classfile.ClassFile.of().parse(out);
        assert (m.flags().flagsMask() & pub) != 0 : "class public";
        for (var mm : m.methods()) {
            int f = mm.flags().flagsMask();
            assert mm.methodName().equalsString("own") ? f == (st | priv) : f == (st | pub) : mm.methodName() + " " + f;
            assert mm.code().isPresent();
        }
        assert new ModPremain(java.util.List.of(AtmoLightAccess.RULE), l -> { }).transform(null, null, "atmolight/Other", null, null, in) == null;
    }
}
