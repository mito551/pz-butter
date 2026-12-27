package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoubleUnaryOperator;

/**
 * A shader pack may define uniforms by formulas ("smooth(rainStrength, 2, 4) * 0.5"), and Viewpoint works them out every frame with a new array for each
 * number on the way. Here each formula is read once more into steps that each keep their own array. Render thread only: a result is good until the
 * same formula is worked out again, which is how Viewpoint uses it. A formula this reader does not know stays with Viewpoint's.
 * Held (off): {@code -Dpzbutter.vp.irisExprFast=true} or {@code overrides=+vp.irisExprFast}.
 */
public final class VpIrisExprFast {
    private VpIrisExprFast() {}

    public static final AddonGate gate = AddonGate.held(Addons.VP, "irisExprFast");

    /** What a frame gives the formulas. */
    static final class Frame {
        Object names, state;
        double seconds;
    }

    /** One step. Its array is written anew each time and read by the step around it. */
    abstract static class Step {
        private double[] out = {0};
        final double[] room(int n) { return out.length == n ? out : (out = new double[n]); }
        final double[] one(double v) { double[] o = room(1); o[0] = v; return o; }
        abstract double[] get(Frame f);
    }

    private static final Step NONE = new Step() { @Override double[] get(Frame f) { throw new AssertionError(); } };
    private static final Map<Object, Step> steps = new WeakHashMap<>();
    private static Object lastExpr;
    private static Step lastStep;
    private static final Frame frame = new Frame();
    static { WorldExit.join("modViewpoint", () -> { steps.clear(); lastExpr = null; lastStep = null; }).holds(steps::size); }

    /** Viewpoint's members; constants for the JIT. */
    private static final class Bound {
        static final VarHandle TEXT, SECONDS;
        static final MethodHandle CONSTANT, VALUE;
        static {
            try {
                String p = "viewpoint.iris.";
                Class<?> formula = AddonGate.cls(p + "UniformExpression"), names = AddonGate.cls(p + "UniformExpression$Names"), biomes = AddonGate.cls(p + "Biomes");
                TEXT = AddonGate.field(formula, "text", String.class);
                SECONDS = AddonGate.field(AddonGate.cls(p + "UniformExpression$State"), "frameSeconds", double.class);
                CONSTANT = MethodHandles.privateLookupIn(biomes, MethodHandles.lookup()).findStatic(biomes, "constant", MethodType.methodType(Double.class, String.class));
                VALUE = MethodHandles.privateLookupIn(names, MethodHandles.lookup()).findVirtual(names, "value", MethodType.methodType(double[].class, String.class))
                    .asType(MethodType.methodType(double[].class, Object.class, String.class));
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
    }

    public static void bind() { java.util.Objects.requireNonNull(Bound.VALUE); }

    private static double[] value(Object names, String name) {
        try { return (double[]) Bound.VALUE.invokeExact(names, name); }
        catch (Throwable t) { throw t instanceof RuntimeException e ? e : new IllegalStateException(t); }
    }

    private static Double constant(String name) {
        try { return (Double) Bound.CONSTANT.invokeExact(name); }
        catch (Throwable t) { throw new IllegalStateException(t); }
    }

    /** UniformExpression.evaluate(names, state); null: Viewpoint's own does it. */
    public static double[] evaluate(Object expression, Object names, Object state) {
        if (!gate.on) return null;
        try {
            Step s;
            if (expression == lastExpr) {
                s = lastStep;
            } else {
                s = steps.get(expression);
                if (s == null) steps.put(expression, s = read((String) Bound.TEXT.get(expression), VpIrisExprFast::constant));
                lastExpr = expression;
                lastStep = s;
            }
            if (s == NONE) return null;
            frame.names = names; frame.state = state; frame.seconds = (double) Bound.SECONDS.get(state);
            try { return s.get(frame); } finally { frame.names = frame.state = null; }
        } catch (Throwable t) { gate.fail(t); return null; }
    }

    static Step read(String formula, java.util.function.Function<String, Double> constants) {
        try { return new Reader(formula, constants).whole(); }
        catch (RuntimeException e) { return NONE; }   // Viewpoint read it, this reader cannot: its own steps stay in use
    }

    static boolean known(Step s) { return s != NONE; }

    private static double at(double[] a, int i) { return a[Math.min(i, a.length - 1)]; }

    private static Step fixed(double v) { double[] a = {v}; return new Step() { @Override double[] get(Frame f) { return a; } }; }

    private static Step each(Step x, DoubleUnaryOperator op) {
        return new Step() {
            @Override double[] get(Frame f) {
                double[] a = x.get(f);
                if (a.length == 1) return one(op.applyAsDouble(a[0]));
                double[] o = room(a.length);
                for (int i = 0; i < a.length; i++) o[i] = op.applyAsDouble(a[i]);
                return o;
            }
        };
    }

    private static Step each(Step x, Step y, DoubleBinaryOperator op) {
        return new Step() {
            @Override double[] get(Frame f) {
                double[] a = x.get(f), b = y.get(f);
                if (a.length == 1 && b.length == 1) return one(op.applyAsDouble(a[0], b[0]));
                int n = Math.max(a.length, b.length);
                double[] o = room(n);
                for (int i = 0; i < n; i++) o[i] = op.applyAsDouble(at(a, i), at(b, i));
                return o;
            }
        };
    }

    private interface Three { double of(double a, double b, double c); }

    private static Step each(Step x, Step y, Step z, Three op) {
        return new Step() {
            @Override double[] get(Frame f) {
                double[] a = x.get(f), b = y.get(f), c = z.get(f);
                if (a.length == 1 && b.length == 1 && c.length == 1) return one(op.of(a[0], b[0], c[0]));
                int n = Math.max(a.length, Math.max(b.length, c.length));
                double[] o = room(n);
                for (int i = 0; i < n; i++) o[i] = op.of(at(a, i), at(b, i), at(c, i));
                return o;
            }
        };
    }

    /** A comparison is one number: true when it holds for every part. */
    private static Step all(Step x) {
        return new Step() { @Override double[] get(Frame f) { double[] a = x.get(f); double r = a.length > 1 ? 1 : a[0]; for (int i = 0; a.length > 1 && i < a.length; i++) if (a[i] == 0) r = 0; return one(r); } };
    }

    private static double truth(boolean b) { return b ? 1 : 0; }

    /** The formula once more. Levels from loose to tight: ? :, ||, &&, == !=, <= >= < >, + -, * / %, then ! - +, then .x and .0.1. */
    private static final class Reader {
        final String s;
        final java.util.function.Function<String, Double> constants;
        int at;

        Reader(String s, java.util.function.Function<String, Double> constants) { this.s = s; this.constants = constants; }

        private static final String[][] LEVELS = {{"||"}, {"&&"}, {"==", "!="}, {"<=", ">=", "<", ">"}, {"+", "-"}, {"*", "/", "%"}};

        Step whole() { Step r = choice(); space(); if (at < s.length()) throw new IllegalArgumentException(s.substring(at)); return r; }

        private void space() { while (at < s.length() && Character.isWhitespace(s.charAt(at))) at++; }
        private boolean next(char c) { return at < s.length() && s.charAt(at) == c; }
        private boolean take(char c) { if (!next(c)) return false; at++; return true; }
        private void need(char c) { if (!take(c)) throw new IllegalArgumentException("expected " + c); }

        private Step choice() {
            Step q = level(0);
            space();
            if (!take('?')) return q;
            Step yes = choice();
            space();
            need(':');
            Step no = choice();
            return new Step() { @Override double[] get(Frame f) { return q.get(f)[0] != 0 ? yes.get(f) : no.get(f); } };
        }

        private Step level(int l) {
            if (l == LEVELS.length) return sign();
            Step left = level(l + 1);
            for (;;) {
                space();
                String op = null;
                for (String o : LEVELS[l]) if (op == null && s.startsWith(o, at)) op = o;
                if (op == null) return left;
                at += op.length();
                left = joined(op, left, level(l + 1));
            }
        }

        private static Step joined(String op, Step x, Step y) {
            return switch (op) {
                case "||" -> new Step() { @Override double[] get(Frame f) { double a = x.get(f)[0], b = y.get(f)[0]; return one(truth(a != 0 || b != 0)); } };   // both sides run: smooth() moves on in either
                case "&&" -> new Step() { @Override double[] get(Frame f) { double a = x.get(f)[0], b = y.get(f)[0]; return one(truth(a != 0 && b != 0)); } };
                case "==" -> all(each(x, y, (a, b) -> truth(a == b)));
                case "!=" -> all(each(x, y, (a, b) -> truth(a != b)));
                case "<=" -> all(each(x, y, (a, b) -> truth(a <= b)));
                case ">=" -> all(each(x, y, (a, b) -> truth(a >= b)));
                case "<" -> all(each(x, y, (a, b) -> truth(a < b)));
                case ">" -> all(each(x, y, (a, b) -> truth(a > b)));
                case "+" -> new Step() { @Override double[] get(Frame f) { double[] a = x.get(f), b = y.get(f); if (a.length == 1 && b.length == 1) return one(a[0] + b[0]); int n = Math.max(a.length, b.length); double[] o = room(n); for (int i = 0; i < n; i++) o[i] = at(a, i) + at(b, i); return o; } };
                case "-" -> new Step() { @Override double[] get(Frame f) { double[] a = x.get(f), b = y.get(f); if (a.length == 1 && b.length == 1) return one(a[0] - b[0]); int n = Math.max(a.length, b.length); double[] o = room(n); for (int i = 0; i < n; i++) o[i] = at(a, i) - at(b, i); return o; } };
                case "*" -> new Step() { @Override double[] get(Frame f) { double[] a = x.get(f), b = y.get(f); if (a.length == 1 && b.length == 1) return one(a[0] * b[0]); int n = Math.max(a.length, b.length); double[] o = room(n); for (int i = 0; i < n; i++) o[i] = at(a, i) * at(b, i); return o; } };
                case "/" -> new Step() { @Override double[] get(Frame f) { double[] a = x.get(f), b = y.get(f); if (a.length == 1 && b.length == 1) return one(b[0] == 0 ? 0 : a[0] / b[0]); int n = Math.max(a.length, b.length); double[] o = room(n); for (int i = 0; i < n; i++) { double bv = at(b, i); o[i] = bv == 0 ? 0 : at(a, i) / bv; } return o; } };
                default -> each(x, y, (a, b) -> b == 0 ? 0 : a % b);
            };
        }

        private Step sign() {
            space();
            if (take('!')) { Step x = sign(); return new Step() { @Override double[] get(Frame f) { return one(truth(x.get(f)[0] == 0)); } }; }
            if (take('-')) return each(sign(), a -> -a);
            if (take('+')) return sign();
            Step x = single();
            while (next('.') && at + 1 < s.length() && !Character.isWhitespace(s.charAt(at + 1))) {
                at++;
                String part = word();
                int place;
                if (!part.isEmpty() && part.chars().allMatch(c -> c >= '0' && c <= '9') && next('.')) {   // a matrix: column, then row
                    at++;
                    int from = at;
                    while (at < s.length() && Character.isDigit(s.charAt(at))) at++;
                    place = Integer.parseInt(part) * 4 + Integer.parseInt(s.substring(from, at));
                } else {
                    int i = "xyzwrgbastpq".indexOf(part.charAt(0));
                    if (i < 0) throw new IllegalArgumentException(part);
                    place = i % 4;
                }
                Step of = x;
                x = new Step() { @Override double[] get(Frame f) { double[] a = of.get(f); return one(place < a.length ? a[place] : 0); } };
            }
            return x;
        }

        private String word() {
            int from = at;
            while (at < s.length() && (Character.isLetterOrDigit(s.charAt(at)) || s.charAt(at) == '_')) at++;
            return s.substring(from, at);
        }

        private Step single() {
            space();
            if (take('(')) { Step x = choice(); space(); need(')'); return x; }
            char c = s.charAt(at);
            if (Character.isDigit(c) || c == '.') {
                int from = at;
                while (at < s.length() && (Character.isDigit(c = s.charAt(at)) || c == '.' || c == 'e' || (c == '-' || c == '+') && s.charAt(at - 1) == 'e')) at++;
                double v = Double.parseDouble(s.substring(from, at));
                if (next('f') || next('F')) at++;
                return fixed(v);
            }
            if (!Character.isLetter(c) && c != '_') throw new IllegalArgumentException("" + c);
            String name = word();
            space();
            if (take('(')) return function(name.toLowerCase(Locale.ROOT), arguments());
            Double fixed = switch (name) { case "true" -> Double.valueOf(1); case "false" -> Double.valueOf(0); case "pi" -> Double.valueOf(Math.PI); default -> constants.apply(name); };
            if (fixed != null) return fixed(fixed);
            return new Step() { @Override double[] get(Frame f) { double[] v = value(f.names, name); return v == null ? one(0) : v; } };
        }

        private Step[] arguments() {
            List<Step> r = new ArrayList<>();
            space();
            if (take(')')) return new Step[0];
            do { r.add(choice()); space(); } while (take(','));
            need(')');
            return r.toArray(Step[]::new);
        }

        /** A wrong number of arguments throws here, so Viewpoint's own answers (or fails) as before. */
        private static Step function(String name, Step[] a) {
            return switch (name) {
                case "if" -> new Step() {
                    @Override double[] get(Frame f) {
                        int i = 0;
                        for (; i + 1 < a.length; i += 2) if (a[i].get(f)[0] != 0) return a[i + 1].get(f);
                        return i < a.length ? a[i].get(f) : one(0);
                    }
                };
                case "smooth" -> smooth(a.length == 4 ? Arrays.copyOfRange(a, 1, 4) : a);
                case "vec2", "vec3", "vec4" -> new Step() {
                    @Override double[] get(Frame f) {
                        double[] o = room(name.charAt(3) - '0');
                        int n = 0;
                        for (Step x : a) for (double v : x.get(f)) if (n < o.length) o[n++] = v;
                        for (int i = n; i < o.length; i++) o[i] = n == 0 ? 0 : o[n - 1];
                        return o;
                    }
                };
                case "min" -> least(a, Math::min);
                case "max" -> least(a, Math::max);
                case "clamp" -> each(a[0], a[1], a[2], (v, lo, hi) -> Math.max(lo, Math.min(hi, v)));
                case "pow" -> each(a[0], a[1], Math::pow);
                case "atan2" -> each(a[0], a[1], Math::atan2);
                case "fmod", "mod" -> each(a[0], a[1], (v, by) -> by == 0 ? 0 : v - by * Math.floor(v / by));
                case "step" -> each(a[0], a[1], (edge, v) -> v < edge ? 0 : 1);
                case "mix", "lerp" -> each(a[0], a[1], a[2], (from, to, t) -> from + (to - from) * t);
                case "smoothstep" -> each(a[0], a[1], a[2], (from, to, v) -> { double t = Math.max(0, Math.min(1, (v - from) / (to - from))); return t * t * (3 - 2 * t); });
                case "between" -> { Step v = a[0], lo = a[1], hi = a[2]; yield new Step() { @Override double[] get(Frame f) { double x = v.get(f)[0], y = lo.get(f)[0], z = hi.get(f)[0]; return one(truth(x >= y && x <= z)); } }; }
                case "equals" -> { Step x = a[0], y = a[1], near = a.length > 2 ? a[2] : fixed(0); yield new Step() { @Override double[] get(Frame f) { double u = x.get(f)[0], v = y.get(f)[0]; return one(truth(Math.abs(u - v) <= near.get(f)[0])); } }; }
                case "in" -> { Step x = a[0]; yield new Step() { @Override double[] get(Frame f) { double v = x.get(f)[0], r = 0; for (int i = 1; i < a.length; i++) if (a[i].get(f)[0] == v) r = 1; return one(r); } }; }
                case "random" -> new Step() { @Override double[] get(Frame f) { for (Step x : a) x.get(f); return one(Math.random()); } };
                case "length" -> { Step x = a[0]; yield new Step() { @Override double[] get(Frame f) { double[] v = x.get(f); return one(Math.sqrt(dot(v, v))); } }; }
                case "dot" -> { Step x = a[0], y = a[1]; yield new Step() { @Override double[] get(Frame f) { return one(dot(x.get(f), y.get(f))); } }; }
                case "normalize" -> { Step x = a[0]; yield new Step() { @Override double[] get(Frame f) { double[] v = x.get(f), o = room(v.length); double l = Math.sqrt(dot(v, v)); for (int i = 0; i < v.length; i++) o[i] = l > 0 ? v[i] / l : v[i]; return o; } }; }
                case "not" -> { Step x = a[0]; yield new Step() { @Override double[] get(Frame f) { return one(truth(x.get(f)[0] == 0)); } }; }
                case "sin" -> each(only(a), Math::sin);
                case "cos" -> each(only(a), Math::cos);
                case "tan" -> each(only(a), Math::tan);
                case "asin" -> each(only(a), Math::asin);
                case "acos" -> each(only(a), Math::acos);
                case "atan" -> each(only(a), Math::atan);
                case "torad" -> each(only(a), Math::toRadians);
                case "todeg" -> each(only(a), Math::toDegrees);
                case "abs" -> each(only(a), Math::abs);
                case "floor" -> each(only(a), Math::floor);
                case "ceil" -> each(only(a), Math::ceil);
                case "exp" -> each(only(a), Math::exp);
                case "exp2" -> each(only(a), v -> Math.pow(2, v));
                case "frac", "fract" -> each(only(a), v -> v - Math.floor(v));
                case "log" -> each(only(a), Math::log);
                case "log2" -> each(only(a), v -> Math.log(v) / Math.log(2));
                case "round" -> each(only(a), Math::rint);
                case "signum", "sign" -> each(only(a), Math::signum);
                case "sqrt" -> each(only(a), Math::sqrt);
                default -> throw new IllegalArgumentException(name);
            };
        }

        private static Step only(Step[] a) { if (a.length != 1) throw new IllegalArgumentException("one argument"); return a[0]; }

        private static double dot(double[] a, double[] b) { double r = 0; for (int i = 0; i < Math.min(a.length, b.length); i++) r += a[i] * b[i]; return r; }

        private static Step least(Step[] a, DoubleBinaryOperator op) {
            Step first = a[0];
            return new Step() {
                @Override double[] get(Frame f) {
                    double[] v = first.get(f), o = room(v.length);
                    System.arraycopy(v, 0, o, 0, v.length);
                    for (int k = 1; k < a.length; k++) { double[] w = a[k].get(f); for (int i = 0; i < o.length; i++) o[i] = op.applyAsDouble(o[i], at(w, i)); }
                    return o;
                }
            };
        }

        /** Moves towards its value by the share of the way the frame's length gives; Viewpoint keeps this by name in its State, here the step does. */
        private static Step smooth(Step[] a) {
            Step to = a[0], up = a.length > 1 ? a[1] : fixed(1), down = a.length > 2 ? a[2] : null;
            return new Step() {
                Object state;
                double now;
                @Override double[] get(Frame f) {
                    double v = to.get(f)[0], rise = up.get(f)[0], fall = down == null ? rise : down.get(f)[0];
                    if (state != f.state) { state = f.state; return one(now = v); }
                    double time = v > now ? rise : fall;
                    return one(now += (v - now) * (time <= 0 ? 1 : 1 - Math.exp(-f.seconds * 3 / time)));
                }
            };
        }
    }
}
