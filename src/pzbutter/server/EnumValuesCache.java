package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.ConcurrentHashMap;

/**
 * enumValuesCache (audit N-16 a, c): the server clones an enum's values() array for every connection every tick
 * (AntiCheat.update) and for every pair of players when it sends world map positions (GameServer.shouldSendWorldMapPlayerPosition).
 * The two call sites get one shared array per enum; both only read it.
 */
@On(Threads.Kind.ANY)
public final class EnumValuesCache {
    private EnumValuesCache() {}

    static final String ANTI = "zombie/network/anticheats/AntiCheat", SERVER = "zombie/network/GameServer";
    private static final ClassValue<Object[]> CACHE = new ClassValue<>() {
        @Override protected Object[] computeValue(Class<?> type) { return type.getEnumConstants(); }
    };
    private static volatile Class<?> lastType;
    private static volatile Object[] lastVals;
    /** GameServer is rewritten on the raw key (Rewrites.R.enabled), so the side, forced-off and group switches are honoured here. */
    public static final Guard guard = Guard.auto("enumValuesCache");

    /** Public: the rewritten classes call it and cast to their own enum array. Guard off: a fresh copy, as values() gives. */
    public static Object[] of(Class<?> type) {
        if (!guard.on) return type.getEnumConstants();
        if (type == lastType) {
            Object[] v = lastVals;
            if (v != null) return v;
        }
        Object[] v = CACHE.get(type);
        lastVals = v;
        lastType = type;
        return v;
    }

    private static boolean isValues(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("values") && i.type().stringValue().startsWith("()[L")
            && i.type().stringValue().equals("()[L" + i.owner().asInternalName() + ";");
    }

    private static String method(String cls) { return cls.equals(ANTI) ? "update" : "shouldSendWorldMapPlayerPosition"; }

    /** Null unless the class's one method holds a values() call, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null) return pzbutter.Miss.because("EnumValuesCache.rewrite: m == null");
        int found = 0;
        for (var mm : m.methods()) if (mm.methodName().equalsString(method(cls)) && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (isValues(e)) found++;
        if (found == 0) return pzbutter.Miss.because("EnumValuesCache.rewrite: found == 0");
        ClassDesc me = ClassDesc.of("pzbutter.EnumValuesCache");
        MethodTypeDesc of = MethodTypeDesc.of(ConstantDescs.CD_Object.arrayType(), ConstantDescs.CD_Class);
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString(method(cls)), new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (isValues(e)) {
                    InvokeInstruction i = (InvokeInstruction) e;
                    ClassDesc owner = i.owner().asSymbol();
                    cb.ldc(owner).invokestatic(me, "of", of).checkcast(owner.arrayType());
                } else cb.with(e);
            }
        });
    }
}
