package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * C-317: {@code glPopAttrib} and {@code glPopClientAttrib} are native, so no advice can see them, yet they restore bindings, viewport and more
 * without a bind call. The 28 game classes that call them now call {@link #popAttrib} / {@link #popClientAttrib}, which do the same pop and then
 * tell the GL shadow that nothing it knew survives. Switched on by whoever feeds the shadow (glCounters, fogPass, rainTilesInstanced).
 */
public final class GlPops {
    private GlPops() {}

    public static void popAttrib() {
        org.lwjgl.opengl.GL11.glPopAttrib();
        after();
    }

    public static void popClientAttrib() {
        org.lwjgl.opengl.GL11.glPopClientAttrib();
        after();
    }

    private static void after() {
        try { if (Threads.render()) GlShadow.popped(); } catch (Throwable ignored) { }
    }

    /** The game classes that call a pop (42.23 jar). */
    static final String[] CLASSES = {
        "zombie/characters/EquippedTextureCreator", "zombie/core/Core", "zombie/core/physics/PhysicsDebugRenderer",
        "zombie/core/rendering/RenderList", "zombie/core/rendering/RenderTarget",
        "zombie/core/skinnedmodel/advancedanimation/AnimatedModel", "zombie/core/skinnedmodel/DeadBodyAtlas",
        "zombie/core/skinnedmodel/DeadBodyAtlas$ClearAtlasTexture", "zombie/core/skinnedmodel/DeadBodyAtlas$RenderJob",
        "zombie/core/skinnedmodel/model/HeightTerrain", "zombie/core/skinnedmodel/model/IsoObjectModelDrawer",
        "zombie/core/skinnedmodel/model/ItemModelRenderer", "zombie/core/skinnedmodel/ModelManager",
        "zombie/core/skinnedmodel/model/ModelInstanceTextureCreator", "zombie/core/skinnedmodel/model/ModelSlotRenderData",
        "zombie/core/skinnedmodel/model/WorldItemAtlas$ClearAtlasTexture", "zombie/core/skinnedmodel/model/WorldItemAtlas$RenderJob",
        "zombie/core/textures/TextureCombiner", "zombie/iso/fboRenderChunk/FBORenderObjectOutline$Drawer",
        "zombie/iso/IsoPuddles$RenderToChunkTexture", "zombie/iso/weather/fx/WeatherParticleDrawer", "zombie/savefile/SavefileThumbnail",
        "zombie/spriteModel/TilesetImageCreator", "zombie/vehicles/UI3DScene$GridPlaneDrawer", "zombie/vehicles/UI3DScene$ModelDrawer",
        "zombie/vehicles/UI3DScene$OverlaysDrawer", "zombie/vehicles/UI3DScene$VehicleDrawer", "zombie/vispoly/VisibilityPolygon2$Drawer"};

    /** Calls of the two pops become calls of the wrappers; null when the class has none (another game version). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        ClassDesc self = ClassDesc.of("pzbutter.GlPops");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        int[] sites = new int[1];
        CodeTransform ct = new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC
                    && i.owner().asInternalName().startsWith("org/lwjgl/opengl/GL") && i.type().equalsString("()V")
                    && (i.name().equalsString("glPopAttrib") || i.name().equalsString("glPopClientAttrib"))) {
                    sites[0]++;
                    cb.invokestatic(self, i.name().equalsString("glPopAttrib") ? "popAttrib" : "popClientAttrib", v);
                    return;
                }
                cb.with(e);
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(mm -> true, ct));
        return sites[0] > 0 ? out : null;
    }
}
