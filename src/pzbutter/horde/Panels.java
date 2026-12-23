package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Locale;
import zombie.GameWindow;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.Styles.Style;
import zombie.core.opengl.GLState;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.input.GameKeyboard;
import zombie.input.Mouse;
import zombie.ui.UIElement;
import zombie.ui.UIElementInterface;
import zombie.ui.UIManager;

/** UI panels. A panel's draw commands are recorded and replayed without its Lua code; the code itself runs once in KEEP ms.
 *  Every frame still: the panel under the mouse, a pressed button or key, moving and resizing, text entry, the gamepad, the 3D
 *  view inside a panel, the inventory during an action, and large panels and those drawing outside their bounds - while their
 *  picture changes. */
public final class Panels {
    private Panels() {}

    static final long KEEP = 66_000_000L, TOUCH = 250_000_000L; static final int CALM = 3, SLACK = 48;

    static final class P {
        TextureDraw[] d = new TextureDraw[32]; Style[] st = new Style[32];
        int n, same, ep, seen, kids, sten; long at; double x, y; float w, h; Object table;
        boolean ok, state, inside, busy, live, vis; long hot; int real, rep; double ms; String name;
    }

    static final IdentityHashMap<Object, P> map = new IdentityHashMap<>();
    static int frame, shift, mx, my; static boolean fresh;
    static long now, moved, pressed; static boolean off, action; static boolean[] keys = new boolean[0];
    static volatile boolean on, calm;

    /** How long a recording may be shown: 66 ms, and with hordePanelsCalm up to 200 ms for a picture that came out the same 10, 20 redraws in a row. */
    static long keep(int same, boolean calm) { return calm ? KEEP * (1 + Math.min(2, same / 10)) : KEEP; }

    public static void init() { pzbutter.WorldExit.join("hordePanels", Panels::clear).holds(map::size); }

    static void clear() { map.clear(); }

    /** The start of the UI's draw: our own counter, because Frame.no stands still in the menu, loading and pause. */
    public static void start() { fresh = true; on = pzbutter.Settings.flag("hordePanels"); calm = pzbutter.Settings.flag("hordePanelsCalm"); }

    static boolean game() { return zombie.gameStates.IngameState.instance != null && GameWindow.states.current == zombie.gameStates.IngameState.instance; }

    static boolean moveKey(int i) { return i == 17 || i == 30 || i == 31 || i == 32 || i == 42 || i == 57 || i == 29 || i == 56; }   // WASD, LShift, Space, LCtrl, LAlt

    static boolean mouseBusy;

    static void begin() {
        fresh = false; frame++; now = System.nanoTime();
        int x = Mouse.getXA(), y = Mouse.getYA();
        if (x != mx || y != my) { mx = x; my = y; moved = now; }
        boolean lmb = Mouse.isLeftDown() || Mouse.isMiddleDown() || Mouse.wheelDelta != 0;
        boolean rmb = Mouse.isRightDown();
        mouseBusy = lmb || rmb;
        boolean press = lmb;
        boolean[] k = GameKeyboard.down;
        if (k != null) {
            if (keys.length != k.length) keys = new boolean[k.length];
            for (int i = 0; i < k.length; i++) if (keys[i] != k[i]) { keys[i] = k[i]; if (!moveKey(i)) press = true; }
        }
        if (press) pressed = now;
        IsoPlayer p = IsoPlayer.players[0];
        action = p != null && !p.getCharacterActions().isEmpty();
        off = p == null || p.isDead() || IsoPlayer.numPlayers > 1 || Core.debug || GameWindow.activatedJoyPad != null || now - pressed < 150_000_000L
            || zombie.GameTime.isGamePaused() || !game() || Core.currentTextEntryBox != null && Core.currentTextEntryBox.isDoingTextEntry();
        if (map.size() > 0 && frame % 600 < 2) map.values().removeIf(q -> frame - q.seen > 1200);
    }

    public static void element(UIElementInterface e) {
        if (!on || !(e instanceof UIElement u) || !game()) { e.render(); return; }
        P p; GenericSpriteRenderState s; int n0;
        try {
            if (fresh) begin();
            if (!u.visible || !u.enabled) { e.render(); return; }
            p = map.get(u);
            if (p == null) { p = new P(); p.ep = -1; map.put(u, p); name(p, u); p.at = now - (shift++ % 8) * KEEP / 8; }
            s = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
            if (use(u, p)) { p.seen = frame; p.rep++; play(p, s); return; }
        } catch (Throwable t) { Events.guard.fail(t); e.render(); return; }
        n0 = s.numSprites; int lv = UIElement.stencilLevel; boolean dirty = p.state;
        if (dirty) GLState.startFrame();
        long ms = UIManager.uiRenderIntervalMS, t0 = System.nanoTime();
        if (p.ep >= 0 && p.seen > p.hot && now > p.at) UIManager.uiRenderIntervalMS = Math.min(1000L, Math.max(ms, (now - p.at) / 1_000_000L));
        p.hot = frame;
        try { e.render(); } finally { UIManager.uiRenderIntervalMS = ms; }
        try { p.real++; p.ms += (System.nanoTime() - t0) / 1e6; rec(u, p, s, n0, lv, dirty); } catch (Throwable t) { p.ok = false; Events.guard.fail(t); }
    }

    static void name(P p, UIElement u) {
        String a = u.getClass().getSimpleName();
        Object t = u.table == null ? null : u.table.rawget("Type");
        p.name = t == null ? a : t.toString();
        String n = p.name;
        p.busy = n.contains("Inventory") || n.contains("Loot") || n.contains("Hotbar");
        p.live = n.contains("ContextMenu") || n.contains("ToolTip") || n.contains("Tooltip") || n.contains("Cursor");
    }

    static boolean use(UIElement u, P p) {
        if (off || !p.ok || p.live || p.ep != HordeCore.epoch || now - p.at >= keep(p.same, calm) || frame - p.seen > 2 || UIElement.stencilLevel != p.sten || p.busy && action || u.capture) return false;
        if (u.x != p.x || u.y != p.y || u.width != p.w || u.height != p.h || u.table != p.table || u.controls.size() != p.kids) return false;
        if ((mouseBusy || now - moved < TOUCH) && mx >= u.x - 8 && my >= u.y - 8 && mx <= u.x + u.width + 8 && my <= u.y + u.height + 8) return false;
        return p.same >= CALM || p.inside;
    }

    static void play(P p, GenericSpriteRenderState s) {
        if (p.state) GLState.startFrame();
        for (int i = 0; i < p.n; i++) {
            s.CheckSpriteSlots();
            copy(p.d[i], s.sprite[s.numSprites]);
            s.style[s.numSprites] = p.st[i];
            s.numSprites++;
        }
        if (p.state) GLState.startFrame();
    }

    static boolean fits(TextureDraw d) {
        return switch (d.type) {
            case glDraw -> d.drawer == null && d.future == null && d.imDrawData == null && d.probe == null && (d.tex == null || d.tex.isReady());
            case glStencilFunc, glStencilOp, glStencilMask, glAlphaFunc, glEnable, glDisable, glColorMask, glBlendFunc, glBlendFuncSeparate, glDepthMask, glDepthFunc -> true;
            case glClear -> (d.a & 16384) == 0;
            default -> false;
        };
    }

    static void rec(UIElement u, P p, GenericSpriteRenderState s, int n0, int lv, boolean dirty) {
        int n = s.numSprites - n0;
        boolean ok = n >= 0 && n <= 6000 && UIElement.stencilLevel == lv && s == zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState(),
            eq = ok && n == p.n && p.ep == HordeCore.epoch, state = false,
            in = u.width * u.height < .2f * Core.getInstance().getScreenWidth() * Core.getInstance().getScreenHeight();
        if (ok) {
            if (p.d.length < n) { int l = Math.max(n, p.d.length * 2); p.d = Arrays.copyOf(p.d, l); p.st = Arrays.copyOf(p.st, l); }
            float x0 = (float) u.x - SLACK, y0 = (float) u.y - SLACK, x1 = (float) (u.x + u.width) + SLACK, y1 = (float) (u.y + u.height) + SLACK;
            for (int i = 0; i < n; i++) {
                TextureDraw d = s.sprite[n0 + i];
                if (!fits(d)) { ok = false; break; }
                if (d.type != TextureDraw.Type.glDraw) state = true;
                else if (in && (d.x0 < x0 || d.x2 > x1 || d.y0 < y0 || d.y2 > y1)) in = false;
                TextureDraw q = p.d[i];
                if (q == null) { q = p.d[i] = new TextureDraw(); eq = false; }
                else if (eq && (p.st[i] != s.style[n0 + i] || !same(q, d))) eq = false;
                copy(d, q); p.st[i] = s.style[n0 + i];
            }
        }
        if (!ok) {
            for (int i = 0; i < p.d.length && p.d[i] != null; i++) p.d[i].tex = p.d[i].tex1 = p.d[i].tex2 = null;
            n = 0; eq = false;
        }
        p.n = n; p.state = state; p.ok = ok && (!state || dirty); p.inside = in;
        p.same = eq ? Math.min(p.same + 1, 1000) : 0; p.ep = HordeCore.epoch; p.at = now; p.seen = frame; p.hot = frame; p.sten = lv;
        p.x = u.x; p.y = u.y; p.w = u.width; p.h = u.height; p.table = u.table; p.kids = u.controls.size();
    }

    static boolean same(TextureDraw a, TextureDraw b) {
        return a.type == b.type && a.tex == b.tex && a.a == b.a && a.b == b.b && a.c == b.c && a.d == b.d && a.x0 == b.x0 && a.y0 == b.y0
            && a.x1 == b.x1 && a.y1 == b.y1 && a.x2 == b.x2 && a.y2 == b.y2 && a.x3 == b.x3 && a.y3 == b.y3 && a.col0 == b.col0
            && a.col1 == b.col1 && a.col2 == b.col2 && a.col3 == b.col3 && a.u0 == b.u0 && a.v0 == b.v0 && a.u2 == b.u2 && a.v2 == b.v2;
    }

    static void copy(TextureDraw a, TextureDraw b) {
        b.type = a.type; b.flipped = a.flipped; b.a = a.a; b.b = a.b; b.f1 = a.f1; b.vars = a.vars; b.c = a.c; b.d = a.d;
        b.col0 = a.col0; b.col1 = a.col1; b.col2 = a.col2; b.col3 = a.col3;
        b.x0 = a.x0; b.x1 = a.x1; b.x2 = a.x2; b.x3 = a.x3; b.y0 = a.y0; b.y1 = a.y1; b.y2 = a.y2; b.y3 = a.y3;
        b.u0 = a.u0; b.u1 = a.u1; b.u2 = a.u2; b.u3 = a.u3; b.v0 = a.v0; b.v1 = a.v1; b.v2 = a.v2; b.v3 = a.v3; b.z = a.z; b.chunkDepth = a.chunkDepth;
        b.tex = a.tex; b.tex1 = a.tex1; b.tex2 = a.tex2; b.useAttribArray = a.useAttribArray; b.singleCol = a.singleCol;
        b.drawer = null; b.future = null; b.probe = null; b.imDrawData = null;
        if (a.useAttribArray != -1) {
            b.tex1U0 = a.tex1U0; b.tex1U1 = a.tex1U1; b.tex1U2 = a.tex1U2; b.tex1U3 = a.tex1U3;
            b.tex1V0 = a.tex1V0; b.tex1V1 = a.tex1V1; b.tex1V2 = a.tex1V2; b.tex1V3 = a.tex1V3;
            b.tex1Col0 = a.tex1Col0; b.tex1Col1 = a.tex1Col1; b.tex1Col2 = a.tex1Col2; b.tex1Col3 = a.tex1Col3;
            b.tex2U0 = a.tex2U0; b.tex2U1 = a.tex2U1; b.tex2U2 = a.tex2U2; b.tex2U3 = a.tex2U3;
            b.tex2V0 = a.tex2V0; b.tex2V1 = a.tex2V1; b.tex2V2 = a.tex2V2; b.tex2V3 = a.tex2V3;
        }
    }
}
