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
    public static void init() { guard.arm(); WorldExitCleanup.register(CELLS::clear); }

    /** {@code releventNow.contains(cell)}. Public: the rewritten class calls it. */
    public static boolean hasCell(ArrayList<?> list, Object cell) { return CELLS.has(list, cell); }

    private static final LongAdder META = Work.counter("metaEntitySaveSec");

    /** The period of ServerMap's entity-data save limiter, in ms. Public: the rewritten constructor calls it. */
    public static long metaMs() {
        try { int s = Settings.num("metaEntitySaveSec"); if (s > 0) META.increment(); return s > 0 ? s * 1000L : 1000L; } catch (Throwable t) { return 1000L; }
    }

    private static boolean isContains(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/ArrayList") && i.name().equalsString("contains")
            && i.type().equalsString("(Ljava/lang/Object;)Z");
    }

    /** Null unless ServerMap has exactly two ArrayList.contains calls (both on releventNow), or when already rewritten. */
    static byte[] rewriteContains(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, MAP);
        if (m == null || Rewrites.count(m, ServerTickFast::isContains) != 2) return null;
        ClassDesc me = ClassDesc.of("pzbutter.ServerTickFast");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.util.ArrayList"), ConstantDescs.CD_Object);
        return Rewrites.apply(m, loader, null, (cb, e) -> { if (isContains(e)) cb.invokestatic(me, "hasCell", t); else cb.with(e); });
    }

    private static boolean isLimit(CodeElement e) { return e instanceof ConstantInstruction.LoadConstantInstruction c && c.constantValue() instanceof Long l && l == 1000L; }
    private static boolean isSaveField(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("metaEntitySaveFrequency");
    }

    /** Null unless a constructor holds {@code ldc2_w 1000; invokespecial UpdateLimit.<init>; putfield metaEntitySaveFrequency}, once. */
    static byte[] rewriteSave(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, MAP);
        if (m == null) return null;
        int at = -1, ctors = 0;   // at: index of the constant in the constructor's element list
        for (var mm : m.methods()) if (mm.methodName().equalsString("<init>")) ctors++;
        if (ctors != 1) return null;   // the counted index is only valid for one constructor
        for (var mm : m.methods()) {
            if (!mm.methodName().equalsString("<init>") || mm.code().isEmpty()) continue;
            List<CodeElement> els = mm.code().get().elementList();
            for (int i = 0; i + 2 < els.size(); i++)
                if (isLimit(els.get(i)) && els.get(i + 1) instanceof InvokeInstruction n && n.name().equalsString("<init>") && n.owner().asInternalName().equals("zombie/core/utils/UpdateLimit")
                    && isSaveField(els.get(i + 2))) { if (at >= 0) return null; at = i; }
        }
        if (at < 0) return null;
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
