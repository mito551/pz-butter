package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** Plan 38 T28: weatherFxAuto's switch rule, sizes, and its rewrite of the game's WeatherFxMask. */
final class WeatherFxScaleTest {
    private WeatherFxScaleTest() {}

    static long calls(byte[] b, String method, String owner, String name) {
        return ClassFile.of().parse(b).methods().stream().filter(m -> m.methodName().equalsString(method))
            .flatMap(m -> m.code().stream()).flatMap(c -> c.elementStream())
            .filter(e -> e instanceof InvokeInstruction i && i.owner().asInternalName().equals(owner) && i.name().equalsString(name)).count();
    }

    static void run() throws Exception {
        try {
            SelfTest.load("enabled=true\nweatherFxAuto=true\n");
            WeatherFxScale.init();
            assert WeatherFxScale.guard.on;
            WeatherFxScale.decide(15, 16.7);                      // 90 % GPU-bound: half at once
            assert WeatherFxScale.scale == 0.5f;
            assert WeatherFxScale.size(1919) == 960 && WeatherFxScale.size(1080) == 540 : WeatherFxScale.size(1919);
            assert WeatherFxScale.hw(960) == 1920;
            assert WeatherFxScale.scales(0) && WeatherFxScale.scales(3);
            assert !WeatherFxScale.scales(-1) : "TextureCombiner starts every character picture with player -1: never at half size";
            WeatherFxScale.decide(8, 16.7); WeatherFxScale.decide(8, 16.7);
            assert WeatherFxScale.scale == 0.5f : "two calm seconds are not enough";
            WeatherFxScale.decide(8, 16.7);
            assert WeatherFxScale.scale == 1f : "full size after three";
            assert !WeatherFxScale.scales(0);
            assert WeatherFxScale.size(1919) == 1919 && WeatherFxScale.hw(960) == 960;
            WeatherFxScale.decide(-1, 16.7);
            assert WeatherFxScale.scale == 1f : "no GPU sample: no decision";

            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream("zombie/iso/weather/fx/WeatherFxMask.class")) { in = s.readAllBytes(); }
            byte[] out = WeatherFxScale.rewrite(in, WeatherFxScaleTest.class.getClassLoader());
            assert out != null && FastTransform.verifyError(out, WeatherFxScaleTest.class.getClassLoader()) == null;
            String me = "pzbutter/WeatherFxScale";
            assert calls(out, "checkFbos", me, "size") == calls(in, "checkFbos", "zombie/core/Core", "getScreenWidth") + calls(in, "checkFbos", "zombie/core/Core", "getScreenHeight")
                : calls(out, "checkFbos", me, "size") + " vs " + calls(in, "checkFbos", "zombie/core/Core", "getScreenWidth") + "+" + calls(in, "checkFbos", "zombie/core/Core", "getScreenHeight");
            assert calls(out, "drawFxLayered", me, "hw") == 4 : calls(out, "drawFxLayered", me, "hw");
            assert calls(out, "drawFxLayered", me, "blit") == 1 && calls(out, "drawFxLayered", "zombie/core/textures/Texture", "rendershader2") == 0;
        } finally {
            SelfTest.load("enabled=true\n");
            WeatherFxScale.init();
        }
        System.out.println("[WeatherFxScaleTest] ok");
    }
}
