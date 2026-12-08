package zombie.characters;

import se.krka.kahlua.vm.KahluaTable;
import revivalfix.fakes.FakeTable;
import zombie.iso.IsoMovingObject;

/** Fake IsoPlayer; getModData() must match the real descriptor (returns the KahluaTable interface). */
public class IsoPlayer extends IsoMovingObject {
    private final KahluaTable md;

    public IsoPlayer(KahluaTable md) { this.md = md; }

    public KahluaTable getModData() { return md; }
}
