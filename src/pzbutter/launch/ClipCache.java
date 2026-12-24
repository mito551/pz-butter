package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E10 animClipCache (split from BootFast and BootRewrites, C-442). */
public final class ClipCache {
    private ClipCache() {}

    static final int CLIP_FORMAT = 1, CLIP_MAGIC = 0x504C4143;

    /** The clips of one imported animation file: name, duration, the two flags, then every keyframe (bone, bone name, time, position, rotation, scale). */
    static byte[] encodeClips(java.util.Map<String, zombie.core.skinnedmodel.animation.AnimationClip> clips) throws java.io.IOException {
        var bo = new java.io.ByteArrayOutputStream(1 << 16);
        var o = new java.io.DataOutputStream(bo);
        o.writeInt(CLIP_MAGIC); o.writeInt(CLIP_FORMAT); o.writeInt(clips.size());
        for (var e : clips.entrySet()) {
            var c = e.getValue();
            o.writeUTF(e.getKey()); o.writeUTF(c.name); o.writeFloat(c.getDuration()); o.writeBoolean(c.keepLastFrame); o.writeBoolean(c.isRagdoll);
            var kfs = c.getKeyframes();
            o.writeInt(kfs.length);
            for (var k : kfs) {
                o.writeInt(k.bone);
                o.writeBoolean(k.boneName != null);
                if (k.boneName != null) o.writeUTF(k.boneName);
                o.writeFloat(k.time);
                o.writeFloat(k.position.x); o.writeFloat(k.position.y); o.writeFloat(k.position.z);
                o.writeFloat(k.rotation.x); o.writeFloat(k.rotation.y); o.writeFloat(k.rotation.z); o.writeFloat(k.rotation.w);
                o.writeFloat(k.scale.x); o.writeFloat(k.scale.y); o.writeFloat(k.scale.z);
            }
        }
        o.writeInt(CLIP_MAGIC);
        o.flush();
        return bo.toByteArray();
    }

    /** The clips back, in the order they were written; null for a damaged or foreign file (the caller imports as stock). */
    static java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip> decodeClips(byte[] b) {
        try {
            var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(b));
            if (in.readInt() != CLIP_MAGIC || in.readInt() != CLIP_FORMAT) return null;
            int n = in.readInt();
            if (n < 0 || n > 100_000) return null;
            var out = new java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip>();
            for (int i = 0; i < n; i++) {
                String key = in.readUTF(), name = in.readUTF();
                float dur = in.readFloat();
                boolean keep = in.readBoolean(), rag = in.readBoolean();
                int kn = in.readInt();
                if (kn < 0 || kn > 10_000_000) return null;
                var list = new java.util.ArrayList<zombie.core.skinnedmodel.animation.Keyframe>(kn);
                for (int j = 0; j < kn; j++) {
                    var k = new zombie.core.skinnedmodel.animation.Keyframe();
                    k.bone = in.readInt();
                    k.boneName = in.readBoolean() ? in.readUTF() : null;
                    k.time = in.readFloat();
                    k.position = new org.lwjgl.util.vector.Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
                    k.rotation = new org.lwjgl.util.vector.Quaternion(in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat());
                    k.scale = new org.lwjgl.util.vector.Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
                    list.add(k);
                }
                out.put(key, new zombie.core.skinnedmodel.animation.AnimationClip(dur, list, name, keep, rag));
            }
            return in.readInt() == CLIP_MAGIC && in.available() == 0 ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The skeleton the clips were made for: bone names in index order and their parents. */
    static String skeletonKey(java.util.Map<String, Integer> boneIndices, java.util.List<Integer> hierarchy) {
        if (boneIndices == null) return "noskel";
        String[] names = new String[boneIndices.size()];
        for (var e : boneIndices.entrySet()) if (e.getValue() >= 0 && e.getValue() < names.length) names[e.getValue()] = e.getKey();
        var sb = new StringBuilder();
        for (int i = 0; i < names.length; i++) sb.append(names[i]).append(':').append(hierarchy != null && i < hierarchy.size() ? hierarchy.get(i) : -2).append(';');
        return sb.toString();
    }

    /** The cache file for a source file and skeleton: canonical path, size, mtime, skeleton, format; null when something cannot be read. */
    static java.nio.file.Path clipFile(java.nio.file.Path dir, String fileName, String skeleton, char kind) {
        try {
            java.io.File f = new java.io.File(fileName).getCanonicalFile();
            if (!f.isFile()) return null;
            String k = f.getPath() + '\u0001' + f.length() + '\u0001' + f.lastModified() + '\u0001' + skeleton + '\u0001' + kind + CLIP_FORMAT;
            return dir.resolve(Long.toHexString(CacheDir.hash64(k, 0x517CC1B727220A95L)) + Long.toHexString(CacheDir.hash64(k, 0x2545F4914F6CDD1DL)) + ".clips");
        } catch (Exception e) {
            return null;
        }
    }

    /** Test seam: where the clips live. */
    static java.util.function.Supplier<java.nio.file.Path> clipDir = () -> CacheDir.of("anims");

    static final java.util.concurrent.atomic.AtomicInteger clipHits = new java.util.concurrent.atomic.AtomicInteger(), clipMisses = new java.util.concurrent.atomic.AtomicInteger(), clipBad = new java.util.concurrent.atomic.AtomicInteger(), clipWrites = new java.util.concurrent.atomic.AtomicInteger();

    static Object sceneOf(java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip> clips) throws Exception {
        var sk = Class.forName("zombie.core.skinnedmodel.model.jassimp.ImportedSkeleton");
        var sc = sk.getDeclaredConstructor(); sc.setAccessible(true);
        Object s = sc.newInstance();
        var f = sk.getDeclaredField("clips"); f.setAccessible(true);
        ((java.util.HashMap<String, Object>) f.get(s)).putAll(clips);
        var pc = zombie.core.skinnedmodel.model.jassimp.ProcessedAiScene.class;
        var c = pc.getDeclaredConstructor(); c.setAccessible(true);
        Object p = c.newInstance();
        var skf = pc.getDeclaredField("skeleton"); skf.setAccessible(true); skf.set(p, s);
        return p;
    }

    @SuppressWarnings("unchecked")
    static java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip> clipsOf(Object scene) throws Exception {
        var pc = scene.getClass().getDeclaredField("skeleton"); pc.setAccessible(true);
        Object s = pc.get(scene);
        if (s == null) return null;
        var f = s.getClass().getDeclaredField("clips"); f.setAccessible(true);
        return (java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip>) f.get(s);
    }

    static String skeletonOf(Object anim) {
        try {
            var asset = (zombie.core.skinnedmodel.model.AnimationAsset) anim;
            var mesh = asset.assetParams == null ? null : asset.assetParams.animationsMesh;
            var sd = mesh == null ? null : mesh.skinningData;
            return sd == null ? "noskel" : skeletonKey(sd.boneIndices, sd.skeletonHierarchy);
        } catch (Throwable t) { return null; }
    }

    /** The skeleton this thread's running import was looked up for: its clips are numbered for that one and stored under no other. */
    static final ThreadLocal<String> askedFor = new ThreadLocal<>();

    /** FileTask_LoadAnimation.loadX / loadFBX entry: the stored clips as a scene the game applies as it applies an import, or null (import as stock). */
    public static Object clipLookup(String fileName, Object anim, char kind) {
        LuaPrecompile.logStatsLater();
        try {
            var dir = clipDir.get();
            String sk = skeletonOf(anim);
            askedFor.set(sk);
            if (dir == null || sk == null) return null;
            var file = clipFile(dir, fileName, sk, kind);
            if (file == null || !java.nio.file.Files.isRegularFile(file)) { clipMisses.incrementAndGet(); return null; }
            var clips = decodeClips(java.nio.file.Files.readAllBytes(file));
            if (clips == null) { clipBad.incrementAndGet(); clipMisses.incrementAndGet(); return null; }
            clipHits.incrementAndGet();
            return sceneOf(clips);
        } catch (Throwable t) {
            return null;
        }
    }

    /** After a fresh import: the clips are encoded here (the scene's map is still private to the task) and written by one daemon thread. */
    public static void clipStore(Object scene, String fileName, Object anim, char kind) {
        try {
            if (scene == null) return;
            var dir = clipDir.get();
            String sk = skeletonOf(anim), asked = askedFor.get();
            askedFor.remove();
            if (dir == null || sk == null || !sk.equals(asked)) return;   // the body mesh loaded meanwhile: numbered for the other skeleton
            var file = clipFile(dir, fileName, sk, kind);
            var clips = clipsOf(scene);
            if (file == null || clips == null || clips.isEmpty() || java.nio.file.Files.exists(file)) return;
            queueClipWrite(file, encodeClips(clips));
        } catch (Throwable t) {
            // optimisation only
        }
    }

    static void queueClipWrite(java.nio.file.Path file, byte[] data) {
        CacheDir.queueWrite(file, data, Long.MAX_VALUE, clipWrites::incrementAndGet);
    }

    static String clipStats() { return clipHits + " hits, " + clipMisses + " misses, " + clipBad + " bad, " + clipWrites + " written"; }

    static final String LOADANIM = "zombie/core/skinnedmodel/model/FileTask_LoadAnimation";

    /** E10 animClipCache: loadX and loadFBX of FileTask_LoadAnimation ask ClipCache.clipLookup first and hand a fresh import to clipStore on return. */
    static byte[] clipCache(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LOADANIM)) return pzbutter.Miss.because("ClipCache.clipCache: !m.thisClass().asInternalName().equals(LOADANIM)");
        ClassDesc bf = ClassDesc.of("pzbutter.ClipCache"), self = ClassDesc.of("zombie.core.skinnedmodel.model.FileTask_LoadAnimation"), asset = ClassDesc.of("zombie.core.skinnedmodel.model.AnimationAsset"),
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
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 2 && seen[1] >= 2 ? out : null;
    }
}
