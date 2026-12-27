package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import se.krka.kahlua.vm.Prototype;

/**
 * Per-file Lua bundle compiler + parallel batch builder:
 * <ul>
 *   <li>Compiles all functions of one {@code .lua} file into ONE JVM class {@code pzbutter/LuaBundle_<16hex>}
 *       implementing {@link LuaBundle}, sharing a single constant pool and inline-cache array.</li>
 *   <li>Splits huge functions ({@code > SPLIT_INSNS}) into chunk methods {@code fn_k_pM} (each well below HotSpot's
 *       8,000-byte {@code HugeMethodLimit}) dispatched by a binary-search {@code f.pc} loop so ~99.9% of vanilla
 *       and mod Lua compiles to JVM bytecode instead of declining.</li>
 *   <li>{@link #compileBatch} compiles a full set of Lua files in parallel across {@code max(1, cores - 1)} threads,
 *       emitting bundle classes, serialized {@link LuaProtoCodec} blobs, and {@code pzbutter/luabundle/index.tsv}.</li>
 * </ul>
 */
final class LuaBundleCompiler {
    private LuaBundleCompiler() {}

    /** Functions longer than this many Lua instructions are split into chunk methods so every method stays C2-compilable. */
    static final int SPLIT_INSNS = 360;
    /** Target Lua instructions per chunk method (~3,500–5,000 JVM bytes, well under HugeMethodLimit). */
    static final int CHUNK_INSNS = 260;
    /** Safety ceiling on total methods per single bundle class to stay well under JVM 65k CP / method limits. */
    private static final int MAX_METHODS_PER_BUNDLE = 1200;

    private static final ClassDesc VM = ClassDesc.of("se.krka.kahlua.vm.KahluaThread");
    private static final ClassDesc FRAME = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame");
    private static final ClassDesc BUNDLE = ClassDesc.of("pzbutter.LuaBundle");
    private static final MethodTypeDesc FN_DESC = MethodTypeDesc.of(ConstantDescs.CD_void, VM, FRAME);
    private static final MethodTypeDesc CHUNK_DESC = MethodTypeDesc.of(ConstantDescs.CD_int, VM, FRAME);

    record CompiledFile(String internalName, String bundleKey, byte[] classBytes, int totalFunctions, int compiledFunctions, int splitFunctions) {}

    record BatchResult(Map<String, byte[]> classes, Map<String, byte[]> resources,
                       int filesCompiled, int functionsCompiled, int functionsSplit, int functionsSkipped) {}

    /** Computes a deterministic 64-hex SHA-256 key over every Prototype in the flattened file tree. */
    static String bundleKey(Prototype root) { return bundleKey(LuaBake.flatten(root)); }

    private static String bundleKey(List<Prototype> all) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(("cnt:" + all.size() + "|").getBytes(StandardCharsets.UTF_8));
            for (Prototype p : all) {
                md.update(LuaJitCompiler.key(p).getBytes(StandardCharsets.US_ASCII));
                md.update((byte) '\n');
            }
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String className(String bundleKey) { return "pzbutter/LuaBundle_" + bundleKey.substring(0, 16); }

    /** Compiles every function of one Lua file into one {@link LuaBundle} class (with automatic method-splitting for huge functions). */
    static CompiledFile compileFile(Prototype root) {
        List<Prototype> all = LuaBake.flatten(root);
        String key = bundleKey(all);
        return compileFile(all, className(key), key);
    }

    static CompiledFile compileFile(Prototype root, String internalName, String bundleKey) {
        return compileFile(LuaBake.flatten(root), internalName, bundleKey);
    }

    private static CompiledFile compileFile(List<Prototype> all, String internalName, String bundleKey) {
        int fnCount = all.size();
        LuaJitCompiler.Prep[] preps = new LuaJitCompiler.Prep[fnCount];
        int[][] chunkCuts = new int[fnCount][];
        boolean[] include = new boolean[fnCount];
        int totalIc = 0;
        int methodBudget = MAX_METHODS_PER_BUNDLE;
        int compiled = 0, split = 0;

        for (int i = 0; i < fnCount; i++) {
            Prototype p = all.get(i);
            if (p.code == null || p.code.length == 0) continue;
            LuaJitCompiler.Prep prep = LuaJitCompiler.prepare(p);
            int n = prep.code().length;
            if (n <= SPLIT_INSNS) {
                if (methodBudget < 1) continue;
                methodBudget -= 1;
                preps[i] = prep;
                include[i] = true;
                totalIc += prep.icSlots();
                compiled++;
            } else {
                int[] cuts = computeCuts(prep.data(), n);
                int numChunks = cuts.length - 1;
                if (numChunks + 1 > methodBudget || numChunks > 600) continue;   // leave gigantic outliers interpreted
                methodBudget -= (numChunks + 1);
                preps[i] = prep;
                chunkCuts[i] = cuts;
                include[i] = true;
                totalIc += prep.icSlots();
                compiled++;
                split++;
            }
        }
        if (compiled == 0) return null;

        final int icSlots = totalIc;
        final ClassDesc self = ClassDesc.ofInternalName(internalName);
        byte[] bytes;
        try {
            bytes = buildBundleClass(self, bundleKey, all, preps, chunkCuts, include, icSlots);
        } catch (IllegalArgumentException e) {
            // Rare CP/Code-length overflow on extreme files: retry excluding split functions so normal functions still bundle.
            if (split > 0) {
                int retryIc = 0, retryCompiled = 0;
                for (int i = 0; i < fnCount; i++) {
                    if (chunkCuts[i] != null) { include[i] = false; chunkCuts[i] = null; }
                    else if (include[i]) { retryIc += preps[i].icSlots(); retryCompiled++; }
                }
                if (retryCompiled == 0) return null;
                try {
                    bytes = buildBundleClass(self, bundleKey, all, preps, chunkCuts, include, retryIc);
                    compiled = retryCompiled;
                    split = 0;
                } catch (IllegalArgumentException ignored) {
                    return null;
                }
            } else {
                return null;
            }
        }
        return new CompiledFile(internalName, bundleKey, bytes, fnCount, compiled, split);
    }

    private static byte[] buildBundleClass(ClassDesc self, String bundleKey, List<Prototype> all,
            LuaJitCompiler.Prep[] preps, int[][] chunkCuts, boolean[] include, int icSlots) {
        int fnCount = all.size();
        return ClassFile.of().build(self, cb -> {
            cb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
            cb.withInterfaceSymbols(BUNDLE);
            cb.withField("KEY", ConstantDescs.CD_String, fb -> fb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL).with(ConstantValueAttribute.of(bundleKey)));
            if (icSlots > 0) cb.withField("ic", ConstantDescs.CD_Object.arrayType(), fb -> fb.withFlags(ClassFile.ACC_PRIVATE | ClassFile.ACC_FINAL));
            cb.withMethodBody("<init>", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC, c0 -> {
                c0.aload(0).invokespecial(ConstantDescs.CD_Object, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                if (icSlots > 0) c0.aload(0).loadConstant(icSlots).anewarray(ConstantDescs.CD_Object).putfield(self, "ic", ConstantDescs.CD_Object.arrayType());
                c0.return_();
            });
            cb.withMethodBody("hasFn", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_int), ClassFile.ACC_PUBLIC, c0 -> {
                boolean allIncluded = true;
                for (boolean b : include) if (!b) { allIncluded = false; break; }
                if (allIncluded) {
                    Label no = c0.newLabel();
                    c0.iload(1).iflt(no).iload(1).loadConstant(fnCount).if_icmpge(no).iconst_1().ireturn().labelBinding(no).iconst_0().ireturn();
                } else {
                    Label no = c0.newLabel(), yes = c0.newLabel();
                    List<SwitchCase> cases = new ArrayList<>();
                    for (int i = 0; i < fnCount; i++) if (include[i]) cases.add(SwitchCase.of(i, yes));
                    c0.iload(1).lookupswitch(no, cases);
                    c0.labelBinding(yes).iconst_1().ireturn();
                    c0.labelBinding(no).iconst_0().ireturn();
                }
            });
            cb.withMethodBody("runFn", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, VM, FRAME), ClassFile.ACC_PUBLIC, c0 -> {
                Label done = c0.newLabel();
                Label[] lbl = new Label[fnCount];
                List<SwitchCase> cases = new ArrayList<>();
                for (int i = 0; i < fnCount; i++) {
                    if (!include[i]) continue;
                    lbl[i] = c0.newLabel();
                    cases.add(SwitchCase.of(i, lbl[i]));
                }
                c0.iload(1).lookupswitch(done, cases);
                for (int i = 0; i < fnCount; i++) {
                    if (!include[i]) continue;
                    c0.labelBinding(lbl[i]).aload(0).aload(2).aload(3).invokevirtual(self, "fn_" + i, FN_DESC).return_();
                }
                c0.labelBinding(done).return_();
            });

            int icCursor = 0;
            for (int i = 0; i < fnCount; i++) {
                if (!include[i]) continue;
                Prototype p = all.get(i);
                LuaJitCompiler.Prep prep = preps[i];
                int[] cuts = chunkCuts[i];
                final int fnIdx = i;
                final int icBase = icCursor;
                if (cuts == null) {
                    int[] nextIc = {icBase};
                    cb.withMethodBody("fn_" + fnIdx, FN_DESC, ClassFile.ACC_PRIVATE, c0 -> nextIc[0] = LuaJitCompiler.emitBody(c0, self, p, prep, icBase));
                    icCursor = nextIc[0];
                } else {
                    int numChunks = cuts.length - 1;
                    TreeSet<Integer> targets = collectTargets(p, prep);
                    int curIc = icBase;
                    for (int m = 0; m < numChunks; m++) {
                        int s = cuts[m], e = cuts[m + 1];
                        TreeSet<Integer> chunkEntries = new TreeSet<>(targets.subSet(s, true, e, false));
                        if (!prep.data()[s]) chunkEntries.add(s);
                        final int chunkIc = curIc;
                        int[] afterIc = {curIc};
                        cb.withMethodBody("fn_" + fnIdx + "_p" + m, CHUNK_DESC, ClassFile.ACC_PRIVATE,
                            c0 -> afterIc[0] = LuaJitCompiler.emitChunk(c0, self, p, prep, s, e, chunkEntries, chunkIc));
                        curIc = afterIc[0];
                    }
                    icCursor = curIc;
                    final int totalInsns = prep.code().length;
                    cb.withMethodBody("fn_" + fnIdx, FN_DESC, ClassFile.ACC_PRIVATE, c0 -> {
                        Label loop = c0.newLabel(), done = c0.newLabel();
                        c0.labelBinding(loop);
                        c0.aload(2).getfield(FRAME, "pc", ConstantDescs.CD_int).istore(3);
                        c0.iload(3).iflt(done);
                        c0.iload(3).loadConstant(totalInsns).if_icmpge(done);
                        emitBinaryDispatch(c0, self, fnIdx, cuts, 0, numChunks - 1, loop, done);
                        c0.labelBinding(done).return_();
                    });
                }
            }
        });
    }

    private static void emitBinaryDispatch(CodeBuilder cb, ClassDesc self, int fnIdx, int[] cuts, int lo, int hi, Label loop, Label done) {
        if (lo == hi) {
            cb.aload(0).aload(1).aload(2).invokevirtual(self, "fn_" + fnIdx + "_p" + lo, CHUNK_DESC);
            cb.ifne(loop).goto_(done);
            return;
        }
        int mid = (lo + hi) >>> 1;
        Label right = cb.newLabel();
        cb.iload(3).loadConstant(cuts[mid + 1]).if_icmpge(right);
        emitBinaryDispatch(cb, self, fnIdx, cuts, lo, mid, loop, done);
        cb.labelBinding(right);
        emitBinaryDispatch(cb, self, fnIdx, cuts, mid + 1, hi, loop, done);
    }

    private static int[] computeCuts(boolean[] data, int n) {
        List<Integer> list = new ArrayList<>();
        list.add(0);
        int cur = 0;
        while (cur + CHUNK_INSNS < n) {
            int cut = cur + CHUNK_INSNS;
            while (cut < n && data[cut]) cut++;
            if (cut >= n) break;
            list.add(cut);
            cur = cut;
        }
        list.add(n);
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = list.get(i);
        return out;
    }

    private static TreeSet<Integer> collectTargets(Prototype p, LuaJitCompiler.Prep prep) {
        TreeSet<Integer> targets = new TreeSet<>(prep.entries());
        int[] code = prep.code();
        boolean[] data = prep.data();
        int n = code.length;
        for (int i = 0; i < n; i++) {
            if (data[i]) continue;
            int w = code[i], op = w & 63;
            switch (op) {
                case 2 -> { if (((w >>> 14) & 511) != 0) targets.add(i + 2); }
                case 22, 31, 32 -> targets.add(i + 1 + ((w >>> 14) - 131071));
                case 23, 24, 25, 26, 27, 33 -> targets.add(i + 2);
                case 29 -> targets.add(0);
                case 36 -> targets.add(i + 1 + p.prototypes[w >>> 14].numUpvalues);
                default -> { }
            }
        }
        targets.removeIf(t -> t < 0 || t >= n || data[t]);
        return targets;
    }

    /**
     * Compiles a map of {@code preKey -> Prototype} in parallel across {@code max(1, cores - 1)} threads,
     * returning bundle classes, serialized {@code .proto} resources, and {@code pzbutter/luabundle/index.tsv}.
     */
    static BatchResult compileBatch(Map<String, Prototype> filesByPreKey, String generation, long maxBytes) {
        Map<String, byte[]> classes = new ConcurrentHashMap<>();
        Map<String, byte[]> resources = new ConcurrentHashMap<>();
        Map<String, String> indexLines = new ConcurrentHashMap<>();
        AtomicInteger filesOk = new AtomicInteger(), fnsOk = new AtomicInteger(), fnsSplit = new AtomicInteger(), fnsSkip = new AtomicInteger();
        java.util.concurrent.atomic.AtomicLong bytesAcc = new java.util.concurrent.atomic.AtomicLong();

        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        ExecutorService pool = Threads.daemonPool(threads, "pzb-luabundle", Thread.NORM_PRIORITY - 1);
        try {
            List<Callable<Void>> tasks = new ArrayList<>(filesByPreKey.size());
            for (var entry : filesByPreKey.entrySet()) {
                String preKey = entry.getKey();
                Prototype root = entry.getValue();
                tasks.add(() -> {
                    if (maxBytes > 0 && bytesAcc.get() >= maxBytes) return null;
                    byte[] protoBytes = LuaProtoCodec.encode(root);
                    if (protoBytes == null) return null;
                    CompiledFile cf = compileFile(root);
                    String bundleName = cf == null ? "" : cf.internalName();
                    String keyHash = cf != null ? cf.bundleKey().substring(0, 16) : bundleKey(root).substring(0, 16);
                    long add = protoBytes.length + (cf == null ? 0 : cf.classBytes().length);
                    if (maxBytes > 0 && bytesAcc.addAndGet(add) > maxBytes) return null;
                    String protoRes = LuaBundle.Index.RESOURCE_PREFIX + keyHash + ".proto";
                    resources.put(protoRes, protoBytes);
                    if (cf != null) {
                        classes.put(bundleName, cf.classBytes());
                        fnsOk.addAndGet(cf.compiledFunctions());
                        fnsSplit.addAndGet(cf.splitFunctions());
                        fnsSkip.addAndGet(cf.totalFunctions() - cf.compiledFunctions());
                    } else {
                        fnsSkip.addAndGet(LuaBake.flatten(root).size());
                    }
                    indexLines.put(LuaBundle.Index.indexKey(preKey), LuaBundle.Index.indexKey(preKey) + "\t" + bundleName + "\t" + protoRes);
                    filesOk.incrementAndGet();
                    return null;
                });
            }
            List<Future<Void>> futs = pool.invokeAll(tasks);
            for (Future<Void> f : futs) {
                try { f.get(); } catch (Throwable ignored) { }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdownNow();
        }

        if (!indexLines.isEmpty()) {
            StringBuilder sb = new StringBuilder("gen\t").append(generation).append('\n');
            for (String line : new TreeMap<>(indexLines).values()) sb.append(line).append('\n');
            resources.put(LuaBundle.Index.INDEX_RESOURCE, sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        return new BatchResult(new TreeMap<>(classes), new TreeMap<>(resources), filesOk.get(), fnsOk.get(), fnsSplit.get(), fnsSkip.get());
    }
}
