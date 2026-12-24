package pzbutter;

import java.util.ArrayList;
import java.util.List;

/**
 * Every Rewrites.ALL entry on a worker-listed class must give the same result (applied or not) on the stock class and on the
 * class as WorkerTransform left it: with frameThreads on, WorkerTransform (retransform-incapable) runs first in the chain.
 * Rewrites run in FastTransform's order, each on the previous one's output. Run from SelfTest.main.
 */
final class RewriteChainTest {
    private RewriteChainTest() {}

    static void run() {
        WorkerList list = WorkerList.load(Preload.gameRevision());
        assert list != null : "worker list for this game build";
        Scratch.init(list);
        var cl = ClassLoader.getSystemClassLoader();
        List<String> differ = new ArrayList<>();
        int pairs = 0;
        for (String cls : list.classes()) {
            String internal = cls.replace('.', '/');
            List<Rewrites.R> rs = Rewrites.forClass(internal);
            if (rs.isEmpty()) continue;
            byte[] stock = FastTest.bytes(internal + ".class");
            byte[] worker = WorkerTransform.transform(stock, list, cl);
            if (worker == null) continue;
            byte[] a = stock, b = worker;
            for (Rewrites.R r : rs) {
                pairs++;
                byte[] oa = r.fn().apply(a, cl), ob = r.fn().apply(b, cl);
                if ((oa == null) != (ob == null)) differ.add(r.key() + "|" + internal + " stock=" + (oa != null) + " worker=" + (ob != null));
                if (ob != null) assert FastTransform.verifyError(ob, cl) == null : r.key() + "|" + internal + " verifies after WorkerTransform";
                if (oa != null) a = oa;
                if (ob != null) b = ob;
            }
        }
        assert pairs > 0 : "some rewrite targets a worker-listed class";
        assert differ.isEmpty() : "rewrites that differ after WorkerTransform: " + differ;
        membersFlagged(cl);
        everyRewriteLoads(cl);
        try { linkAccessorsAllHooked(cl); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** Every Rewrites.ALL class, after each of its rewrites, is handed to the JVM for real, not only to ClassFile.verify. */
    static void everyRewriteLoads(ClassLoader cl) {
        var bad = new ArrayList<String>();
        int checked = 0;
        for (String cls : Rewrites.ALL.stream().map(Rewrites.R::cls).distinct().toList()) {
            if (cl.getResource(cls + ".class") == null) continue;   // a mod's or ZombieBuddy class that is not on the test classpath
            byte[] bytes = FastTest.bytes(cls + ".class");
            String stock = DefineCheck.error(cls, bytes);
            for (Rewrites.R r : Rewrites.forClass(cls)) {
                byte[] out = r.fn().apply(bytes, cl);
                if (out == null) continue;
                bytes = out;
                checked++;
                String gate = FastTransform.verifyError(out, cl), jvm = DefineCheck.error(cls, out);
                if (gate != null) bad.add(r.key() + "|" + cls + " gate: " + gate);
                // a class whose own stock copy does not link in a side loader (package access) says nothing about the rewrite
                else if (jvm != null && (stock == null || jvm.startsWith("java.lang.ClassFormatError") || jvm.startsWith("java.lang.VerifyError"))) bad.add(r.key() + "|" + cls + " jvm: " + jvm);
            }
        }
        System.out.println("everyRewriteLoads: " + checked + " rewritten classes checked, " + bad.size() + " refused");
        assert checked > 50 && bad.isEmpty() : checked + " checked, refused: " + bad;
    }

    /** handoffLinkDefer: after the class's whole chain, every method in the game that reads or writes one of a square's ten links
     * calls into RecalcDefer. A method a game update adds fails here. DebugChunkState.drawCursor (debug drawing) is exempt. */
    static void linkAccessorsAllHooked(ClassLoader cl) throws java.io.IOException {
        var links = java.util.Set.of("n", "nw", "w", "sw", "s", "se", "e", "ne", "u", "d");
        var bare = new java.util.TreeSet<String>();
        var chains = new java.util.HashMap<String, byte[]>();
        int found = 0;
        java.net.URL at = cl.getResource("zombie/iso/IsoGridSquare.class");
        try (var jar = ((java.net.JarURLConnection) at.openConnection()).getJarFile()) {
            for (var entry : java.util.Collections.list(jar.entries())) {
                if (!entry.getName().startsWith("zombie/") || !entry.getName().endsWith(".class")) continue;
                byte[] stock = jar.getInputStream(entry).readAllBytes();
                for (var m : java.lang.classfile.ClassFile.of().parse(stock).methods()) {
                    if (m.code().isEmpty() || m.code().get().elementStream().noneMatch(el -> el instanceof java.lang.classfile.instruction.FieldInstruction f
                            && f.owner().asInternalName().equals(RecalcDefer.SQUARE) && links.contains(f.name().stringValue()))) continue;
                    String cls = entry.getName().replace(".class", ""), name = m.methodName().stringValue(), type = m.methodType().stringValue();
                    if (name.equals("drawCursor")) continue;
                    found++;
                    byte[] out = chains.computeIfAbsent(cls, c -> chain(c, stock, cl));
                    boolean hooked = java.lang.classfile.ClassFile.of().parse(out).methods().stream()
                        .filter(x -> x.methodName().equalsString(name) && x.methodType().equalsString(type))
                        .anyMatch(x -> x.code().get().elementStream().anyMatch(el -> el instanceof java.lang.classfile.instruction.InvokeInstruction i
                            && i.owner().asInternalName().equals("pzbutter/RecalcDefer")));
                    if (!hooked) bare.add(cls + "." + name + type);
                }
            }
        }
        assert found >= 18 && bare.isEmpty() : found + " link accessors, without a hook: " + bare;
    }

    private static byte[] chain(String cls, byte[] cur, ClassLoader cl) {
        for (Rewrites.R r : Rewrites.forClass(cls)) {
            byte[] out = r.fn().apply(cur, cl);
            assert out != null || !r.key().equals("handoffLinkDefer") && !r.key().equals("handoffPairMemo")
                && !r.key().equals("separateEdgeBits") && !r.key().equals("handoffBorderBits") : r.key() + " did not apply to " + cls;
            if (out != null) {
                assert FastTransform.verifyError(out, cl) == null : r.key() + "|" + cls;
                cur = out;
            }
        }
        return cur;
    }

    /** A rewrite that adds a field or method or changes a member's flags must say so (addsFields): a retransform can only change method bodies. */
    static void membersFlagged(ClassLoader cl) {
        List<String> bad = new ArrayList<>();
        var classes = new java.util.LinkedHashSet<String>();
        for (Rewrites.R r : Rewrites.ALL) classes.add(r.cls());
        for (String cls : classes) {
            if (cl.getResource(cls + ".class") == null) continue;   // a mod's class
            byte[] cur = FastTest.bytes(cls + ".class");
            for (Rewrites.R r : Rewrites.forClass(cls)) {
                byte[] out = r.fn().apply(cur, cl);
                if (out == null) continue;
                if (!r.addsFields() && !members(out).equals(members(cur))) bad.add(r.key() + "|" + cls);
                cur = out;
            }
        }
        assert bad.isEmpty() : "rewrites that change the class shape without addsFields: " + bad;
    }

    private static java.util.Set<String> members(byte[] cf) {
        var m = java.lang.classfile.ClassFile.of().parse(cf);
        var s = new java.util.TreeSet<String>();
        for (var x : m.methods()) s.add(x.methodName() + "" + x.methodType() + " " + x.flags().flagsMask());
        for (var x : m.fields()) s.add("F " + x.fieldName() + " " + x.flags().flagsMask());
        return s;
    }
}
