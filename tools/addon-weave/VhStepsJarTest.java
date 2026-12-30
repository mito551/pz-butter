package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;

/** C-564 on the installed mod: one game step may hold 100 ms = 60 small steps instead of 40 ms = 24; every other instruction of advance stays. */
final class VhStepsJarTest {
    static List<String> text(byte[] c) {
        return VpSteps.code(ClassFile.of().parse(c), "advance").stream().map(i -> i instanceof ConstantInstruction k ? "const " + k.constantValue()
            : i instanceof InvokeInstruction v ? v.owner().asInternalName() + "." + v.name() + v.type() : i.opcode().name()).toList();
    }

    public static void main(String[] a) throws Throwable {
        byte[] was = VhContactsJarTest.read(VhSteps.CLS.replace('/', '.')), now = VhSteps.advance(was, VhStepsJarTest.class.getClassLoader());
        assert now != null : Miss.take("left stock");
        assert ClassFile.of().verify(now).isEmpty() : ClassFile.of().verify(now);
        List<String> x = text(was), y = text(now);
        assert x.size() == y.size() && x.size() > 500 : x.size() + " " + y.size();
        int cap = -1, count = -1;
        for (int i = 0; i < x.size(); i++) if (!x.get(i).equals(y.get(i))) {
            if (x.get(i).equals("const 0.04") && y.get(i).equals("const 0.1")) cap = i;
            else if (x.get(i).equals("const 24") && y.get(i).equals("const 60")) count = i;
            else throw new AssertionError("changed: " + x.get(i) + " -> " + y.get(i));
        }
        assert cap > 0 && count > cap && x.get(cap + 1).equals("java/lang/Math.min(DD)D") && x.get(cap + 2).equals("PUTSTATIC") : cap + " " + count;
        assert Math.abs(VhSteps.STEPS / 600.0 - VhSteps.SECONDS) < 1e-12;
        System.out.println("VhStepsJarTest ok");
    }
}
