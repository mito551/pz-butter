package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E4 earlyTilePacks, E6 parallelDepthMaps (split from BootFast and BootRewrites, C-442). */
public final class TilePacks {
    private TilePacks() {}

    static final String[] TILE_PACKS = {"Tiles2x", "Overlays2x", "JumboTrees2x", "JumboTreesBigs2x", "Tiles2x.floor", "B42ChunkCaching2x", "B42ChunkCaching2x.floor", "Clock2x"};

    static final java.util.Set<String> PACKS_DONE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static volatile boolean depthDone, mapDone, seamDone;

    /** The flags GameWindow.enter computes for the packs: compression bit, plus 64; the ".floor" packs lose bit 4. */
    static int packFlags(String pack, boolean compression) {
        int f = (compression ? 4 : 0) | 64;
        return pack.endsWith(".floor") ? f & -5 : f;
    }

    /** A LoadTexturePack call of enter(): a pack the early path already registered is not registered again. */
    public static void loadPackOnce(String name, int flags) {
        if (PACKS_DONE.contains(name)) return;
        zombie.GameWindow.LoadTexturePack(name, flags);
        PACKS_DONE.add(name);   // only once it worked: a failed pack is tried again by enter()
    }

    /** The GameWindow.initShared hook: the packs in stock order, then the depth-map managers (which queue the 218 decodes). */
    public static void earlyTilePacks() {
        BootPump.pumpPause(true);   // the depth manager adds file tasks that the pump's finishes would count down at the same time
        try {
            boolean c = zombie.core.textures.TextureID.useCompression;
            for (String p : TILE_PACKS) loadPackOnce(p, packFlags(p, c));
            // enter() builds the pack lookup right after its LoadTexturePack calls; the depth maps resolve their tiles through it
            boolean ignore = zombie.core.textures.TexturePackPage.ignoreWorldItemTextures;
            zombie.core.textures.TexturePackPage.ignoreWorldItemTextures = false;
            try { zombie.GameWindow.setTexturePackLookup(); } finally { zombie.core.textures.TexturePackPage.ignoreWorldItemTextures = ignore; }
            zombie.tileDepth.TileDepthTextureManager.getInstance().init(); depthDone = true;
            zombie.tileDepth.TileDepthMapManager.instance.init(); mapDone = true;
            zombie.tileDepth.TileSeamManager.instance.init(); seamDone = true;
        } catch (Throwable t) {
            Log.say("early tile packs: " + t);   // what did not finish is done by enter() as stock
        } finally {
            BootPump.pumpPause(false);
        }
    }

    public static void depthInit(zombie.tileDepth.TileDepthTextureManager m) { if (!depthDone) m.init(); }

    public static void mapInit(zombie.tileDepth.TileDepthMapManager m) { if (!mapDone) m.init(); }

    public static void seamInit(zombie.tileDepth.TileSeamManager m) { if (!seamDone) m.init(); }

    static void resetEarlyPacks() { PACKS_DONE.clear(); depthDone = mapDone = seamDone = false; }

    // The sprite window: IsoWorld.init disposes and refills the sprite maps; a depth-map finish (which walks them) that arrives meanwhile waits for the next pump.
    static volatile boolean windowOpen;

    static final java.util.concurrent.atomic.AtomicInteger deferred = new java.util.concurrent.atomic.AtomicInteger();

    static volatile Object deferredMgr;

    public static void spriteWindowOpen() { windowOpen = true; }

    public static void spriteWindowClose() { windowOpen = false; }

    /** TileDepthTextureManager.finishedLoadTask entry: true = deferred (the window is open). */
    public static boolean deferFinish(Object mgr) {
        if (!windowOpen) return false;
        deferredMgr = mgr;
        deferred.incrementAndGet();
        return true;
    }

    /** GameWindow.logic, after updateAsyncTransactions (main thread): the deferred finishes run once the window is closed. */
    public static void runDeferredFinishes() {
        if (windowOpen || deferred.get() == 0) return;
        Object m = deferredMgr;
        for (int n = deferred.getAndSet(0); n > 0 && m instanceof zombie.tileDepth.TileDepthTextureManager mgr; n--) mgr.finishedLoadTask();
    }

    static void resetWindow() { windowOpen = false; deferred.set(0); deferredMgr = null; }

    static final java.util.WeakHashMap<Object, java.util.Set<String>> CLAIMED = new java.util.WeakHashMap<>();

    /** True for the first task to claim this tileset name for these textures: two tasks never decode the same file. */
    static boolean claim(Object textures, String name) {
        synchronized (CLAIMED) { return CLAIMED.computeIfAbsent(textures, k -> new java.util.HashSet<>()).add(name); }
    }

    static final class Depth {
        final java.lang.invoke.VarHandle tilesets;
        final java.lang.invoke.MethodHandle rows, make, exists, load;
        Depth() throws Exception {
            var lt = Game.lookup(zombie.tileDepth.TileDepthTextures.class);
            var ls = Game.lookup(zombie.tileDepth.TilesetDepthTexture.class);
            tilesets = lt.findVarHandle(zombie.tileDepth.TileDepthTextures.class, "tilesets", java.util.HashMap.class);
            rows = lt.findVirtual(zombie.tileDepth.TileDepthTextures.class, "getTilesetRows", java.lang.invoke.MethodType.methodType(int.class, String.class, boolean.class));
            make = ls.findConstructor(zombie.tileDepth.TilesetDepthTexture.class, java.lang.invoke.MethodType.methodType(void.class, zombie.tileDepth.TileDepthTextures.class, String.class, int.class, int.class, boolean.class));
            exists = ls.findVirtual(zombie.tileDepth.TilesetDepthTexture.class, "fileExists", java.lang.invoke.MethodType.methodType(boolean.class));
            load = ls.findVirtual(zombie.tileDepth.TilesetDepthTexture.class, "load", java.lang.invoke.MethodType.methodType(void.class));
        }
    }

    static volatile Depth depth;

    /**
     * TileDepthTextures.LoadTask.call: stock decodes each DEPTH_*.png inside a lock on the textures; here the lookup and the construction are
     * under the lock, the decode (TilesetDepthTexture.load) is outside it, and the map put is under it again. Same set of tilesets.
     */
    @SuppressWarnings("unchecked")
    public static void depthTask(Object textures, String fileName) throws Throwable {
        Depth d = depth;
        if (d == null) depth = d = new Depth();
        String name = fileName.replaceFirst("DEPTH_", "").replace(".png", "");
        if (!claim(textures, name)) return;
        Object ts;
        boolean exists;
        synchronized (textures) {
            if (((java.util.HashMap<String, Object>) d.tilesets.get((zombie.tileDepth.TileDepthTextures) textures)).get(name) != null) return;
            int rows = (int) d.rows.invoke((zombie.tileDepth.TileDepthTextures) textures, name, true);
            if (rows == 0) return;
            ts = d.make.invoke((zombie.tileDepth.TileDepthTextures) textures, name, 8, rows, true);
            exists = (boolean) d.exists.invoke((zombie.tileDepth.TilesetDepthTexture) ts);
        }
        if (exists) {
            try { d.load.invoke((zombie.tileDepth.TilesetDepthTexture) ts); }
            catch (Exception e) { zombie.core.logger.ExceptionLogger.logException(e); }
        }
        synchronized (textures) { ((java.util.HashMap<String, Object>) d.tilesets.get((zombie.tileDepth.TileDepthTextures) textures)).put(name, ts); }
    }

    /** E4 earlyTilePacks (1/4): GameWindow.initShared registers the packs and starts the depth maps after SpriteModelManager.init (and after earlyModels, when on). */
    static byte[] earlyPacks(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("TilePacks.earlyPacks: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.TilePacks");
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
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("initShared") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E4 (2/4): enter()'s eight LoadTexturePack calls become loadPackOnce, its three depth-manager inits become the guarded ones, and logic() runs the deferred finishes after its pump. */
    static byte[] packsOnce(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("TilePacks.packsOnce: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.TilePacks"), str = ConstantDescs.CD_String;
        int[] seen = {0, 0, 0};
        java.lang.classfile.CodeTransform enter = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) {
                    String o = i.owner().asInternalName(), n = i.name().stringValue();
                    if (o.equals(Rewrites.GW) && n.equals("LoadTexturePack") && i.type().equalsString("(Ljava/lang/String;I)V")) {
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
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 8 && seen[1] == 3 && seen[2] == 1 ? out : null;
    }

    static final String TDM = "zombie/tileDepth/TileDepthTextureManager";

    /** E4 (3/4): finishedLoadTask waits for the next pump while IsoWorld.init refills the sprite maps. */
    static byte[] finishDefer(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TDM)) return pzbutter.Miss.because("TilePacks.finishDefer: !m.thisClass().asInternalName().equals(TDM)");
        ClassDesc bf = ClassDesc.of("pzbutter.TilePacks");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label go = cb.newLabel();
                cb.aload(0).invokestatic(bf, "deferFinish", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object)).ifeq(go).return_().labelBinding(go);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("finishedLoadTask") && x.methodType().equalsString("()V"), ct));
    }

    /** E4 (4/4): IsoWorld.init opens the window before the first sprite-manager dispose and closes it after registerFakeJumboTree. */
    static byte[] spriteWindow(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.ISOWORLD)) return pzbutter.Miss.because("TilePacks.spriteWindow: !m.thisClass().asInternalName().equals(Rewrites.ISOWORLD)");
        ClassDesc bf = ClassDesc.of("pzbutter.TilePacks");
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
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("init") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 && seen[1] == 1 ? out : null;
    }

    static final String LOADTASK = "zombie/tileDepth/TileDepthTextures$LoadTask";

    /** E6 parallelDepthMaps: LoadTask.call is TilePacks.depthTask(textures, file name) and null. */
    static byte[] depthTask(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LOADTASK)) return pzbutter.Miss.because("TilePacks.depthTask: !m.thisClass().asInternalName().equals(LOADTASK)");
        ClassDesc bf = ClassDesc.of("pzbutter.TilePacks"), self = ClassDesc.of("zombie.tileDepth.TileDepthTextures$LoadTask"), texs = ClassDesc.of("zombie.tileDepth.TileDepthTextures"),
            path = ClassDesc.of("java.nio.file.Path"), file = ClassDesc.of("java.io.File");
        return FastTransform.replaceBody(m, loader, "call", "()Ljava/lang/Object;", cb -> cb
            .aload(0).getfield(self, "textures", texs)
            .aload(0).getfield(self, "path", path).invokeinterface(path, "toFile", MethodTypeDesc.of(file)).invokevirtual(file, "getName", MethodTypeDesc.of(ConstantDescs.CD_String))
            .invokestatic(bf, "depthTask", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_String))
            .aconst_null().areturn());
    }
}
