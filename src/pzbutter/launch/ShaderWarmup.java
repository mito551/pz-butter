package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E15 shaderWarmup (split from BootFast and BootRewrites, C-442). */
public final class ShaderWarmup {
    private ShaderWarmup() {}

    static volatile boolean warmQueued;

    /** The distinct (shader name, static) pairs the model scripts name; the name as the model manager would modify it. Order of first sight. */
    static java.util.List<Object[]> shaderPairs(java.util.List<String[]> scripts, java.util.function.UnaryOperator<String> modify) {
        var seen = new java.util.LinkedHashMap<String, Object[]>();
        for (String[] s : scripts) {
            String n = modify.apply(s[0] == null || s[0].isEmpty() ? "basicEffect" : s[0]);
            boolean st = Boolean.parseBoolean(s[1]);
            seen.putIfAbsent(n + "|" + st, new Object[] {n, st});
        }
        return new java.util.ArrayList<>(seen.values());
    }

    /** One build job per pair, run by the render thread (a failed build is logged and the rest go on). */
    static void queueShaderPairs(java.util.List<Object[]> pairs, java.util.function.Consumer<Runnable> toRender, java.util.function.BiConsumer<String, Boolean> build) {
        for (Object[] p : pairs) {
            toRender.accept(() -> {
                try { build.accept((String) p[0], (Boolean) p[1]); } catch (Throwable t) { Log.say("shader warmup " + p[0] + ": " + t); }
            });
        }
    }

    /** GameLoadingState.enter: once per session, queue the model shaders so the first model of each kind does not compile one mid-play. */
    public static void shaderWarmup() {
        if (warmQueued) return;
        warmQueued = true;
        try {
            var mm = zombie.core.skinnedmodel.ModelManager.instance;
            var h = Game.lookup(zombie.core.skinnedmodel.ModelManager.class)
                .findVirtual(zombie.core.skinnedmodel.ModelManager.class, "modifyShaderName", java.lang.invoke.MethodType.methodType(String.class, String.class));
            var scripts = new java.util.ArrayList<String[]>();
            for (var s : zombie.scripting.ScriptManager.instance.getAllModelScripts()) scripts.add(new String[] {s.shaderName, String.valueOf(s.isStatic)});
            var pairs = shaderPairs(scripts, n -> { try { return (String) h.invoke(mm, n); } catch (Throwable t) { return n; } });
            queueShaderPairs(pairs, zombie.core.opengl.RenderThread::queueInvokeOnRenderContext,
                (n, st) -> zombie.core.skinnedmodel.shader.ShaderManager.instance.getOrCreateShader(n, st, false));
            Log.say("shader warmup: " + pairs.size() + " model shaders queued");
        } catch (Throwable t) {
            Log.say("shader warmup: " + t);
        }
    }

    static void resetWarmup() { warmQueued = false; }

    /** E15 shaderWarmup: GameLoadingState.enter queues the model shaders first. */
    static byte[] shaderWarmup(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IntroSkip.GLS)) return pzbutter.Miss.because("ShaderWarmup.shaderWarmup: !m.thisClass().asInternalName().equals(IntroSkip.GLS)");
        ClassDesc bf = ClassDesc.of("pzbutter.ShaderWarmup");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(bf, "shaderWarmup", MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
    }
}
