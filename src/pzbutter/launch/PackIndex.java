package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E9 packIndex (split from BootFast and BootRewrites, C-442). */
public final class PackIndex {
    private PackIndex() {}

    /** The end offset of each page of one version-0 texture pack, kept in <cache>/packs/<pack>.idx (magic, version, size, mtime, entries). */
    static final class Index {
        static final int MAGIC = 0x505A4249, FORMAT = 1;
        final java.nio.file.Path file;
        final long size, mtime;
        final java.util.HashMap<Long, Long> ends = new java.util.HashMap<>();
        boolean dirty;

        Index(java.nio.file.Path file, long size, long mtime) { this.file = file; this.size = size; this.mtime = mtime; }

        /** The index for this pack file: empty when there is none, it is corrupt, or the pack's size or mtime changed. */
        static Index open(java.nio.file.Path idx, long size, long mtime) {
            Index p = new Index(idx, size, mtime);
            try {
                byte[] b = java.nio.file.Files.readAllBytes(idx);
                var in = java.nio.ByteBuffer.wrap(b);
                if (in.getInt() != MAGIC || in.getInt() != FORMAT || in.getLong() != size || in.getLong() != mtime) { p.dirty = true; return p; }
                int n = in.getInt();
                if (n < 0 || in.remaining() != n * 16L) { p.dirty = true; return p; }
                for (int i = 0; i < n; i++) { long s = in.getLong(), e = in.getLong(); if (e <= s || e > size) { p.ends.clear(); p.dirty = true; return p; } p.ends.put(s, e); }
            } catch (java.nio.file.NoSuchFileException e) {
                // first boot: nothing yet
            } catch (Exception e) {
                p.ends.clear();
                p.dirty = true;
            }
            return p;
        }

        long endOf(long start) { Long e = ends.get(start); return e == null ? -1 : e; }

        void record(long start, long end) { Long old = ends.put(start, end); if (old == null || old != end) dirty = true; }

        void saveIfDirty() {
            if (!dirty) return;
            try {
                java.nio.file.Files.createDirectories(file.getParent());
                var out = java.nio.ByteBuffer.allocate(28 + ends.size() * 16);
                out.putInt(MAGIC).putInt(FORMAT).putLong(size).putLong(mtime).putInt(ends.size());
                for (var e : new java.util.TreeMap<>(ends).entrySet()) out.putLong(e.getKey()).putLong(e.getValue());
                java.nio.file.Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                java.nio.file.Files.write(tmp, out.array());
                java.nio.file.Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                dirty = false;
            } catch (Exception e) {
                // the index is an optimisation only
            }
        }
    }

    static final java.util.HashMap<String, Index> PACKS = new java.util.HashMap<>();

    /** Where the packs' index files live. A test seam. */
    static java.util.function.Supplier<java.nio.file.Path> packDir = () -> CacheDir.of("packs");

    static synchronized Index pack(String filename) {
        Index p = PACKS.get(filename);
        if (p == null) {
            java.io.File f = new java.io.File(filename);
            java.nio.file.Path dir = packDir.get();
            p = dir == null ? new Index(java.nio.file.Path.of(filename + ".idx"), -1, -1) : Index.open(dir.resolve(Long.toHexString(CacheDir.hash64(f.getAbsolutePath(), 0x6A09E667F3BCC908L)) + "-" + f.getName() + ".idx"), f.length(), f.lastModified());
            if (dir == null) p.dirty = false;
            PACKS.put(filename, p);
        }
        return p;
    }

    /** TexturePackDevice.readPage (version 0): the recorded end of the page that starts here, or -1 (scan). */
    public static synchronized long packEnd(String filename, long start) {
        try { Index p = pack(filename); return p.size < 0 ? -1 : p.endOf(start); } catch (Throwable t) { return -1; }
    }

    /** After a page was scanned: remember where it ended (version-0 packs only). */
    public static synchronized void packRecord(String filename, int version, long start, long end) {
        if (version != 0) return;
        try { Index p = pack(filename); if (p.size >= 0) p.record(start, end); } catch (Throwable t) { /* optimisation only */ }
    }

    /** initMetaData done: write the index if anything changed. */
    public static synchronized void packSave(String filename) {
        try { Index p = PACKS.get(filename); if (p != null) p.saveIfDirty(); } catch (Throwable t) { /* optimisation only */ }
    }

    static final String TPD = "zombie/fileSystem/TexturePackDevice";

    /**
     * E9 packIndex: in TexturePackDevice.readPage a version-0 page whose end is recorded is skipped to instead of scanned byte by byte; a
     * scanned page's end is recorded; initMetaData saves the index before it returns.
     */
    static byte[] packIndex(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TPD)) return pzbutter.Miss.because("PackIndex.packIndex: !m.thisClass().asInternalName().equals(TPD)");
        ClassDesc bf = ClassDesc.of("pzbutter.PackIndex"), self = ClassDesc.of("zombie.fileSystem.TexturePackDevice"), page = ClassDesc.of("zombie.fileSystem.TexturePackDevice$Page"),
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
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 1 && seen[1] == 1 ? out : null;
    }
}
