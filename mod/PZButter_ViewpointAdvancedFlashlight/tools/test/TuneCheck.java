import java.util.Map;
import viewpoint.render.TorchBeam;

/** Run: tools/test/run.sh (compiles Tune against Viewpoint 0.1.7 and asserts the mode numbers). Package-private Tune: same package. */
public class TuneCheck {
    public static void main(String[] a) throws Exception {
        var c = Class.forName("pzbutter.vaf.Tune");
        var mode = c.getDeclaredMethod("mode", Map.class); mode.setAccessible(true);
        var battery = c.getDeclaredMethod("battery", float.class, float.class, float.class); battery.setAccessible(true);
        var apply = c.getDeclaredMethod("apply", TorchBeam.class, Class.forName("pzbutter.vaf.Tune$Mode"), float.class); apply.setAccessible(true);
        var edgeDeg = Class.forName("pzbutter.vaf.Tune$Mode").getDeclaredMethod("edgeDeg"); edgeDeg.setAccessible(true);

        // the stock ini defaults: flood cos 0.5 -> 60 deg, spot 0.9 -> ~25.8 deg, throw 0.97 -> ~14 deg
        Object flood = mode.invoke(null, Map.of("spot.flashCos", 0.5f, "spot.flashRange", 30f, "spot.flashStrength", 1.0f, "flashHot", 0.6f));
        Object spot = mode.invoke(null, Map.of("spot.flashCos", 0.9f, "spot.flashRange", 80f, "spot.flashStrength", 3.5f, "flashHot", 0.1f));
        Object thr = mode.invoke(null, Map.of("spot.flashCos", 0.97f, "spot.flashRange", 300f, "spot.flashStrength", 5.0f, "flashHot", 0.06f));
        float f = (Float) edgeDeg.invoke(flood), s = (Float) edgeDeg.invoke(spot), t = (Float) edgeDeg.invoke(thr);
        check(Math.abs(f - 60f) < 0.1f, "flood edge " + f);
        check(Math.abs(s - 25.84f) < 0.1f, "spot edge " + s);
        check(Math.abs(t - 14.07f) < 0.1f, "throw edge " + t);

        TorchBeam b = new TorchBeam(6f, 20f, 0.1f, 0.5f, 0.08f, 0.45f, 0.15f, 0.3f, 0.13f, 2f, 2f);
        TorchBeam fb = (TorchBeam) apply.invoke(null, b, flood, 1f), tb = (TorchBeam) apply.invoke(null, b, thr, 1f);
        check(fb.reach() < b.reach() && fb.edge() > b.edge(), "flood: shorter and wider");
        check(tb.reach() > b.reach() && tb.edge() < b.edge() && tb.intensity() > b.intensity(), "throw: longer, narrower, stronger");
        check(tb.reach() <= 70f, "reach cap");
        check(fb.hot() < fb.edge() && fb.seed() == b.seed() && fb.near() == b.near(), "hot inside edge; the rest kept");
        TorchBeam dim = (TorchBeam) apply.invoke(null, b, spot, 0.5f);
        check(dim.intensity() < b.intensity() * 0.51f && dim.reach() < b.reach(), "dimmer battery: less light and reach");

        check((Float) battery.invoke(null, 1f, 0.65f, 0.5f) == 1f, "full battery");
        check(Math.abs((Float) battery.invoke(null, 0.2f, 0.65f, 0.5f) - 0.65f) < 1e-5f, "20% = dimAt20");
        check(Math.abs((Float) battery.invoke(null, 0f, 0.65f, 0.5f) - 0.5f) < 1e-5f, "empty");
        check((Float) battery.invoke(null, -1f, 0.65f, 0.5f) == 1f, "unknown battery = full");
        // C-379: a tuning field Viewpoint removed answers with a float sink that takes the stock writes (spot object or class)
        var sink = pzbutter.vaf.Patches.missing("flashCos");
        check(sink != null && sink.getType() == float.class, "sink is a float field");
        sink.setFloat(new Object(), 0.9f);
        check(sink.getFloat(null) == 0.9f, "sink takes a write aimed at a spot object");
        sink.setFloat(null, 0.5f);
        check(pzbutter.vaf.Patches.sink == 0.5f, "sink takes a static write");
        // Missing fields are remembered on first miss so subsequent calls skip reflection & NoSuchFieldException
        Object spotObj = new Object();
        check(!pzbutter.vaf.Patches.isMissingSf(spotObj, "flashCos"), "not marked missing before first miss");
        check(pzbutter.vaf.Patches.missingSf(spotObj, "flashCos") == sink, "missingSf returns sink");
        check(pzbutter.vaf.Patches.isMissingSf(spotObj, "flashCos"), "marked missing after first miss");
        check(!pzbutter.vaf.Patches.isMissingTf(String.class, "flashHot"), "static not marked missing before first miss");
        check(pzbutter.vaf.Patches.missingTf(String.class, "flashHot") == sink, "missingTf returns sink");
        check(pzbutter.vaf.Patches.isMissingTf(String.class, "flashHot"), "static marked missing after first miss");
        System.out.println("TuneCheck ok");
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
