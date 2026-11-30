import ws.perf.*;

public class WindTest {
    public static void main(String[] a) {
        sound();
        shadow();
        System.out.println("WindTest ok");
    }

    static void sound() {
        long[] t = {0};
        WindSound.clockMs = () -> t[0];
        WindSound.forget();
        assert !WindSound.skipLayer(0, "wind", 0.5f) : "the first call runs";
        assert WindSound.skipLayer(0, "wind", 0.502f) : "same name, volume within 0.005: skipped";
        assert WindSound.skipLayer(0, "wind", 0.504f) : "still within 0.005 of the call that ran";
        assert !WindSound.skipLayer(0, "wind", 0.506f) : "moved 0.006 from the applied value: runs";
        assert !WindSound.skipLayer(0, "rain", 0.506f) : "another name runs";
        assert !WindSound.skipLayer(0, "rain", 0.001f) : "at or below the stop threshold always runs";
        assert !WindSound.skipLayer(0, "rain", 0.001f) : "and again";
        assert !WindSound.skipLayer(0, "rain", 0.5f) : "after a stop the next call runs";
        t[0] = 499;
        assert WindSound.skipLayer(0, "rain", 0.5f);
        t[0] = 501;
        assert !WindSound.skipLayer(0, "rain", 0.5f) : "after 500 ms the original runs again (isPlaying recheck)";
        assert !WindSound.skipLayer(1, "wind", 0.5f) : "slots are independent";
        assert WindSound.skipLayer(1, "wind", 0.5f);
        WindSound.forget();
        assert !WindSound.skipLayer(1, "wind", 0.5f) : "stopAll forgets";
        assert !WindSound.skipLayer(99, "wind", 0.5f) && !WindSound.skipLayer(-1, "wind", 0.5f) : "out of range runs";

        assert !WindSound.skipTree(2, "leaves", 1f, 2f, 3f, 0.4f);
        assert WindSound.skipTree(2, "leaves", 1f, 2f, 3f, 0.402f);
        assert !WindSound.skipTree(2, "leaves", 1f, 2.5f, 3f, 0.402f) : "the tree moved: runs";
        assert !WindSound.skipTree(2, "leaves", 1f, 2.5f, 3f, 0.001f) : "stop threshold runs";
        assert !WindSound.skipTree(2, null, 1f, 2.5f, 3f, 0.5f) : "a null name runs";
    }

    static void shadow() {
        assert !ShadowRate.enabled() : "held: off by default";
        assert !ShadowRate.skip(0);
        ShadowRate.forceOn();
        ShadowRate.reset();
        ShadowRate.strength = () -> 1.0;
        for (int i = 0; i < 6; i++) { assert !ShadowRate.skip(0) && !ShadowRate.skip(1) : "strong wind is stock"; }
        ShadowRate.reset();
        ShadowRate.strength = () -> 0.5;
        int run = 0;
        for (int i = 0; i < 8; i++) { if (!ShadowRate.skip(0)) run++; }
        assert run == 4 : "k=2: every second frame, got " + run;
        ShadowRate.reset();
        ShadowRate.strength = () -> 0.1;
        run = 0;
        for (int i = 0; i < 8; i++) { boolean s0 = ShadowRate.skip(0); boolean s1 = ShadowRate.skip(1); assert s0 == s1 : "layers 0 and 1 follow the same frames"; if (!s0) run++; }
        assert run == 2 : "k=4: one frame in four, got " + run;
        assert !ShadowRate.skip(2) && !ShadowRate.skip(-1) : "other layers are never touched";
    }
}
