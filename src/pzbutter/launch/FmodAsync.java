package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E14 fmodAsync (split from BootFast and BootRewrites, C-442). */
public final class FmodAsync {
    private FmodAsync() {}

    static Thread fmodThread;

    static volatile Throwable fmodFailure;

    static boolean audioQueued;

    static long fmodStartNs;

    /** The main-thread init's FMOD init call: a thread does it (the banks take about 1.6 s). */
    public static void fmodStart() {
        synchronized (FmodAsync.class) {
            if (fmodThread != null) return;
            fmodStartNs = System.nanoTime();
            fmodThread = Threads.daemon(() -> {
                try { fmod.fmod.FMODManager.instance.init(); } catch (Throwable t) { fmodFailure = t; }
            }, "PZButter-fmod-init");
            fmodThread.start();
        }
    }

    /** initShared, before the scripts load: wait for FMOD, then build what needs the banks (once, on this thread, as stock builds it on the main thread). */
    public static void fmodJoin() {
        Thread t;
        synchronized (FmodAsync.class) { t = fmodThread; fmodThread = null; }
        if (t != null) {
            long w0 = System.nanoTime();
            try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            Log.say("fmod init: " + (System.nanoTime() - fmodStartNs) / 1_000_000 + " ms on its thread, main thread waited " + (System.nanoTime() - w0) / 1_000_000 + " ms");
            if (fmodFailure != null) Log.say("fmod init failed: " + fmodFailure);
        }
        audioQueue();
    }

    /** The sound singletons and the four volume setters the main-thread init no longer runs; the same objects and values as stock. */
    static synchronized void audioQueue() {
        if (audioQueued) return;
        audioQueued = true;
        boolean off = zombie.core.Core.soundDisabled;
        zombie.SoundManager.instance = off ? new zombie.DummySoundManager() : new zombie.SoundManager();
        zombie.AmbientStreamManager.instance = off ? new zombie.DummyAmbientStreamManager() : new zombie.AmbientStreamManager();
        zombie.audio.BaseSoundBank.instance = off ? new zombie.audio.DummySoundBank() : new fmod.fmod.FMODSoundBank();
        var c = zombie.core.Core.getInstance();
        var sm = zombie.SoundManager.instance;
        sm.setSoundVolume(c.getOptionSoundVolume() / 10.0f);
        sm.setMusicVolume(c.getOptionMusicVolume() / 10.0f);
        sm.setAmbientVolume(c.getOptionAmbientVolume() / 10.0f);
        sm.setVehicleEngineVolume(c.getOptionVehicleEngineVolume() / 10.0f);
    }

    static synchronized void resetAudio() { fmodThread = null; fmodFailure = null; audioQueued = false; }

    /**
     * E14 fmodAsync (1/2): mainThreadInit starts FMOD on a thread (FmodAsync.fmodStart) and no longer builds the sound singletons and sets the four volumes;
     * FmodAsync.audioQueue does that after the join. The conditional constructions are dropped whole (from their "soundDisabled" read to the putstatic).
     */
    static byte[] fmodStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("FmodAsync.fmodStart: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.FmodAsync");
        int[] seen = {0, 0, 0};   // fmod init, constructions, volume setters
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.CodeElement heldSoundDisabled;
            boolean skipConstruct, skipVolume, skipFmodGet;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (skipConstruct) {
                    if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTSTATIC
                        && (f.name().equalsString("instance")) && (f.owner().asInternalName().equals("zombie/SoundManager") || f.owner().asInternalName().equals("zombie/AmbientStreamManager") || f.owner().asInternalName().equals("zombie/audio/BaseSoundBank"))) {
                        skipConstruct = false; seen[1]++;
                    }
                    return;
                }
                if (skipVolume) {
                    if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().stringValue().startsWith("set") && i.name().stringValue().endsWith("Volume")) { skipVolume = false; seen[2]++; }
                    return;
                }
                if (heldSoundDisabled != null) {
                    var h = heldSoundDisabled;
                    heldSoundDisabled = null;
                    if (e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFEQ) { skipConstruct = true; return; }   // "soundDisabled ? Dummy : Real" construction
                    cb.with(h);   // the FMOD guard (ifne): keep
                }
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("soundDisabled")) { heldSoundDisabled = e; return; }
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("instance") && f.owner().asInternalName().equals("fmod/fmod/FMODManager")) { skipFmodGet = true; return; }
                if (skipFmodGet && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("init") && i.owner().asInternalName().equals("fmod/fmod/FMODManager")) {
                    skipFmodGet = false; seen[0]++;
                    cb.invokestatic(bf, "fmodStart", MethodTypeDesc.of(ConstantDescs.CD_void));
                    return;
                }
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("instance") && f.owner().asInternalName().equals("zombie/SoundManager")) { skipVolume = true; return; }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("mainThreadInit") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 3 && seen[2] == 4 ? out : null;
    }

    /** E14 (2/2): initShared joins FMOD (and builds the queued singletons) before ScriptManager.Load. */
    static byte[] fmodJoin(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("FmodAsync.fmodJoin: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.FmodAsync");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (seen[0] == 0 && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && f.owner().asInternalName().equals("zombie/scripting/ScriptManager") && f.name().equalsString("instance")) {
                    cb.invokestatic(bf, "fmodJoin", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[0]++;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("initShared") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
