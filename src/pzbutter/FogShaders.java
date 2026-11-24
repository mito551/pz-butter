package pzbutter;

/**
 * G3 fogPass: the GLSL of the batched fog pass. fog.frag is the game's own fog fragment shader (media/shaders/fog.frag) with the four values that
 * change from one rectangle to the next (rectangleInfo, the layer alpha screenInfo.w, cameraInfo.w) taken from vertex attributes instead of uniforms,
 * and gl_FragCoord read back at the full viewport's scale, because the pass draws into a smaller buffer.
 */
final class FogShaders {
    private FogShaders() {}

    static final String FOG_VERT = """
        #version 330
        layout (location = 0) in vec2 aPosition;
        layout (location = 1) in float aDepth;
        layout (location = 2) in vec4 aRect;
        layout (location = 3) in vec2 aExtra;
        uniform mat4 ModelViewProjection;
        out float vDepth;
        flat out vec4 vRect;
        flat out vec2 vExtra;
        void main(void) {
            gl_Position = ModelViewProjection * vec4(aPosition, 0.0, 1.0);
            vDepth = aDepth;
            vRect = aRect;
            vExtra = aExtra;
        }
        """;

    static final String FOG_FRAG = """
        #version 330
        uniform sampler2D NoiseTexture;
        uniform vec4 screenInfo;
        uniform vec4 textureInfo;
        uniform vec4 scalingInfo;
        uniform vec4 colorInfo;
        uniform vec4 worldOffset;
        uniform vec4 paramInfo;
        uniform vec4 cameraInfo;
        uniform vec2 uInvScale;
        uniform vec2 uOrigin;
        in float vDepth;
        flat in vec4 vRect;
        flat in vec2 vExtra;
        out vec4 fragColor;

        float fogNoise(in vec2 fcoord) {
            float scaling = 0.0008;
            vec2 uv = vec2(fcoord.x * screenInfo.x * scaling, fcoord.y * screenInfo.y * scaling) + worldOffset.xy * scaling;
            uv *= 0.25;
            float scalingMod = 0.00035;
            vec2 uv2 = vec2(uv.x + (scalingInfo.x * scalingMod), uv.y + (scalingInfo.y * scalingMod));
            float value = 0.0;
            float amplitude = 0.5;
            float ampTot = amplitude;
            vec4 tex1 = texture(NoiseTexture, uv2);
            value += amplitude * tex1.r;
            amplitude *= 0.5;
            ampTot += amplitude;
            scalingMod = 0.00070;
            uv2 = vec2(uv.x + (scalingInfo.x * scalingMod), uv.y + (scalingInfo.y * scalingMod));
            tex1 = texture(NoiseTexture, uv2);
            value += amplitude * tex1.g;
            amplitude *= 0.5;
            ampTot += amplitude;
            scalingMod = 0.00040;
            uv2 = vec2(uv.x + (scalingInfo.x * scalingMod), uv.y + (scalingInfo.y * scalingMod));
            uv2 *= 3.0;
            tex1 = texture(NoiseTexture, uv2);
            value += amplitude * tex1.b;
            value = 0.5 + (0.50 * (value / ampTot));
            return clamp(value, 0.0, 1.0);
        }

        float alphaBorders(in vec2 coord, in vec2 fcoord) {
            float borderAlpha = 1.0;
            float scaling = 0.00035;
            vec2 uv = vec2(fcoord.x * screenInfo.x * scaling, fcoord.y * screenInfo.y * scaling) + worldOffset.xy * scaling;
            uv.x += vExtra.y;
            uv.y += vExtra.y;
            vec4 tex1 = texture(NoiseTexture, uv);
            float n = tex1.a;
            tex1 = texture(NoiseTexture, uv + 0.5);
            float n2 = tex1.a;
            vec2 recCoord = vRect.xy / screenInfo.xy;
            vec2 recDim = vec2(vRect.z, vRect.w) / screenInfo.xy;
            recCoord.y = 1.0 - recCoord.y;
            vec2 p = vec2(coord);
            p.y = (recCoord.y - coord.y) / recDim.y;
            p.x = (coord.x - recCoord.x) / recDim.x;
            float height = paramInfo.x - ((paramInfo.x * 0.5) * n);
            borderAlpha = min(p.y / height, 1.0);
            height = paramInfo.y - ((paramInfo.y * 0.5) * n2);
            borderAlpha = min(max((1.0 - p.y) / height, 0.0), borderAlpha);
            float sidesWidth = (32.0 * textureInfo.w) / screenInfo.x;
            sidesWidth /= recDim.x;
            borderAlpha = min(max((1.0 - p.x) / sidesWidth, 0.0), borderAlpha);
            borderAlpha = min(p.x / sidesWidth, borderAlpha);
            scaling = 0.00085;
            uv = vec2(fcoord.x * screenInfo.x * scaling, fcoord.y * screenInfo.y * scaling) + worldOffset.xy * scaling;
            uv.x += vExtra.y;
            uv.y += vExtra.y;
            tex1 = texture(NoiseTexture, uv);
            n = tex1.a;
            borderAlpha += (1.0 - borderAlpha) * (n * borderAlpha);
            borderAlpha *= borderAlpha;
            return clamp(borderAlpha, 0.0, 1.0);
        }

        float alphaCircle(in float alpha, in float rad, in vec2 coord, in float zoom) {
            vec2 center = vec2(0.5, 0.5);
            center.x -= (worldOffset.z) / screenInfo.x;
            center.y += (worldOffset.w) / screenInfo.y;
            float dist = distance(coord.xy, center);
            float baseAlpha = smoothstep(0.01, 0.99, dist * rad * zoom);
            return alpha + ((1.0 - alpha) * baseAlpha);
        }

        void main() {
            vec2 fc = gl_FragCoord.xy * uInvScale + uOrigin;
            float zoom = screenInfo.z;
            vec2 coord = (vec2(fc.x - cameraInfo.x, fc.y - cameraInfo.y) * zoom) / screenInfo.xy;
            float alpha = alphaCircle(paramInfo.z, paramInfo.w, coord, zoom);
            vec2 fcoord = vec2(fc.x / (screenInfo.x / zoom), 1.0 - fc.y / (screenInfo.y / zoom));
            float layerAlpha = vExtra.x;
            float borderAlpha = alphaBorders(coord, fcoord);
            gl_FragDepth = vDepth;
            if (textureInfo.x >= 1.0) {
                float alp = clamp(textureInfo.z * alpha * borderAlpha * layerAlpha, 0.0, 1.0);
                fragColor = vec4(1.0, 1.0, 0.0, alp);
                return;
            }
            float n = fogNoise(fcoord);
            float alp = max(0.0, (n - 0.50) / 0.50);
            alp *= textureInfo.z * alpha * borderAlpha * layerAlpha;
            alp = clamp(alp, 0.0, 1.0);
            fragColor = vec4(n * colorInfo.r, n * colorInfo.g, n * colorInfo.b, alp);
        }
        """;

    /** One full-screen triangle from the vertex index; no buffer. */
    static final String FULL_VERT = """
        #version 330
        void main(void) {
            vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
        }
        """;

    /** The nearest depth of each block of the full-size scene depth, written as the reduced buffer's depth. */
    static final String REDUCE_FRAG = """
        #version 330
        uniform sampler2D uDepth;
        uniform vec2 uInvScale;
        uniform ivec2 uFullSize;
        void main(void) {
            ivec2 p = ivec2(gl_FragCoord.xy);
            ivec2 lo = ivec2(floor(vec2(p) * uInvScale));
            ivec2 hi = max(lo + 1, ivec2(floor(vec2(p + 1) * uInvScale)));
            hi = min(hi, uFullSize);
            float nearest = 1.0;
            for (int y = lo.y; y < hi.y; y++)
                for (int x = lo.x; x < hi.x; x++)
                    nearest = min(nearest, texelFetch(uDepth, ivec2(x, y), 0).r);
            gl_FragDepth = nearest;
        }
        """;

    /**
     * The fog buffer onto the scene, premultiplied. Below 100 percent a pixel whose own depth is not the reduced block's nearest depth (an edge of a
     * near object) takes its fog from the one buffer texel it falls in instead of the bilinear blend, so fog does not bleed across the edge.
     */
    static final String COMPOSITE_FRAG = """
        #version 330
        uniform sampler2D uFog;
        uniform sampler2D uSceneDepth;
        uniform sampler2D uReduced;
        uniform ivec2 uFullSize;
        uniform ivec2 uFogSize;
        uniform int uReduce;
        uniform ivec2 uOrigin;
        out vec4 fragColor;
        void main(void) {
            ivec2 p = ivec2(gl_FragCoord.xy) - uOrigin;
            vec2 uv = (vec2(p) + 0.5) / vec2(uFullSize);
            if (uReduce == 0) { fragColor = texelFetch(uFog, p, 0); return; }
            float dFull = texelFetch(uSceneDepth, p, 0).r;
            float dRed = texture(uReduced, uv).r;
            if (abs(dFull - dRed) < 1.0e-5) fragColor = texture(uFog, uv);
            else fragColor = texelFetch(uFog, min(ivec2(uv * vec2(uFogSize)), uFogSize - 1), 0);
        }
        """;
}
