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
    }

    /** A rewrite that adds a field or method or changes a member's flags must say so (addsFields): a retransform can only change method bodies. */
    static void membersFlagged(ClassLoader cl) {
        List<String> bad = new ArrayList<>();
        var classes = new java.util.LinkedHashSet<String>();
        for (Rewrites.R r : Rewrites.ALL) classes.add(r.cls());
        for (String cls : classes) {
            byte[] cur = FastTest.bytes(cls + ".class");
            if (cur == null) continue;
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
