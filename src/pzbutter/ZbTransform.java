package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.AccessFlag;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plan 30 Task 1: a hook call placed in front of a ZombieBuddy method body (retransform: bodies only). The hook gets the
 * method's arguments; a non-null result (non-void) or {@code true} (void) is returned at once, otherwise the original runs.
 * A class of another shape is left untouched.
 */
final class ZbTransform implements ClassFileTransformer {
    /** Per site id ({@code Class.method}): "on", "off", "waiting" or "failed: <reason>". */
    static final Map<String, String> status = new ConcurrentHashMap<>();
    /** The probe lines install() could not log at premain. */
    static final java.util.List<String> probe = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** {@code key} is the settings key that switches the site on; {@code desc} is the method descriptor. */
    record Site(String cls, String method, String desc, String key, ClassDesc hook, String hookName) {
        String id() { return cls.substring(cls.lastIndexOf('.') + 1) + "." + method; }
    }

    private static final ClassDesc HOOKS = ClassDesc.of("pzbutter.ZbHooks"), SCAN = ClassDesc.of("pzbutter.ZbScan"), KEYS = ClassDesc.of("pzbutter.ZbsKeys"),
        WOVEN = ClassDesc.of("pzbutter.WovenJar"), SAFETY = ClassDesc.of("pzbutter.HookSafety");
    private static final String PE = "me.zed_0xff.zombie_buddy.PatchEngine", EX = "me.zed_0xff.zombie_buddy.Exposer", ZV = "me.zed_0xff.zombie_buddy.ZBSVerifier", LD = "me.zed_0xff.zombie_buddy.Loader";
    private static final String SID = "Lme/zed_0xff/zombie_buddy/SteamWorkshop$SteamID64;";
    static final List<Site> SITES = List.of(
        new Site("me.zed_0xff.zombie_buddy.Loader", "loadMods", "(Ljava/util/List;)V", "bootSampler|bootDirCache|zbRetransformBatch", HOOKS, "loadModsEnter"),
        new Site(PE, "collectPatches", "(Ljava/lang/String;Ljava/lang/ClassLoader;)Ljava/util/List;", "zbScanCache|wovenJar|zbPatchBatch|luajitCoord", WOVEN, "patches"),
        new Site(EX, "exposeClass", "(Ljava/lang/Class;Ljava/lang/String;)V", "zbScanCache", SCAN, "onExpose"),
        new Site(EX, "addClassWithGlobalLuaMethod", "(Ljava/lang/Class;)V", "zbScanCache", SCAN, "onGlobal"),
        new Site(ZV, "fetchJavaModZBSHexesFromSteam", "(" + SID + ")Ljava/util/List;", "zbsFetchParallel|zbsKeyCacheHours", KEYS, "fetch"),
        new Site(ZV, "verify", "(Ljava/nio/file/Path;Ljava/nio/file/Path;Ljava/lang/String;" + SID + "Ljava/util/Map;)Lme/zed_0xff/zombie_buddy/ZBSVerifier$Verification;", "zbsFetchParallel|zbsKeyCacheHours", KEYS, "verify"),
        new Site(LD, "loadZBSContext", "(Ljava/lang/Iterable;)Lme/zed_0xff/zombie_buddy/Loader$ZBSContext;", "zbsFetchParallel", KEYS, "context"),
        // Plan 38c M1: other mods' hooks get ByteBuddy's suppress and a logging handler
        new Site("me.zed_0xff.zombie_buddy.PatchTransformer", "transformPatchClass", "(Ljava/lang/Class;Ljava/lang/instrument/Instrumentation;IZ)Ljava/lang/Class;", "modHookSafety", SAFETY, "transformPatchClass"),
        new Site("net.bytebuddy.asm.Advice", "to", "(Ljava/lang/Class;)Lnet/bytebuddy/asm/Advice;", "modHookSafety", SAFETY, "adviceTo"));

    /** A site key may name several settings keys joined by '|'; any one that is on arms the site. */
    static boolean armed(String key) {
        for (String k : key.split("\\|")) {
            if ("luajitCoord".equals(k) && LuajitCoord.active()) return true;   // H3: never weave shadowed holders even if luajitCoord=false
            var def = Keys.BY_NAME.get(k);
            if (def != null && def.type() == Keys.Type.NUM ? Settings.num(k) > 0 : Settings.flag(k)) return true;   // a number key arms the site when above 0
        }
        return false;
    }

    private final List<Site> sites;

    ZbTransform(List<Site> sites) { this.sites = sites; }

    @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        if (className == null) return null;
        byte[] out = bytes;
        boolean changed = false;
        for (Site s : sites) {
            if (!s.cls().replace('.', '/').equals(className)) continue;
            try {
                if (!armed(s.key())) continue;
                byte[] r = prefix(out, loader, s);
                status.put(s.id(), r != null ? "on" : "failed: method not found");
                if (r == null) Log.say("zbTransform " + s.id() + ": failed: method not found (ZombieBuddy changed shape; the class is left as it is)");
                if (r != null) { out = r; changed = true; }
            } catch (Throwable t) {
                status.put(s.id(), "failed: " + t);
                try { Log.say("zbTransform " + s.id() + " " + t); } catch (Throwable ignored) {}
            }
        }
        return changed ? out : null;
    }

    /** The class with the site's prefix in; null when the method is missing. */
    static byte[] prefix(byte[] classFile, ClassLoader loader, Site s) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        var mm = Rewrites.method(m, s.method(), s.desc());
        if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("ZbTransform.prefix: mm == null || mm.code().isEmpty()");
        MethodTypeDesc mt = MethodTypeDesc.ofDescriptor(s.desc());
        ClassDesc ret = mt.returnType();
        boolean isVoid = ret.equals(ConstantDescs.CD_void);
        if (!isVoid && ret.isPrimitive()) throw new IllegalArgumentException("primitive return " + ret);
        boolean isStatic = mm.flags().has(AccessFlag.STATIC);
        ClassDesc[] hp = new ClassDesc[mt.parameterCount()];
        for (int i = 0; i < hp.length; i++) {
            ClassDesc p = mt.parameterType(i);
            hp[i] = p.isPrimitive() || p.descriptorString().startsWith("Ljava/") ? p : ConstantDescs.CD_Object;   // game and ZombieBuddy types travel as Object
        }
        MethodTypeDesc hook = MethodTypeDesc.of(isVoid ? ConstantDescs.CD_boolean : ConstantDescs.CD_Object, hp);
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                int slot = isStatic ? 0 : 1;
                for (int i = 0; i < mt.parameterCount(); i++) {
                    TypeKind k = TypeKind.fromDescriptor(mt.parameterType(i).descriptorString());
                    cb.loadLocal(k, slot);
                    slot += k.slotSize();
                }
                cb.invokestatic(s.hook(), s.hookName(), hook);
                Label skip = cb.newLabel();
                if (isVoid) {
                    cb.ifeq(skip).return_().labelBinding(skip);
                } else {
                    cb.dup().ifnull(skip).checkcast(ret).areturn().labelBinding(skip).pop();
                }
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString(s.method()) && x.methodType().equalsString(s.desc()), ct));
    }

    /** Adds the transformer when a site's key is on, then retransforms the site classes that are already loaded, in one batch. */
    static void install(Instrumentation inst) {
        boolean any = false;
        try { ZbScan.guard.arm(); ZbsKeys.arm(); BootDirs.guard.arm(); CanonCache.guard.arm(); WineList.guard.arm(); HookSafety.guard.arm(); RetransformBatch.guard.arm(); PatchBatch.guard.arm(); } catch (Throwable t) { Log.say("zbs keys arm " + t); }
        for (Site s : SITES) { boolean on = armed(s.key()); status.put(s.id(), on ? "waiting" : "off"); any |= on; }
        if (!any || inst == null) return;
        try { inst.addTransformer(new ZbTransform(SITES), true); }
        catch (Throwable t) { for (Site s : SITES) if (armed(s.key())) status.put(s.id(), "failed: " + t); return; }
        List<String> names = SITES.stream().map(Site::cls).distinct().toList();
        List<Class<?>> todo = new ArrayList<>();
        boolean[] loaded = new boolean[SITES.size()], modifiable = new boolean[SITES.size()];
        for (Class<?> c : inst.getAllLoadedClasses()) {
            if (!names.contains(c.getName())) continue;
            boolean mod = inst.isModifiableClass(c);
            for (int i = 0; i < SITES.size(); i++) if (SITES.get(i).cls().equals(c.getName())) { loaded[i] = true; modifiable[i] = mod; }
            if (mod) todo.add(c);
        }
        try { if (!todo.isEmpty()) inst.retransformClasses(todo.toArray(new Class<?>[0])); }
        catch (Throwable t) { for (Site s : SITES) if (armed(s.key())) status.put(s.id(), "failed: " + t); }
        for (int i = 0; i < SITES.size(); i++) {
            Site s = SITES.get(i);
            if (!armed(s.key())) continue;
            probe.add("zb seam " + s.id() + ": loaded=" + loaded[i] + " modifiable=" + modifiable[i] + " status=" + status.get(s.id()));   // Log is not up at premain: ZbHooks.loadModsEnter prints these
        }
    }
}
