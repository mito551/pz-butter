package pzbutter;

import java.lang.classfile.ClassFile;

/** modScanWalk/bootDirCache call redirect: probe (loadMod's calls found, verifies, rewrites once). */
public final class ModScanCallsTest {
    static void run() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(ModScanCalls.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = ModScanCalls.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert ModScanCalls.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        var dir = new java.io.File("/mods/a");
        assert me.zed_0xff.zombie_buddy.DirHider.isEnabled() : "ZombieBuddy hides folders by default";
        assert !ModScanPatches.hidesAny(dir, java.util.List.of("/mods/a/media/x.lua")) : "plain mod";
        assert ModScanPatches.hidesAny(dir, java.util.List.of("/mods/a/media/x.lua", "/mods/a/.git/config")) : "a repository folder: the game's method";
        System.out.println("ModScanCallsTest ok");
    }
}
