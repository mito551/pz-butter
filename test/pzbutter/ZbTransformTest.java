package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.util.List;

/** Plan 30 Task 1: ZbTransform puts a hook call in front of a ZombieBuddy method body. */
final class ZbTransformTest {
    private ZbTransformTest() {}

    static final String PE = "me/zed_0xff/zombie_buddy/PatchEngine";
    static final String CP = "(Ljava/lang/String;Ljava/lang/ClassLoader;)Ljava/util/List;";

    static void run() throws Exception {
        prefixVerifies();
        voidPrefixVerifies();
        otherShapeUntouched();
        keyOffUntouched();
        otherClassUntouched();
        alternativeKeyArms();
        guardsArmedAtPremain();
        failedShapeIsLogged();
    }

    /** A ZombieBuddy that changed shape leaves the class alone and says so in the log (not only in the status map). */
    static void failedShapeIsLogged() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nbootSampler=true\n"));
        var old = System.out;
        var buf = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(buf, true));
        try { new ZbTransform(List.of(site("(Ljava/lang/String;)V", "bootSampler"))).transform(null, ClassLoader.getSystemClassLoader(), PE, null, null, bytes(PE)); }
        finally { System.setOut(old); }
        assert buf.toString().contains("failed: method not found") && buf.toString().contains("[PZButter]") : buf;
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    /** bootDirCache must be armed before the game's loadMods entry (about 20 s in), long before PZ Butter's Main arms the other guards. */
    static void guardsArmedAtPremain() throws Exception {
        Settings.load(SelfTest.write("enabled=true\ndefaultsRev=9\nbootDirCache=true\n"));
        BootDirs.guard.on = false;
        ZbTransform.install(null);
        assert BootDirs.guard.on : "install() arms the bootDirCache guard";
        BootDirs.guard.on = false;
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    static byte[] bytes(String cls) throws Exception {
        try (var in = ClassLoader.getSystemResourceAsStream(cls + ".class")) { return in.readAllBytes(); }
    }

    static ZbTransform.Site site(String desc, String key) {
        return new ZbTransform.Site(PE.replace('/', '.'), "collectPatches", desc, key, ClassDesc.of("pzbutter.ZbHooks"), "patches");
    }

    static void prefixVerifies() throws Exception {
        var t = new ZbTransform(List.of(site(CP, "bootSampler")));   // any key that is off by default and has no side effect here
        Settings.load(SelfTest.write("enabled=true\nbootSampler=true\n"));
        byte[] orig = bytes(PE), out = t.transform(null, ClassLoader.getSystemClassLoader(), PE, null, null, orig);
        assert out != null : ZbTransform.status;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        var m = ClassFile.of().parse(out).methods().stream().filter(x -> x.methodName().equalsString("collectPatches")).findFirst().get();
        var first = m.code().get().elementList().stream().filter(e -> e instanceof InvokeInstruction).map(e -> (InvokeInstruction) e).findFirst().get();
        assert first.opcode() == java.lang.classfile.Opcode.INVOKESTATIC && first.owner().asInternalName().equals("pzbutter/ZbHooks") && first.name().equalsString("patches") : first;
        assert "on".equals(ZbTransform.status.get("PatchEngine.collectPatches")) : ZbTransform.status;
    }

    static void voidPrefixVerifies() throws Exception {
        var s = new ZbTransform.Site("me.zed_0xff.zombie_buddy.Exposer", "exposeAnnotatedClasses", "(Ljava/lang/String;)V", "bootSampler", ClassDesc.of("pzbutter.ZbHooks"), "expose");
        Settings.load(SelfTest.write("enabled=true\nbootSampler=true\n"));
        byte[] out = new ZbTransform(List.of(s)).transform(null, ClassLoader.getSystemClassLoader(), "me/zed_0xff/zombie_buddy/Exposer", null, null, bytes("me/zed_0xff/zombie_buddy/Exposer"));
        assert out != null && ClassFile.of().verify(out).isEmpty();
    }

    static void otherShapeUntouched() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nbootSampler=true\n"));
        var t = new ZbTransform(List.of(site("(Ljava/lang/String;)V", "bootSampler")));
        assert t.transform(null, ClassLoader.getSystemClassLoader(), PE, null, null, bytes(PE)) == null;
        assert "failed: method not found".equals(ZbTransform.status.get("PatchEngine.collectPatches")) : ZbTransform.status;
    }

    static void keyOffUntouched() throws Exception {
        Settings.load(SelfTest.write("enabled=true\n"));
        var t = new ZbTransform(List.of(site(CP, "bootSampler")));
        assert t.transform(null, ClassLoader.getSystemClassLoader(), PE, null, null, bytes(PE)) == null;
    }

    static void otherClassUntouched() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nbootSampler=true\n"));
        var t = new ZbTransform(List.of(site(CP, "bootSampler")));
        assert t.transform(null, ClassLoader.getSystemClassLoader(), "java/lang/String", null, null, new byte[0]) == null;
    }

    static void alternativeKeyArms() throws Exception {
        Settings.load(SelfTest.write("enabled=true\nbootSampler=true\n"));
        assert ZbTransform.armed("zbsFetchParallel|bootSampler") && !ZbTransform.armed("zbsFetchParallel");
        Settings.load(SelfTest.write("enabled=true\n"));
        assert !ZbTransform.armed("zbsFetchParallel|bootSampler");
    }
}
