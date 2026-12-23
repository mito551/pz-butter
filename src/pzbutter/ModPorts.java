package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

/**
 * Outdated mods compiled against 42.22 touch members 42.23 removed, and fail with NoSuchFieldError/NoSuchMethodError at that line.
 * As a mod class loads, each such use becomes a {@link GameCompat} call with the same stack effect:
 * <ul>
 *   <li>C-378 {@code getfield Prototype.filename} -> {@code GameCompat.fullName(Prototype)} (TrippingZombiesRealLimbs' Skully's bridge);</li>
 *   <li>C-380 {@code invokestatic IsoPlayer.getPlayers()ArrayList} -> {@code GameCompat.players()} (42.23 returns List: NoSuchMethodError in
 *       Viewpoint Physics Props' chair-facing seats);</li>
 *   <li>C-449 {@code IsoGridSquare.getObjects()PZArrayList} and the calls on that list -> the same calls through {@code java.util.List}
 *       (the class is gone in 42.23: IncompatibleClassChangeError in Viewpoint Living Props' Mannequins). Also
 *       {@code invokevirtual java/util/List}, left by a repackaged copy of that jar that renamed the type but kept the opcode.</li>
 * </ul>
 * A rule is active only when the running game jar lacks its member.
 */
public final class ModPorts {
    private ModPorts() {}

    static final String PROTO = "se/krka/kahlua/vm/Prototype";
    static final String PLAYER = "zombie/characters/IsoPlayer";
    private static final byte[] FILENAME = ModPremain.ascii("filename"), PROTO_ASCII = ModPremain.ascii(PROTO), GET_PLAYERS = ModPremain.ascii("getPlayers");
    static final String SQUARE = "zombie/iso/IsoGridSquare";
    static final String PZ_LIST = "zombie/util/list/PZArrayList";
    private static final byte[] PZ_LIST_ASCII = ModPremain.ascii(PZ_LIST);
    private static final byte[] LIST_ASCII = ModPremain.ascii("java/util/List");
    private static final ClassDesc LIST = ClassDesc.of("java.util.List");
    private static final ClassDesc COMPAT = ClassDesc.ofInternalName("pzbutter/GameCompat");
    private static final MethodTypeDesc FULL_NAME = MethodTypeDesc.ofDescriptor("(L" + PROTO + ";)Ljava/lang/String;");
    private static final MethodTypeDesc PLAYERS = MethodTypeDesc.ofDescriptor("()Ljava/util/ArrayList;");

    // read from the class files, not by reflection: premain must not load game classes before ZombieBuddy patches them
    static boolean fileRule = !has(PROTO, "filename", "Ljava/lang/String;", false);
    static boolean playersRule = !has(PLAYER, "getPlayers", "()Ljava/util/ArrayList;", true);   // 42.23 kept the name, returns List

    static boolean listRule = !has(SQUARE, "getObjects", "()L" + PZ_LIST + ";", true);   // 42.23 returns List

        /** True when the game's class file declares the member with this descriptor, or cannot be read (then the rule stays off). */
    static boolean has(String internal, String name, String desc, boolean method) {
        try (var in = ClassLoader.getSystemResourceAsStream(internal + ".class")) {
            if (in == null) return true;
            ClassModel m = ClassFile.of().parse(in.readAllBytes());
            return method ? m.methods().stream().anyMatch(x -> x.methodName().equalsString(name) && x.methodType().equalsString(desc))
                : m.fields().stream().anyMatch(x -> x.fieldName().equalsString(name) && x.fieldType().equalsString(desc));
        } catch (Throwable t) { return true; }
    }

    static final ModPremain.Rule RULE = new ModPremain.Rule() {
        @Override public String tag() { return "modPorts"; }
        @Override public byte[] apply(String name, byte[] bytes, ClassLoader loader) {
            if (!ModPremain.isModClass(name) || !mentions(bytes)) return null;
            byte[] out = rewrite(bytes);
            if (out != null) Log.say("modPorts: " + name + " used a member 42.23 removed: rewritten");
            return out;
        }
    };

    private static boolean mentions(byte[] b) {
        return fileRule && ModPremain.containsAscii(b, FILENAME) && ModPremain.containsAscii(b, PROTO_ASCII) || playersRule && ModPremain.containsAscii(b, GET_PLAYERS)
            || listRule && (ModPremain.containsAscii(b, PZ_LIST_ASCII) || ModPremain.containsAscii(b, LIST_ASCII) && classRefOnList(b));
    }

    /** A class-method reference (not an interface one) on java.util.List: no valid compiler emits it, and it throws when run. */
    static boolean classRefOnList(byte[] bytes) {
        for (var e : ClassFile.of().parse(bytes).constantPool())
            if (e instanceof MethodRefEntry r && r.owner().asInternalName().equals("java/util/List")) return true;
        return false;
    }

    static boolean isFileRead(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD
            && f.owner().asInternalName().equals(PROTO) && f.name().equalsString("filename") && f.type().equalsString("Ljava/lang/String;");
    }

    static boolean isPlayersCall(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC
            && i.owner().asInternalName().equals(PLAYER) && i.name().equalsString("getPlayers") && i.type().equalsString("()Ljava/util/ArrayList;");
    }

    /** A getObjects() that asks for the removed list type, or a call on that type. */
    static boolean isPzList(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL
            && (i.owner().asInternalName().equals(PZ_LIST) || i.owner().asInternalName().equals("java/util/List")
                || i.owner().asInternalName().equals(SQUARE) && i.name().equalsString("getObjects") && i.type().equalsString("()L" + PZ_LIST + ";"));
    }

    /** The class with each active rule's uses replaced, or null when it has none. */
    static byte[] rewrite(byte[] bytes) {
        ClassFile cf = ClassFile.of();
        ClassModel m = cf.parse(bytes);
        int[] sites = {0};
        CodeTransform ct = (CodeBuilder cb, CodeElement e) -> {
            if (fileRule && isFileRead(e)) { sites[0]++; cb.invokestatic(COMPAT, "fullName", FULL_NAME); }
            else if (playersRule && isPlayersCall(e)) { sites[0]++; cb.invokestatic(COMPAT, "players", PLAYERS); }
            else if (listRule && isPzList(e)) {
                sites[0]++;
                var i = (InvokeInstruction) e;
                if (i.owner().asInternalName().equals(SQUARE)) cb.invokevirtual(ClassDesc.ofInternalName(SQUARE), "getObjects", MethodTypeDesc.of(LIST));
                else cb.invokeinterface(LIST, i.name().stringValue(), i.typeSymbol());
            } else cb.with(e);
        };
        byte[] out = cf.transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(ct));
        return sites[0] > 0 ? out : null;
    }
}
