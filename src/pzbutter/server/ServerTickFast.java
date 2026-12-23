package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/**
 * serverTickFast + metaEntitySaveSec (audit N-04, N-05), both on ServerMap.
 * <p>serverTickFast: {@code releventNow.contains(cell)} (an ArrayList of every cell near a player, asked for each cell the server
 * updates) walks the list; it answers from a remembered index instead, exactly (see {@link ZombieParseFast.Hints}). The tick's
 * objectList questions in GameServer are on a HashSet in 42.23 and already O(1), so they are left alone.
 * <p>metaEntitySaveSec: every chunk the save thread writes asks for a save of entity_data.bin on the game thread, at most once a
 * second. The limiter's period becomes metaEntitySaveSec seconds (0 is stock, 1000 ms); the explicit saves (world save, shutdown) do not use
 * the limiter and still run at once.
 */
@On(Threads.Kind.ANY)
public final class ServerTickFast {
    private ServerTickFast() {}

    public static final Guard guard = new Guard("serverTickFast");
    static final String MAP = "zombie/network/ServerMap";
    private static final ZombieParseFast.Hints CELLS = new ZombieParseFast.Hints(guard, Work.counter("serverTickFast"));

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExit.join("serverTickFast", CELLS::clear); }

    /** {@code releventNow.contains(cell)}. Public: the rewritten class calls it. */
    public static boolean hasCell(ArrayList<?> list, Object cell) { return CELLS.has(list, cell); }

    private static final LongAdder META = Work.counter("metaEntitySaveSec");

    /** The period of ServerMap's entity-data save limiter, in ms. Public: the rewritten constructor calls it. */
    public static long metaMs() {
        try { int s = Settings.num("metaEntitySaveSec"); if (s > 0) META.increment(); return s > 0 ? s * 1000L : 1000L; } catch (Throwable t) { return 1000L; }
    }

    /** ServerMap has exactly two ArrayList.contains calls (both on releventNow). */
    static byte[] rewriteContains(byte[] bytes, ClassLoader loader) {
        return Rewrites.swap(MAP, null, "java/util/ArrayList.contains(Ljava/lang/Object;)Z", 2, "pzbutter.ServerTickFast", "hasCell").apply(bytes, loader);
    }

    private static boolean isLimit(CodeElement e) { return e instanceof ConstantInstruction.LoadConstantInstruction c && c.constantValue() instanceof Long l && l == 1000L; }
    private static boolean isSaveField(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("metaEntitySaveFrequency");
    }

    /** Null unless a constructor holds {@code ldc2_w 1000; invokespecial UpdateLimit.<init>; putfield metaEntitySaveFrequency}, once. */
    static byte[] rewriteSave(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, MAP);
        if (m == null) return pzbutter.Miss.because("ServerTickFast.rewriteSave: m == null");
        int at = -1, ctors = 0;   // at: index of the constant in the constructor's element list
        for (var mm : m.methods()) if (mm.methodName().equalsString("<init>")) ctors++;
        if (ctors != 1) return pzbutter.Miss.because("ServerTickFast.rewriteSave: ctors != 1");   // the counted index is only valid for one constructor
        for (var mm : m.methods()) {
            if (!mm.methodName().equalsString("<init>") || mm.code().isEmpty()) continue;
            List<CodeElement> els = mm.code().get().elementList();
            for (int i = 0; i + 2 < els.size(); i++)
                if (isLimit(els.get(i)) && els.get(i + 1) instanceof InvokeInstruction n && n.name().equalsString("<init>") && n.owner().asInternalName().equals("zombie/core/utils/UpdateLimit")
                    && isSaveField(els.get(i + 2))) { if (at >= 0) return null; at = i; }
        }
        if (at < 0) return pzbutter.Miss.because("ServerTickFast.rewriteSave: at < 0");
        final int target = at;
        ClassDesc me = ClassDesc.of("pzbutter.ServerTickFast");
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("<init>"), new CodeTransform() {
            int n;
            @Override public void atStart(CodeBuilder cb) { n = 0; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (n++ == target) cb.invokestatic(me, "metaMs", MethodTypeDesc.of(ConstantDescs.CD_long));
                else cb.with(e);
            }
        });
    }
}
