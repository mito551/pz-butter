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
 * tell the GL shadow, {@code texParamCache} and {@code bakeNoSyncState} that nothing they knew survives. Switched on by whoever feeds or reads
 * those caches ({@code glCounters}, {@code fogPass}, {@code rainTilesInstanced}, {@code bakeNoSyncState}, {@code texParamCache}).
 *
 * <p>{@link ModPremain} also rewrites third-party mod classes (such as Real Water) as they load, since {@link #CLASSES} only lists the game jar.
 */
public final class GlPops {
    private static final byte[] POP_ATTRIB_ASCII = ModPremain.ascii("glPopAttrib");
    private static final byte[] POP_CLIENT_ASCII = ModPremain.ascii("glPopClientAttrib");

    private GlPops() {}

    /** vp.glStateShadow is switched on ({@link VpGlShadow}): pushes are reported too. Read here because the premain asks: VpGlShadow would load the add-ons. */
    public static final boolean MORE = AddonGate.shippedOn("vp", "glStateShadow");

    public static void pushAttrib(int mask) {
        org.lwjgl.opengl.GL11.glPushAttrib(mask);
        try { VpGlShadow.pushed(mask); } catch (Throwable t) { VpGlShadow.gate.fail(t); }
    }

    public static void popAttrib() {
        org.lwjgl.opengl.GL11.glPopAttrib();
        after(false);
    }

    public static void popClientAttrib() {
        org.lwjgl.opengl.GL11.glPopClientAttrib();
        after(true);
    }

    static void after(boolean client) {
        try {
            if (Threads.render()) GlShadow.popped();
            if (!MORE || VpGlShadow.popped(client)) NoSync.onPopAttrib();
        } catch (Throwable ignored) { }
    }

    /** True when any game-class pop rewrite is on this launch: the mod-class pass serves the same caches, so it follows the same switches. */
    static boolean wanted() {
        return Rewrites.ALL.stream().anyMatch(r -> CLASS_SET.contains(r.cls()) && r.enabled());
    }

    static final ModPremain.Rule RULE = new ModPremain.Rule() {
        @Override public String tag() { return "glPops"; }
        @Override public byte[] apply(String name, byte[] bytes, ClassLoader loader) {
            return ModPremain.isModClass(name) && mentionsPop(bytes) ? rewrite(bytes, loader) : null;
        }
    };

    private static final java.util.Set<String> SEEN = java.util.Set.of("glEnable", "glDisable", "glIsEnabled", "glEnablei", "glDisablei", "glActiveTexture", "glBindTexture", "glBindTextureUnit",
        "glBindTextures", "glDeleteTextures", "glBindBuffer", "glDeleteBuffers", "glBindVertexArray", "glDeleteVertexArrays", "glDepthMask", "glDepthFunc", "glScissor", "glViewport", "glUseProgram",
        "glBindFramebuffer", "glGetInteger", "glGetIntegerv", "glGetBoolean", "glGetIntegeri", "glBindBufferBase", "glBindBufferRange", "glBindBuffersBase", "glBindBuffersRange", "glBindSampler", "glBindSamplers",
        "glDeleteSamplers", "glBlendFunc", "glBlendFuncSeparate", "glBlendEquation", "glBlendEquationSeparate", "glBlendFunci", "glBlendFuncSeparatei", "glBlendEquationi", "glBlendEquationSeparatei");

    /** vp.glStateShadow: a mod that calls LWJGL's inner classes (GL11C) goes through the wrappers (GL11) our hooks sit on; those call the inner class themselves. */
    static final ModPremain.Rule WRAPPERS = new ModPremain.Rule() {
        @Override public String tag() { return "glWrappers"; }
        @Override public byte[] apply(String name, byte[] bytes, ClassLoader loader) {
            if (!ModPremain.isModClass(name) || !ModPremain.containsAscii(bytes, ModPremain.ascii("org/lwjgl/opengl/GL"))) return null;
            ClassModel m = ClassFile.of().parse(bytes);
            int[] sites = new int[1];
            byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(mm -> true, (cb, e) -> {
                if (e instanceof InvokeInstruction i && SEEN.contains(i.name().stringValue()) && i.owner().asInternalName().matches("org/lwjgl/opengl/GL\\d+C")) {
                    String owner = i.owner().asInternalName();
                    sites[0]++;
                    cb.invokestatic(ClassDesc.ofInternalName(owner.substring(0, owner.length() - 1)), i.name().stringValue(), i.typeSymbol());
                } else cb.with(e);
            }));
            return sites[0] > 0 ? out : null;
        }
    };

    private static boolean mentionsPop(byte[] bytes) {
        return ModPremain.containsAscii(bytes, POP_ATTRIB_ASCII) || ModPremain.containsAscii(bytes, POP_CLIENT_ASCII);
    }

    /** True when the class file invokes org/lwjgl/opengl/GL*.glPopAttrib()V or glPopClientAttrib()V. */
    static boolean callsPop(byte[] classFile) {
        if (!mentionsPop(classFile)) return false;
        ClassModel m = ClassFile.of().parse(classFile);
        for (var mm : m.methods())
            if (mm.code().isPresent())
                for (CodeElement e : mm.code().get())
                    if (isPopCall(e)) return true;
        return false;
    }

    private static boolean isPopCall(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC
            && i.owner().asInternalName().startsWith("org/lwjgl/opengl/GL") && i.type().equalsString("()V")
            && (i.name().equalsString("glPopAttrib") || i.name().equalsString("glPopClientAttrib"));
    }

    private static boolean isPushCall(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC && i.owner().asInternalName().startsWith("org/lwjgl/opengl/GL")
            && i.type().equalsString("(I)V") && i.name().equalsString("glPushAttrib");
    }

    /** The game classes that call a pop (42.23 jar); every one that pushes also pops. */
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

    private static final java.util.Set<String> CLASS_SET = java.util.Set.of(CLASSES);

    /** Calls of the two pops become calls of the wrappers; null when the class has none (another game version). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        ClassDesc self = ClassDesc.of("pzbutter.GlPops");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        int[] sites = new int[1];
        CodeTransform ct = new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (isPopCall(e)) {
                    InvokeInstruction i = (InvokeInstruction) e;
                    sites[0]++;
                    cb.invokestatic(self, i.name().equalsString("glPopAttrib") ? "popAttrib" : "popClientAttrib", v);
                    return;
                }
                if (MORE && isPushCall(e)) { sites[0]++; cb.invokestatic(self, "pushAttrib", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int)); return; }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(mm -> true, ct));
        return sites[0] > 0 ? out : null;
    }
}
