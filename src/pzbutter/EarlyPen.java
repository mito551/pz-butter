package pzbutter;

import java.util.function.Consumer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjglx.opengl.Display;
import zombie.core.SpriteRenderer;
import zombie.core.fonts.AngelCodeFont;
import zombie.core.opengl.RenderThread;
import zombie.core.textures.Texture;

/**
 * The boot screen's pen while other mods' Java parts are still loading: plain OpenGL on the render thread, with the fonts the game has
 * loaded by then. A frame through the game (BootScreen.GamePen) starts its Lua, menu and time classes, and those mods have yet to patch them.
 * Every state it changes is put back: the game and our own GL caches believe what they set themselves.
 */
final class EarlyPen implements BootScreen.Pen {
    private EarlyPen() {}

    /** The first two are switched on for the frame, the rest off. */
    private static final int[] CAPS = {GL11.GL_TEXTURE_2D, GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_STENCIL_TEST, GL11.GL_SCISSOR_TEST, GL11.GL_ALPHA_TEST, GL11.GL_CULL_FACE};

    /** One frame, shown when this returns. */
    static void frame(int w, int h, Consumer<BootScreen.Pen> body) {
        RenderThread.invokeOnRenderContext(() -> {
            draw(w, h, body);
            try { Display.swapBuffers(); } catch (org.lwjglx.LWJGLException e) { throw new IllegalStateException(e); }
        });
    }

    /** On the render thread; the frame is drawn, not shown. */
    static void draw(int w, int h, Consumer<BootScreen.Pen> body) {
        boolean[] was = new boolean[CAPS.length];
        int[] view = new int[4];
        for (int i = 0; i < CAPS.length; i++) { was[i] = GL11.glIsEnabled(CAPS[i]); set(CAPS[i], i < 2); }
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, view);
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int src = GL11.glGetInteger(GL11.GL_BLEND_SRC), dst = GL11.glGetInteger(GL11.GL_BLEND_DST), mode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL20.glUseProgram(0);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glViewport(0, 0, w, h);
        GL11.glMatrixMode(GL11.GL_PROJECTION); GL11.glPushMatrix(); GL11.glLoadIdentity(); GL11.glOrtho(0, w, h, 0, -1, 1);
        GL11.glMatrixMode(GL11.GL_MODELVIEW); GL11.glPushMatrix(); GL11.glLoadIdentity();
        try {
            body.accept(new EarlyPen());
        } finally {
            GL11.glPopMatrix(); GL11.glMatrixMode(GL11.GL_PROJECTION); GL11.glPopMatrix(); GL11.glMatrixMode(mode);
            GL11.glViewport(view[0], view[1], view[2], view[3]);
            GL11.glBlendFunc(src, dst);
            GL11.glColor4f(1, 1, 1, 1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            Texture.lastTextureID = -1;   // as the game does after its own direct drawing: it binds anew
            SpriteRenderer.ringBuffer.restoreBoundTextures = true;
            GL20.glUseProgram(program);
            for (int i = 0; i < CAPS.length; i++) set(CAPS[i], was[i]);
        }
    }

    private static void set(int cap, boolean on) { if (on) GL11.glEnable(cap); else GL11.glDisable(cap); }

    @Override public void rect(int x, int y, int w, int h, float r, float g, float b) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(r, g, b, 1);
        quad(x, y, w, h, 0, 0, 0, 0);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
    }

    /** As AngelCodeFont.render lays a line out. */
    @Override public void text(AngelCodeFont font, double cx, double y, String s, double r, double g, double b) {
        GL11.glColor4f((float) r, (float) g, (float) b, 1);
        int x = (int) (cx - font.getWidth(s) / 2);
        AngelCodeFont.CharDef last = null;
        for (int i = 0; i < s.length(); i++) {
            int c = s.charAt(i);
            AngelCodeFont.CharDef d = font.chars[c < font.chars.length ? c : '?'];
            if (d == null || d.image == null) continue;
            if (last != null) x += last.getKerning(c);
            last = d;
            d.image.bind();   // also uploads a font page nobody has drawn from yet
            quad(x + d.xoffset, (int) y + d.yoffset, d.width, d.height, d.image.getXStart(), d.image.getYStart(), d.image.getXEnd(), d.image.getYEnd());
            x += d.xadvance;
        }
    }

    private static void quad(int x, int y, int w, int h, float u0, float v0, float u1, float v1) {
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(u0, v0); GL11.glVertex2f(x, y);
        GL11.glTexCoord2f(u0, v1); GL11.glVertex2f(x, y + h);
        GL11.glTexCoord2f(u1, v1); GL11.glVertex2f(x + w, y + h);
        GL11.glTexCoord2f(u1, v0); GL11.glVertex2f(x + w, y);
        GL11.glEnd();
    }
}
