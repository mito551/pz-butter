package pzbutter;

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
        ClassDesc self = ClassDesc.of("pzbutter.ZoneOutfit");
        MethodTypeDesc t = MethodTypeDesc.ofDescriptor("(Lzombie/core/skinnedmodel/population/OutfitManager;Ljava/lang/String;)Lzombie/core/skinnedmodel/population/Outfit;");
        return Edit.in(classFile, loader, CLS, "pickPersistentOutfit", Edit.at(1, Edit.call(null, "FindFemaleOutfit", null), (cb, _, _) -> cb.invokestatic(self, "female", t)),
            Edit.at(1, Edit.call(null, "FindMaleOutfit", null), (cb, _, _) -> cb.invokestatic(self, "male", t)));
    }
}
