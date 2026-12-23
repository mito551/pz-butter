package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.LinkedHashMap;
import java.util.Map;

/** luaCompactTables: new Lua tables keep their contents in a {@link LuaTableMap} instead of a LinkedHashMap, which spends an object of 40 bytes on each entry. */
@On(Threads.Kind.ANY)
public final class CompactTables {
    private CompactTables() {}

    public static final Guard guard = new Guard("luaCompactTables");
    static final String CLS = "se/krka/kahlua/j2se/J2SEPlatform";

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** The store of a new table. Public: the rewritten class calls it. */
    public static Map<Object, Object> store() { return guard.on ? new LuaTableMap() : new LinkedHashMap<>(); }

    /** newTable(): "new LinkedHashMap()" becomes store(). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("CompactTables.rewrite: not J2SEPlatform");
        int[] made = {0};
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("newTable"), CodeTransform.ofStateful(() -> new CodeTransform() {
            boolean open;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof NewObjectInstruction n && n.className().asInternalName().equals("java/util/LinkedHashMap")) { open = true; return; }
                if (open && e instanceof StackInstruction s && s.opcode() == Opcode.DUP) return;
                if (open && e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/LinkedHashMap") && i.name().equalsString("<init>")) {
                    open = false;
                    made[0]++;
                    cb.invokestatic(ClassDesc.of("pzbutter.CompactTables"), "store", MethodTypeDesc.ofDescriptor("()Ljava/util/Map;"));
                    return;
                }
                cb.with(e);
            }
        }));
        return made[0] == 1 ? out : Miss.because("CompactTables.rewrite: expected 1 map, found " + made[0]);
    }
}
