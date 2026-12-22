package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;

/**
 * fastDebugLua (C-273, SPEC): with -debug the Kahlua loop tests {@code Core.debug && this == LuaManager.thread} before almost every instruction
 * and runs the debugger's per-instruction work (line tracking, local variables). This rewrite points those twelve tests of {@code luaMainloop}
 * at {@link #bp}, which is true only while a breakpoint of any kind is set. Everything else still reads {@code Core.debug} as true. Without
 * -debug both are false and nothing changes. A debugger session without a breakpoint set (pause or step with no breakpoint) is not tracked.
 * {@link #bp} is refreshed after the three methods that change the breakpoint maps ({@code LuaPatches.BpToggled} and its two siblings).
 */
public final class LuaDebugGate {
    private LuaDebugGate() {}

    /** Read by the rewritten interpreter loop. Written only by {@link #refresh}. */
    public static boolean bp;

    /** After a breakpoint map changed: true while any of the three maps holds an entry. Never throws. */
    private static final String[] BP_ALL = {"breakpointMap", "breakpointDataMap", "breakpointReadDataMap"};

    public static void refresh(Object thread) {
        try { bp = !KahluaRuntime.mapsEmpty(thread, BP_ALL); }
        catch (Throwable t) { bp = true; }   // unsure: let the debugger run as stock
    }

    static final int SITES = 12;

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("se/krka/kahlua/vm/KahluaThread")) return pzbutter.Miss.because("LuaDebugGate.rewrite: !m.thisClass().asInternalName().equals(\"se/krka/kahlua/vm/KahluaThread\")");
        int[] sites = new int[1];
        CodeTransform ct = new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC && f.owner().asInternalName().equals("zombie/core/Core")
                    && f.name().equalsString("debug")) {
                    sites[0]++;
                    cb.getstatic(ClassDesc.of("pzbutter.LuaDebugGate"), "bp", ConstantDescs.CD_boolean);
                    return;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("luaMainloop") && mm.methodType().equalsString("()V"), ct));
        return sites[0] == SITES ? out : null;   // another game version: leave the loop alone
    }
}
