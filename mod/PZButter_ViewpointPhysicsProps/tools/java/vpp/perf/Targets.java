package vpp.perf;

import java.lang.classfile.ClassFile;
import java.util.List;
import java.util.function.Function;

/**
 * Every method an item hooks or borrows. A missing one switches only that item off, with one line. The class files are
 * read as bytes: ZombieBuddy runs Main before it applies the patches, so no target class may be loaded here.
 */
public final class Targets {
    public record Target(Gate gate, String cls, String method, String desc) {}

    public static final List<Target> ALL = List.of(
        new Target(Follow.gate, "vpp.Render", "follow", "(Lviewpoint/render/ModelDraws;ILjava/lang/Object;)V"),
        new Target(ZombieGuard.gate, "vpp.RealCollision", "ignoreSquare", "(Lzombie/characters/IsoGameCharacter;Lzombie/iso/IsoGridSquare;Z)Z"),
        new Target(StepMemo.gate, "vpp.Steps", "heightAboveFloor", "(Lzombie/characters/IsoGameCharacter;F)F"),
        new Target(StepMemo.gate, "vpp.Engine", "frameNo", "()I"),
        new Target(ScanRate.gate, "vpp.Posed", "scan", "(III)V"),
        new Target(Bake.gate, "vpp.Posed", "claim", "(Ljava/lang/Object;)Z"),
        new Target(Bake.gate, "vpp.Posed", "take", "(Lzombie/iso/IsoGridSquare;)V"),
        new Target(Bake.gate, "vpp.Posed", "registered", "(Lzombie/iso/IsoObject;)Z"),
        new Target(Bake.gate, "vpp.Engine", "hidden", "(Lzombie/iso/IsoObject;)Z"),
        new Target(Bake.gate, "vpp.Props", "kind", "(Lzombie/iso/IsoObject;)Lvpp/Props$Kind;"),
        new Target(Bake.gate, "vpp.Rides", "kindOf", "(Lzombie/iso/sprite/IsoSprite;)I"));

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

    private Targets() {}
}
