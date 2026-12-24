package pzbutter;

import java.util.HashSet;
import java.util.Set;

/** itemIdRange: below the limit nothing changes, then the lower half is used up, and only then is it full. */
public final class ItemIdsTest {
    private ItemIdsTest() {}

    public static void run() {
        Set<Integer> used = new HashSet<>();
        short next = 0;
        int given = 0;
        while (true) {
            short id = ItemIds.pick(next, used::contains);
            if (id >= 32767) break;
            if (given < 32767) assert id == given : "stock numbers first";
            assert id != -1 && used.add((int) id) : "never twice, never -1: " + id;
            next = (short) (id + 1);
            given++;
        }
        assert given == 32767 + 32767 : "all but -1 and the limit itself: " + given;
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = ItemIds.rewrite(FastTest.bytes(ItemIds.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
        for (var m : java.lang.classfile.ClassFile.of().parse(FastTest.bytes("pzbutter/ItemIds.class")).methods())
            if (m.methodName().equalsString("<clinit>"))
                for (var e : m.code().orElseThrow())
                    assert !(e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof java.lang.constant.ClassDesc) : "starting ItemIds loads a class, and it starts inside that class's own rewrite: " + e;
    }
}
