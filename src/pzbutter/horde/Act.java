package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.ArrayList;
import zombie.characters.IsoGameCharacter;
import zombie.characters.action.ActionContext;
import zombie.characters.action.ActionState;
import zombie.characters.action.ActionStateContainer;
import zombie.characters.action.ActionTransition;
import zombie.characters.action.IActionCondition;
import zombie.characters.action.conditions.CharacterVariableCondition;
import zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotBool;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotCallbackBool;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotCallbackFloat;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotCallbackString;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotFloat;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableSlotString;
import zombie.core.skinnedmodel.advancedanimation.LiveAnimNode;

/**
 * The state transitions' conditions without strings. The same answer as the game's: whatever does not reduce to a simple
 * comparison, the game decides itself (the holder lets its body run). A null answer lets the game's own body answer.
 */
public final class Act {
    private Act() {}

    static final pzbutter.Guard guard = Bones.guard;

    static final java.util.concurrent.ConcurrentHashMap<String, AnimationVariableHandle> names = new java.util.concurrent.ConcurrentHashMap<>();

    /** The cached handle for a name, or null (the holder runs the game's own lookup and learn() keeps the answer). */
    public static AnimationVariableHandle cached(String n) {
        try { return names.get(n); } catch (Throwable t) { guard.fail(t); return null; }
    }

    /** Keeps the game's lookup answer (the holder's OnExit). */
    @pzbutter.Guarded("guard")
    public static void learn(String n, AnimationVariableHandle h) {
        if (h == null || names.size() >= 20000) return;
        names.putIfAbsent(n, h);
    }

    // One variable (bOnFloor, bClient, isFacingTarget...) sits in dozens of transitions: one read per walk. Game thread only.
    static int[] mEp = new int[4096]; static boolean[] mVal = new boolean[4096]; static int ep; static boolean memo;

    /** 1 yes, 0 no, null - the game decides. */
    public static Boolean passes(CharacterVariableCondition c, ActionContext x, ActionState st) {
        int r; try { r = fast(c, x); } catch (Throwable t) { guard.fail(t); r = -1; }
        return r < 0 ? null : Boolean.valueOf(r == 1);
    }

    static int cmp(CharacterVariableCondition.Operator op, int r) {
        boolean b = switch (op) { case Equal -> r == 0; case NotEqual -> r != 0; case Less -> r < 0; case Greater -> r > 0; case LessEqual -> r <= 0; case GreaterEqual -> r >= 0; };
        return b ? 1 : 0;
    }

    /** 1 yes, 0 no, -1 let the game decide. */
    static int fast(CharacterVariableCondition c, ActionContext x) {
        if (!(c.lhsValue instanceof CharacterVariableCondition.CharacterVariableLookup l)) return -1;
        var ref = l.variableReference; var h = ref.variableHandle;
        if (h == null || ref.subVariableSourceName != null || !(x.owner instanceof IsoGameCharacter ch)) return -1;
        Object r = c.rhsValue; int vi = -1;
        if (memo && r instanceof Boolean b) {
            vi = h.getVariableIndex();
            if (vi < 0 || vi >= 65536) vi = -1;
            else {
                if (vi >= mEp.length) { mEp = java.util.Arrays.copyOf(mEp, vi * 2 + 1); mVal = java.util.Arrays.copyOf(mVal, vi * 2 + 1); }
                if (mEp[vi] == ep) return cmp(c.op, Boolean.compare(mVal[vi], b));
            }
        }
        zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot s = x.actionStateContainer.getVariable(h);
        if (s == null) s = ch.getGameVariablesInternal().getVariable(h);
        if (r instanceof Boolean b) {
            if (s == null) return 0;
            if (s instanceof AnimationVariableSlotBool || s instanceof AnimationVariableSlotCallbackBool) {
                boolean v = s.getValueBool(); if (vi >= 0) { mEp[vi] = ep; mVal[vi] = v; }
                return cmp(c.op, Boolean.compare(v, b));
            }
            return -1;
        }
        if (s == null) return r instanceof String q ? (q.isEmpty() ? (c.op == CharacterVariableCondition.Operator.Equal ? 1 : 0) : 0) : r instanceof Number ? 0 : -1;
        if (r instanceof String q) {
            if (!(s instanceof AnimationVariableSlotString || s instanceof AnimationVariableSlotCallbackString)) return -1;
            String v = s.getValueString(); if (v == null) return -1;
            if (!v.isEmpty()) {
                char f = v.charAt(0);
                if (f == '-' || f == '+' || f >= '0' && f <= '9') return -1;
                int n = v.length();
                if (n <= 5 && (v.equalsIgnoreCase("true") || v.equalsIgnoreCase("yes") || v.equalsIgnoreCase("false") || v.equalsIgnoreCase("no"))) return -1;
            }
            return cmp(c.op, v.compareTo(q));
        }
        if (s instanceof AnimationVariableSlotFloat || s instanceof AnimationVariableSlotCallbackFloat) {
            float v = s.getValueFloat(), a = Math.abs(v);
            boolean whole = v == (int) v && a < 1e6f && (v != 0 || 1 / v > 0);
            if (!whole && !(a >= 1e-3f && a < 1e6f)) return -1;
            if (r instanceof Float q) { if (!whole && Math.abs(v - q) <= 1e-4f * Math.max(1, a)) return -1; return cmp(c.op, Float.compare(v, q)); }
            if (r instanceof Integer q) { if (!whole && Math.abs(v - Math.round(v)) <= 1e-4f * Math.max(1, a)) return -1; return cmp(c.op, Integer.compare((int) v, q)); }
        }
        return -1;
    }

    static boolean pass(ActionTransition t, ActionContext x, ActionState st) {
        ArrayList<IActionCondition> l = (ArrayList<IActionCondition>) (Object) t.conditions;
        for (int i = 0, n = l.size(); i < n; i++) {
            IActionCondition c = l.get(i);
            if (c instanceof CharacterVariableCondition vc) {
                int v;
                try { v = fast(vc, x); } catch (Throwable err) { guard.fail(err); v = -1; }
                if (v == 0) return false;
                if (v < 0 && !c.passes(x, st)) return false;
            } else if (!c.passes(x, st)) {
                return false;
            }
        }
        return true;
    }

    /** Almost always no transition passes. The conditions change nothing, so we only look first; if one passed, the game does it all again, in its own order. false - the game's body runs. */
    public static boolean evaluate(ActionStateContainer a, ActionContext x) {
        ActionState s = a.currentState; if (s == null) return true;
        if (x.actionGroup != null) {
            boolean go; ep++; memo = true;
            try { go = any(a, x, s); } catch (Throwable t) { guard.fail(t); return false; }
            finally { memo = false; }
            if (!go) return true;
        }
        return false;
    }

    static boolean any(ActionStateContainer a, ActionContext x, ActionState s) {
        var tr = s.transitions;
        for (int i = 0, n = tr.size(); i < n; i++) {
            ActionTransition t = tr.get(i);
            if (pass(t, x, s) && !(t.asSubstate && !t.transitionOut && t.transitionTo != null && has(a, x.actionGroup.findState(t.transitionTo)))) return true;
        }
        var ch = a.childStates;
        for (int k = 0, m = ch.size(); k < m; k++) {
            ActionState c = ch.get(k); var ct = c.transitions;
            for (int i = 0, n = ct.size(); i < n; i++) if (pass(ct.get(i), x, c)) return true;
        }
        return false;
    }

    static boolean has(ActionStateContainer a, ActionState s) {
        if (s == null) return false;
        var ch = a.childStates;
        for (int i = 0, n = ch.size(); i < n; i++) if (ch.get(i) == s) return true;
        return false;
    }

    public static long ran, skips;

    /** An impostor zombie's animation nodes, where nothing changes (one state, no transitions or blending), run every other time. Time accumulates: the events by played percentage take the whole gap and all arrive, in the same order. false - the game's body runs. */
    public static boolean animator(AdvancedAnimator a, float dt) {
        Bones.St s = a.character instanceof zombie.characters.IsoZombie z ? St_(z) : null;
        if (s != null) try {
            if (!s.skipped && calm(a, s)) { s.skipped = true; s.late = dt; skips++; return true; }
            if (s.skipped) { dt += s.late; s.late = 0; s.skipped = false; }
            s.lst = a.rootLayer == null ? null : a.rootLayer.state; s.lsub = a.subLayers.size();
        } catch (Throwable t) { guard.fail(t); }
        ran++; a.updateInternal(dt);
        return true;
    }

    private static Bones.St St_(zombie.characters.IsoZombie z) {
        ZState d = ZState.of(z);
        return d != null && d.a instanceof Bones.St q ? q : null;
    }

    private static boolean calm(AdvancedAnimator a, Bones.St s) {
        zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) a.character;
        ZState d = ZState.of(z);
        if (d == null || d.draw == ZState.MODEL || d.forced || a.rootLayer == null || a.rootLayer.state == null || a.rootLayer.state != s.lst || s.lsub != 0 || !a.subLayers.isEmpty() || z.isBeingGrappled()) return false;
        var l = a.rootLayer.liveAnimNodes; int n = l.size();
        if (n == 0) return false;
        for (int i = 0; i < n; i++) {
            LiveAnimNode q = l.get(i);
            if (q.isNew || !q.active || !q.wasActive || q.transitioningOut || q.blendingIn || q.blendingOut || q.transitionIn.active || q.runningRagdollTrack != null) return false;
            String v = q.sourceNode.trackTimeToVariable;
            if (v != null && !v.isEmpty()) return false;
        }
        return true;
    }
}
