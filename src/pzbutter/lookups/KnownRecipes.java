package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/**
 * knownRecipesIndex: IsoGameCharacter.isRecipeKnown searches the plain list of known recipes up to three times for every recipe the
 * crafting window tests. The character gets the list with a name index instead; order and content are the same.
 */
@On(Threads.Kind.ANY)
public final class KnownRecipes {
    private KnownRecipes() {}

    public static final Guard guard = new Guard("knownRecipesIndex");
    static final String CLS = "zombie/characters/IsoGameCharacter";

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** The character's empty list, on its way into the field. Public: the rewritten class calls it. */
    public static List<String> wrap(List<String> l) {
        if (!guard.on || l == null) return l;
        KahluaRuntime.IndexList<String> x = new KahluaRuntime.IndexList<>();
        x.addAll(l);
        return x;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("KnownRecipes.rewrite: not IsoGameCharacter");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("knownRecipes")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.KnownRecipes"), "wrap", MethodTypeDesc.ofDescriptor("(Ljava/util/List;)Ljava/util/List;"));
            }
            cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("<init>"), ct);
        return hits[0] == 1 ? out : Miss.because("KnownRecipes.rewrite: expected 1 write of knownRecipes, found " + hits[0]);
    }
}
