package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E19 noLoadingScreen, noLoadFade (split from BootFast and BootRewrites, C-442). */
public final class LoadScreen {
    private LoadScreen() {}

    static void init() {
        noLoad = Settings.flag("noLoadingScreen");
    }

    static volatile boolean noLoad;

    static int savedLightingFps = -1;

    static long boostUntilNs;

    /** GameLoadingState.render after its black rectangle: nothing else is drawn while the world loads (single player, no error or conversion on screen). */
    public static boolean blackFrame(boolean worldVersionError, boolean unexpectedError, boolean playerWrongIP, boolean convertingWorld) {
        return blackFrame(noLoad, IntroSkip.multiplayer(), worldVersionError || unexpectedError || playerWrongIP || convertingWorld);
    }

    static boolean blackFrame(boolean enabled, boolean mp, boolean dialogOrError) { return enabled && !mp && !dialogOrError; }

    /** The stock click-to-start gate of render: loading done, player created, and (not a new game, or the intro is over, or a tutorial; or noIntroWait). */
    public static boolean promptReady(boolean done, boolean playerCreated, boolean newGame, float introTime, boolean tutorial) {
        return done && playerCreated && (!newGame || introTime >= 33.0f || tutorial || (IntroSkip.noIntro && !IntroSkip.multiplayer()));
    }

    /** IngameState.enter's UIManager.FadeIn(0.35): the fade is cancelled and the lighting thread runs at 240 fps until the world is lit, three seconds at most. */
    public static void worldFadeIn(double seconds) {
        zombie.ui.UIManager.FadeIn(seconds);
        if (!noLoad || IntroSkip.multiplayer()) return;
        try {
            zombie.ui.UIManager.setFadeInTime(0.0);
            zombie.ui.UIManager.fadeAlpha = 0.0f;
            savedLightingFps = zombie.core.PerformanceSettings.lightingFps;
            zombie.core.PerformanceSettings.lightingFps = 240;
            boostUntilNs = System.nanoTime() + 3_000_000_000L;
        } catch (Throwable t) {
            Log.say("no loading screen: " + t);
        }
    }

    /** GameWindow.logic, once per frame: the lighting boost ends after three seconds. */
    public static void noLoadTick() {
        if (boostUntilNs != 0 && System.nanoTime() >= boostUntilNs) endBoost();
    }

    // Game thread, inside LightingJNI.update: the flags its own loop writes are counted, so nothing is scanned a second time.
    static int litChunks, unlitChunks;

    public static void litBegin() { litChunks = unlitChunks = 0; }

    /** In place of the store to IsoChunk.lightingNeverDone[player]. */
    public static void litStore(boolean[] neverDone, int player, boolean value) {
        neverDone[player] = value;
        if (boostUntilNs != 0) {
            if (value) unlitChunks++;
            else litChunks++;
        }
    }

    /** The end of a lighting pass. */
    public static void litPass() {
        if (boostUntilNs == 0) return;
        try {
            if (worldLit(litChunks, unlitChunks, zombie.iso.IsoChunkMap.chunkGridWidth)) endBoost();
        } catch (Throwable t) {
            Log.say("no loading screen: " + t);   // the three-second end still applies
        }
    }

    static boolean worldLit(int lit, int unlit, int gridWidth) { return unlit == 0 && gridWidth > 0 && lit * 4 >= gridWidth * gridWidth * 3; }

    static void endBoost() {
        boostUntilNs = 0;
        if (savedLightingFps >= 0) { zombie.core.PerformanceSettings.lightingFps = savedLightingFps; savedLightingFps = -1; }
    }

    /**
     * E19 noLoadingScreen (1/3): render returns right after its black rectangle when LoadScreen.blackFrame says so. The return still
     * advances the screen fader (stock's next call): enter() starts a fade from black that only render moves on, and exit()'s
     * "while fading: sleep" loop would otherwise play the whole fade after the load. The saved UIManager.useUiFbo local is found in
     * the code (the "getstatic useUiFbo; istore n" before the rectangle), not assumed.
     */
    static byte[] blackFrame(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IntroSkip.GLS)) return pzbutter.Miss.because("LoadScreen.blackFrame: !m.thisClass().asInternalName().equals(IntroSkip.GLS)");
        var rm = Rewrites.method(m, "render", "()V");
        if (rm == null || rm.code().isEmpty()) return pzbutter.Miss.because("LoadScreen.blackFrame: rm == null || rm.code().isEmpty()");
        int fboSlot = -1;
        {
            var ins = rm.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
            for (int i = 0; i + 1 < ins.size(); i++) {
                if (ins.get(i) instanceof java.lang.classfile.instruction.FieldInstruction fi && fi.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && fi.owner().asInternalName().equals("zombie/ui/UIManager") && fi.name().equalsString("useUiFbo")
                    && ins.get(i + 1) instanceof java.lang.classfile.instruction.StoreInstruction st && st.typeKind() == java.lang.classfile.TypeKind.INT) {
                    if (fboSlot >= 0) return pzbutter.Miss.because("LoadScreen.blackFrame: fboSlot >= 0");   // two saves: another shape
                    fboSlot = st.slot();
                }
                if (ins.get(i) instanceof java.lang.classfile.instruction.InvokeInstruction iv && iv.name().equalsString("renderi")
                    && iv.owner().asInternalName().equals("zombie/core/SpriteRenderer")) break;
            }
        }
        if (fboSlot < 0) return pzbutter.Miss.because("LoadScreen.blackFrame: fboSlot < 0");
        final int fbo = fboSlot;
        ClassDesc fader = ClassDesc.of("zombie.ui.ScreenFader");
        ClassDesc bf = ClassDesc.of("pzbutter.LoadScreen"), self = ClassDesc.of("zombie.gameStates.GameLoadingState"), core = ClassDesc.of("zombie.core.Core"), ui = ClassDesc.of("zombie.ui.UIManager");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (seen[0] == 0 && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("renderi") && i.owner().asInternalName().equals("zombie/core/SpriteRenderer")) {
                    seen[0]++;
                    java.lang.classfile.Label cont = cb.newLabel();
                    cb.getstatic(self, "worldVersionError", ConstantDescs.CD_boolean).getstatic(self, "unexpectedError", ConstantDescs.CD_boolean)
                      .getstatic(self, "playerWrongIP", ConstantDescs.CD_boolean).getstatic(self, "convertingWorld", ConstantDescs.CD_boolean)
                      .invokestatic(bf, "blackFrame", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean))
                      .ifeq(cont);
                    // update() waits for showedClickToSkip, which only the stock prompt drawing sets: set it when the stock gate would draw the prompt
                    java.lang.classfile.Label noPrompt = cb.newLabel();
                    cb.getstatic(self, "done", ConstantDescs.CD_boolean).getstatic(self, "playerCreated", ConstantDescs.CD_boolean).getstatic(self, "newGame", ConstantDescs.CD_boolean)
                      .aload(0).getfield(self, "time", ConstantDescs.CD_float)
                      .invokestatic(core, "getInstance", MethodTypeDesc.of(core)).invokevirtual(core, "isTutorial", MethodTypeDesc.of(ConstantDescs.CD_boolean))
                      .invokestatic(bf, "promptReady", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ConstantDescs.CD_float, ConstantDescs.CD_boolean))
                      .ifeq(noPrompt).iconst_1().putstatic(self, "showedClickToSkip", ConstantDescs.CD_boolean).labelBinding(noPrompt);
                    cb.getstatic(self, "screenFader", fader).invokevirtual(fader, "update", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cb
                      .invokestatic(core, "getInstance", MethodTypeDesc.of(core)).invokevirtual(core, "EndFrameUI", MethodTypeDesc.of(ConstantDescs.CD_void))
                      .iload(fbo).putstatic(ui, "useUiFbo", ConstantDescs.CD_boolean).return_().labelBinding(cont);
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("render") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String INGAME = "zombie/gameStates/IngameState";

    /** E19 (2/3): IngameState.enter's UIManager.FadeIn(0.35) becomes LoadScreen.worldFadeIn. */
    static final String MENU = "zombie/gameStates/MainScreenState";

    /**
     * noLoadFade (Plan 33 I2): MainScreenState.exit fades the menu to black over 250 ms. Full black at once, drawn three
     * times, so queued menu frames are flushed before the menu video texture is freed; the fade loop then ends.
     */
    static byte[] noMenuFade(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(MENU)) return pzbutter.Miss.because("LoadScreen.noMenuFade: !m.thisClass().asInternalName().equals(MENU)");
        int[] seen = new int[2];
        java.lang.classfile.CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("java/lang/Math") && i.name().equalsString("min")) {
                cb.pop().pop().fconst_1(); seen[0]++; return;
            }
            cb.with(e);
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals(MENU) && i.name().equalsString("render")
                && i.type().equalsString("()V")) {
                for (int more = 0; more < 2; more++) cb.aload(0).invokevirtual(ClassDesc.ofInternalName(MENU), "render", MethodTypeDesc.of(ConstantDescs.CD_void));
                seen[1]++;
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("exit") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 1 ? out : null;
    }

    static byte[] noFade(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(INGAME)) return pzbutter.Miss.because("LoadScreen.noFade: !m.thisClass().asInternalName().equals(INGAME)");
        ClassDesc bf = ClassDesc.of("pzbutter.LoadScreen");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("FadeIn") && i.owner().asInternalName().equals("zombie/ui/UIManager") && i.type().equalsString("(D)V")) {
                    cb.invokestatic(bf, "worldFadeIn", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_double)); seen[0]++; return;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /**
     * E19, Plan 33 I1: LightingJNI.update's store of lightingNeverDone (right after chunkLightingDone) goes through LoadScreen.litStore,
     * which counts it; the counts start with the method and are judged before its first stateEndUpdate.
     */
    static byte[] litCount(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/iso/LightingJNI")) return pzbutter.Miss.because("LoadScreen.litCount: !m.thisClass().asInternalName().equals(\"zombie/iso/LightingJNI\")");
        ClassDesc bf = ClassDesc.of("pzbutter.LoadScreen");
        MethodTypeDesc none = MethodTypeDesc.of(ConstantDescs.CD_void);
        int[] seen = new int[3];   // starts, stores, passes
        boolean[] done = {false};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { seen[0]++; cb.invokestatic(bf, "litBegin", none); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("chunkLightingDone")) done[0] = true;
                else if (done[0] && e instanceof java.lang.classfile.instruction.ArrayStoreInstruction a && a.opcode() == java.lang.classfile.Opcode.BASTORE) {
                    done[0] = false;
                    seen[1]++;
                    cb.invokestatic(bf, "litStore", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean.arrayType(), ConstantDescs.CD_int, ConstantDescs.CD_boolean));
                    return;
                } else if (seen[2] == 0 && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("stateEndUpdate")) {
                    seen[2]++;
                    cb.invokestatic(bf, "litPass", none);
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("update") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 1 && seen[2] == 1 ? out : null;
    }

    /** E19 (3/3): GameWindow.logic ends the lighting boost after its pump. */
    static byte[] noLoadTick(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("LoadScreen.noLoadTick: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.LoadScreen");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("updateAsyncTransactions")) {
                    cb.invokestatic(bf, "noLoadTick", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++;
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("logic") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
