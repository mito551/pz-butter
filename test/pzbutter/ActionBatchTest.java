package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.List;

/** K9 actionEvalParallel: queue, flush order, stamping, bail-outs, dev check, and the five class rewrites on the real bytes. */
final class ActionBatchTest {
    private ActionBatchTest() {}

    /** Zombie i is an int[]{i}; context i is an Object[]{i}. i%7==3 bails, i%7==4 throws, i%7==5 is refused at queue time. */
    static final class Fake implements ActionBatch.Access {
        final List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<String> rest = new ArrayList<>();
        boolean sameResult = true;
        @Override public Object context(Object z) { int i = ((int[]) z)[0]; return i % 7 == 5 ? null : ctxs.computeIfAbsent(i, k -> new Object[] {k}); }
        @Override public void eval(Object c) {
            int i = (Integer) ((Object[]) c)[0];
            if (i % 7 == 3) PostBatch.hazard();
            if (i % 7 == 4) throw new IllegalStateException("boom");
            log.add("eval " + i);
        }
        @Override public void rest(Object z) {
            int i = ((int[]) z)[0];
            rest.add(i + (ActionBatch.stamped(ctxs.get(i)) ? ":stamped" : ":stock"));
        }
        final java.util.Map<Integer, Object> ctxs = new java.util.HashMap<>();
        @Override public void keep(Object c, int slot) { }
        @Override public boolean sameAsKept(Object c, int slot) { return sameResult; }
        @Override public void ensure(int n) { }
    }

    static void run() throws Exception {
        batch();
        rewrites();
        System.out.println("ActionBatchTest ok");
    }

    static void batch() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        boolean wasDev = ActionBatch.dev;
        try {
            ActionBatch.dev = false;
            Fake f = new Fake();
            ActionBatch.access = f;
            ActionBatch.collecting = false;
            assert !ActionBatch.queue(new int[] {0}) : "nothing is queued outside a bucket loop";
            ActionBatch.collecting = true;
            int n = 30;
            int queued = 0;
            for (int i = 0; i < n; i++) {
                int[] z = {i};
                Object c = f.context(z);   // the test thread is not the game thread, so the queue is filled by the seam (queue() itself is main-thread only)
                if (c != null) { ActionBatch.queueForTest(z, c); queued++; }
            }
            assert queued == n - 4 : "zombies 5, 12, 19, 26 are refused: " + queued;
            ActionBatch.flush();
            assert f.rest.size() == queued : "every queued zombie gets its second part: " + f.rest;
            List<Integer> order = new ArrayList<>();
            for (String r : f.rest) order.add(Integer.parseInt(r.substring(0, r.indexOf(':'))));
            for (int i = 1; i < order.size(); i++) assert order.get(i) > order.get(i - 1) : "queue order";
            for (String r : f.rest) {
                int i = Integer.parseInt(r.substring(0, r.indexOf(':')));
                boolean stamped = r.endsWith(":stamped");
                assert stamped == (i % 7 != 3 && i % 7 != 4) : "only a worker-evaluated context is stamped: " + r;
            }
            assert !ActionBatch.stamped(f.ctxs.get(0)) : "a stamp is consumed";
            assert ActionBatch.queuedForTest() == 0;
        } finally { ActionBatch.access = null; ActionBatch.collecting = false; ActionBatch.dev = wasDev; FrameBatch.stopForTest(); LuaGate.resetForTest(); }
    }

    /** Every call the rewrite put into a class to one of our own classes resolves to a real public static method with that exact descriptor. */
    static void resolves(byte[] cls) {
        for (var m : ClassFile.of().parse(cls).methods()) {
            if (m.code().isEmpty()) continue;
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i) || !i.owner().asInternalName().startsWith("pzbutter/")) continue;
                try {
                    Class<?> c = Class.forName(i.owner().asInternalName().replace('/', '.'));
                    var mt = java.lang.invoke.MethodType.fromMethodDescriptorString(i.type().stringValue(), ClassLoader.getSystemClassLoader());
                    java.lang.reflect.Method rm = c.getDeclaredMethod(i.name().stringValue(), mt.parameterArray());
                    assert java.lang.reflect.Modifier.isPublic(rm.getModifiers()) && java.lang.reflect.Modifier.isStatic(rm.getModifiers()) && rm.getReturnType() == mt.returnType()
                        : "not a public static " + i;
                } catch (ReflectiveOperationException ex) { throw new AssertionError("the rewrite calls " + i.owner().asInternalName() + "." + i.name() + i.type().stringValue() + " which does not exist", ex); }
            }
        }
    }

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        // split
        byte[] igc = ActionRewrites.split(FastTest.bytes("zombie/characters/IsoGameCharacter.class"), cl);
        assert igc != null && ZombieMemoTest.verified(igc) : "IsoGameCharacter split verifies";
        resolves(igc);
        int firstUpdate = 0, firstQueue = 0, firstRest = 0, restUpdate = 0, restAnimator = 0;
        for (var m : ClassFile.of().parse(igc).methods()) {
            if (m.code().isEmpty()) continue;
            String n = m.methodName().stringValue();
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i)) continue;
                boolean upd = i.owner().asInternalName().equals("zombie/characters/action/ActionContext") && i.name().equalsString("update");
                if (n.equals("postUpdateAnimating")) {
                    if (upd) firstUpdate++;
                    if (i.name().equalsString("queue")) firstQueue++;
                    if (i.name().equalsString("pzb$rest")) firstRest++;
                } else if (n.equals("pzb$rest")) {
                    if (upd) restUpdate++;
                    if (i.name().equalsString("update") && i.owner().asInternalName().endsWith("AdvancedAnimator")) restAnimator++;
                }
            }
        }
        assert firstUpdate == 0 && firstQueue == 1 && firstRest == 1 : "the first part queues or runs the rest: " + firstUpdate + " " + firstQueue + " " + firstRest;
        assert restUpdate == 1 && restAnimator == 1 : "the rest holds the context update and the animator: " + restUpdate + " " + restAnimator;
        assert ActionRewrites.split(igc, cl) == null : "not twice";
        // context
        byte[] ctx = ActionRewrites.context(FastTest.bytes("zombie/characters/action/ActionContext.class"), cl);
        assert ctx != null && ZombieMemoTest.verified(ctx) : "ActionContext rewrite verifies";
        resolves(ctx);
        boolean eval = false, stampFirst = false;
        for (var m : ClassFile.of().parse(ctx).methods()) {
            if (m.methodName().equalsString("pzb$eval")) eval = true;
            if (m.methodName().equalsString("updateInternal") && m.methodType().equalsString("()V"))
                for (var e : m.code().get().elementList()) if (e instanceof InvokeInstruction i) { stampFirst = i.name().equalsString("stamped"); break; }
        }
        assert eval && stampFirst : "pzb$eval exists and updateInternal asks for the stamp first: " + eval + " " + stampFirst;
        // slots
        for (String c : ActionRewrites.SLOT_CLASSES) {
            byte[] s = ActionRewrites.slots(FastTest.bytes(c + ".class"), cl);
            assert s != null && ZombieMemoTest.verified(s) : c + " rewrite verifies";
            resolves(s);
            int getters = 0, guarded = 0;
            for (var m : ClassFile.of().parse(s).methods()) {
                if (!m.methodName().stringValue().startsWith("getValue") || !m.methodType().stringValue().startsWith("()") || m.code().isEmpty()) continue;
                if ((m.flags().flagsMask() & (ClassFile.ACC_STATIC | ClassFile.ACC_BRIDGE)) != 0) continue;
                getters++;
                for (var e : m.code().get().elementList()) if (e instanceof InvokeInstruction i) { if (i.name().equalsString("callback")) guarded++; break; }
            }
            assert getters >= 1 && getters == guarded : c + ": every value getter starts with the callback check: " + getters + " " + guarded;
        }
        // Lua condition
        byte[] lua = ActionRewrites.luaCall(FastTest.bytes("zombie/characters/action/conditions/LuaCall.class"), cl);
        assert lua != null && ZombieMemoTest.verified(lua) : "LuaCall rewrite verifies";
        resolves(lua);
        boolean hazardFirst = false;
        for (var m : ClassFile.of().parse(lua).methods())
            if (m.methodName().equalsString("passes"))
                for (var e : m.code().get().elementList()) if (e instanceof InvokeInstruction i) { hazardFirst = i.name().equalsString("hazard"); break; }
        assert hazardFirst : "a Lua condition bails on a worker";
        // the earlier rewrites call into our classes too
        resolves(PostRewrites.move(FastTest.bytes("zombie/iso/IsoMovingObject.class"), cl));
        resolves(ZombieRewrites.losPeek(FastTest.bytes("zombie/characters/IsoPlayer.class"), cl));
        assert ActionRewrites.context(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null && ActionRewrites.slots(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }
}
