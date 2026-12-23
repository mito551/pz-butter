package pzbutter;

import zombie.core.properties.PropertyContainer;
import zombie.iso.SpriteDetails.IsoFlagType;

/** plantRemovalFast: only a plant that no collision, path or sight rule reads is taken the short way; the game's one call is replaced. */
public final class PlantRemovalTest {
    private PlantRemovalTest() {}

    public static void run() throws Exception {
        assert PlantRemoval.harmless(with(IsoFlagType.vegitation, IsoFlagType.canBeCut)) : "a bush";
        assert PlantRemoval.harmless(with()) && PlantRemoval.harmless((PropertyContainer) null) : "no properties";
        for (IsoFlagType f : new IsoFlagType[] {IsoFlagType.solid, IsoFlagType.solidtrans, IsoFlagType.solidfloor, IsoFlagType.transparentFloor, IsoFlagType.trans, IsoFlagType.water,
                IsoFlagType.collideN, IsoFlagType.collideW, IsoFlagType.HoppableN, IsoFlagType.HoppableW, IsoFlagType.windowN, IsoFlagType.WindowW, IsoFlagType.noStart,
                IsoFlagType.blocksight, IsoFlagType.doorN, IsoFlagType.transparentW, IsoFlagType.canPathN})
            assert !PlantRemoval.harmless(with(IsoFlagType.vegitation, f)) : f + " takes the game's way";
        byte[] stock = PlantRemovalTest.class.getClassLoader().getResourceAsStream(PlantRemoval.CLS + ".class").readAllBytes();
        byte[] out = PlantRemoval.rewrite(stock, PlantRemovalTest.class.getClassLoader());
        assert out != null : "the call is there once";
        int[] n = new int[2];
        for (var m : java.lang.classfile.ClassFile.of().parse(out).methods()) if (m.methodName().equalsString("RemoveTileObject") && m.code().isPresent())
            for (var e : m.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) {
                if (i.name().equalsString("RecalcAllWithNeighbours")) n[0]++;
                if (i.owner().asInternalName().equals("pzbutter/PlantRemoval")) n[1]++;
            }
        assert n[0] == 0 && n[1] == 1 : n[0] + " " + n[1];
        assert PlantRemoval.rewrite(out, PlantRemovalTest.class.getClassLoader()) == null : "not twice";
    }

    private static PropertyContainer with(IsoFlagType... flags) {
        PropertyContainer p = new PropertyContainer();
        for (IsoFlagType f : flags) p.set(f);
        return p;
    }
}
