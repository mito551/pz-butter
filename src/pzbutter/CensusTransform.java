package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.MonitorInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;

final class CensusTransform implements ClassFileTransformer {
    private static final ClassDesc CENSUS = ClassDesc.of("pzbutter.Census");
    private static final MethodTypeDesc HIT = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int);

    private final CensusSites sites;
    private final LogSink log;

    private static int missedCount = 0;

    CensusTransform(CensusSites sites, LogSink log) {
        this.sites = sites;
        this.log = log;
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        try {
            if (redefining != null) {
                if (className != null && sites.listed(className)) missedCount++;
                return null;
            }
            if (className == null || !sites.listed(className)) return null;
            return transform(bytes, sites);
        } catch (Throwable t) {
            try { if (log != null) synchronized (log) { log.begin(System.currentTimeMillis()).text("censusTransform " + className + " " + t).end(System.currentTimeMillis()); log.flushBuf(); } }
            catch (Throwable ignored) {}
            return null;
        }
    }

    static int missed() { return missedCount; }
    static void missOne() { missedCount++; }
    static void resetMissed() { missedCount = 0; }

    @SuppressWarnings("unchecked")
    static byte[] transform(byte[] classFile, CensusSites sites) {
        ClassFile cf0 = ClassFile.of();
        ClassModel m = cf0.parse(classFile);
        String self = m.thisClass().asInternalName();
        if (!sites.listed(self)) return pzbutter.Miss.because("CensusTransform.transform: !sites.listed(self)");

        List<CensusSites.Site> selfSites = sites.sitesOf(self);

        for (CensusSites.Site site : selfSites) {
            String md = site.method();
            boolean found = false;
            for (var mm : m.methods()) {
                if ((mm.methodName().stringValue() + mm.methodType().stringValue()).equals(md)) { found = true; break; }
            }
            if (!found) return pzbutter.Miss.because("CensusTransform.transform: !found");
        }

        for (var mm : m.methods()) {
            String md = mm.methodName().stringValue() + mm.methodType().stringValue();
            List<CensusSites.Site> ss = new ArrayList<>();
            for (CensusSites.Site st : selfSites) if (st.method().equals(md)) ss.add(st);
            if (ss.isEmpty()) continue;
            if (mm.code().isEmpty()) {
                for (CensusSites.Site s : ss) if (s.offset() != -1) return pzbutter.Miss.because("CensusTransform.transform: mm.code().isEmpty()");
                continue;
            }
            java.util.Map<Integer, Instruction> at = new java.util.TreeMap<>();
            int off = 0;
            for (CodeElement e : mm.code().get().elementList()) {
                if (e instanceof Instruction ins) {
                    at.put(off, ins);
                    off += ins.sizeInBytes();
                }
            }
            for (CensusSites.Site s : ss) {
                if (s.offset() < 0) continue;
                Instruction ins = at.get(s.offset());
                if (ins == null) return pzbutter.Miss.because("CensusTransform.transform: ins == null");
                if (!matches(ins, s)) return pzbutter.Miss.because("CensusTransform.transform: !matches(ins, s)");
            }
        }

        ClassLoader l = ClassLoader.getSystemClassLoader();
        ClassFile cf = FastTransform.classFile(l);

        List<CensusSites.Site>[] currentSites = new List[1];
        int[] curOff = {0};
        boolean[] syncDone = {false};
        java.util.function.Predicate<MethodModel> methodPred = mm -> {
            String md = mm.methodName().stringValue() + mm.methodType().stringValue();
            List<CensusSites.Site> ss = new ArrayList<>();
            for (CensusSites.Site st : selfSites) if (st.method().equals(md)) ss.add(st);
            if (ss.isEmpty()) return false;
            currentSites[0] = ss;
            curOff[0] = 0;
            syncDone[0] = false;
            return true;
        };

        CodeTransform ct = (cb, e) -> {
            List<CensusSites.Site> ss = currentSites[0];
            if (ss != null && !syncDone[0]) {
                for (CensusSites.Site site : ss) {
                    if (site.offset() == -1) emitHit(cb, site);
                }
                syncDone[0] = true;
            }
            if (e instanceof Instruction) {
                int o = curOff[0];
                if (ss != null) {
                    for (CensusSites.Site site : ss) {
                        if (site.offset() == o) emitHit(cb, site);
                    }
                }
            }
            cb.with(e);
            if (e instanceof Instruction ins) curOff[0] += ins.sizeInBytes();
        };

        return cf.transformClass(m, ClassTransform.transformingMethodBodies(methodPred, ct));
    }

    private static void emitHit(java.lang.classfile.CodeBuilder cb, CensusSites.Site site) {
        int id = site.id();
        if (id <= 32767) cb.sipush(id);
        else cb.ldc(cb.constantPool().intEntry(id));
        cb.invokestatic(CENSUS, "hit", HIT);
    }

    private static boolean matches(Instruction ins, CensusSites.Site site) {
        String target = site.target();
        if (ins instanceof InvokeInstruction i) {
            String cand = i.opcode().name().toLowerCase(java.util.Locale.ROOT) + ":" + i.owner().asInternalName() + "." + i.name().stringValue() + ":" + i.type().stringValue();
            return cand.equals(target);
        }
        if (ins instanceof FieldInstruction f) {
            String cand = f.opcode().name().toLowerCase(java.util.Locale.ROOT) + ":" + f.owner().asInternalName() + "." + f.name().stringValue() + ":" + f.type().stringValue();
            return cand.equals(target);
        }
        if (ins instanceof MonitorInstruction mi) {
            return site.target().equals("monitor") && mi.opcode() == Opcode.MONITORENTER;
        }
        return false;
    }
}