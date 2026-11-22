package pzbutter;

import java.util.function.Function;

/** Plan 31 phase B: game-thread memos and cheaper checks for zombies. Plain-typed statics; game types stay in the holders and rewrites. */
public final class ZombieMemo {
    private ZombieMemo() {}

    static final Guard isLocalGuard = new Guard("isLocalFast");

    static void init() { isLocalGuard.arm(); paramGuard.arm(); renderGuard.arm(); }

    // ---- actionGroupCache (B1) ----

    private static volatile Object zombieGroup, crawlerGroup;

    /** ActionGroup.getActionGroup(name) with the two zombie groups kept after the first non-null answer; any other name is stock. */
    public static Object actionGroup(String name) { return actionGroup(name, ZombieMemo::stockGroup); }

    private static Object stockGroup(String n) { return zombie.characters.action.ActionGroup.getActionGroup(n); }

    static Object actionGroup(String name, Function<String, Object> stock) {
        if ("zombie".equals(name)) { Object g = zombieGroup; if (g == null) { g = stock.apply(name); zombieGroup = g; } return g; }
        if ("zombie-crawler".equals(name)) { Object g = crawlerGroup; if (g == null) { g = stock.apply(name); crawlerGroup = g; } return g; }
        return stock.apply(name);
    }

    static void resetForTest() { zombieGroup = crawlerGroup = null; }

    // ---- isLocalFast (B2) ----

    /** 1 = answer true (single player: no NetworkComponent, the stock default is true), -1 = run stock. */
    public static int isLocalAnswer(boolean client, boolean server) { return client || server ? -1 : 1; }

    // ---- emitterParamSkip (B10) ----

    static final Guard paramGuard = new Guard("emitterParamSkip");

    /** The sound parameters are recomputed when the sound tick is due, a sound waits to start, or the emitter is not clear. */
    static boolean paramsDue(boolean tickDue, boolean hasToStart, boolean emitterClear) { return tickDue || hasToStart || !emitterClear; }

    // ---- renderLastFast (B15) ----

    static final Guard renderGuard = new Guard("renderLastFast");
    private static volatile Boolean renderSafe;

    private static final String[] UPDATERS = {"zombie/inventory/types/HandWeapon", "zombie/inventory/types/WeaponPart", "zombie/inventory/types/Radio",
        "zombie/inventory/types/DrainableComboItem"};

    /** Decided once: the inventory walk in IsoGameCharacter.renderlast may be skipped (the vanilla updaters draw nothing, and no Java mod could add one). */
    public static boolean renderLastSafe() {
        Boolean b = renderSafe;
        if (b == null) {
            boolean ok;
            try { ok = renderDecide(ZbAccess.modSet(), ZombieMemo::renderlastEmpty); } catch (Throwable t) { ok = false; }
            renderSafe = b = ok;
            Log.say("renderLastFast: " + (ok ? "on" : "off (an updater item may draw, or a Java mod is active)"));
        }
        return b;
    }

    /** Safe when every ZombieBuddy mod is PZ Butter's own (or ZombieBuddy) and every vanilla updater's renderlast is empty. A null mod set is unsafe. */
    static boolean renderDecide(java.util.Set<String> mods, java.util.function.Predicate<String> bodyEmpty) {
        if (mods == null) return false;
        for (String m : mods) if (!m.startsWith("PZButter") && !m.equalsIgnoreCase("ZombieBuddy")) return false;
        for (String c : UPDATERS) if (!bodyEmpty.test(c)) return false;
        return true;
    }

    /** True when the class (or its nearest superclass declaring it) has a renderlast()V that is just a return. A failure answers false. */
    static boolean renderlastEmpty(String internalName) {
        try {
            String n = internalName;
            while (n != null && !n.equals("java/lang/Object")) {
                byte[] b;
                try (var in = ClassLoader.getSystemResourceAsStream(n + ".class")) { if (in == null) return false; b = in.readAllBytes(); }
                var m = java.lang.classfile.ClassFile.of().parse(b);
                var mm = m.methods().stream().filter(x -> x.methodName().equalsString("renderlast") && x.methodType().equalsString("()V")).findFirst().orElse(null);
                if (mm != null) {
                    var code = mm.code().orElse(null);
                    if (code == null) return false;
                    var ins = code.elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
                    return ins.size() == 1 && ((java.lang.classfile.Instruction) ins.get(0)).opcode() == java.lang.classfile.Opcode.RETURN;
                }
                n = m.superclass().map(x -> x.asInternalName()).orElse(null);
            }
            return false;
        } catch (Throwable t) { return false; }
    }

    // ---- stateParamMemo (B4) ----

    /** State.Param.get's computeIfAbsent without the per-read lambda: get, then the supplier on a miss, stored only when non-null. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object paramGet(java.util.Map m, Object key, java.util.function.Supplier<?> dflt) {
        Object v = m.get(key);
        if (v != null) return v;
        v = dflt.get();
        if (v != null) m.put(key, v);
        return v;
    }

    // ---- ragdollGate (B5) ----

    /** Animation players that currently hold a ragdoll controller (any thread). */
    static final java.util.concurrent.atomic.AtomicInteger RAGDOLL_LIVE = new java.util.concurrent.atomic.AtomicInteger();

    /** AnimationPlayer's two writes of ragdollController (call site rewritten): keeps the count in step with the field. */
    public static void ragdollChanged(Object next, Object old) {
        if ((next != null) != (old != null)) RAGDOLL_LIVE.addAndGet(next != null ? 1 : -1);
    }

    /** True when no animation player holds a ragdoll controller: the three ragdoll questions are all false. */
    public static boolean ragdollNone() { return RAGDOLL_LIVE.get() == 0; }

    /** 0 = answer false, -1 = run stock. */
    static int ragdollAnswer(int live) { return live == 0 ? 0 : -1; }
}
