package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.List;

/** ecsLookupFast's state machine field: the rewritten accessor checks the field and its owner, else asks the game and stores. */
final class StateMachineFieldTest {
    static void run() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] out = ZombieRewrites.stateMachineField(stock, l);
        check(out != null && FastTransform.verifyError(out, l) == null, "rewritten and verifies");
        List<String> got = new ArrayList<>();
        for (var m : ClassFile.of().parse(out).methods())
            if (m.methodName().equalsString("getStateMachineComponent"))
                for (var e : m.code().orElseThrow()) {
                    if (e instanceof InvokeInstruction i) got.add(i.name().stringValue());
                    if (e instanceof FieldInstruction f) got.add(f.opcode().name() + " " + f.name().stringValue());
                }
        check(got.equals(List.of("GETFIELD pzb$sm", "getECSOwnerEntity", "getECSComponent", "PUTFIELD pzb$sm")), "body: " + got);
        check(ZombieRewrites.stateMachineField(out, l) == null, "already rewritten");
        check(ZombieRewrites.stateMachineField(FastTest.bytes("zombie/characters/IsoZombie.class"), l) == null, "another class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("StateMachineFieldTest: " + what); }
}
