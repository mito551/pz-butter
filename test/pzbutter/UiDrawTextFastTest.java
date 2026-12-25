package pzbutter;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.MethodModel;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import zombie.ui.UIElement;
import zombie.ui.UIFont;

/**
 * UiDrawTextFast: every DrawText overload hands the text manager the same place, colour and text as the game's own method, in random nested and
 * scrolled windows. Each side runs in its own class loader, where the text manager only writes down what it is asked to draw.
 */
public final class UiDrawTextFastTest {
    public static void run() throws Exception {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = UiDrawTextFast.rewrite(FastTest.bytes(UiDrawTextFast.UI_ELEMENT + ".class"), l);
        check(out != null, "the installed game has the known shape");
        check(FastTransform.verifyError(out, l) == null, "verifies: " + FastTransform.verifyError(out, l));
        check(UiDrawTextFast.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        ClassLoader game = new Side(false), ours = new Side(true);
        int drawn = 0;
        for (long seed = 0; seed < 300; seed++) {
            List<String> want = scene(game, seed), got = scene(ours, seed);
            for (int i = 0; i < Math.max(want.size(), got.size()); i++) {
                String w = i < want.size() ? want.get(i) : "nothing", g = i < got.size() ? got.get(i) : "nothing";
                check(w.equals(g), "seed " + seed + " call " + i + ": the game draws " + w + ", ours " + g);
            }
            drawn += got.size();
        }
        check(drawn > 10_000, "the text manager was asked: " + drawn);
        System.out.println("UiDrawTextFastTest ok");
    }

    @SuppressWarnings("unchecked")
    private static List<String> scene(ClassLoader side, long seed) throws Exception {
        return (List<String>) side.loadClass(UiDrawTextFastTest.class.getName()).getMethod("draw", long.class).invoke(null, seed);
    }

    // ---- inside a side's loader ----

    private static final List<String> seen = new ArrayList<>();

    /** Called by the text manager of a side instead of drawing. */
    public static void seen(String method, Object[] args) { seen.add(method + Arrays.toString(args)); }

    private static final double[] ODD = {0, 0.5, -0.5, 12.9, -12.9, 99.99, -100, -101, 4096, 4097, 1e6, -1e6, 3e9, -3e9, Double.NaN};

    private static double place(Random r) { return r.nextInt(4) == 0 ? ODD[r.nextInt(ODD.length)] : r.nextDouble() * 2400 - 400; }

    public static List<String> draw(long seed) {
        seen.clear();
        Random r = new Random(seed);
        UIElement[] tree = new UIElement[1 + r.nextInt(6)];
        for (int i = 0; i < tree.length; i++) {
            UIElement e = tree[i] = new UIElement();
            e.x = place(r);
            e.y = place(r);
            Game.poke(UIElement.class, "xScroll", e, place(r));
            Game.poke(UIElement.class, "yScroll", e, place(r));
            e.scrollChildren = r.nextBoolean();
            e.scrollWithParent = r.nextBoolean();
            e.parent = i == 0 ? null : tree[i - 1];
        }
        for (UIElement e : tree) {
            seen("place", new Object[] {e.getAbsoluteX(), e.getAbsoluteY()});
            for (int n = 0; n < 2; n++) {
                double x = place(r), y = place(r), red = r.nextDouble(), green = r.nextDouble(), blue = r.nextDouble(), a = r.nextDouble();
                String t = r.nextInt(8) == 0 ? "" : "t" + n;
                e.DrawText(UIFont.Small, t, x, y, red, green, blue, a);
                e.DrawText(UIFont.Small, (String) null, x, y, red, green, blue, a);
                e.DrawText(UIFont.Medium, t, x, y, 0.1 + r.nextDouble() * 3, red, green, blue, a);
                e.DrawText(t, x, y, red, green, blue, a);
                e.DrawText(t, x, y, 50, 60, red, green, blue, a);
                e.DrawTextUntrimmed(UIFont.Large, t, x, y, red, green, blue, a);
                e.DrawTextUntrimmed(UIFont.Large, null, x, y, red, green, blue, a);
                e.DrawTextCentre(t, x, y, red, green, blue, a);
                e.DrawTextCentre(UIFont.Small, t, x, y, red, green, blue, a);
                e.DrawTextRight(t, x, y, red, green, blue, a);
                e.DrawTextRight(UIFont.Small, t, x, y, red, green, blue, a);
            }
        }
        return new ArrayList<>(seen);
    }

    private static final class Side extends ClassLoader {
        private final boolean ours;

        Side(boolean ours) { super(ClassLoader.getPlatformClassLoader()); this.ours = ours; }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            String file = name.replace('.', '/') + ".class";
            byte[] b;
            try (InputStream in = ClassLoader.getSystemResourceAsStream(file)) {
                if (in == null) throw new ClassNotFoundException(name);
                b = in.readAllBytes();
            } catch (java.io.IOException e) { throw new ClassNotFoundException(name, e); }
            if (ours && name.equals("zombie.ui.UIElement")) b = UiDrawTextFast.rewrite(b, ClassLoader.getSystemClassLoader());
            if (name.equals("zombie.ui.TextManager")) b = recording(b);
            return defineClass(name, b, 0, b.length);
        }
    }

    /** The text manager with every DrawString... method replaced by a note of its name and arguments. */
    private static byte[] recording(byte[] stock) {
        ClassDesc me = ClassDesc.of(UiDrawTextFastTest.class.getName());
        ClassFile cf = ClassFile.of();
        return cf.transformClass(cf.parse(stock), (cb, el) -> {
            if (!(el instanceof MethodModel m) || !m.methodName().stringValue().startsWith("DrawString")) { cb.with(el); return; }
            List<ClassDesc> types = m.methodTypeSymbol().parameterList();
            cb.withMethodBody(m.methodName().stringValue(), m.methodTypeSymbol(), m.flags().flagsMask(), c -> {
                c.ldc(m.methodName().stringValue()).loadConstant(types.size()).anewarray(ConstantDescs.CD_Object);
                for (int i = 0; i < types.size(); i++) {
                    ClassDesc t = types.get(i);
                    c.dup().loadConstant(i).loadLocal(TypeKind.from(t), c.parameterSlot(i));
                    if (t.equals(ConstantDescs.CD_double)) c.invokestatic(ConstantDescs.CD_Double, "valueOf", MethodTypeDesc.of(ConstantDescs.CD_Double, t));
                    c.aastore();
                }
                c.invokestatic(me, "seen", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_Object.arrayType())).return_();
            });
        });
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("uiDrawText: " + what); }
}
