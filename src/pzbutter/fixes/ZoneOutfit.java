package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import zombie.core.skinnedmodel.population.Outfit;
import zombie.core.skinnedmodel.population.OutfitManager;

/** zoneOutfitFallback: a map zone that names an outfit which no longer exists (a removed mod) gives its zombies no outfit at all. They get a random one. */
@On(Threads.Kind.ANY)
public final class ZoneOutfit {
    private ZoneOutfit() {}

    public static final Guard guard = new Guard("zoneOutfitFallback");
    static final String CLS = "zombie/characters/ZombiesZoneDefinition";

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** Public: the rewritten class calls both. */
    public static Outfit female(OutfitManager m, String name) { Outfit o = m.FindFemaleOutfit(name); return o != null ? o : random(m, true); }
    public static Outfit male(OutfitManager m, String name) { Outfit o = m.FindMaleOutfit(name); return o != null ? o : random(m, false); }

    @Guarded(value = "guard", orElse = "null", check = true)
    private static Outfit random(OutfitManager m, boolean female) { return m.GetRandomOutfit(female); }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("ZoneOutfit.rewrite: not ZombiesZoneDefinition");
        int[] hits = {0, 0};
        MethodTypeDesc t = MethodTypeDesc.ofDescriptor("(Lzombie/core/skinnedmodel/population/OutfitManager;Ljava/lang/String;)Lzombie/core/skinnedmodel/population/Outfit;");
        CodeTransform ct = (cb, e) -> {
            boolean f = e instanceof InvokeInstruction i && i.name().equalsString("FindFemaleOutfit"), male = e instanceof InvokeInstruction j && j.name().equalsString("FindMaleOutfit");
            if (!f && !male) { cb.with(e); return; }
            hits[f ? 0 : 1]++;
            cb.invokestatic(ClassDesc.of("pzbutter.ZoneOutfit"), f ? "female" : "male", t);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("pickPersistentOutfit"), ct);
        return hits[0] == 1 && hits[1] == 1 ? out : Miss.because("ZoneOutfit.rewrite: expected one lookup each, found " + hits[0] + " and " + hits[1]);
    }
}
