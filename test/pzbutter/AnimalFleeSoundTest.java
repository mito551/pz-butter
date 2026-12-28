package pzbutter;

/** carFleeSoundEvery: the first sound of a car comes at once, then one in every N updates, counted for each car alone. */
final class AnimalFleeSoundTest {
    static void run() {
        int[] left = {0};
        assert AnimalFleeSound.due(left, 4) : "a car that just started frightens animals at once";
        assert pattern(left, 4, 8).equals("...x...x") : "then one in four";
        assert pattern(new int[] {0}, 1, 4).equals("xxxx") : "1 is the game's way";
        int[] was8 = {7};
        assert AnimalFleeSound.due(was8, 1) : "set back to 1: at once, not after the old wait";

        boolean on = AnimalFleeSound.guard.on; int every = AnimalFleeSound.every;
        try {
            SelfTest.load("enabled=true\ndefaultsRev=2\n");
            AnimalFleeSound.init();
            assert AnimalFleeSound.guard.on && AnimalFleeSound.every == 4 : "on by default, one in four: " + AnimalFleeSound.every;
            SelfTest.load("enabled=true\ndefaultsRev=2\ncarFleeSoundEvery=1\n");
            AnimalFleeSound.init();
            assert !AnimalFleeSound.guard.on : "1 is the game's way: nothing to do";
            AnimalFleeSound.guard.on = true; AnimalFleeSound.every = 4;
            Object a = new Object(), b = new Object();
            StringBuilder got = new StringBuilder();
            for (int i = 0; i < 5; i++) got.append(AnimalFleeSound.skip(a) ? '.' : 'a').append(AnimalFleeSound.skip(b) ? '.' : 'b');
            assert got.toString().equals("ab......ab") : "two cars do not use up each other's turns: " + got;
            AnimalFleeSound.guard.on = false;
            assert !AnimalFleeSound.skip(a) && !AnimalFleeSound.skip(a) : "off: every update";
        } finally { AnimalFleeSound.guard.on = on; AnimalFleeSound.every = every; }

        var m = java.lang.classfile.ClassFile.of().parse(FastTest.bytes("zombie/vehicles/VehicleEngine.class"));
        assert m.methods().stream().anyMatch(x -> x.methodName().equalsString("emitAnimalFleeingWorldSound") && x.methodType().equalsString("(I)V")) : "the game's method is gone";
    }

    private static String pattern(int[] left, int every, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(AnimalFleeSound.due(left, every) ? 'x' : '.');
        return s.toString();
    }
}
