package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import zombie.core.BoxedStaticValues;
import zombie.ui.TextManager;
import zombie.ui.UIElement;
import zombie.ui.UIFont;

/**
 * Fast UIElement.DrawText* & getAbsoluteX/Y:
 * Stock UIElement.getAbsoluteX/Y walk the parent chain recursively, boxing every intermediate double through
 * BoxedStaticValues.toDouble and calling getX()/getY()/getXScroll()/getYScroll() at every level.
 * DrawText(UIFont, String, ...) calls getAbsoluteY() TWICE and getAbsoluteX() ONCE (3 recursive walks + 3*depth boxes!).
 * This computes absolute coordinates iteratively in plain primitives in a single parent walk with zero boxing.
 */
public final class UiDrawTextFast {
    private UiDrawTextFast() {}

    static final String UI_ELEMENT = "zombie/ui/UIElement";
    private static final ClassDesc CD_SELF = ClassDesc.of("pzbutter.UiDrawTextFast");
    private static final ClassDesc CD_UI = ClassDesc.of("zombie.ui.UIElement");
    private static final ClassDesc CD_FONT = ClassDesc.of("zombie.ui.UIFont");
    private static final ClassDesc CD_STR = ConstantDescs.CD_String;
    private static final ClassDesc CD_DOUBLE = ConstantDescs.CD_Double;
    private static final ClassDesc CD_D = ConstantDescs.CD_double;

    /** Loaded by the first call in the game, never by a rewrite: a game class loaded while a class is being patched misses its own patches. */
    private static final class H {
        static final VarHandle VH_XSCROLL = Game.field(UIElement.class, "xScroll", Double.class);
        static final VarHandle VH_YSCROLL = Game.field(UIElement.class, "yScroll", Double.class);
    }

    static double absX(UIElement e) {
        double sum = (int) e.x;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                sum += ((Double) H.VH_XSCROLL.get(p)).intValue();
            }
            sum += (int) p.x;
            cur = p;
            p = p.parent;
        }
        return sum;
    }

    static double absY(UIElement e) {
        double sum = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                sum += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            sum += (int) p.y;
            cur = p;
            p = p.parent;
        }
        return sum;
    }

    public static Double getAbsoluteX(UIElement e) {
        return BoxedStaticValues.toDouble(absX(e));
    }

    public static Double getAbsoluteY(UIElement e) {
        return BoxedStaticValues.toDouble(absY(e));
    }

    /** DrawText(UIFont, String, x, y, r, g, b, alpha): single parent walk computes both absX and absY; skips empty/offscreen. */
    public static void drawTextFont(UIElement e, UIFont font, String text, double x, double y, double r, double g, double b, double alpha) {
        if (text == null) return;
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        double py = y + ay + (Double) H.VH_YSCROLL.get(e);
        int top = (int) py;
        if (top + 100 >= 0 && top <= 4096) {
            double px = x + ax + (Double) H.VH_XSCROLL.get(e);
            TextManager.instance.DrawString(font, px, py, text, r, g, b, alpha);
        }
    }

    public static void drawTextZoom(UIElement e, UIFont font, String text, double x, double y, double zoom, double r, double g, double b, double alpha) {
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        TextManager.instance.DrawString(font, x + ax + (Double) H.VH_XSCROLL.get(e), y + ay + (Double) H.VH_YSCROLL.get(e), (float) zoom, text, r, g, b, alpha);
    }

    public static void drawTextDefault(UIElement e, String text, double x, double y, double r, double g, double b, double alpha) {
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        TextManager.instance.DrawString(x + ax + (Double) H.VH_XSCROLL.get(e), y + ay + (Double) H.VH_YSCROLL.get(e), text, r, g, b, alpha);
    }

    public static void drawTextUntrimmed(UIElement e, UIFont font, String text, double x, double y, double r, double g, double b, double alpha) {
        if (text == null) return;
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        TextManager.instance.DrawStringUntrimmed(font, x + ax + (Double) H.VH_XSCROLL.get(e), y + ay + (Double) H.VH_YSCROLL.get(e), text, r, g, b, alpha);
    }

    public static void drawTextCentre(UIElement e, String text, double x, double y, double r, double g, double b, double alpha) {
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        TextManager.instance.DrawStringCentre(x + ax + (Double) H.VH_XSCROLL.get(e), y + ay + (Double) H.VH_YSCROLL.get(e), text, r, g, b, alpha);
    }

    public static void drawTextCentreFont(UIElement e, UIFont font, String text, double x, double y, double r, double g, double b, double alpha) {
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        TextManager.instance.DrawStringCentre(font, x + ax + (Double) H.VH_XSCROLL.get(e), y + ay + (Double) H.VH_YSCROLL.get(e), text, r, g, b, alpha);
    }

    public static void drawTextRight(UIElement e, String text, double x, double y, double r, double g, double b, double alpha) {
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        TextManager.instance.DrawStringRight(x + ax + (Double) H.VH_XSCROLL.get(e), y + ay + (Double) H.VH_YSCROLL.get(e), text, r, g, b, alpha);
    }

    public static void drawTextRightFont(UIElement e, UIFont font, String text, double x, double y, double r, double g, double b, double alpha) {
        double ax = (int) e.x;
        double ay = (int) e.y;
        UIElement cur = e;
        UIElement p = cur.parent;
        while (p != null) {
            if (p.scrollChildren && cur.scrollWithParent) {
                ax += ((Double) H.VH_XSCROLL.get(p)).intValue();
                ay += ((Double) H.VH_YSCROLL.get(p)).intValue();
            }
            ax += (int) p.x;
            ay += (int) p.y;
            cur = p;
            p = p.parent;
        }
        TextManager.instance.DrawStringRight(font, x + ax + (Double) H.VH_XSCROLL.get(e), y + ay + (Double) H.VH_YSCROLL.get(e), text, r, g, b, alpha);
    }

    private static CodeTransform replaceWith(java.util.function.Consumer<CodeBuilder> emit) {
        return new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { emit.accept(cb); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {}
        };
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(UI_ELEMENT)) return Miss.because("UiDrawTextFast.rewrite: wrong class");
        int[] hits = {0};
        MethodTypeDesc dFont6 = MethodTypeDesc.of(ConstantDescs.CD_void, CD_UI, CD_FONT, CD_STR, CD_D, CD_D, CD_D, CD_D, CD_D, CD_D);
        MethodTypeDesc dFont7 = MethodTypeDesc.of(ConstantDescs.CD_void, CD_UI, CD_FONT, CD_STR, CD_D, CD_D, CD_D, CD_D, CD_D, CD_D, CD_D);
        MethodTypeDesc dStr6 = MethodTypeDesc.of(ConstantDescs.CD_void, CD_UI, CD_STR, CD_D, CD_D, CD_D, CD_D, CD_D, CD_D);
        MethodTypeDesc dAbs = MethodTypeDesc.of(CD_DOUBLE, CD_UI);

        ClassTransform ct = (cb, el) -> {
            if (el instanceof MethodModel mm) {
                String n = mm.methodName().stringValue();
                String d = mm.methodType().stringValue();
                if (n.equals("DrawText") && d.equals("(Lzombie/ui/UIFont;Ljava/lang/String;DDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).aload(2).dload(3).dload(5).dload(7).dload(9).dload(11).dload(13)
                        .invokestatic(CD_SELF, "drawTextFont", dFont6).return_())));
                    return;
                }
                if (n.equals("DrawText") && d.equals("(Lzombie/ui/UIFont;Ljava/lang/String;DDDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).aload(2).dload(3).dload(5).dload(7).dload(9).dload(11).dload(13).dload(15)
                        .invokestatic(CD_SELF, "drawTextZoom", dFont7).return_())));
                    return;
                }
                if (n.equals("DrawText") && d.equals("(Ljava/lang/String;DDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).dload(2).dload(4).dload(6).dload(8).dload(10).dload(12)
                        .invokestatic(CD_SELF, "drawTextDefault", dStr6).return_())));
                    return;
                }
                if (n.equals("DrawText") && d.equals("(Ljava/lang/String;DDDDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).dload(2).dload(4).dload(10).dload(12).dload(14).dload(16)
                        .invokestatic(CD_SELF, "drawTextDefault", dStr6).return_())));
                    return;
                }
                if (n.equals("DrawTextUntrimmed") && d.equals("(Lzombie/ui/UIFont;Ljava/lang/String;DDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).aload(2).dload(3).dload(5).dload(7).dload(9).dload(11).dload(13)
                        .invokestatic(CD_SELF, "drawTextUntrimmed", dFont6).return_())));
                    return;
                }
                if (n.equals("DrawTextCentre") && d.equals("(Ljava/lang/String;DDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).dload(2).dload(4).dload(6).dload(8).dload(10).dload(12)
                        .invokestatic(CD_SELF, "drawTextCentre", dStr6).return_())));
                    return;
                }
                if (n.equals("DrawTextCentre") && d.equals("(Lzombie/ui/UIFont;Ljava/lang/String;DDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).aload(2).dload(3).dload(5).dload(7).dload(9).dload(11).dload(13)
                        .invokestatic(CD_SELF, "drawTextCentreFont", dFont6).return_())));
                    return;
                }
                if (n.equals("DrawTextRight") && d.equals("(Ljava/lang/String;DDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).dload(2).dload(4).dload(6).dload(8).dload(10).dload(12)
                        .invokestatic(CD_SELF, "drawTextRight", dStr6).return_())));
                    return;
                }
                if (n.equals("DrawTextRight") && d.equals("(Lzombie/ui/UIFont;Ljava/lang/String;DDDDDD)V")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).aload(1).aload(2).dload(3).dload(5).dload(7).dload(9).dload(11).dload(13)
                        .invokestatic(CD_SELF, "drawTextRightFont", dFont6).return_())));
                    return;
                }
                if (n.equals("getAbsoluteX") && d.equals("()Ljava/lang/Double;")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).invokestatic(CD_SELF, "getAbsoluteX", dAbs).areturn())));
                    return;
                }
                if (n.equals("getAbsoluteY") && d.equals("()Ljava/lang/Double;")) {
                    hits[0]++;
                    cb.transformMethod(mm, MethodTransform.transformingCode(replaceWith(b -> b
                        .aload(0).invokestatic(CD_SELF, "getAbsoluteY", dAbs).areturn())));
                    return;
                }
            }
            cb.with(el);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ct);
        return hits[0] > 0 ? out : Miss.because("UiDrawTextFast.rewrite: no methods matched");
    }
}
