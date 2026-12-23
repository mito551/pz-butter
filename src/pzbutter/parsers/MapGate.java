package pzbutter;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Interfaces;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.HashMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.sprite.IsoSprite;

/**
 * mapObjectsFast (Plan 34 L-MAPOBJ): MapObjects.newGridSquare / loadGridSquare copy every joining square's object list and look each
 * object's sprite name up in the OnNew / OnLoad maps, calling Lua only on a match, which is rare. A square with no registered name
 * returns before the copy. Each sprite keeps the answer for the current registry (a stamp holding the registry's generation and one
 * bit per map), so the check is a field read per object and no string is hashed. The generation moves when a map's size changes or
 * the registry is reset.
 */
public final class MapGate {
    private MapGate() {}

    static final Guard guard = new Guard("mapObjectsFast");
    static final String OBJECTS = "zombie/Lua/MapObjects", SPRITE = "zombie/iso/sprite/IsoSprite";
    static final int NEW = 1, LOAD = 2;

    static HashMap<?, ?> onNew, onLoad;
    private static int sizeNew = -1, sizeLoad = -1;
    private static int generation = 1;

    /** The registry was cleared: nothing kept on a sprite counts any more. */
    public static void reset() { generation++; sizeNew = sizeLoad = -1; }

    private static boolean bind() throws ReflectiveOperationException {
        if (onNew != null) return true;
        var n = zombie.Lua.MapObjects.class.getDeclaredField("onNew");
        var l = zombie.Lua.MapObjects.class.getDeclaredField("onLoad");
        n.setAccessible(true);
        l.setAccessible(true);
        onLoad = (HashMap<?, ?>) l.get(null);
        onNew = (HashMap<?, ?>) n.get(null);
        return true;
    }

    /** Which maps hold this name. */
    private static int lookup(String name) {
        return name == null || name.isEmpty() ? 0 : (onNew.containsKey(name) ? NEW : 0) | (onLoad.containsKey(name) ? LOAD : 0);
    }

    /** Which maps hold the name the game would look up for this object. */
    static int of(IsoSprite sprite, String spriteName) {
        if (sprite == null || sprite.name == null) return lookup(spriteName);   // the game's fallback, per object
        return named(sprite, sprite.name);
    }

    /** The answer for a sprite's own name, kept on the sprite when it can keep one. */
    static int named(Object sprite, String name) {
        if (!(sprite instanceof MapStamp s)) return lookup(name);
        int stamp = s.pzb$mapStamp();
        if (stamp >>> 2 == generation) return stamp & 3;
        int bits = lookup(name);
        s.pzb$mapStamp(generation << 2 | bits);
        return bits;
    }

    /** Called after the maps may have changed size. */
    static void refresh() {
        if (onNew.size() != sizeNew || onLoad.size() != sizeLoad) {
            sizeNew = onNew.size();
            sizeLoad = onLoad.size();
            generation++;
        }
    }

    /** Head of newGridSquare (which = NEW) and loadGridSquare (LOAD): true when the game's walk would call nothing. */
    public static boolean nothing(IsoGridSquare square, int which) {
        if (!guard.on || square == null || !Threads.main()) return false;
        try {
            bind();
            refresh();
            var objects = GridObjects.list(square);
            for (int i = 0, n = objects.size(); i < n; i++) {
                IsoObject o = (IsoObject) objects.get(i);
                if ((of(o.sprite, o.spriteName) & which) != 0) return false;
            }
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    // ---- rewrites ----

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OBJECTS)) return pzbutter.Miss.because("MapGate.rewrite: !m.thisClass().asInternalName().equals(OBJECTS)");
        ClassDesc self = ClassDesc.of("pzbutter.MapGate"), square = ClassDesc.of("zombie.iso.IsoGridSquare");
        int[] sites = new int[3];
        byte[] out = FastTransform.classFile(loader).transformClass(m, (cb, ce) -> {
            if (!(ce instanceof java.lang.classfile.MethodModel me)) { cb.with(ce); return; }
            String name = me.methodName().stringValue();
            int which = name.equals("newGridSquare") ? NEW : name.equals("loadGridSquare") ? LOAD : 0;
            boolean cleared = name.equals("Reset") && me.methodType().equalsString("()V");
            if (!cleared && (which == 0 || !me.methodType().equalsString("(Lzombie/iso/IsoGridSquare;)V"))) { cb.with(ce); return; }
            cb.transformMethod(me, (mb, e) -> {
                if (!(e instanceof CodeModel code)) { mb.with(e); return; }
                mb.transformCode(code, new CodeTransform() {
                    @Override public void atStart(CodeBuilder c) {
                        if (cleared) {
                            sites[0]++;
                            c.invokestatic(self, "reset", MethodTypeDesc.of(ConstantDescs.CD_void));
                            return;
                        }
                        sites[which]++;
                        var walk = c.newLabel();
                        c.aload(0).bipush(which).invokestatic(self, "nothing", MethodTypeDesc.of(ConstantDescs.CD_boolean, square, ConstantDescs.CD_int))
                         .ifeq(walk).return_().labelBinding(walk);
                    }
                    @Override public void accept(CodeBuilder c, CodeElement x) { c.with(x); }
                });
            });
        });
        if (sites[0] != 1 || sites[NEW] != 1 || sites[LOAD] != 1) return pzbutter.Miss.because("MapGate.rewrite: sites[0] != 1 || sites[NEW] != 1 || sites[LOAD] != 1");
        guard.arm();   // the rewrite runs only when the key is on
        return out;
    }

    /** IsoSprite implements {@link MapStamp}. Needs a signed preload start; without it the names are looked up each time. */
    static byte[] stamps(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(SPRITE)) return pzbutter.Miss.because("MapGate.stamps: !m.thisClass().asInternalName().equals(SPRITE)");
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$mapStamp"))) return pzbutter.Miss.because("MapGate.stamps: m.fields().stream().anyMatch(x -> x.fieldName().equalsString(\"pzb$mapStamp\"))");
        ClassDesc self = ClassDesc.ofInternalName(SPRITE);
        var names = new ArrayList<ClassDesc>();
        m.interfaces().stream().map(ClassEntry::asSymbol).forEach(names::add);
        names.add(ClassDesc.of("pzbutter.MapStamp"));
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.ofStateful(() -> new ClassTransform() {
            @Override public void accept(ClassBuilder cb, ClassElement e) {
                if (!(e instanceof Interfaces)) cb.with(e);
            }
            @Override public void atEnd(ClassBuilder cb) {
                cb.withInterfaceSymbols(names);
                cb.withField("pzb$mapStamp", ConstantDescs.CD_int, ClassFile.ACC_PRIVATE | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC);
                cb.withMethodBody("pzb$mapStamp", MethodTypeDesc.of(ConstantDescs.CD_int), ClassFile.ACC_PUBLIC,
                    c -> c.aload(0).getfield(self, "pzb$mapStamp", ConstantDescs.CD_int).ireturn());
                cb.withMethodBody("pzb$mapStamp", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int), ClassFile.ACC_PUBLIC,
                    c -> c.aload(0).iload(1).putfield(self, "pzb$mapStamp", ConstantDescs.CD_int).return_());
            }
        }));
    }
}
