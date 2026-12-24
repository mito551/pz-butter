package pzbutter;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

/**
 * Four of Viewpoint's shaders do work whose result they then drop, or work the same thing out again. The text is changed as Viewpoint reads it: each
 * edit names what it replaces, and a file where one of them is not found exactly once (another version, somebody's own pack) stays as it is.
 * Measured on the card, old against new with the same inputs (RTX 3080, 2026-12-24): see each edit. No pixel moves by half a colour step.
 * Held (off): {@code vp.shaderGtaoFast}, {@code vp.shaderLightFast}, {@code vp.shaderLampShadowFast}, {@code vp.shaderCloudsFast}, as a property or in the overrides.
 */
public final class VpShaderFast {
    private VpShaderFast() {}

    /** One file: its switch, the checksum it must have (0: any) and pairs of old and new text. */
    record File(String id, AddonGate gate, int crc, String... pairs) {
        String mark() { return "// PZ Butter: vp." + id + "\n"; }
    }

    static final Map<String, File> FILES = Map.of(
        // 10 % of the pass. The bent normal is turned once instead of once a slice, a slice takes one sine for five, and no root is taken to divide by it
        "gtao.frag", new File("shaderGtaoFast", held("shaderGtaoFast"), 0,
            "bent += rotateFromTo(vec3(0.0, 0.0, 1.0), viewVec, vec3(dir.xy * t0, t1)) * projectedLength;\n  }\n", "bent += vec3(dir.xy * t0, t1) * projectedLength;\n  }\n  bent = rotateFromTo(vec3(0.0, 0.0, 1.0), viewVec, bent);\n",
            "float low0 = cos(angle + GTAO_HALF_PI), low1 = cos(angle - GTAO_HALF_PI);", "float sinAngle = sin(angle), low0 = -sinAngle, low1 = sinAngle;",
            "2.0 * h0 * sin(angle)", "2.0 * h0 * sinAngle",
            "2.0 * h1 * sin(angle)", "2.0 * h1 * sinAngle",
            "16.0 * sin(angle)", "16.0 * sinAngle",
            "log2(length(offset))", "log2(s * screenRadius)",
            "float dist0 = length(delta0), dist1 = length(delta1);", "float far0 = dot(delta0, delta0), far1 = dot(delta1, delta1), inv0 = inversesqrt(far0), inv1 = inversesqrt(far1), dist0 = far0 * inv0, dist1 = far1 * inv1;",
            "dot(delta0 / dist0, viewVec)", "dot(delta0, viewVec) * inv0",
            "dot(delta1 / dist1, viewVec)", "dot(delta1, viewVec) * inv1"),
        // 3 % of the pass: the snow's pixel size, breaks and tilted normal are only worked out on snow. Names move into a block, so only the text this was tested with
        "light.frag", new File("shaderLightFast", held("shaderLightFast"), 0xAA1CC337,
            "  float pixel = 2.0 * uCamera.w / float(textureSize(uDepth, 0).y)", "  vec3 shadeN = n, glintN = rain.normal, crystals = vec3(0.0);\n  float rough, f0;\n  if (snow) {\n  float pixel = 2.0 * uCamera.w / float(textureSize(uDepth, 0).y)",
            "  vec3 shadeN = snow ? snowNormal(place, snowN, soaked, seen) : n;\n  vec3 glintN = snow ? shadeN : rain.normal;\n  float rough = snow ? mix(snowRoughness(soaked, state), ROUGH_BROKEN, broken.amount)\n                     : wetRoughness(surfaceRoughness(albedo.a), rain);\n"
                + "  float f0 = snow ? mix(F0_PLAIN, F0_WATER, max(soaked, state.a)) : mix(surfaceF0(albedo.a), F0_WATER, rain.puddle);\n  vec3 crystals = vec3(0.0);\n  if (snow) {\n",
            "  shadeN = snowNormal(place, snowN, soaked, seen);\n  glintN = shadeN;\n  rough = mix(snowRoughness(soaked, state), ROUGH_BROKEN, broken.amount);\n  f0 = mix(F0_PLAIN, F0_WATER, max(soaked, state.a));\n",
            "* (1.0 + crystals.y) * broken.hollow;\n  }", "* (1.0 + crystals.y) * broken.hollow;\n  } else {\n    rough = wetRoughness(surfaceRoughness(albedo.a), rain);\n    f0 = mix(surfaceF0(albedo.a), F0_WATER, rain.puddle);\n  }"),
        // 33 % of the function: a lamp no light of which gets here needs no look into its shadow map, the smaller of the two is 0 already.
        // Not from uLampShadowFloor down: lib/shade.glsl also uses the value without that floor
        "lib/lamp_shadow.glsl", new File("shaderLampShadowFast", held("shaderLampShadowFast"), 0,
            "  return min(lampField(i, pos, n), lampShadow(i, pos, n));", "  float field = lampField(i, pos, n);\n  if (field <= 0.0) return field;\n  return min(field, lampShadow(i, pos, n));"),
        // 7 % of the function: of the two pictures of a cloud sheet only those that show are read
        "lib/clouds.glsl", new File("shaderCloudsFast", held("shaderCloudsFast"), 0,
            "  vec4 a = sheetImage(place, tile, alongView, acrossView);\n  vec4 b = sheetImage(place * mirror + vec2(0.4375, 0.3125) * tile, tile, alongView * mirror, acrossView * mirror);\n", "",
            "  return mix(a, b, smoothstep(0.4, 0.6, pick));", "  float share = smoothstep(0.4, 0.6, pick);\n  vec4 a = share < 1.0 ? sheetImage(place, tile, alongView, acrossView) : vec4(0.0);\n"
                + "  vec4 b = share > 0.0 ? sheetImage(place * mirror + vec2(0.4375, 0.3125) * tile, tile, alongView * mirror, acrossView * mirror) : vec4(0.0);\n  return mix(a, b, share);"));

    private static AddonGate held(String id) { return AddonGate.held(Addons.VP, id); }

    private static final Set<String> said = ConcurrentHashMap.newKeySet();

    /** Shaders.read: the text for this path. Its two versions call each other, so a text may come twice. */
    public static String patch(String path, String text) {
        File f = path == null || text == null ? null : FILES.get(path);
        if (f == null || !f.gate.on || text.endsWith(f.mark())) return text;
        String out = edited(f, text);
        if (said.add(path + text.length())) Log.say("PZ Butter Viewpoint: " + path + " (" + text.length() + " characters) " + (out == null ? "is not the text vp." + f.id + " knows, left as it is" : "changed by vp." + f.id));
        return out == null ? text : out;
    }

    /** Null when the text is another one. */
    static String edited(File f, String text) {
        if (f.crc != 0) {
            var c = new CRC32();
            c.update(text.getBytes(StandardCharsets.UTF_8));
            if ((int) c.getValue() != f.crc) return null;
        }
        String s = text;
        for (int i = 0; i < f.pairs.length; i += 2) {
            int at = s.indexOf(f.pairs[i]);
            if (at < 0 || s.indexOf(f.pairs[i], at + 1) >= 0) return null;
            s = s.substring(0, at) + f.pairs[i + 1] + s.substring(at + f.pairs[i].length());
        }
        return s + (s.endsWith("\n") ? "" : "\n") + f.mark();
    }
}
