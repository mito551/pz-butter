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
 * Lua functions it defines (CLOSURE), reads from a global, or calls through a global or upvalue table (Mod.sub.fn(), a local module
 * table) are followed to depth 6 and at most 400 prototypes. Any exception, and running out of prototypes, is an answer ("scan failed").
 */
final class LuaTickScan {
    private LuaTickScan() {}

    static final int MAX_DEPTH = 6, MAX_PROTOS = 400;
    static final String KINDS = "input,screen,ui,move,ticks";

    private static final int MOVE = 0, GETUPVAL = 4, GETGLOBAL = 5, GETTABLE = 6, SETGLOBAL = 7, SETUPVAL = 8, SETTABLE = 9, SELF = 11, MOD = 16,
        JMP = 22, TEST = 26, CALL = 28, TAILCALL = 29, RETURN = 30, CLOSURE = 36;

    /** Instructions whose A field names no register they overwrite. */
    private static boolean keepsA(int op) {
        return op == SETGLOBAL || op == SETUPVAL || op == SETTABLE || op >= JMP && op <= TEST || op == RETURN;
    }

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

    /** Input that changes with no key or button edge (positions, sticks, controllers): its readers can never wait for one. */
    private static final Set<String> UNSIGNALLED = names("getMouseX", "getMouseY", "getMouseXScaled", "getMouseYScaled", "getMouseXA", "getMouseYA", "Mouse",
        "isJoypadPressed", "isJoypadDown", "isJoypadLTPressed", "isJoypadRTPressed", "getJoypadAimingAxisX", "getJoypadAimingAxisY",
        "getJoypadMovementAxisX", "getJoypadMovementAxisY", "JoypadState", "getControllerCount", "isControllerConnected");

    /** True when key and button queries are the only thing that pins this handler: it may be spaced if every input frame runs it. */
    static boolean wakeable(LuaClosure c, Set<String> kinds) {
        if (!kinds.contains("input") || scan(c, Set.of("input")) == null) return false;
        var others = new java.util.HashSet<>(kinds);
        others.remove("input");
        others.add("unsignalled");
        return scan(c, others) == null;
    }

    private static Set<String> namesOf(String kind) { return kind.equals("unsignalled") ? UNSIGNALLED : NAMES.get(kind); }

    /** The reason a handler must run every frame ("input isKeyDown", "ticks modulo"), or null. */
    static String scan(LuaClosure c, Set<String> kinds) {
        try {
            Walk w = new Walk(kinds);
            String r = w.proto(c.prototype, c.env, c.upvalues, 0);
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
                Set<String> n = namesOf(k);
                if (n != null && n.contains(name)) return k + " " + name;
            }
            return null;
        }

        String follow(Object f, int depth) {
            if (!(f instanceof LuaClosure lc) || depth >= MAX_DEPTH) return null;
            String r = proto(lc.prototype, lc.env, lc.upvalues, depth + 1);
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
                    Set<String> n = namesOf(k);
                    if (n != null) for (String name : n) if (c.env.rawget(name) == v) return k + " " + name;
                }
            }
            return null;
        }

        /**
         * One function. held[r] is what register r is known to hold, followed straight down the code (no control flow): a table or
         * function read from a global, an upvalue or a field of a held table. A call through a held function is followed.
         */
        String proto(Prototype p, KahluaTable env, se.krka.kahlua.vm.UpValue[] ups, int depth) {
            if (seen.containsKey(p)) return null;
            if (seen.size() >= MAX_PROTOS) return "scan failed too many functions";
            seen.put(p, Boolean.TRUE);
            int[] code = p.code;
            Object[] k = p.constants;
            Object[] held = new Object[256];
            for (int pc = 0; pc < code.length; pc++) {
                int ins = LuaSuperOps.orig(code[pc]), op = ins & 0x3F, a = (ins >>> 6) & 0xFF, b = (ins >>> 23) & 0x1FF, c = (ins >>> 14) & 0x1FF;
                if (op == MOVE) held[a] = b < 256 ? held[b] : null;
                else if (op == GETUPVAL) held[a] = ups != null && b < ups.length && ups[b] != null ? ups[b].getValue() : null;
                else if (op == GETGLOBAL) {
                    String name = (String) k[ins >>> 14];
                    String r = hit(name);
                    if (r != null) return r;
                    Object v = env == null ? null : env.rawget(name);
                    r = follow(v, depth);
                    if (r != null) return r;
                    held[a] = v;
                } else if (op == GETTABLE || op == SELF) {
                    Object from = b < 256 ? held[b] : null, value = null;
                    if (c >= 256 && k[c - 256] instanceof String key) {
                        String r = hit(key);
                        if (r != null) return r;
                        if (from instanceof KahluaTable t) value = t.rawget(key);
                    }
                    held[a] = value;
                    if (op == SELF && a + 1 < 256) held[a + 1] = from;
                } else if (op == CALL || op == TAILCALL) {
                    String r = follow(held[a], depth);
                    if (r != null) return r;
                    java.util.Arrays.fill(held, a, held.length, null);   // results land from A up
                } else if (op == CLOSURE) {
                    Prototype inner = p.prototypes[ins >>> 14];
                    String r = depth < MAX_DEPTH ? proto(inner, env, null, depth + 1) : null;
                    if (r != null) return r;
                    held[a] = null;
                    pc += inner.numUpvalues;   // the instructions that bind its upvalues are not run here
                } else {
                    if (op == MOD && kinds.contains("ticks") && p.numParams >= 1 && b == 0) return "ticks modulo";
                    if (!keepsA(op)) held[a] = null;
                }
            }
            return null;
        }
    }
}
