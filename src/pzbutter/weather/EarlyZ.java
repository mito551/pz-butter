package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * puddleEarlyZ and fogEarlyZ: the puddle and fog shaders write gl_FragDepth = vDepth, a per-vertex depth the vertex shader passes on
 * unchanged. A fragment shader that writes its depth turns the GPU's early depth test off, so every hidden puddle or fog pixel runs
 * the whole shader before the depth test rejects it. Here the vertex shader puts that depth into gl_Position.z instead (mapped
 * through gl_DepthRange, so the rasterised window depth is the value stock wrote; clamped into the range as gl_FragDepth is) and the
 * fragment shader no longer writes it. The geometry is screen-aligned (z 0, w 1), so the interpolated depth is the same.
 * <p>The source comes through ShaderUnit.compile's loadShaderFile (the include-processed text); a fragment unit loses its depth write
 * only when the vertex unit of the same program name was patched first (ShaderProgram compiles its vertex units before its fragment
 * units). Anything not matching the stock text exactly once is left alone; a vertex-only patch is harmless (gl_FragDepth wins).
 */
public final class EarlyZ {
    private EarlyZ() {}

    static final Guard puddleGuard = new Guard("puddleEarlyZ"), fogGuard = new Guard("fogEarlyZ");
    static final String UNIT = "zombie/core/opengl/ShaderUnit";

    /** Program names (file stem) whose vertex unit was patched this session. */
    private static final Set<String> patchedVert = ConcurrentHashMap.newKeySet();
    static int vertPatched, fragPatched;

    private static final Pattern VDEPTH = Pattern.compile("(vDepth\\s*=\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*;)");
    private static final Pattern FRAGDEPTH = Pattern.compile("gl_FragDepth\\s*=\\s*vDepth\\s*;");

    static void init() { puddleGuard.arm(); fogGuard.arm(); patchedVert.clear(); }

    /** The rewrite: ShaderUnit.compile hands loadShaderFile's text to {@link #source} before using it. */
    static byte[] compileHook(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(UNIT)) return pzbutter.Miss.because("EarlyZ.compileHook: !m.thisClass().asInternalName().equals(UNIT)");
        String desc = "(Ljava/lang/String;Ljava/util/ArrayList;)Ljava/lang/String;";
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            cb.with(e);
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(UNIT) && i.name().equalsString("loadShaderFile")
                && i.typeSymbol().descriptorString().equals(desc)) {
                hits[0]++;
                cb.aload(0).invokestatic(ClassDesc.of("pzbutter.EarlyZ"), "source",
                    MethodTypeDesc.ofDescriptor("(Ljava/lang/String;Lzombie/core/opengl/ShaderUnit;)Ljava/lang/String;"));
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("compile") && x.methodType().equalsString("()Z"), ct));
        return hits[0] == 1 ? out : null;
    }

    /** ShaderUnit.compile, after loadShaderFile: the text to compile. Never throws; null stays null. */
    public static String source(String code, zombie.core.opengl.ShaderUnit unit) {
        if (code == null || (!puddleGuard.on && !fogGuard.on)) return code;
        try {
            String stem = stem(unit.getFileName());
            Guard g = guardFor(stem);
            if (g == null || !g.on) return code;
            boolean vert = unit.getType() == zombie.core.opengl.ShaderUnit.Type.Vert;
            boolean frag = unit.getType() == zombie.core.opengl.ShaderUnit.Type.Frag;
            if (vert) {
                String out = patchVert(code);
                if (out != null) { patchedVert.add(stem); vertPatched++; Log.say(g.name + ": " + stem + " vertex depth from gl_Position"); return out; }
            } else if (frag && patchedVert.contains(stem)) {
                String out = patchFrag(code);
                if (out != null) { fragPatched++; Log.say(g.name + ": " + stem + " fragment no longer writes gl_FragDepth (early-Z on)"); return out; }
            }
            return code;
        } catch (Throwable t) { puddleGuard.fail(t); fogGuard.fail(t); return code; }
    }

    /** The puddle programs (puddles, puddles_hq, _mq, _lq, ...) and the fog program; others are not touched. */
    static Guard guardFor(String stem) {
        if (stem.startsWith("puddles")) return puddleGuard;
        if (stem.equals("fog")) return fogGuard;
        return null;
    }

    static String stem(String fileName) {
        String s = fileName.replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1);
        int dot = s.indexOf('.');
        return dot < 0 ? s : s.substring(0, dot);
    }

    /**
     * After the one "vDepth = X;" that follows the gl_Position write: gl_Position.z carries X in clip space. Null unless there is exactly
     * one such assignment and gl_Position is written before it.
     */
    static String patchVert(String code) {
        Matcher mt = VDEPTH.matcher(code);
        if (!mt.find()) return null;
        int start = mt.start(), at = mt.end();
        String depth = mt.group(2);
        if (mt.find()) return null;
        // gl_Position is written before the depth and never after it (a later write would drop the z set here)
        if (code.lastIndexOf("gl_Position", start) < 0 || code.indexOf("gl_Position", at) >= 0) return null;
        String line = "\n    gl_Position.z = (gl_DepthRange.diff == 0.0 ? 0.0 : (clamp(" + depth
            + ", min(gl_DepthRange.near, gl_DepthRange.far), max(gl_DepthRange.near, gl_DepthRange.far)) - gl_DepthRange.near)"
            + " / gl_DepthRange.diff * 2.0 - 1.0) * gl_Position.w;   // PZ Butter early-Z\n";
        return code.substring(0, at) + line + code.substring(at);
    }

    /** Every "gl_FragDepth = vDepth;" removed; null unless there was at least one and no other gl_FragDepth write is left. */
    static String patchFrag(String code) {
        Matcher mt = FRAGDEPTH.matcher(code);
        if (!mt.find()) return null;
        String out = mt.replaceAll("/* PZ Butter early-Z: depth from the vertex */");
        return out.contains("gl_FragDepth") ? null : out;
    }
}
