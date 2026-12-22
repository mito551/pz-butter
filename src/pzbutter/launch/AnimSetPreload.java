package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E2 earlyModels, E3 preloadAnimSets (split from BootFast and BootRewrites, C-442). */
public final class AnimSetPreload {
    private AnimSetPreload() {}

    /** Set when the GetAnimationSet lock rewrite applied: the preload thread only runs with it. */
    static volatile boolean animLocked;

    static final String[] ANIM_SETS = {"player", "zombie", "player-vehicle", "zombie-crawler"};

    static Thread animThread;

    /** The GameWindow.initShared hook (after SpriteModelManager.init): ModelManager.create now, and the animation sets when preloadAnimSets is on. */
    public static void earlyModels() {
        BootPump.pumpPause(true);   // create() pumps the file system on this thread
        try {
            zombie.core.skinnedmodel.ModelManager.instance.create();   // create() returns at once when it already ran, so enter()'s own call is a no-op
            if (Settings.flag("preloadAnimSets")) startAnimSets();
        } catch (Throwable t) {
            Log.say("early models: " + t);
        } finally {
            BootPump.pumpPause(false);
        }
    }

    /** Parses the four animation-set trees on a daemon thread (a second call does nothing). */
    public static void startAnimSets() {
        if (!animLocked) return;
        startAnimSets(name -> zombie.core.skinnedmodel.advancedanimation.AnimationSet.GetAnimationSet(name, false));
    }

    static synchronized void startAnimSets(java.util.function.Consumer<String> load) {
        if (animThread != null) return;
        Thread t = Threads.daemon(() -> {
            long t0 = System.nanoTime();
            for (String n : ANIM_SETS) {
                try { load.accept(n); } catch (Throwable e) { Log.say("preload anim set " + n + ": " + e); }
            }
            Log.say("preload anim sets: " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        }, "PZButter-animset-preload");
        animThread = t;
        t.start();
    }

    /** GameLoadingState.enter: wait for the preload so the loader never reads a half-filled cache. Returns at once when none was started. */
    public static void joinAnimSets() {
        Thread t;
        synchronized (AnimSetPreload.class) { t = animThread; }
        if (t == null) return;
        long t0 = System.nanoTime();
        try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        Log.say("preload anim sets: waited " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }

    static Thread animalThread;

    /** The animation sets of the animal definitions, in definition order, without the four ANIM_SETS. */
    static java.util.List<String> animalSets(java.util.Collection<zombie.characters.animals.AnimalDefinitions> defs) {
        var names = new java.util.LinkedHashSet<String>();
        if (defs != null) for (var d : defs) if (d != null && d.animset != null && !d.animset.isEmpty()) names.add(d.animset);
        for (String core : ANIM_SETS) names.remove(core);
        return new java.util.ArrayList<>(names);
    }

    /** After the game's own AnimalDefinitions.loadAnimalDefinitions. Never starts that load: it reads Lua. */
    public static void startAnimalSets() {
        if (!animLocked || !Settings.flag("preloadAnimSets")) return;
        var defs = zombie.characters.animals.AnimalDefinitions.animalDefs;
        if (defs != null) startAnimalSets(animalSets(defs.values()),
            name -> zombie.core.skinnedmodel.advancedanimation.AnimationSet.GetAnimationSet(name, false));
    }

    static synchronized void startAnimalSets(java.util.List<String> names, java.util.function.Consumer<String> load) {
        if (animalThread != null || names.isEmpty()) return;
        Thread t = Threads.daemon(() -> {
            long t0 = System.nanoTime();
            for (String n : names) {
                try { load.accept(n); } catch (Throwable e) { Log.say("preload anim set " + n + ": " + e); }
            }
            Log.say("preload anim sets: animals " + names.size() + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        }, "PZButter-animal-animset-preload");
        animalThread = t;
        t.start();
    }

    /** GameLoadingState.exit: no animal parse may hold the GetAnimationSet lock once play starts. */
    public static void joinAnimalSets() {
        Thread t;
        synchronized (AnimSetPreload.class) { t = animalThread; }
        if (t == null || !t.isAlive()) return;
        long t0 = System.nanoTime();
        try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        Log.say("preload anim sets: animals waited " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }

    static synchronized void resetAnimSets() { animThread = null; animalThread = null; }

    /** E2 earlyModels: GameWindow.initShared calls AnimSetPreload.earlyModels right after SpriteModelManager.init. */
    static byte[] earlyModels(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("AnimSetPreload.earlyModels: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.AnimSetPreload");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("init") && i.owner().asInternalName().equals("zombie/spriteModel/SpriteModelManager")) {
                    cb.invokestatic(bf, "earlyModels", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[0]++;
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("initShared") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E3 preloadAnimSets (1/3): after the ModelManager.create in GameWindow.enter, AnimSetPreload.startAnimSets (a no-op when the early path started it). */
    static byte[] animSetStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("AnimSetPreload.animSetStart: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.AnimSetPreload");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("create") && i.owner().asInternalName().equals("zombie/core/skinnedmodel/ModelManager")) {
                    cb.invokestatic(bf, "startAnimSets", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[0]++;
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E3 (2/3): GameLoadingState.enter joins the boot preload first, exit the animal preload (Plan 35 Task 2). */
    static byte[] animSetJoin(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IntroSkip.GLS)) return pzbutter.Miss.because("AnimSetPreload.animSetJoin: !m.thisClass().asInternalName().equals(IntroSkip.GLS)");
        byte[] out = joinFirst(m, loader, "enter", "joinAnimSets");
        return out == null ? null : joinFirst(ClassFile.of().parse(out), loader, "exit", "joinAnimalSets");
    }

    /** The named ()V method starts with a call of the join hook. */
    static byte[] joinFirst(ClassModel m, ClassLoader loader, String method, String join) {
        ClassDesc bf = ClassDesc.of("pzbutter.AnimSetPreload");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(bf, join, MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString(method) && x.methodType().equalsString("()V"))) return null;
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString(method) && x.methodType().equalsString("()V"), ct));
    }

    static final String ANIMSET = "zombie/core/skinnedmodel/advancedanimation/AnimationSet";

    /** E3 (3/3): AnimationSet.GetAnimationSet becomes synchronized (the preload thread and the game share its map). */
    static byte[] animSetLock(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ANIMSET)) return pzbutter.Miss.because("AnimSetPreload.animSetLock: !m.thisClass().asInternalName().equals(ANIMSET)");
        int[] seen = {0};
        ClassTransform t = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.methodName().equalsString("GetAnimationSet") && mm.methodType().equalsString("(Ljava/lang/String;Z)L" + ANIMSET + ";")) {
                cb.withMethod(mm.methodName(), mm.methodType(), mm.flags().flagsMask() | java.lang.classfile.ClassFile.ACC_SYNCHRONIZED, mb -> mm.forEach(el -> { if (!(el instanceof java.lang.classfile.AccessFlags)) mb.with(el); }));
                seen[0]++;
                return;
            }
            cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, t);
        if (seen[0] == 1) AnimSetPreload.animLocked = true;
        return seen[0] == 1 ? out : null;
    }
}
