package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;

/**
 * Outdated mods compiled against 42.22 touch members 42.23 removed, and fail with NoSuchFieldError/NoSuchMethodError at that line.
 * As a mod class loads, each such use becomes a {@link GameCompat} call with the same stack effect:
 * <ul>
 *   <li>C-378 {@code getfield Prototype.filename} -> {@code GameCompat.fullName(Prototype)} (TrippingZombiesRealLimbs' Skully's bridge);</li>
 *   <li>C-380 {@code invokestatic IsoPlayer.getPlayers()ArrayList} -> {@code GameCompat.players()} (42.23 returns List: NoSuchMethodError in
 *       Viewpoint Physics Props' chair-facing seats).</li>
 * </ul>
 * A rule is active only when the running game jar lacks its member.
 */
public final class ModPorts implements ClassFileTransformer {
    private ModPorts() {}

    static final String PROTO = "se/krka/kahlua/vm/Prototype";
    static final String PLAYER = "zombie/characters/IsoPlayer";
    private static final byte[] FILENAME = ascii("filename"), PROTO_ASCII = ascii(PROTO), GET_PLAYERS = ascii("getPlayers");
    private static final ClassDesc COMPAT = ClassDesc.ofInternalName("pzbutter/GameCompat");
    private static final MethodTypeDesc FULL_NAME = MethodTypeDesc.ofDescriptor("(L" + PROTO + ";)Ljava/lang/String;");
    private static final MethodTypeDesc PLAYERS = MethodTypeDesc.ofDescriptor("()Ljava/util/ArrayList;");

    // read from the class files, not by reflection: premain must not load game classes before ZombieBuddy patches them
    static boolean fileRule = !has(PROTO, "filename", "Ljava/lang/String;", false);
    static boolean playersRule = !has(PLAYER, "getPlayers", "()Ljava/util/ArrayList;", true);   // 42.23 kept the name, returns List

    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }

    /** True when the game's class file declares the member with this descriptor, or cannot be read (then the rule stays off). */
    static boolean has(String internal, String name, String desc, boolean method) {
        try (var in = ClassLoader.getSystemResourceAsStream(internal + ".class")) {
            if (in == null) return true;
            ClassModel m = ClassFile.of().parse(in.readAllBytes());
            return method ? m.methods().stream().anyMatch(x -> x.methodName().equalsString(name) && x.methodType().equalsString(desc))
                : m.fields().stream().anyMatch(x -> x.fieldName().equalsString(name) && x.fieldType().equalsString(desc));
        } catch (Throwable t) { return true; }
    }

    /** Premain, before any mod jar loads. */
    static void install(Instrumentation inst) {
        if (inst == null || !Settings.enabled || !(fileRule || playersRule)) return;
        inst.addTransformer(new ModPorts(), false);
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        if (redefining != null || !GlPops.modClass(name) || !mentions(bytes)) return null;
        try {
            ClassLoader l = loader == null ? ClassLoader.getSystemClassLoader() : loader;
            byte[] out = rewrite(bytes);
            if (out == null) return null;
            String bad = FastTransform.verifyError(out, l);
            if (bad != null) { Log.say("modPorts: " + name + " does not verify, left stock: " + bad); return null; }
            Log.say("modPorts: " + name + " used a member 42.23 removed: now answered by GameCompat");
            return out;
        } catch (Throwable t) {
            Log.say("modPorts: " + name + " left stock: " + t);
            return null;
        }
    }

    private static boolean mentions(byte[] b) {
        return b != null && (fileRule && indexOf(b, FILENAME) >= 0 && indexOf(b, PROTO_ASCII) >= 0 || playersRule && indexOf(b, GET_PLAYERS) >= 0);
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0, last = hay.length - needle.length; i <= last; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    static boolean isFileRead(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD
            && f.owner().asInternalName().equals(PROTO) && f.name().equalsString("filename") && f.type().equalsString("Ljava/lang/String;");
    }

    static boolean isPlayersCall(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC
            && i.owner().asInternalName().equals(PLAYER) && i.name().equalsString("getPlayers") && i.type().equalsString("()Ljava/util/ArrayList;");
    }

    /** The class with each active rule's uses replaced, or null when it has none. */
    static byte[] rewrite(byte[] bytes) {
        ClassFile cf = ClassFile.of();
        ClassModel m = cf.parse(bytes);
        int[] sites = {0};
        CodeTransform ct = (CodeBuilder cb, CodeElement e) -> {
            if (fileRule && isFileRead(e)) { sites[0]++; cb.invokestatic(COMPAT, "fullName", FULL_NAME); }
            else if (playersRule && isPlayersCall(e)) { sites[0]++; cb.invokestatic(COMPAT, "players", PLAYERS); }
            else cb.with(e);
        };
        byte[] out = cf.transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(ct));
        return sites[0] > 0 ? out : null;
    }
}
