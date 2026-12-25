package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.util.function.Consumer;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoGenerator;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSprite;

/**
 * Fast IsoGridSquare object-list getters:
 * - Replaces INVOKEINTERFACE java/util/List.get/size with concrete ArrayList access and hoisted size().
 * - Eliminates duplicate/triple list.get(i) calls in getStump, getOre, getBush, getGrass, getDeadBody, getZombie, getPlayer, getGenerator.
 * - Eliminates ArrayList allocation in hasGrassLike().
 * - Checks cheap boolean cutN/cutW before PropertyContainer lookup isWallSE() in getWall(boolean).
 */
public final class GridSquareListFast {
    private GridSquareListFast() {}

    static final String CLS = "zombie/iso/IsoGridSquare";

    /** Loaded by the first call in the game, never by a rewrite: a game class loaded while a class is being patched misses its own patches. */
    private static final class H {
        static final VarHandle VH_OBJECTS = Game.field(IsoGridSquare.class, "objects", List.class);
        static final VarHandle VH_SPECIAL = Game.field(IsoGridSquare.class, "specialObjects", List.class);
        static final VarHandle VH_MOVING = Game.field(IsoGridSquare.class, "movingObjects", ArrayList.class);
        static final VarHandle VH_STATIC_MOVING = Game.field(IsoGridSquare.class, "staticMovingObjects", ArrayList.class);
    }

    @SuppressWarnings("unchecked")
    public static boolean hasGrassLike(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                if (al.get(i).isGrassLike()) return true;
            }
            return false;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            if (raw.get(i).isGrassLike()) return true;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public static IsoTree getTree(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                if (al.get(i) instanceof IsoTree t) return t;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            if (raw.get(i) instanceof IsoTree t) return t;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoObject getStump(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                IsoObject o = al.get(i);
                if (o != null && o.isStump()) return o;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            IsoObject o = raw.get(i);
            if (o != null && o.isStump()) return o;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoObject getOre(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                IsoObject o = al.get(i);
                if (o != null && o.isOre()) return o;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            IsoObject o = raw.get(i);
            if (o != null && o.isOre()) return o;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoObject getBush(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                IsoObject o = al.get(i);
                if (o != null && o.isBush()) return o;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            IsoObject o = raw.get(i);
            if (o != null && o.isBush()) return o;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoObject getGrass(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                IsoObject o = al.get(i);
                if (o != null && o.isGrass()) return o;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            IsoObject o = raw.get(i);
            if (o != null && o.isGrass()) return o;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoObject getFloor(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                IsoObject o = al.get(i);
                if (o.hasProperty(IsoFlagType.solidfloor)) return o;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            IsoObject o = raw.get(i);
            if (o.hasProperty(IsoFlagType.solidfloor)) return o;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoObject getWall(IsoGridSquare sq, boolean bNorth) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_OBJECTS.get(sq);
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                IsoObject o = al.get(i);
                if (o == null) continue;
                IsoSprite spr = o.sprite;
                if (spr != null && (bNorth ? spr.cutN : spr.cutW) && !o.isWallSE()) return o;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            IsoObject o = raw.get(i);
            if (o == null) continue;
            IsoSprite spr = o.sprite;
            if (spr != null && (bNorth ? spr.cutN : spr.cutW) && !o.isWallSE()) return o;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoDeadBody getDeadBody(IsoGridSquare sq) {
        ArrayList<IsoMovingObject> list = (ArrayList<IsoMovingObject>) H.VH_STATIC_MOVING.get(sq);
        for (int i = 0, n = list.size(); i < n; i++) {
            if (list.get(i) instanceof IsoDeadBody body) return body;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoZombie getZombie(IsoGridSquare sq) {
        ArrayList<IsoMovingObject> list = (ArrayList<IsoMovingObject>) H.VH_MOVING.get(sq);
        for (int i = 0, n = list.size(); i < n; i++) {
            if (list.get(i) instanceof IsoZombie z) return z;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoPlayer getPlayer(IsoGridSquare sq) {
        ArrayList<IsoMovingObject> list = (ArrayList<IsoMovingObject>) H.VH_MOVING.get(sq);
        for (int i = 0, n = list.size(); i < n; i++) {
            if (list.get(i) instanceof IsoPlayer p) return p;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static IsoGenerator getGenerator(IsoGridSquare sq) {
        List<IsoObject> raw = (List<IsoObject>) H.VH_SPECIAL.get(sq);
        if (raw == null) return null;
        if (raw instanceof ArrayList<IsoObject> al) {
            for (int i = 0, n = al.size(); i < n; i++) {
                if (al.get(i) instanceof IsoGenerator g) return g;
            }
            return null;
        }
        for (int i = 0, n = raw.size(); i < n; i++) {
            if (raw.get(i) instanceof IsoGenerator g) return g;
        }
        return null;
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CLS)) return Miss.because("GridSquareListFast.rewrite: wrong class");
        ClassDesc self = ClassDesc.of("pzbutter.GridSquareListFast");
        ClassDesc sq = ClassDesc.of("zombie.iso.IsoGridSquare");
        ClassDesc io = ClassDesc.of("zombie.iso.IsoObject");
        ClassDesc tree = ClassDesc.of("zombie.iso.objects.IsoTree");
        ClassDesc body = ClassDesc.of("zombie.iso.objects.IsoDeadBody");
        ClassDesc zombie = ClassDesc.of("zombie.characters.IsoZombie");
        ClassDesc player = ClassDesc.of("zombie.characters.IsoPlayer");
        ClassDesc gen = ClassDesc.of("zombie.iso.objects.IsoGenerator");

        int[] count = {0};
        ClassTransform ct = (classBuilder, elem) -> {
            if (elem instanceof MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                String d = mm.methodType().stringValue();
                Consumer<CodeBuilder> code = null;
                if (n.equals("hasGrassLike") && d.equals("()Z")) {
                    code = cb -> cb.aload(0).invokestatic(self, "hasGrassLike", MethodTypeDesc.of(ConstantDescs.CD_boolean, sq)).ireturn();
                } else if (n.equals("getTree") && d.equals("()Lzombie/iso/objects/IsoTree;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getTree", MethodTypeDesc.of(tree, sq)).areturn();
                } else if (n.equals("getStump") && d.equals("()Lzombie/iso/IsoObject;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getStump", MethodTypeDesc.of(io, sq)).areturn();
                } else if (n.equals("getOre") && d.equals("()Lzombie/iso/IsoObject;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getOre", MethodTypeDesc.of(io, sq)).areturn();
                } else if (n.equals("getBush") && d.equals("()Lzombie/iso/IsoObject;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getBush", MethodTypeDesc.of(io, sq)).areturn();
                } else if (n.equals("getGrass") && d.equals("()Lzombie/iso/IsoObject;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getGrass", MethodTypeDesc.of(io, sq)).areturn();
                } else if (n.equals("getFloor") && d.equals("()Lzombie/iso/IsoObject;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getFloor", MethodTypeDesc.of(io, sq)).areturn();
                } else if (n.equals("getWall") && d.equals("(Z)Lzombie/iso/IsoObject;")) {
                    code = cb -> cb.aload(0).iload(1).invokestatic(self, "getWall", MethodTypeDesc.of(io, sq, ConstantDescs.CD_boolean)).areturn();
                } else if (n.equals("getDeadBody") && d.equals("()Lzombie/iso/objects/IsoDeadBody;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getDeadBody", MethodTypeDesc.of(body, sq)).areturn();
                } else if (n.equals("getZombie") && d.equals("()Lzombie/characters/IsoZombie;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getZombie", MethodTypeDesc.of(zombie, sq)).areturn();
                } else if (n.equals("getPlayer") && d.equals("()Lzombie/characters/IsoPlayer;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getPlayer", MethodTypeDesc.of(player, sq)).areturn();
                } else if (n.equals("getGenerator") && d.equals("()Lzombie/iso/objects/IsoGenerator;")) {
                    code = cb -> cb.aload(0).invokestatic(self, "getGenerator", MethodTypeDesc.of(gen, sq)).areturn();
                }
                if (code != null) {
                    count[0]++;
                    Consumer<CodeBuilder> fn = code;
                    classBuilder.transformMethod(mm, (mb, me) -> {
                        if (me instanceof CodeModel) mb.withCode(fn);
                        else mb.with(me);
                    });
                    return;
                }
            }
            classBuilder.with(elem);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ct);
        return count[0] == 12 ? out : Miss.because("GridSquareListFast.rewrite: matched " + count[0] + " of 12 methods");
    }
}
