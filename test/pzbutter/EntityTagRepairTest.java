package pzbutter;

/** entityTagRepair: which disagreement is put right how. */
public final class EntityTagRepairTest {
    private EntityTagRepairTest() {}

    public static void run() throws Exception {
        assert EntityTagRepair.fix(true, true, false) == EntityTagRepair.Fix.NONE : "tag and parts: the game's own way";
        assert EntityTagRepair.fix(true, false, false) == EntityTagRepair.Fix.REBUILD : "tag without parts";
        assert EntityTagRepair.fix(false, false, false) == EntityTagRepair.Fix.NONE : "a normal object";
        assert EntityTagRepair.fix(false, true, false) == EntityTagRepair.Fix.DROP_STORED : "parts twice";
        assert EntityTagRepair.fix(false, true, true) == EntityTagRepair.Fix.NONE : "the parts belong to another object on the tile";
    }
}
