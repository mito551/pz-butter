package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** FastTransform bodies for the Plan 31 phase E features. Each returns null for another class shape. */
final class BootRewrites {
    private BootRewrites() {}

    static final String TDT = "zombie/tileDepth/TileDepthTexture", PNG = "zombie/core/textures/PNGDecoder";

    /** E7 depthMapFast: load's pixel loop (up to the empty-flag test after it) becomes one BootFast.depthTile call that sets the empty flag. */
    static byte[] depthLoad(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TDT)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.tileDepth.TileDepthTexture"), buf = ClassDesc.of("java.nio.ByteBuffer");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            int phase;   // 0 start, 1 skipping the loop, 2 after it
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (phase == 0) {
                    phase = 1;
                    cb.aload(0).aload(2).iload(3).iload(4).iload(5).aload(0).getfield(self, "width", ConstantDescs.CD_int).aload(0).getfield(self, "height", ConstantDescs.CD_int)
                      .aload(1).invokestatic(bf, "depthTile", MethodTypeDesc.of(ConstantDescs.CD_boolean, buf, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int,
                          ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_float.arrayType()))
                      .putfield(self, "empty", ConstantDescs.CD_boolean);
                }
                if (phase == 1) {
                    // the loop ends with "iinc 7, 1; goto head" for the rows; what follows is the stock tail
                    if (e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.GOTO && prevInc7) { phase = 2; seen[0]++; }
                    prevInc7 = e instanceof java.lang.classfile.instruction.IncrementInstruction i && i.slot() == 7 && i.constant() == 1;
                    return;
                }
                cb.with(e);
            }
            boolean prevInc7;
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("load") && x.methodType().equalsString("([FLjava/nio/ByteBuffer;III)V"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String GW = "zombie/GameWindow";

    /** Two passes over one class as one rewrite: both apply or neither does (a half-applied key would leave the game inconsistent). */
    static java.util.function.BiFunction<byte[], ClassLoader, byte[]> both(java.util.function.BiFunction<byte[], ClassLoader, byte[]> a, java.util.function.BiFunction<byte[], ClassLoader, byte[]> b) {
        return (cf, l) -> { byte[] x = a.apply(cf, l); return x == null ? null : b.apply(x, l); };
    }

    /**
     * E1 bootPump: GameWindow.init starts the pump, initFonts pauses it around its own loop, mainThreadStart stops it after enter().
     * Each of the three methods gets exactly one change; any other shape returns null.
     */
    static byte[] bootPump(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void), vz = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean);
        int[] seen = {0, 0, 0};
        java.lang.classfile.CodeTransform init = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(bf, "pumpStartNow", v); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        java.lang.classfile.CodeTransform fonts = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.iconst_1().invokestatic(bf, "pumpPause", vz); seen[1]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction) cb.iconst_0().invokestatic(bf, "pumpPause", vz);
                cb.with(e);
            }
        };
        java.lang.classfile.CodeTransform start = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("enter") && i.owner().asInternalName().equals(GW)) {
                    cb.invokestatic(bf, "pumpStop", v);   // enter() pumps the file system itself (ModelManager.create), so the pump is gone before it
                    seen[2]++;
                }
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
                if (n.equals("init") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(init)); return; }
                if (n.equals("initFonts") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(fonts)); return; }
                if (n.equals("mainThreadStart") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(start)); return; }
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 1 && seen[1] == 1 && seen[2] == 1 ? out : null;
    }

    /** E4 earlyTilePacks (1/4): GameWindow.initShared registers the packs and starts the depth maps after SpriteModelManager.init (and after earlyModels, when on). */
    static byte[] earlyPacks(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("init") && i.owner().asInternalName().equals("zombie/spriteModel/SpriteModelManager")) {
                    cb.invokestatic(bf, "earlyTilePacks", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[0]++;
                }
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("initShared") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E4 (2/4): enter()'s eight LoadTexturePack calls become loadPackOnce, its three depth-manager inits become the guarded ones, and logic() runs the deferred finishes after its pump. */
    static byte[] packsOnce(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), str = ConstantDescs.CD_String;
        int[] seen = {0, 0, 0};
        java.lang.classfile.CodeTransform enter = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) {
                    String o = i.owner().asInternalName(), n = i.name().stringValue();
                    if (o.equals(GW) && n.equals("LoadTexturePack") && i.type().equalsString("(Ljava/lang/String;I)V")) {
                        cb.invokestatic(bf, "loadPackOnce", MethodTypeDesc.of(ConstantDescs.CD_void, str, ConstantDescs.CD_int)); seen[0]++; return;
                    }
                    if (n.equals("init") && o.equals("zombie/tileDepth/TileDepthTextureManager")) { cb.invokestatic(bf, "depthInit", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("zombie.tileDepth.TileDepthTextureManager"))); seen[1]++; return; }
                    if (n.equals("init") && o.equals("zombie/tileDepth/TileDepthMapManager")) { cb.invokestatic(bf, "mapInit", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("zombie.tileDepth.TileDepthMapManager"))); seen[1]++; return; }
                    if (n.equals("init") && o.equals("zombie/tileDepth/TileSeamManager")) { cb.invokestatic(bf, "seamInit", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("zombie.tileDepth.TileSeamManager"))); seen[1]++; return; }
                }
                cb.with(e);
            }
        };
        java.lang.classfile.CodeTransform logic = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("updateAsyncTransactions")) {
                    cb.invokestatic(bf, "runDeferredFinishes", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[2]++;
                }
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
                if (n.equals("enter") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(enter)); return; }
                if (n.equals("logic") && d.equals("()V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(logic)); return; }
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 8 && seen[1] == 3 && seen[2] == 1 ? out : null;
    }

    static final String TDM = "zombie/tileDepth/TileDepthTextureManager", ISOWORLD = "zombie/iso/IsoWorld";

    /** E4 (3/4): finishedLoadTask waits for the next pump while IsoWorld.init refills the sprite maps. */
    static byte[] finishDefer(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TDM)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label go = cb.newLabel();
                cb.aload(0).invokestatic(bf, "deferFinish", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object)).ifeq(go).return_().labelBinding(go);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("finishedLoadTask") && x.methodType().equalsString("()V"), ct));
    }

    /** E4 (4/4): IsoWorld.init opens the window before the first sprite-manager dispose and closes it after registerFakeJumboTree. */
    static byte[] spriteWindow(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISOWORLD)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int[] seen = {0, 0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (seen[0] == 0 && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("Dispose") && i.owner().asInternalName().equals("zombie/iso/sprite/IsoSpriteManager")) {
                    // stack: [manager]; open the window under it
                    cb.invokestatic(bf, "spriteWindowOpen", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[0]++;
                }
                cb.with(e);
                if (seen[1] == 0 && seen[0] == 1 && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("registerFakeJumboTree")) {
                    cb.invokestatic(bf, "spriteWindowClose", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[1]++;
                }
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("init") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 1 ? out : null;
    }

    /** E16 bodyAtlasPrewarm: IsoWorld.render calls BootFast.prewarmTick right before its first DeadBodyAtlas.render. */
    static byte[] prewarm(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISOWORLD)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.CodeElement held;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                // "getstatic DeadBodyAtlas.instance; invokevirtual render": the tick goes before the getstatic
                if (seen[0] == 0 && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && f.owner().asInternalName().equals("zombie/core/skinnedmodel/DeadBodyAtlas") && f.name().equalsString("instance")) {
                    cb.invokestatic(bf, "prewarmTick", MethodTypeDesc.of(ConstantDescs.CD_void));
                    seen[0]++;
                }
                cb.with(e);
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("renderInternal") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /**
     * E14 fmodAsync (1/2): mainThreadInit starts FMOD on a thread (BootFast.fmodStart) and no longer builds the sound singletons and sets the four volumes;
     * BootFast.audioQueue does that after the join. The conditional constructions are dropped whole (from their "soundDisabled" read to the putstatic).
     */
    static byte[] fmodStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("mainThreadInit") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 3 && seen[2] == 4 ? out : null;
    }

    /** E14 (2/2): initShared joins FMOD (and builds the queued singletons) before ScriptManager.Load. */
    static byte[] fmodJoin(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("initShared") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E2 earlyModels: GameWindow.initShared calls BootFast.earlyModels right after SpriteModelManager.init. */
    static byte[] earlyModels(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("initShared") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E3 preloadAnimSets (1/3): after the ModelManager.create in GameWindow.enter, BootFast.startAnimSets (a no-op when the early path started it). */
    static byte[] animSetStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /**
     * E19 noLoadingScreen (1/3): render returns right after its black rectangle when BootFast.blackFrame says so. The return still
     * advances the screen fader (stock's next call): enter() starts a fade from black that only render moves on, and exit()'s
     * "while fading: sleep" loop would otherwise play the whole fade after the load. The saved UIManager.useUiFbo local is found in
     * the code (the "getstatic useUiFbo; istore n" before the rectangle), not assumed.
     */
    static byte[] blackFrame(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GLS)) return null;
        var rm = Rewrites.method(m, "render", "()V");
        if (rm == null || rm.code().isEmpty()) return null;
        int fboSlot = -1;
        {
            var ins = rm.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
            for (int i = 0; i + 1 < ins.size(); i++) {
                if (ins.get(i) instanceof java.lang.classfile.instruction.FieldInstruction fi && fi.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && fi.owner().asInternalName().equals("zombie/ui/UIManager") && fi.name().equalsString("useUiFbo")
                    && ins.get(i + 1) instanceof java.lang.classfile.instruction.StoreInstruction st && st.typeKind() == java.lang.classfile.TypeKind.INT) {
                    if (fboSlot >= 0) return null;   // two saves: another shape
                    fboSlot = st.slot();
                }
                if (ins.get(i) instanceof java.lang.classfile.instruction.InvokeInstruction iv && iv.name().equalsString("renderi")
                    && iv.owner().asInternalName().equals("zombie/core/SpriteRenderer")) break;
            }
        }
        if (fboSlot < 0) return null;
        final int fbo = fboSlot;
        ClassDesc fader = ClassDesc.of("zombie.ui.ScreenFader");
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.gameStates.GameLoadingState"), core = ClassDesc.of("zombie.core.Core"), ui = ClassDesc.of("zombie.ui.UIManager");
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("render") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String INGAME = "zombie/gameStates/IngameState";

    /** E19 (2/3): IngameState.enter's UIManager.FadeIn(0.35) becomes BootFast.worldFadeIn. */
    static final String MENU = "zombie/gameStates/MainScreenState";

    /**
     * noLoadFade (Plan 33 I2): MainScreenState.exit fades the menu to black over 250 ms. Full black at once, drawn three
     * times, so queued menu frames are flushed before the menu video texture is freed; the fade loop then ends.
     */
    static byte[] noMenuFade(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(MENU)) return null;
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("exit") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 1 ? out : null;
    }

    static byte[] noFade(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(INGAME)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("FadeIn") && i.owner().asInternalName().equals("zombie/ui/UIManager") && i.type().equalsString("(D)V")) {
                    cb.invokestatic(bf, "worldFadeIn", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_double)); seen[0]++; return;
                }
                cb.with(e);
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E1 bootPump, Plan 33 I4 beat: FileSystemImpl's one ExecutorService.submit(Runnable) goes through BootFast.submit. */
    static byte[] pumpSubmit(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/fileSystem/FileSystemImpl")) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), service = ClassDesc.of("java.util.concurrent.ExecutorService"),
            future = ClassDesc.of("java.util.concurrent.Future"), runnable = ClassDesc.of("java.lang.Runnable");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("java/util/concurrent/ExecutorService")
                    && i.name().equalsString("submit") && i.type().equalsString("(Ljava/lang/Runnable;)Ljava/util/concurrent/Future;")) {
                seen[0]++;
                cb.invokestatic(bf, "submit", MethodTypeDesc.of(future, service, runnable));
            } else cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> true, ct));
        return seen[0] == 1 ? out : null;
    }

    /**
     * E19, Plan 33 I1: LightingJNI.update's store of lightingNeverDone (right after chunkLightingDone) goes through BootFast.litStore,
     * which counts it; the counts start with the method and are judged before its first stateEndUpdate.
     */
    static byte[] litCount(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/iso/LightingJNI")) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("update") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 1 && seen[2] == 1 ? out : null;
    }

    /** E19 (3/3): GameWindow.logic ends the lighting boost after its pump. */
    static byte[] noLoadTick(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("updateAsyncTransactions")) {
                    cb.invokestatic(bf, "noLoadTick", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++;
                }
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("logic") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String LOADANIM = "zombie/core/skinnedmodel/model/FileTask_LoadAnimation";

    /** E10 animClipCache: loadX and loadFBX of FileTask_LoadAnimation ask BootFast.clipLookup first and hand a fresh import to clipStore on return. */
    static byte[] clipCache(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LOADANIM)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.core.skinnedmodel.model.FileTask_LoadAnimation"), asset = ClassDesc.of("zombie.core.skinnedmodel.model.AnimationAsset"),
            pas = ClassDesc.of("zombie.core.skinnedmodel.model.jassimp.ProcessedAiScene");
        int[] seen = {0, 0};
        java.util.function.Function<Character, java.lang.classfile.CodeTransform> mk = kind -> new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label miss = cb.newLabel();
                cb.aload(0).getfield(self, "fileName", ConstantDescs.CD_String).aload(0).getfield(self, "anim", asset).bipush(kind)
                  .invokestatic(bf, "clipLookup", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_String, ConstantDescs.CD_Object, ConstantDescs.CD_char))
                  .dup().ifnull(miss).checkcast(pas).areturn().labelBinding(miss).pop();
                seen[0]++;
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.ARETURN) {
                    cb.dup().aload(0).getfield(self, "fileName", ConstantDescs.CD_String).aload(0).getfield(self, "anim", asset).bipush(kind)
                      .invokestatic(bf, "clipStore", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_String, ConstantDescs.CD_Object, ConstantDescs.CD_char));
                    seen[1]++;
                }
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                if (n.equals("loadX") && mm.methodType().equalsString("()Lzombie/core/skinnedmodel/model/jassimp/ProcessedAiScene;")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(mk.apply('X'))); return; }
                if (n.equals("loadFBX") && mm.methodType().equalsString("()Lzombie/core/skinnedmodel/model/jassimp/ProcessedAiScene;")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(mk.apply('F'))); return; }
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 2 && seen[1] >= 2 ? out : null;
    }

    static final String LUACOMP = "se/krka/kahlua/luaj/compiler/LuaCompiler";

    /** E11 luaPrecompile (1/2): the private loadis(Reader, name, src, env, origin) is BootFast.precompiledLoad (42.23: the trailing ChunkOrigin). */
    static byte[] precompileLoad(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LUACOMP)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), rd = ClassDesc.of("java.io.Reader"), tab = ClassDesc.of("se.krka.kahlua.vm.KahluaTable"), clo = ClassDesc.of("se.krka.kahlua.vm.LuaClosure");
        return FastTransform.replaceBody(m, loader, "loadis", "(Ljava/io/Reader;Ljava/lang/String;Ljava/lang/String;Lse/krka/kahlua/vm/KahluaTable;Lse/krka/kahlua/vm/ChunkOrigin;)Lse/krka/kahlua/vm/LuaClosure;", cb -> cb
            .aload(0).aload(1).aload(2).aload(3).aload(4).invokestatic(bf, "precompiledLoad", MethodTypeDesc.of(clo, rd, ConstantDescs.CD_String, ConstantDescs.CD_String, tab, ClassDesc.of("se.krka.kahlua.vm.ChunkOrigin"))).areturn());
    }

    /** E11 (2/2): GameWindow.init starts the compile jobs right after loadModPackFiles. */
    static byte[] precompileStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("loadModPackFiles") && i.owner().asInternalName().equals("zombie/ZomboidFileSystem")) {
                    cb.invokestatic(bf, "precompileStart", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++;
                }
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("init") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String GS = "zombie/network/GameServer";

    /** server-lua-precompiler: GameServer.doMinimumInit starts the compile jobs right after ZomboidFileSystem.loadMods(List). */
    static byte[] precompileStartServer(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GS)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("loadMods") && i.owner().asInternalName().equals("zombie/ZomboidFileSystem")) {
                    cb.invokestatic(bf, "precompileStartServer", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++;
                }
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("doMinimumInit") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String IMAGEDATA = "zombie/core/textures/ImageData";

    // TODO: Variant rounds (V-025)
    /** E12 mipmapArrays: the two mip scalers and the per-level premultiply ask BootFast first (stock runs while the mip-colour debug option is on). */
    static byte[] mipmaps(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IMAGEDATA)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), mip = ClassDesc.of("zombie.core.textures.MipMapLevel"), self = ClassDesc.of("zombie.core.textures.ImageData");
        int[] seen = {0};
        java.util.function.BiFunction<String, java.util.function.Consumer<java.lang.classfile.CodeBuilder>, java.lang.classfile.CodeTransform> mk = (name, emit) -> new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { emit.accept(cb); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        var maxT = mk.apply("max", cb -> { java.lang.classfile.Label stock = cb.newLabel();
            cb.aload(0).getfield(self, "preserveTransparentColor", ConstantDescs.CD_boolean).aload(1).aload(2)
              .invokestatic(bf, "mipMax", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, mip, mip)).ifeq(stock).return_().labelBinding(stock); });
        // stock stays reachable behind the hook: a hook that only returns leaves dead code, max_locals shrinks, and the kept local-variable table makes the JVM refuse the class
        var preT = mk.apply("pre", cb -> { java.lang.classfile.Label stock = cb.newLabel();
            cb.aload(1).invokestatic(bf, "mipPremultiply", MethodTypeDesc.of(ConstantDescs.CD_boolean, mip)).ifeq(stock).return_().labelBinding(stock); });
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
                if (n.equals("scaleMipLevelMaxAlpha")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(maxT)); return; }
                // scaleMipLevelAverage stays stock: offline 1024->512 stock 1.25 ms, the array version 2.3 ms (C-143)
                if (n.equals("performPreMultipliedAlpha") && d.equals("(Lzombie/core/textures/MipMapLevel;)V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(preT)); return; }
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 2 ? out : null;
    }

    static final String ITEM = "zombie/scripting/objects/Item";

    /** A "simple" test of DoParam's chain: {aload_1, String.trim, ldc "X", equalsIgnoreCase, ifeq}. Returns the constant or null. */
    private static String simpleTest(java.util.List<java.lang.classfile.CodeElement> els, int i) {
        java.util.List<java.lang.classfile.CodeElement> w = new java.util.ArrayList<>();
        if (els.get(i) instanceof java.lang.classfile.PseudoInstruction) return null;
        for (int j = i; j < els.size() && w.size() < 5; j++) {
            if (els.get(j) instanceof java.lang.classfile.PseudoInstruction) continue;
            w.add(els.get(j));
        }
        if (w.size() < 5) return null;
        if (!(w.get(0) instanceof java.lang.classfile.instruction.LoadInstruction l && l.slot() == 1 && l.typeKind() == java.lang.classfile.TypeKind.REFERENCE)) return null;
        if (!(w.get(1) instanceof java.lang.classfile.instruction.InvokeInstruction t && t.name().equalsString("trim") && t.owner().asInternalName().equals("java/lang/String"))) return null;
        if (!(w.get(2) instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof String s)) return null;
        if (!(w.get(3) instanceof java.lang.classfile.instruction.InvokeInstruction q && q.name().equalsString("equalsIgnoreCase"))) return null;
        if (!(w.get(4) instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFEQ)) return null;
        return s;
    }

    /**
     * E13 itemParamSwitch: Item.DoParam(name, value), after its attribute lookup, jumps straight to the branch of the first test that matches
     * (BootFast.paramIndex) instead of running ~360 equalsIgnoreCase tests; the bodies and tests are unchanged, a key that no simple test names
     * (or that a complex test might take first) runs the stock chain from its first test.
     */
    static byte[] itemParam(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ITEM)) return null;
        var method = m.methods().stream().filter(x -> x.methodName().equalsString("DoParam") && x.methodType().equalsString("(Ljava/lang/String;Ljava/lang/String;)V") && x.code().isPresent()).findFirst().orElse(null);
        if (method == null) return null;
        java.util.List<java.lang.classfile.CodeElement> els = method.code().get().elementList();
        java.util.List<String> simple = new java.util.ArrayList<>();
        java.util.List<Integer> simpleAt = new java.util.ArrayList<>();
        for (int i = 0; i < els.size(); i++) {
            String s = simpleTest(els, i);
            if (s != null) { simple.add(s); simpleAt.add(i); }
        }
        if (simple.size() < 50) return null;   // not the chain we know
        // constants of equalsIgnoreCase calls that are not part of a simple test
        java.util.Set<Integer> simpleConstIdx = new java.util.HashSet<>();
        for (int at : simpleAt) { int seen = 0; for (int j = at; j < els.size() && seen < 3; j++) { if (els.get(j) instanceof java.lang.classfile.PseudoInstruction) continue; seen++; if (seen == 3) simpleConstIdx.add(j); } }
        java.util.List<String> complex = new java.util.ArrayList<>();
        for (int j = 0; j + 1 < els.size(); j++) {
            if (els.get(j) instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof String s && !simpleConstIdx.contains(j)) {
                int k = j + 1;
                while (k < els.size() && els.get(k) instanceof java.lang.classfile.PseudoInstruction) k++;
                if (k < els.size() && els.get(k) instanceof java.lang.classfile.instruction.InvokeInstruction q && q.name().stringValue().startsWith("equals")) complex.add(s);
            }
        }
        // element index of the first simple test: the dispatch goes right before it
        int first = simpleAt.get(0);
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        int n = simple.size();
        int[] state = {0, 0};   // element counter, tests bound
        java.lang.classfile.Label[] body = new java.lang.classfile.Label[n];
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                int idx = state[0]++;
                if (idx == first) {
                    java.lang.classfile.Label chain = cb.newLabel();
                    for (int i = 0; i < n; i++) body[i] = cb.newLabel();
                    cb.aload(1).invokevirtual(ClassDesc.of("java.lang.String"), "trim", MethodTypeDesc.of(ConstantDescs.CD_String))
                      .invokestatic(bf, "paramIndex", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_String));
                    var cases = new java.util.ArrayList<java.lang.classfile.instruction.SwitchCase>();
                    for (int i = 0; i < n; i++) cases.add(java.lang.classfile.instruction.SwitchCase.of(i, body[i]));
                    cb.lookupswitch(chain, cases);
                    cb.labelBinding(chain);
                }
                cb.with(e);
                // after the ifeq of the i-th simple test the body starts: bind its entry label here
                if (state[1] < n && simpleAt.get(state[1]) <= idx && e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFEQ) {
                    cb.labelBinding(body[state[1]]);
                    state[1]++;
                }
            }
        };
        String simpleJoined = String.join("\u0001", simple), complexJoined = String.join("\u0001", complex);
        ClassTransform t = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.methodName().equalsString("DoParam") && mm.methodType().equalsString("(Ljava/lang/String;Ljava/lang/String;)V") && mm.code().isPresent()) {
                cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(ct));
                return;
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, t);
        if (state[1] != n) return null;
        BootFast.paramInit(simpleJoined, complexJoined);   // the table comes from this class's own bytecode, in the JVM the game runs in
        return out;
    }

    /** The simple-test names the last itemParam rewrite read (test use). */
    static String[] lastSimpleKeys() { return BootFast.paramKeys(); }

    /** E15 shaderWarmup: GameLoadingState.enter queues the model shaders first. */
    static byte[] shaderWarmup(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GLS)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(bf, "shaderWarmup", MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
    }

    /** E3 (2/3): GameLoadingState.enter joins the boot preload first, exit the animal preload (Plan 35 Task 2). */
    static byte[] animSetJoin(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GLS)) return null;
        byte[] out = joinFirst(m, loader, "enter", "joinAnimSets");
        return out == null ? null : joinFirst(ClassFile.of().parse(out), loader, "exit", "joinAnimalSets");
    }

    /** The named ()V method starts with a call of BootFast.join. */
    private static byte[] joinFirst(ClassModel m, ClassLoader loader, String method, String join) {
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(bf, join, MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString(method) && x.methodType().equalsString("()V"))) return null;
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString(method) && x.methodType().equalsString("()V"), ct));
    }

    static final String ANIMSET = "zombie/core/skinnedmodel/advancedanimation/AnimationSet";

    /** E3 (3/3): AnimationSet.GetAnimationSet becomes synchronized (the preload thread and the game share its map). */
    static byte[] animSetLock(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ANIMSET)) return null;
        int[] seen = {0};
        ClassTransform t = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.methodName().equalsString("GetAnimationSet") && mm.methodType().equalsString("(Ljava/lang/String;Z)L" + ANIMSET + ";")) {
                cb.withMethod(mm.methodName(), mm.methodType(), mm.flags().flagsMask() | java.lang.classfile.ClassFile.ACC_SYNCHRONIZED, mb -> mm.forEach(el -> { if (!(el instanceof java.lang.classfile.AccessFlags)) mb.with(el); }));
                seen[0]++;
                return;
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, t);
        if (seen[0] == 1) BootFast.animLocked = true;
        return seen[0] == 1 ? out : null;
    }

    static final String LOADTASK = "zombie/tileDepth/TileDepthTextures$LoadTask";

    static final String CHUNKSAVE = "zombie/iso/ChunkSaveWorker";

    /** chunkSaveBulkWrite: writeBufferToDisk is {@code if (Core.getInstance().isNoSave()) return; ChunkSave.write(path, pooled.slice());}. */
    static byte[] chunkSave(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CHUNKSAVE)) return null;
        ClassDesc core = ClassDesc.of("zombie.core.Core"), pooled = ClassDesc.of("zombie.util.ByteBufferPooledObject"),
            buf = ClassDesc.of("java.nio.ByteBuffer"), self = ClassDesc.of("pzbutter.ChunkSave");
        return FastTransform.replaceBody(m, loader, "writeBufferToDisk", "(Ljava/lang/String;Lzombie/util/ByteBufferPooledObject;)V", cb -> {
            java.lang.classfile.Label save = cb.newLabel();
            cb.invokestatic(core, "getInstance", MethodTypeDesc.of(core)).invokevirtual(core, "isNoSave", MethodTypeDesc.of(ConstantDescs.CD_boolean))
                .ifeq(save).return_().labelBinding(save)
                .aload(0).aload(1).invokevirtual(pooled, "slice", MethodTypeDesc.of(buf))
                .invokestatic(self, "write", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, buf)).return_();
        });
    }

    /** E6 parallelDepthMaps: LoadTask.call is BootFast.depthTask(textures, file name) and null. */
    static byte[] depthTask(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LOADTASK)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.tileDepth.TileDepthTextures$LoadTask"), texs = ClassDesc.of("zombie.tileDepth.TileDepthTextures"),
            path = ClassDesc.of("java.nio.file.Path"), file = ClassDesc.of("java.io.File");
        return FastTransform.replaceBody(m, loader, "call", "()Ljava/lang/Object;", cb -> cb
            .aload(0).getfield(self, "textures", texs)
            .aload(0).getfield(self, "path", path).invokeinterface(path, "toFile", MethodTypeDesc.of(file)).invokevirtual(file, "getName", MethodTypeDesc.of(ConstantDescs.CD_String))
            .invokestatic(bf, "depthTask", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_String))
            .aconst_null().areturn());
    }

    static final String GLS = "zombie/gameStates/GameLoadingState";

    /** E17 noIntroWait: in render, the "newGame" read of the prompt gate (after "done" and "playerCreated") goes through BootFast.introGate. */
    static byte[] introWait(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GLS)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast");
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("render") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E18 noClickToStart: update's "showedClickToSkip" wait is preceded by the early continue (prompt flag set, force flag cleared, Continue). */
    static byte[] noClick(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GLS)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.gameStates.GameLoadingState"), core = ClassDesc.of("zombie.core.Core"),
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
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("update") && x.methodType().equalsString("()Lzombie/gameStates/GameStateMachine$StateAction;"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String TPD = "zombie/fileSystem/TexturePackDevice";

    /**
     * E9 packIndex: in TexturePackDevice.readPage a version-0 page whose end is recorded is skipped to instead of scanned byte by byte; a
     * scanned page's end is recorded; initMetaData saves the index before it returns.
     */
    static byte[] packIndex(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TPD)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.fileSystem.TexturePackDevice"), page = ClassDesc.of("zombie.fileSystem.TexturePackDevice$Page"),
            pis = ClassDesc.of("zombie.fileSystem.TexturePackDevice$PositionInputStream"), is = ClassDesc.of("java.io.InputStream");
        int[] seen = {0, 0};
        java.lang.classfile.CodeTransform read = new java.lang.classfile.CodeTransform() {
            java.lang.classfile.Label done;
            java.lang.classfile.Label exit;   // the label the version-0 scan jumps to when it is finished
            boolean injected, versionBranch, sawVersion;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.LabelTarget lt && exit != null && lt.label() == exit && seen[1] == 0) {
                    cb.with(e);
                    seen[1]++;
                    cb.aload(0).getfield(self, "filename", ConstantDescs.CD_String).aload(0).getfield(self, "version", ConstantDescs.CD_int)
                      .aload(2).getfield(page, "pngStart", ConstantDescs.CD_long).aload(1).invokevirtual(pis, "getPosition", MethodTypeDesc.of(ConstantDescs.CD_long))
                      .invokestatic(bf, "packRecord", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_long, ConstantDescs.CD_long));
                    cb.labelBinding(done);
                    return;
                }
                if (exit == null && injected && e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.GOTO) exit = b.target();
                cb.with(e);
                // "aload_0; getfield version; ifne <v1 branch>": the version-0 scan follows
                if (!injected && e instanceof java.lang.classfile.instruction.FieldInstruction f && f.name().equalsString("version")) sawVersion = true;
                else if (!injected && sawVersion && e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.IFNE) {
                    injected = true;
                    done = cb.newLabel();
                    java.lang.classfile.Label scan = cb.newLabel();
                    int end = cb.allocateLocal(java.lang.classfile.TypeKind.LONG);
                    cb.aload(0).getfield(self, "filename", ConstantDescs.CD_String).aload(2).getfield(page, "pngStart", ConstantDescs.CD_long)
                      .invokestatic(bf, "packEnd", MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_String, ConstantDescs.CD_long)).lstore(end)
                      .lload(end).lconst_0().lcmp().iflt(scan)
                      .aload(1).lload(end).aload(1).invokevirtual(pis, "getPosition", MethodTypeDesc.of(ConstantDescs.CD_long)).lsub()
                      .invokestatic(self, "skipInput", MethodTypeDesc.of(ConstantDescs.CD_long, is, ConstantDescs.CD_long)).pop2().goto_(done).labelBinding(scan);
                    seen[0]++;
                }
            }
        };
        java.lang.classfile.CodeTransform init = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction)
                    cb.aload(0).getfield(self, "filename", ConstantDescs.CD_String).invokestatic(bf, "packSave", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                if (n.equals("readPage")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(read)); return; }
                if (n.equals("initMetaData")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(init)); return; }
            }
            cb.with(e);
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 1 && seen[1] == 1 ? out : null;
    }

    /** E8 pngPaethFast (1/2): unfilterPaeth hands a four-byte-per-pixel row to BootFast.paeth4. */
    static byte[] paeth(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PNG)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.core.textures.PNGDecoder");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label stock = cb.newLabel();
                cb.aload(0).getfield(self, "bytesPerPixel", ConstantDescs.CD_int).iconst_4().if_icmpne(stock)
                  .aload(1).aload(2).aload(1).arraylength().invokestatic(bf, "paeth4", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_byte.arrayType(), ConstantDescs.CD_byte.arrayType(), ConstantDescs.CD_int))
                  .return_().labelBinding(stock);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("unfilterPaeth") && x.methodType().equalsString("([B[B)V"), ct));
    }

    /** E8 pngPaethFast (2/2): copyPALtoRGBA asks BootFast.palToRgba first (false: stock loop). */
    static byte[] palette(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PNG)) return null;
        ClassDesc bf = ClassDesc.of("pzbutter.BootFast"), self = ClassDesc.of("zombie.core.textures.PNGDecoder"), buf = ClassDesc.of("java.nio.ByteBuffer");
        ClassDesc bytes = ConstantDescs.CD_byte.arrayType();
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label stock = cb.newLabel();
                cb.aload(1).aload(2).aload(0).getfield(self, "palette", bytes).aload(0).getfield(self, "paletteA", bytes)
                  .invokestatic(bf, "palToRgba", MethodTypeDesc.of(ConstantDescs.CD_boolean, buf, bytes, bytes, bytes)).ifeq(stock).return_().labelBinding(stock);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("copyPALtoRGBA") && x.methodType().equalsString("(Ljava/nio/ByteBuffer;[B)V"), ct));
    }

    static final String SPRITEMGR = "zombie/iso/sprite/IsoSpriteManager", MAINSCREEN = "zombie/gameStates/MainScreenState";

    /**
     * E5 tileDefPreload (1/4), IsoWorld: init asks TileDefs.install right after it takes the world's sprite manager (the astore_3 after
     * getstatic IsoSpriteManager.instance that follows the Dispose) and jumps over the stock block to the point after loadModTileDefs;
     * LoadTileDefinitionsPropertyStrings' DoFrameReady goes through TileDefs.frameReady; setOpenDoorProperties reads TileDefs.managerFor(instance).
     */
    static byte[] tileWorld(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ISOWORLD)) return null;
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs"), world = ClassDesc.of("zombie.iso.IsoWorld"), mgr = ClassDesc.of("zombie.iso.sprite.IsoSpriteManager"), core = ClassDesc.of("zombie.core.Core");
        int[] seen = {0, 0, 0, 0};
        java.lang.classfile.CodeTransform init = new java.lang.classfile.CodeTransform() {
            boolean afterInstance;
            java.lang.classfile.Label skip;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.PseudoInstruction) { cb.with(e); return; }
                boolean was = afterInstance;
                afterInstance = e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && f.name().equalsString("instance") && f.owner().asInternalName().equals(SPRITEMGR);
                cb.with(e);
                if (was && skip == null && e instanceof java.lang.classfile.instruction.StoreInstruction s && s.slot() == 3 && s.typeKind() == java.lang.classfile.TypeKind.REFERENCE) {
                    skip = cb.newLabel(); seen[0]++;
                    cb.aload(0).aload(3).invokestatic(td, "install", MethodTypeDesc.of(ConstantDescs.CD_boolean, world, mgr)).ifne(skip);
                }
                if (skip != null && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("loadModTileDefs")) { cb.labelBinding(skip); seen[1]++; }
            }
        };
        java.lang.classfile.CodeTransform pump = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("DoFrameReady") && i.owner().asInternalName().equals("zombie/core/Core")) {
                    cb.invokestatic(td, "frameReady", MethodTypeDesc.of(ConstantDescs.CD_void, core)); seen[2]++; return;
                }
                cb.with(e);
            }
        };
        java.lang.classfile.CodeTransform door = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("instance")
                        && f.owner().asInternalName().equals(SPRITEMGR)) { cb.invokestatic(td, "managerFor", MethodTypeDesc.of(mgr, mgr)); seen[3]++; }
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                java.lang.classfile.CodeTransform c = n.equals("init") && mm.methodType().stringValue().equals("()V") ? init
                    : n.equals("LoadTileDefinitionsPropertyStrings") ? pump : n.equals("setOpenDoorProperties") ? door : null;
                if (c != null) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(c)); return; }
            }
            cb.with(e);
        };
        try {
            byte[] out = WorkerTransform.classFile(loader).transformClass(m, body);
            return seen[0] == 1 && seen[1] == 1 && seen[2] == 1 && seen[3] == 1 ? out : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** E5 (2/4), IsoSpriteManager.AddSprite(String, int): the LoadSingleTexture call becomes TileDefs.loadTexture(sprite, name, this). */
    static byte[] tileSprites(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(SPRITEMGR)) return null;
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs"), sprite = ClassDesc.of("zombie.iso.sprite.IsoSprite"), mgr = ClassDesc.of("zombie.iso.sprite.IsoSpriteManager"),
            tex = ClassDesc.of("zombie.core.textures.Texture");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("LoadSingleTexture") && i.owner().asInternalName().equals("zombie/iso/sprite/IsoSprite")) {
                    cb.aload(0).invokestatic(td, "loadTexture", MethodTypeDesc.of(tex, sprite, ConstantDescs.CD_String, mgr)); seen[0]++; return;
                }
                cb.with(e);
            }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("AddSprite") && x.methodType().equalsString("(Ljava/lang/String;I)Lzombie/iso/sprite/IsoSprite;"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E5 (3/4), MainScreenState.update starts with TileDefs.bindSome. */
    static byte[] tileMenu(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(MAINSCREEN)) return null;
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(td, "bindSome", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("update") && x.methodType().stringValue().startsWith("()"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E5 (4/4), GameWindow.enter starts with TileDefs.start. */
    static byte[] tileStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GW)) return null;
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(td, "start", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        byte[] out = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
