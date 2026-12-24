package pzbutter;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** VpIrisExprFast against Viewpoint's own evaluator: written formulas and grown ones, over twenty frames. */
public final class VpIrisExprFastTest {
    private static final String[] FORMULAS = {"1", "1.5f + 2 * 3 - 4 / 5 % 3", "-(2 - 3) * -a", "!a", "a > 0.5 ? b : -b", "a < b && b < 3 || a == b", "v.x + v.y * v.b - v.q", "m.1.2 + m.3.3", "v == vec3(1, 2, 3)", "v != v", "v <= v + 1",
        "vec3(1)", "vec4(v, 5)", "vec2(v)", "vec4()", "vec3(a, b, 0) * 2 + v", "1 / 0", "v % 0", "if(a, 1, b, 2, 3)", "if(0, 1)", "if(a > 0.5, v, 2)", "smooth(a, 2, 4)", "smooth(1, a, 2, 4)", "smooth(a)", "smooth(a, 3) + smooth(b, 0.5, 9)",
        "smooth(a, 0)", "true + false + pi", "sin(a) + cos(v) * tan(0.3)", "clamp(v, 1.5, 2.5)", "mix(v, 0, a)", "min(v, 2, a)", "max(a, v)", "pow(v, 2)", "abs(-v)", "fract(1.75) + frac(a)", "smoothstep(0, 1, a)", "step(0.5, a)", "length(v) + dot(v, v)",
        "normalize(v)", "between(a, 0, 1)", "equals(a, b)", "equals(a, b, 5)", "in(2, 1, 2, 3)", "not(a)", "atan2(a, b) + asin(0.3) + acos(0.2) + atan(a)", "mod(-3.5, 2) + fmod(a, 0)", "torad(90) + todeg(1)", "exp(a) + exp2(b) + log(3) + log2(8)",
        "round(2.5) + sign(-3) + signum(a) + sqrt(a) + floor(-a) + ceil(a)", "SIN(a)", "missing + 1", "( a )", "+a", "a>=b", "a-b", "1e-2*a", "2.x", "BIOME_PLAINS + 1", "a ? b ? 1 : 2 : 3", "0 && smooth(a, 1) > 0", "rainStrength * 0.7 + smooth(rainStrength, 10, 20)"};
    private static final String[] VALUES = {"a", "b", "v", "m", "missing", "0.5", "2", "7e-1", "pi", "true"};
    private static final String[] CALLS = {"sin", "abs", "floor", "sqrt", "fract", "not", "length", "normalize", "smooth"}, PAIRS = {"min", "max", "pow", "mod", "step", "dot", "vec4", "smooth", "equals"}, THREES = {"clamp", "mix", "if", "smooth", "between", "vec3"};

    private static String grown(Random r, int depth) {
        if (depth == 0 || r.nextInt(5) == 0) return VALUES[r.nextInt(VALUES.length)];
        String x = grown(r, depth - 1), y = grown(r, depth - 1), z = grown(r, depth - 1);
        return switch (r.nextInt(9)) {
            case 0 -> CALLS[r.nextInt(CALLS.length)] + "(" + x + ")";
            case 1 -> PAIRS[r.nextInt(PAIRS.length)] + "(" + x + ", " + y + ")";
            case 2 -> THREES[r.nextInt(THREES.length)] + "(" + x + "," + y + " , " + z + ")";
            case 3 -> "(" + x + " ? " + y + " : " + z + ")";
            case 4 -> "(" + x + ")." + "xyzwrgba".charAt(r.nextInt(8));
            case 5 -> (r.nextBoolean() ? "-" : "!") + "(" + x + ")";
            default -> { String[] o = {"+", "-", "*", "/", "%", "<", ">", "<=", ">=", "==", "!=", "&&", "||"}; yield (r.nextBoolean() ? "(" + x + ")" : x) + " " + o[r.nextInt(o.length)] + " " + y; }
        };
    }

    public static void run() throws Exception {
        assert !VpIrisExprFast.gate.on : "held without its property";
        assert !VpIrisExprFast.known(VpIrisExprFast.read("hsv(1, 2, 3)", n -> null)) && !VpIrisExprFast.known(VpIrisExprFast.read("1 +", n -> null)) && !VpIrisExprFast.known(VpIrisExprFast.read("1 $", n -> null)) : "unknown: Viewpoint's own";
        if (VpJar.missing("VpIrisExprFastTest")) return;
        var thread = Thread.currentThread();
        var was = thread.getContextClassLoader();
        try (var l = new VpJar.Loader()) {
            thread.setContextClassLoader(l);
            VpIrisExprFast.gate.on = true;
            sameAsTheModsOwn(l);
        } finally { VpIrisExprFast.gate.on = false; thread.setContextClassLoader(was); }
        System.out.println("VpIrisExprFastTest ok");
    }

    static void sameAsTheModsOwn(VpJar.Loader l) throws Exception {
        String p = "viewpoint/iris/UniformExpression";
        Class<?> formula = l.load(p), names = l.load(p + "$Names"), state = l.load(p + "$State");
        Map<String, double[]> now = new HashMap<>();
        Object ask = java.lang.reflect.Proxy.newProxyInstance(l, new Class<?>[] {names}, (o, m, a) -> m.getName().equals("value") ? now.get(a[0]) : null);
        var parse = formula.getMethod("parse", String.class, String.class);
        var evaluate = formula.getMethod("evaluate", names, state);
        var frame = state.getMethod("frame", double.class);
        var r = new Random(11);
        var all = new java.util.ArrayList<>(Arrays.asList(FORMULAS));
        for (int i = 0; i < 4000; i++) all.add(grown(r, 1 + r.nextInt(4)));
        int compared = 0, left = 0;
        for (String f : all) {
            Object stock;
            try { stock = parse.invoke(null, f, "x" + compared); }
            catch (java.lang.reflect.InvocationTargetException e) { left++; continue; }   // no formula to the mod either
            Object s1 = state.getConstructor().newInstance(), s2 = state.getConstructor().newInstance();
            for (int k = 0; k < 20; k++) {
                now.put("a", new double[] {k == 3 ? 0 : r.nextDouble()}); now.put("b", new double[] {r.nextInt(3)}); now.put("v", new double[] {1, 2, r.nextInt(2) + 2.5}); now.put("rainStrength", new double[] {k / 20.0});
                double[] m = new double[16]; for (int i = 0; i < 16; i++) m[i] = r.nextGaussian(); now.put("m", m);
                double seconds = r.nextDouble() * 0.1;
                frame.invoke(s1, seconds); frame.invoke(s2, seconds);
                double[] want;
                try { want = (double[]) evaluate.invoke(stock, ask, s1); }
                catch (java.lang.reflect.InvocationTargetException e) { left++; break; }   // it fails there too
                double[] got = VpIrisExprFast.evaluate(stock, ask, s2);
                assert VpIrisExprFast.gate.on;
                if (got == null) { left++; assert !f.equals(FORMULAS[0]); break; }
                assert Arrays.equals(want, got) : f + ", frame " + k + ": " + Arrays.toString(got) + " not " + Arrays.toString(want);
                compared++;
            }
        }
        assert compared > 60_000 && left < 400 : compared + " compared, " + left + " left to the mod";
        // no new arrays once each step has its own
        Object long1 = parse.invoke(null, "a * 2 + b * 3 - (a + b) / 2 + a * a * a - b % 2 + (a > b ? a : b) + sin(a) * cos(b) + clamp(a, 0, 1) + smooth(a, 2, 4)", "alloc"), s = state.getConstructor().newInstance();
        for (int i = 0; i < 20_000; i++) VpIrisExprFast.evaluate(long1, ask, s);
        var threads = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 1000; i++) VpIrisExprFast.evaluate(long1, ask, s);
        long bytes = threads.getCurrentThreadAllocatedBytes() - before;
        System.out.println("VpIrisExprFastTest: " + compared + " results equal, " + left + " formulas left to the mod, " + bytes / 1000 + " bytes a formula (the test's own proxy)");
    }
}
