package pzbutter;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/**
 * C8 luaTickScan: does a Lua handler touch something that must happen every frame (input, camera/screen, UI, movement, a frame-count
 * throttle)? A static over-approximation of the handler's Kahlua bytecode: every instruction counts, there is no control-flow analysis,
 * Lua functions it defines (CLOSURE) or calls through a global are followed to depth 6 and at most 400 prototypes. Any exception is an answer ("scan failed").
 */
final class LuaTickScan {
    private LuaTickScan() {}

    static final int MAX_DEPTH = 6, MAX_PROTOS = 400;
    static final String KINDS = "input,screen,ui,move,ticks";

    private static final int GETGLOBAL = 5, GETTABLE = 6, SELF = 11, MOD = 16, CLOSURE = 36;

    private static Set<String> names(String... n) { return Set.of(n); }

    /** Names a handler of this kind uses: vanilla Lua API globals, methods and fields. */
    static final Map<String, Set<String>> NAMES = Map.of(
        "input", names("isKeyDown", "isKeyPressed", "wasKeyDown", "getKeyDown", "isAltKeyDown", "isCtrlKeyDown", "isShiftKeyDown", "Keyboard",
            "isMouseButtonDown", "getMouseX", "getMouseY", "getMouseXScaled", "getMouseYScaled", "getMouseXA", "getMouseYA", "Mouse",
            "isJoypadPressed", "isJoypadDown", "isJoypadLTPressed", "isJoypadRTPressed", "getJoypadAimingAxisX", "getJoypadAimingAxisY",
            "getJoypadMovementAxisX", "getJoypadMovementAxisY", "JoypadState", "getControllerCount", "isControllerConnected"),
        "screen", names("getCameraOffX", "getCameraOffY", "getCameraOffZ", "getZoom", "getCurrentZoom", "getScreenWidth", "getScreenHeight",
            "IsoUtils", "XToScreen", "YToScreen", "XToIso", "YToIso", "XToScreenExact", "YToScreenExact", "IsoCamera", "getPlayerScreenLeft",
            "getPlayerScreenTop", "getPlayerScreenWidth", "getPlayerScreenHeight", "getOffX", "getOffY", "isoToScreenX", "isoToScreenY"),
        "ui", names("setWidth", "setHeight", "setVisible", "setScrollHeight", "addChild", "removeChild", "bringToTop", "setAlwaysOnTop",
            "drawText", "drawTextCentre", "drawTextRight", "drawRect", "drawRectBorder", "drawTexture", "drawTextureScaled", "drawTextureScaledAspect",
            "Say", "setHaloNote", "addLineChatElement", "setUIOffset", "setDrawFrame"),
        "move", names("setX", "setY", "setZ", "setLx", "setLy", "setLz", "setNx", "setNy", "setPosition", "setDir", "setForwardDirection",
            "setDirectionAngle", "setVariable", "setForceRun", "setRunning", "setSprinting", "setBumpType", "setIgnoreMovement", "setNoClip",
            "setGhostMode", "setCollidable", "setAnimated", "setIgnoreInputsForDirection", "teleportTo"));

    /** The reason a handler must run every frame ("input isKeyDown", "ticks modulo"), or null. */
    static String scan(LuaClosure c, Set<String> kinds) {
        try {
            Walk w = new Walk(kinds);
            String r = w.proto(c.prototype, c.env, 0);
            return r != null ? r : w.upvalues(c, 0);
        } catch (Throwable t) {
            return "scan failed " + t.getClass().getSimpleName();
        }
    }

    private static final class Walk {
        final Set<String> kinds;
        final Map<Prototype, Boolean> seen = new IdentityHashMap<>();

        Walk(Set<String> kinds) { this.kinds = kinds; }

        String hit(String name) {
            for (String k : kinds) {
                Set<String> n = NAMES.get(k);
                if (n != null && n.contains(name)) return k + " " + name;
            }
            return null;
        }

        String follow(Object f, int depth) {
            if (!(f instanceof LuaClosure lc) || depth >= MAX_DEPTH) return null;
            String r = proto(lc.prototype, lc.env, depth + 1);
            return r != null ? r : upvalues(lc, depth + 1);
        }

        /** File-local helpers and aliases (local function f, local isKeyDown = isKeyDown) live in the closure's upvalues. */
        String upvalues(LuaClosure c, int depth) {
            if (c.upvalues == null) return null;
            for (se.krka.kahlua.vm.UpValue u : c.upvalues) {
                Object v = u == null ? null : u.getValue();
                if (v == null) continue;
                String r = follow(v, depth);
                if (r != null) return r;
                if (c.env == null || v instanceof KahluaTable) continue;
                for (String k : kinds) {
                    Set<String> n = NAMES.get(k);
                    if (n != null) for (String name : n) if (c.env.rawget(name) == v) return k + " " + name;
                }
            }
            return null;
        }

        String proto(Prototype p, KahluaTable env, int depth) {
            if (seen.containsKey(p) || seen.size() >= MAX_PROTOS) return null;
            seen.put(p, Boolean.TRUE);
            int[] code = p.code;
            Object[] k = p.constants;
            for (int pc = 0; pc < code.length; pc++) {
                int ins = code[pc], op = ins & 0x3F;
                if (op == GETGLOBAL) {
                    String name = (String) k[ins >>> 14];
                    String r = hit(name);
                    if (r != null) return r;
                    Object v = env == null ? null : env.rawget(name);
                    r = follow(v, depth);
                    if (r != null) return r;
                    if (v instanceof KahluaTable t && pc + 1 < code.length) {   // Table.method(...): the next instruction reads the field
                        int nx = code[pc + 1], a = (ins >>> 6) & 0xFF, c = (nx >>> 14) & 0x1FF;
                        if (((nx & 0x3F) == GETTABLE || (nx & 0x3F) == SELF) && ((nx >>> 23) & 0x1FF) == a && c >= 256 && k[c - 256] instanceof String key) {
                            r = follow(t.rawget(key), depth);
                            if (r != null) return r;
                        }
                    }
                } else if (op == GETTABLE || op == SELF) {
                    int c = (ins >>> 14) & 0x1FF;
                    if (c >= 256 && k[c - 256] instanceof String key) {
                        String r = hit(key);
                        if (r != null) return r;
                    }
                } else if (op == CLOSURE) {
                    String r = depth < MAX_DEPTH ? proto(p.prototypes[ins >>> 14], env, depth + 1) : null;
                    if (r != null) return r;
                } else if (op == MOD && kinds.contains("ticks") && p.numParams >= 1 && ((ins >>> 23) & 0x1FF) == 0) {
                    return "ticks modulo";
                }
            }
            return null;
        }
    }
}
