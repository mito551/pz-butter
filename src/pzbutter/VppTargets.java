package pzbutter;

import java.lang.classfile.ClassFile;
import java.util.List;
import java.util.function.Function;

/**
 * Every method an item hooks or borrows. A missing one switches only that item off, with one line. The class files are
 * read as bytes: ZombieBuddy runs VppMain before it applies the patches, so no target class may be loaded here.
 */
public final class VppTargets {
    public record Target(AddonGate gate, String cls, String method, String desc) {}

    public static final List<Target> ALL = List.of(
        new Target(VppFollow.gate, "vpp.Render", "follow", "(Lviewpoint/render/ModelDraws;ILjava/lang/Object;)V"),
        new Target(VppZombieGuard.gate, "vpp.RealCollision", "ignoreSquare", "(Lzombie/characters/IsoGameCharacter;Lzombie/iso/IsoGridSquare;Z)Z"),
        new Target(VppStepMemo.gate, "vpp.Steps", "heightAboveFloor", "(Lzombie/characters/IsoGameCharacter;F)F"),
        new Target(VppStepMemo.gate, "vpp.Engine", "frameNo", "()I"),
        new Target(VppScanRate.gate, "vpp.Posed", "scan", "(III)V"),
        new Target(VppBake.gate, "vpp.Posed", "claim", "(Ljava/lang/Object;)Z"),
        new Target(VppBake.gate, "vpp.Posed", "take", "(Lzombie/iso/IsoGridSquare;)V"),
        new Target(VppBake.gate, "vpp.Posed", "registered", "(Lzombie/iso/IsoObject;)Z"),
        new Target(VppBake.gate, "vpp.Engine", "hidden", "(Lzombie/iso/IsoObject;)Z"),
        new Target(VppBake.gate, "vpp.Props", "kind", "(Lzombie/iso/IsoObject;)Lvpp/Props$Kind;"),
        new Target(VppBake.gate, "vpp.Rides", "kindOf", "(Lzombie/iso/sprite/IsoSprite;)I"),
        new Target(VppKindMemo.gate, "vpp.Props", "kind", "(Lzombie/iso/sprite/IsoSprite;)Lvpp/Props$Kind;"),
        new Target(VppKindMemo.gate, "vpp.Props", "kind", "(Lzombie/iso/IsoObject;)Lvpp/Props$Kind;"),
        new Target(VppKindMemo.gate, "vpp.Rides", "kindOf", "(Lzombie/iso/sprite/IsoSprite;)I"));

    /** classBytes: the bytes of a class by dotted name, or null when there is no such class. */
    public static void check(Function<String, byte[]> classBytes) {
        for (Target t : ALL) {
            if (!t.gate().on) continue;
            try {
                if (!has(classBytes.apply(t.cls()), t.method(), t.desc())) t.gate().off("missing " + t.cls() + "." + t.method() + t.desc());
            } catch (Throwable e) {
                t.gate().off("cannot read " + t.cls() + ": " + e);
            }
        }
    }

    public static boolean has(byte[] cls, String method, String desc) {
        return cls != null && ClassFile.of().parse(cls).methods().stream()
            .anyMatch(m -> m.methodName().equalsString(method) && m.methodType().equalsString(desc));
    }

    private VppTargets() {}
}
