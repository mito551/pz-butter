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
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;

/**
 * C-317: {@code glPopAttrib} and {@code glPopClientAttrib} are native, so no advice can see them, yet they restore bindings, viewport and more
 * without a bind call. The 28 game classes that call them now call {@link #popAttrib} / {@link #popClientAttrib}, which do the same pop and then
 * tell the GL shadow, {@code texParamCache} and {@code bakeNoSyncState} that nothing they knew survives. Switched on by whoever feeds or reads
 * those caches ({@code glCounters}, {@code fogPass}, {@code rainTilesInstanced}, {@code bakeNoSyncState}, {@code texParamCache}).
 *
 * <p>{@link #install} also rewrites third-party mod classes (such as Real Water) as they load, since {@link #CLASSES} only lists the game jar.
 */
public final class GlPops implements ClassFileTransformer {
    private static final byte[] POP_ATTRIB_ASCII = "glPopAttrib".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] POP_CLIENT_ASCII = "glPopClientAttrib".getBytes(StandardCharsets.US_ASCII);

    private GlPops() {}

    public static void popAttrib() {
        org.lwjgl.opengl.GL11.glPopAttrib();
        after();
    }

    public static void popClientAttrib() {
        org.lwjgl.opengl.GL11.glPopClientAttrib();
        after();
    }

    static void after() {
        try {
            if (Threads.render()) GlShadow.popped();
            NoSync.onPopAttrib();
        } catch (Throwable ignored) { }
    }

    /** Premain, before any mod jar loads: rewrites glPopAttrib/glPopClientAttrib in non-game mod classes. */
    static void install(Instrumentation inst) {
        if (inst == null || !Settings.enabled) return;
        inst.addTransformer(new GlPops(), false);
    }

    static boolean modClass(String name) {
        if (name == null) return false;
        return !(name.startsWith("zombie/") || name.startsWith("pzbutter/") || name.startsWith("java/") || name.startsWith("javax/")
            || name.startsWith("jdk/") || name.startsWith("sun/") || name.startsWith("org/lwjgl/")
            || name.startsWith("me/zed_0xff/") || name.startsWith("net/bytebuddy/") || name.startsWith("se/krka/"));
    }

    private static boolean mentionsPop(byte[] bytes) {
        return bytes != null && (indexOf(bytes, POP_ATTRIB_ASCII) >= 0 || indexOf(bytes, POP_CLIENT_ASCII) >= 0);
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0, last = hay.length - needle.length; i <= last; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        if (redefining != null || !modClass(name) || !mentionsPop(bytes)) return null;
        try {
            ClassLoader l = loader == null ? ClassLoader.getSystemClassLoader() : loader;
            byte[] out = rewrite(bytes, l);
            if (out == null) return null;
            String bad = FastTransform.verifyError(out, l);
            if (bad != null) {
                Log.say("glPops: " + name + " does not verify, left stock: " + bad);
                return null;
            }
            return out;
        } catch (Throwable t) {
            Log.say("glPops: " + name + " left stock: " + t);
            return null;
        }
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
                if (isPopCall(e)) {
                    InvokeInstruction i = (InvokeInstruction) e;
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
