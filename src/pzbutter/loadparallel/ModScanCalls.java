package pzbutter;

import java.io.File;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * modScanWalk and bootDirCache (C-420): their advice on ZomboidFileSystem.searchFolders never ran beside ZombieBuddy, which patches
 * the same method. The game's calls to searchFolders are redirected here instead; anything we do not answer goes to the game's own
 * method (ZombieBuddy's patch included). A folder holding something ZombieBuddy hides (its folder
 * hiding is on by default) is left to the game's method too, so hidden folders stay hidden.
 */
@On(Threads.Kind.ANY)
public final class ModScanCalls {
    private ModScanCalls() {}

    static final String CLS = "zombie/ZomboidFileSystem";

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("modScanCalls");   // folders answered for the game

    /** Public: the game class calls it. */
    public static void searchFolders(Object self, File dir) {
        if (answer(self, dir)) WORK.increment();
        else ((zombie.ZomboidFileSystem) self).searchFolders(dir);
    }

    static boolean answer(Object self, File dir) {
        if (!ModScanPatches.guard.on && !BootDirs.guard.on) return false;
        try {
            return ModScanPatches.searchFolders(self, dir);
        } catch (Throwable t) {
            ModScanPatches.guard.fail(t);
            return false;
        }
    }

    private static boolean isCall(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL && i.name().equalsString("searchFolders")
            && i.owner().asInternalName().equals(CLS) && i.type().equalsString("(Ljava/io/File;)V");
    }

    /** Every call outside searchFolders itself (its recursion stays stock). Null unless loadMod has such a call, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return pzbutter.Miss.because("ModScanCalls.rewrite: m == null");
        int found = 0;
        for (var mm : m.methods()) if (mm.methodName().equalsString("loadMod") && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (isCall(e)) found++;
        if (found == 0) return pzbutter.Miss.because("ModScanCalls.rewrite: found == 0");
        var hook = ClassDesc.of("pzbutter.ModScanCalls");
        var type = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ClassDesc.of("java.io.File"));
        return Rewrites.apply(m, loader, x -> !x.methodName().equalsString("searchFolders"), (cb, e) -> {
            if (isCall(e)) cb.invokestatic(hook, "searchFolders", type); else cb.with(e);
        });
    }
}
