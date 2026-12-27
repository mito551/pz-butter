package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Locale;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import zombie.ZomboidFileSystem;
import zombie.core.Core;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.ModelInstanceRenderData;
import zombie.core.skinnedmodel.model.ModelInstanceRenderDataList;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;
import zombie.core.textures.SmartTexture;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.core.skinnedmodel.shader.Shader;
import zombie.core.textures.Texture;
import zombie.iso.Vector2;

/**
 * The render thread: all the frame's pictures in one pass. The bones, light and place of every zombie go to the card in one
 * buffer, then only "texture, mesh, draw"; the count is the game's basicEffect's. A zombie with an item on another shader draws
 * the old way. The trim at the picture's edge - by planes instead of the output window.
 */
final class Atlas {
    private Atlas() {}

    static final int MAXP = 8000, ZT = 15, PT = 3;   // vec4 numbers per zombie and per clothing item
    static volatile int parts, draws, pals;
    private static boolean dead, checked; private static final HashSet<String> told = new HashSet<>();
    public static volatile boolean atlasOn;

    /** By handle, not through hordeOpen: the game can load SmartTexture before its field can be opened. */
    private static final java.lang.invoke.VarHandle DIRTY;
    static {
        try { DIRTY = pzbutter.AddonGate.field(SmartTexture.class, "dirty", boolean.class); }
        catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    static boolean on() {
        if (dead || !atlasOn) return false;
        if (!checked) {
            checked = true;
            for (String f : new String[]{"basicEffect.vert", "basicEffect.frag", "basicEffect_static.vert"}) {
                String p = String.valueOf(ZomboidFileSystem.instance.getString("media/shaders/" + f)).replace('\\', '/').toLowerCase(Locale.ROOT);
                if (p.contains("/mods/") || p.contains("/workshop/")) { dead = true; pzbutter.Log.say("horde render: the shader " + f + " is replaced by a mod, the pictures draw the old way"); }
            }
            if (!dead && GL11.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE) < (1 << 20)) dead = true;
        }
        return !dead;
    }

    private static final Job[] jb = new Job[512]; private static int nj, np;
    private static FloatBuffer d = BufferUtils.createFloatBuffer(1 << 18); private static int at;   // at - the next free vec4
    private static final long[] key = new long[MAXP]; private static final int[] vao = new int[MAXP], num = new int[MAXP], cul = new int[MAXP], zb = new int[MAXP];
    private static final float[] fl = new float[MAXP * PT * 4]; private static final Texture[] tx = new Texture[MAXP]; private static final Page[] pg = new Page[MAXP];
    private static final ArrayList<Page> pages = new ArrayList<>();
    private static final Matrix4f PV = new Matrix4f(), m = new Matrix4f(); private static final Vector2 uv = new Vector2();
    private static final IdentityHashMap<VertexBufferObject.Vbo, Integer> vaos = new IdentityHashMap<>();
    private static int prog, clear, uBase, uFirst, buf, tbo, empty;

    static {
        new Matrix4f().setOrtho(-Page.W / 3840f, Page.W / 3840f, -Page.DOWN / 1920f, Page.UP / 1920f, -10f, 10f)
            .mul(new Matrix4f().scaling(Core.scale).rotate((float) (Math.PI / 6), 1, 0, 0).rotate((float) (Math.PI * 3 / 4), 0, 1, 0).scale(-1.5f, 1.5f, 1.5f), PV);
    }

    static void begin() { nj = np = at = 0; pages.clear(); }

    private static void room(int v) {
        int need = (at + v) * 4;
        if (d.capacity() < need) { FloatBuffer n = BufferUtils.createFloatBuffer(need * 2); n.put(0, d, 0, at * 4); d = n; }
    }

    private static void tell(String s) {
        if (told.size() < 20 && told.add(s)) pzbutter.Log.say("horde render: a picture the old way - " + s);
    }

    /** true - the picture goes in the shared pass; the clothing is already assembled, the model ready. The textures are read here, before the atlas binds. */
    static boolean add(Job j) {
        ModelSlotRenderData sd = j.sd;
        if (sd.animPlayer == null || sd.alpha < 0.01f || sd.debugChunkState || nj == jb.length) return false;
        ModelInstanceRenderDataList l = sd.getModelData(); int n = l.size();
        if (n == 0 || n > 60 || np + n > MAXP) return false;
        for (int i = 0; i < n; i++) {
            ModelInstanceRenderData p = l.get(i); Shader e = p.model.effect;
            if (e == null) { tell("the shader is not there yet"); return false; }
            if (e.isInstanced() || !e.getName().equals("basicEffect")) { tell("the shader " + e.getName()); return false; }
            if (!p.model.isStatic && (p.matrixPalette == null || !p.matrixPaletteValid)) { tell("no bones"); return false; }
            if (p.model.isStatic != e.isStatic()) { tell("the mesh's look"); return false; }
        }
        Slot s = j.slot; Page g = s.page;
        int was = np, at0 = at; int pi = pages.indexOf(g); if (pi < 0) { pi = pages.size(); pages.add(g); }
        room(ZT); int z = at; at += ZT;
        FloatBuffer dd = Atlas.d; int o = z * 4;
        PV.rotate(sd.animPlayerAngle + (float) Math.PI, 0, 1, 0, m).translate(0, -0.48f, 0);
        if (sd.finalScale != 1f) m.scale(sd.finalScale);
        float hw = g.tw / (float) Page.SIZE, hh = g.th / (float) Page.SIZE,
            cx = (s.px + g.tw * 0.5f) * 2f / Page.SIZE - 1f, cy = (s.py + g.th * 0.5f) * 2f / Page.SIZE - 1f;
        dd.put(o, m.m00() * hw); dd.put(o + 1, m.m10() * hw); dd.put(o + 2, m.m20() * hw); dd.put(o + 3, m.m30() * hw + cx);
        dd.put(o + 4, m.m01() * hh); dd.put(o + 5, m.m11() * hh); dd.put(o + 6, m.m21() * hh); dd.put(o + 7, m.m31() * hh + cy);
        dd.put(o + 8, m.m02()); dd.put(o + 9, m.m12()); dd.put(o + 10, m.m22()); dd.put(o + 11, 0f);
        dd.put(o + 12, cx); dd.put(o + 13, cy); dd.put(o + 14, hw); dd.put(o + 15, hh);   // the anchor point's depth is always 0.5
        int nl = 0;
        for (int i = 0; i < 5; i++) if (light(sd, sd.effectLights[i], o + 20 + nl * 8)) nl++;
        dd.put(o + 16, sd.ambientR * 0.45f); dd.put(o + 17, sd.ambientG * 0.45f); dd.put(o + 18, sd.ambientB * 0.45f); dd.put(o + 19, nl);
        FloatBuffer last = null, prev = null; int lastAt = 0, prevAt = 0;
        for (int i = 0; i < n; i++) {
            ModelInstanceRenderData p = l.get(i); var mi = p.modelInstance;
            Texture t = mi.tex != null ? mi.tex : mi.model.tex;
            if (t == null) continue;
            Texture t2 = mi.tex != null ? mi.tex : p.model.tex; if (t2 != null) t = t2;
            VertexBufferObject vb = p.model.mesh.vb; if (vb == null || vb.handle == null) continue;
            int va = vao(vb, p.model.isStatic);
            if (va == 0) { np = was; at = at0; tell("the mesh's format " + p.model.name); return false; }
            if (t instanceof SmartTexture st && (boolean) DIRTY.get(st)) st.bind();
            int b;
            if (p.model.isStatic) { room(4); b = at; at += 4; p.xfrm.get(b * 4, Atlas.d); }
            else {
                FloatBuffer q = p.matrixPalette; int c = q.limit(); q.position(0);
                if (last != null && (q == last || last.limit() == c && last.get(0) == q.get(0) && last.get(3) == q.get(3) && last.mismatch(q) < 0)) b = lastAt;
                else if (prev != null && (q == prev || prev.limit() == c && prev.get(0) == q.get(0) && prev.get(3) == q.get(3) && prev.mismatch(q) < 0)) b = prevAt;
                else { room(c / 4); b = at; at += c / 4; Atlas.d.put(b * 4, q, 0, c); pals++; prev = last; prevAt = lastAt; last = q; lastAt = b; }
            }
            int k = np++, f = k * PT * 4;
            t.getUVScale(uv);
            fl[f] = b; fl[f + 1] = p.model.isStatic ? 1 : 0; fl[f + 2] = z; fl[f + 3] = p.hue;
            fl[f + 4] = mi.tintR; fl[f + 5] = mi.tintG; fl[f + 6] = mi.tintB; fl[f + 7] = sd.alpha;
            fl[f + 8] = uv.x; fl[f + 9] = uv.y; fl[f + 10] = p.ignoreLighting ? 1 : 0; fl[f + 11] = 0;
            cul[k] = mi.modelScript == null || mi.modelScript.cullFace == -1 ? 1028 : mi.modelScript.cullFace;
            vao[k] = va; num[k] = vb.handle.numElements; tx[k] = t; pg[k] = g;
            key[k] = (long) pi << 57 | (long) i << 51 | (long) (cul[k] & 3) << 49 | (long) (va & 0xffff) << 33 | (long) (t.getID() & 0xfffff) << 13 | k;
        }
        zb[nj] = z; jb[nj++] = j;
        return true;
    }

    /** Shader.setLight: the direction in the model's axes and the distance-attenuated colour. */
    private static boolean light(ModelSlotRenderData sd, ModelInstance.EffectLight e, int o) {
        float r = e.r, g = e.g, b = e.b;
        if (r + g + b == 0f || e.radius <= 0f) return false;
        float a = sd.animPlayerAngle, x = e.x, y = e.y, z = e.z;
        boolean turn = !Float.isNaN(a);
        if (turn) { x -= sd.x; y -= sd.y; z -= sd.z; }
        float len = (float) Math.sqrt(x * x + y * y + z * z);
        if (len < 1e-4f) { x = 0; y = 0; z = 1; } else { x /= len; y /= len; z /= len; }
        if (turn) { float c = (float) Math.cos(-a), s = (float) Math.sin(-a), vx = x, vy = y; x = vx * c - vy * s; y = vx * s + vy * c; }
        float k = Math.max(0f, Math.min(1f, 1f - len / e.radius));
        d.put(o, -x); d.put(o + 1, z); d.put(o + 2, y); d.put(o + 3, 0f);
        d.put(o + 4, c01(r * k)); d.put(o + 5, c01(g * k)); d.put(o + 6, c01(b * k)); d.put(o + 7, 0f);
        return true;
    }

    private static float c01(float v) { return v < 0f ? 0f : v > 1f ? 1f : v; }

    private static int vao(VertexBufferObject vb, boolean st) {
        VertexBufferObject.Vbo h = vb.handle;
        Integer v = vaos.get(h); if (v != null) return v;
        int id = 0;
        if (!h.faceDataOnly && h.vboId != 0 && h.eboId != 0) {
            if (vaos.size() > 4000) forget();
            id = GL30.glGenVertexArrays();
            GL30.glBindVertexArray(id);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, h.vboId);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, h.eboId);
            int got = 0;
            for (VertexBufferObject.VertexElement e : vb.vertexFormat.elements) {
                int a, c = 4;
                switch (e.type) {
                    case VertexArray -> { a = 0; c = 3; }
                    case NormalArray -> { a = 1; c = 3; }
                    case BlendWeightArray -> a = 2;
                    case BlendIndexArray -> a = 3;
                    case TextureCoordArray -> { a = 4; c = 2; }
                    default -> a = -1;
                }
                if (a < 0 || (got >> a & 1) != 0) continue;
                got |= 1 << a;
                GL20.glVertexAttribPointer(a, c, GL11.GL_FLOAT, a == 1, h.vertexStride, (long) e.byteOffset);
                GL20.glEnableVertexAttribArray(a);
            }
            GL30.glBindVertexArray(0);
            int need = st ? 0b10011 : 0b11111;
            if ((got & need) != need) { GL30.glDeleteVertexArrays(id); id = 0; }
        }
        vaos.put(h, id);
        return id;
    }

    private static void forget() {
        for (int v : vaos.values()) if (v != 0) GL30.glDeleteVertexArrays(v);
        vaos.clear();
    }

    /** Draws what was gathered. After a failure - the old way until the game restarts. */
    static void flush() {
        if (nj == 0) return;
        if (prog == 0) program();
        Arrays.sort(key, 0, np);
        room(np * PT);
        int first = at;
        for (int i = 0; i < np; i++) { int k = (int) (key[i] & 0x1fff); d.put((at + i * PT) * 4, fl, k * PT * 4, PT * 4); }
        at += np * PT;
        d.position(0).limit(at * 4);
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buf); GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, d, GL15.GL_STREAM_DRAW); d.clear();
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE1); GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);
        GL13.glActiveTexture(GL13.GL_TEXTURE0); GL11.glEnable(GL11.GL_TEXTURE_2D); Texture.lastTextureID = -1;
        GL11.glDisable(GL11.GL_STENCIL_TEST); GL11.glDisable(GL11.GL_SCISSOR_TEST); GL11.glColorMask(true, true, true, true);
        GL11.glDepthMask(true); GL11.glDepthRange(0, 1); GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glAlphaFunc(GL11.GL_GREATER, 0.01f);
        int i = 0;
        try {
            for (int pi = 0; pi < pages.size(); pi++) {
                Page g = pages.get(pi); g.bind(); GL11.glViewport(0, 0, Page.SIZE, Page.SIZE);
                GL11.glDisable(GL11.GL_CULL_FACE); GL11.glDisable(GL11.GL_BLEND); GL11.glDisable(GL11.GL_ALPHA_TEST);
                GL11.glDepthFunc(GL11.GL_ALWAYS);
                for (int c = 0; c < 4; c++) GL11.glDisable(GL30.GL_CLIP_DISTANCE0 + c);
                GL20.glUseProgram(clear); GL30.glBindVertexArray(empty);
                for (int k = 0; k < nj; k++) if (jb[k].slot.page == g) { GL20.glUniform1i(uFirst, zb[k] + 3); GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4); }
                GL11.glEnable(GL11.GL_BLEND); GL11.glEnable(GL11.GL_ALPHA_TEST); GL11.glDepthFunc(GL11.GL_LESS);
                for (int c = 0; c < 4; c++) GL11.glEnable(GL30.GL_CLIP_DISTANCE0 + c);
                GL20.glUseProgram(prog);
                int va = -1, cu = -1; Texture t = null;
                while (i < np && (int) (key[i] >>> 57) == pi) {
                    int k = (int) (key[i] & 0x1fff), e = i + 1;
                    while (e < np && key[e] >>> 49 == key[i] >>> 49) {
                        int q = (int) (key[e] & 0x1fff);
                        if (vao[q] != vao[k] || tx[q] != tx[k] || cul[q] != cul[k]) break;
                        e++;
                    }
                    if (cul[k] != cu) {
                        if (cul[k] == 0) GL11.glDisable(GL11.GL_CULL_FACE);
                        else { GL11.glEnable(GL11.GL_CULL_FACE); GL11.glCullFace(cul[k]); }
                        cu = cul[k];
                    }
                    if (vao[k] != va) GL30.glBindVertexArray(va = vao[k]);
                    if (tx[k] != t) (t = tx[k]).bind();
                    GL20.glUniform1i(uBase, first + i * PT);
                    if (e - i == 1) GL11.glDrawElements(GL11.GL_TRIANGLES, num[k], GL11.GL_UNSIGNED_INT, 0L);
                    else GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, num[k], GL11.GL_UNSIGNED_INT, 0L, e - i);
                    draws++; i = e;
                }
            }
            for (int k = 0; k < nj; k++) { Job j = jb[k]; j.sd.rendered = j.sd.ready; j.done(); }
        } finally {
            parts += np;
            for (int c = 0; c < 4; c++) GL11.glDisable(GL30.GL_CLIP_DISTANCE0 + c);
            GL30.glBindVertexArray(0); GL20.glUseProgram(0);
            GL13.glActiveTexture(GL13.GL_TEXTURE1); GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0); Texture.lastTextureID = -1;
            Arrays.fill(tx, 0, np, null); Arrays.fill(pg, 0, np, null); Arrays.fill(jb, 0, nj, null);
            nj = np = 0;
        }
    }

    static void fail(Throwable t) {
        dead = true;
        Crowd.guard.fail(t);
        pzbutter.Log.say("horde render: the shared picture pass is off, the old way draws");
    }

    private static final String HEAD = "#version 330 compatibility\nuniform samplerBuffer D; ";
    private static final String VS = HEAD + """
        uniform int uBase; layout(location=0) in vec3 aPos; layout(location=1) in vec3 aNor; layout(location=2) in vec4 aW; layout(location=3) in vec4 aI; layout(location=4) in vec2 aUv;
        out vec3 nor; out vec2 uv; flat out int Z; flat out vec4 tint; flat out vec2 hl; out float gl_ClipDistance[4];
        vec4 T(int i){ return texelFetch(D,i); }
        void main(){ int P=uBase+gl_InstanceID*3; vec4 a=T(P), c=T(P+2); tint=T(P+1); hl=vec2(a.w,c.z); Z=int(a.z); int B=int(a.x); vec4 r0=vec4(0),r1=vec4(0),r2=vec4(0);
          if(a.y>0.5){ r0=T(B); r1=T(B+1); r2=T(B+2); }
          else for(int k=0;k<4;k++){ float w=aW[k]; if(w>0.0){ int b=B+int(aI[k])*4; r0+=T(b)*w; r1+=T(b+1)*w; r2+=T(b+2)*w; } }
          vec4 p=vec4(aPos,1.0); p=vec4(dot(r0,p),dot(r1,p),dot(r2,p),1.0); nor=vec3(dot(r0.xyz,aNor),dot(r1.xyz,aNor),dot(r2.xyz,aNor)); uv=aUv*c.xy;
          vec4 q=T(Z+3); vec3 o=vec3(dot(T(Z),p),dot(T(Z+1),p),dot(T(Z+2),p)); vec2 s=o.xy-q.xy; gl_ClipDistance[0]=q.z+s.x; gl_ClipDistance[1]=q.z-s.x; gl_ClipDistance[2]=q.w+s.y; gl_ClipDistance[3]=q.w-s.y; gl_Position=vec4(o,1.0); }""";
    private static final String FS = HEAD + """
        uniform sampler2D S; in vec3 nor; in vec2 uv; flat in int Z; flat in vec4 tint; flat in vec2 hl;
        vec3 hsv(vec3 c){ vec4 K=vec4(0.0,-1.0/3.0,2.0/3.0,-1.0); vec4 p=mix(vec4(c.bg,K.wz),vec4(c.gb,K.xy),step(c.b,c.g)); vec4 q=mix(vec4(p.xyw,c.r),vec4(c.r,p.yzx),step(p.x,c.r)); float d=q.x-min(q.w,q.y); return vec3(abs(q.z+(q.w-q.y)/(6.0*d+1e-10)),d/(q.x+1e-10),q.x); }
        vec3 rgb(vec3 c){ vec4 K=vec4(1.0,2.0/3.0,1.0/3.0,3.0); vec3 p=abs(fract(c.xxx+K.xyz)*6.0-K.www); return c.z*mix(K.xxx,clamp(p-K.xxx,0.0,1.0),c.y); }
        void main(){ vec4 t=texture(S,uv); if(t.a<0.01) discard; vec3 c=t.rgb; if(hl.x!=0.0){ c=hsv(c); c.x+=hl.x; c=rgb(c); }
          vec4 a=texelFetch(D,Z+4); vec3 n=normalize(nor), l=vec3(0); int k=int(a.w); for(int i=0;i<k;i++) l+=texelFetch(D,Z+6+i*2).rgb*max(dot(n,normalize(texelFetch(D,Z+5+i*2).xyz)),0.0); l+=hl.y>0.5?vec3(1.0):a.rgb;
          gl_FragColor=vec4(c*tint.rgb*min(l,vec3(1.0)),tint.a*t.a); }""";
    private static final String CV = HEAD + "uniform int uFirst; void main(){ vec4 q=texelFetch(D,uFirst); vec2 k=vec2(float(gl_VertexID&1),float(gl_VertexID>>1))*2.0-1.0; gl_Position=vec4(q.xy+q.zw*k,1.0,1.0); }";
    private static final String CF = "#version 330 compatibility\nvoid main(){ gl_FragColor=vec4(0.0); }";

    private static int link(String v, String f) {
        int p = GL20.glCreateProgram();
        for (int i = 0; i < 2; i++) {
            int s = GL20.glCreateShader(i == 0 ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER);
            GL20.glShaderSource(s, i == 0 ? v : f); GL20.glCompileShader(s);
            if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) throw new IllegalStateException("the pictures' shader: " + GL20.glGetShaderInfoLog(s));
            GL20.glAttachShader(p, s); GL20.glDeleteShader(s);
        }
        GL20.glLinkProgram(p);
        if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) throw new IllegalStateException("the pictures' program: " + GL20.glGetProgramInfoLog(p));
        GL20.glUseProgram(p); GL20.glUniform1i(GL20.glGetUniformLocation(p, "D"), 1);
        return p;
    }

    private static void program() {
        clear = link(CV, CF); uFirst = GL20.glGetUniformLocation(clear, "uFirst");
        int p = link(VS, FS); uBase = GL20.glGetUniformLocation(p, "uBase");
        GL20.glUniform1i(GL20.glGetUniformLocation(p, "S"), 0);
        empty = GL30.glGenVertexArrays();
        buf = GL15.glGenBuffers(); GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buf); GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, 1024L, GL15.GL_STREAM_DRAW);
        tbo = GL11.glGenTextures(); GL13.glActiveTexture(GL13.GL_TEXTURE1); GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, tbo);
        GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buf);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        prog = p;
        pzbutter.Log.say("horde render: the shared picture pass is ready");
    }
}
