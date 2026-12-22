package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E17 noIntroWait, E18 noClickToStart, logoSkip (split from BootFast and BootRewrites, C-442). */
public final class IntroSkip {
    private IntroSkip() {}

    static void init() {
        noIntro = Settings.flag("noIntroWait");
        noClick = Settings.flag("noClickToStart");
        fastRejoin = Settings.flag("fastRejoin");
    }

    static volatile boolean noIntro, noClick;

    static boolean multiplayer() { return mp.getAsBoolean(); }

    /** True on a multiplayer client or server, or when that cannot be read. A test seam: the game's network classes do not initialise headless. */
    static java.util.function.BooleanSupplier mp = () -> {
        try { return zombie.network.GameClient.client || zombie.network.GameServer.server; } catch (Throwable t) { return true; }
    };

    /** GameLoadingState.render's prompt gate reads "newGame": with noIntroWait a loaded new game counts as a continued one (single player). */
    public static boolean introGate(boolean newGame) {
        return newGame && !(noIntro && !multiplayer());
    }

    /**
     * GameLoadingState.update, after loading is done, the streamer is idle and the animations are loaded: continue into the world without
     * the click. The same conditions as the click prompt: not a new game, or the 33 s intro is over, or a tutorial, or noIntroWait.
     */
    static boolean autoContinue(boolean enabled, boolean playerCreated, boolean newGame, float introTime, boolean tutorial, boolean noIntroWait, boolean mp) {
        return enabled && !mp && playerCreated && (!newGame || introTime >= 33.0f || tutorial || noIntroWait);
    }

    public static boolean autoContinueNow(boolean playerCreated, boolean newGame, float introTime, boolean tutorial) {
        boolean mp = multiplayer();
        if (fastRejoin && mp && !escHeld.getAsBoolean()) return autoContinue(true, playerCreated, newGame, introTime, tutorial, noIntro, false);   // C-353
        return autoContinue(noClick, playerCreated, newGame, introTime, tutorial, noIntro, mp);
    }

    /** C-353 fastRejoin: the same early continue on a multiplayer client; holding Esc as the prompt comes up keeps the click prompt. */
    static volatile boolean fastRejoin;

    static java.util.function.BooleanSupplier escHeld = () -> zombie.input.GameKeyboard.isKeyDownRaw(org.lwjglx.input.Keyboard.KEY_ESCAPE);

    static final Guard logoGuard = new Guard("logoSkip");

    static boolean logoChecked;

    /** TISLogoState's stage where a click ends the state: its alpha starts at 0, so the first update reports Continue. */
    static final int LOGO_END = 3;

    /** The stage after enter(): the end stage when the key is on, else what the game set. */
    static int logoStage(boolean on, int stage) { return on ? LOGO_END : stage; }

    /** TISLogoState.enter exit: the studio logos and the attribution screen are skipped. */
    @Guarded("logoGuard")
    public static void skipLogos(Object state) {
        if (!logoChecked) { logoChecked = true; logoGuard.arm(); }
        if (!logoGuard.on || !(state instanceof zombie.gameStates.TISLogoState s)) return;
        s.stage = logoStage(true, s.stage);
    }

    /** TISLogoState.render: true (skip the draw) while logoSkip is on. */
    public static boolean logoDrawSkipped(Object state) {
        try { return logoGuard.on && state instanceof zombie.gameStates.TISLogoState; } catch (Throwable t) { return false; }
    }

    static final String GLS = "zombie/gameStates/GameLoadingState";

    /** E17 noIntroWait: in render, the "newGame" read of the prompt gate (after "done" and "playerCreated") goes through IntroSkip.introGate. */
    static byte[] introWait(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GLS)) return pzbutter.Miss.because("IntroSkip.introWait: !m.thisClass().asInternalName().equals(GLS)");
        ClassDesc bf = ClassDesc.of("pzbutter.IntroSkip");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            int state;   // 1: getstatic playerCreated, 2: its ifeq
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.PseudoInstruction) return;
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("playerCreated")) { state = 1; return; }
                if (state == 1 && e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFEQ) { state = 2; return; }
                if (state == 2 && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("newGame")) {
                    cb.invokestatic(bf, "introGate", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean));
                    seen[0]++;
                }
                state = 0;
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("render") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E18 noClickToStart: update's "showedClickToSkip" wait is preceded by the early continue (prompt flag set, force flag cleared, Continue). */
    static byte[] noClick(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GLS)) return pzbutter.Miss.because("IntroSkip.noClick: !m.thisClass().asInternalName().equals(GLS)");
        ClassDesc bf = ClassDesc.of("pzbutter.IntroSkip"), self = ClassDesc.of("zombie.gameStates.GameLoadingState"), core = ClassDesc.of("zombie.core.Core"),
            action = ClassDesc.of("zombie.gameStates.GameStateMachine$StateAction");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (seen[0] == 0 && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("showedClickToSkip")) {
                    seen[0]++;
                    java.lang.classfile.Label stock = cb.newLabel();
                    cb.getstatic(self, "playerCreated", ConstantDescs.CD_boolean).getstatic(self, "newGame", ConstantDescs.CD_boolean)
                      .aload(0).getfield(self, "time", ConstantDescs.CD_float)
                      .invokestatic(core, "getInstance", MethodTypeDesc.of(core)).invokevirtual(core, "isTutorial", MethodTypeDesc.of(ConstantDescs.CD_boolean))
                      .invokestatic(bf, "autoContinueNow", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_float, ConstantDescs.CD_boolean))
                      .ifeq(stock)
                      .iconst_1().putstatic(self, "showedClickToSkip", ConstantDescs.CD_boolean).aload(0).iconst_0().putfield(self, "forceDone", ConstantDescs.CD_boolean)
                      .getstatic(action, "Continue", action).areturn().labelBinding(stock);
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("update") && x.methodType().equalsString("()Lzombie/gameStates/GameStateMachine$StateAction;"), ct));
        return seen[0] == 1 ? out : null;
    }
}
