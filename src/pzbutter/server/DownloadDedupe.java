package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import zombie.network.ClientChunkRequest;
import zombie.network.PlayerDownloadServer;

/**
 * downloadDedupeFast (audit N-03): every server tick, for each player, each waiting chunk request is compared with every chunk of every older
 * waiting request, on the main thread. With the key on the oldest request that wants each chunk is noted first; only a chunk that an older
 * request also wants goes through the game's comparison. Requests only leave the list meanwhile, so the note can name a request that is gone
 * (the game then looks and finds nothing) but never miss one. A cancelled request the skipped comparison would have dropped is dropped by
 * the same method when its own turn comes.
 */
@On(Threads.Kind.MAIN)
public final class DownloadDedupe {
    private DownloadDedupe() {}

    static final String CLS = "zombie/network/PlayerDownloadServer", CHUNK = "zombie/network/ClientChunkRequest$Chunk";

    private static long[] keys = new long[64];
    private static int[] stamp = new int[64];
    private static int[] oldest = new int[64];   // lowest request index wanting (wx, wy)
    private static int[] prev = new int[64];     // second-highest request index (< latest), or -1
    private static int[] latest = new int[64];   // highest request index wanting (wx, wy)
    private static int gen = 1;
    private static int stopAt;                   // lowest request index for the active first() query
    private static boolean ready;

    /** Entry of removeOlderDuplicateRequests. Public: the rewritten class calls it. */
    public static void begin(PlayerDownloadServer server) {
        try { index(server.ccrWaiting); } catch (Throwable t) { ready = false; }
    }

    static void index(List<ClientChunkRequest> waiting) {
        ready = false;
        int n = waiting.size(), chunks = 0;
        if (n < 2) return;
        for (int i = 0; i < n; i++) chunks += waiting.get(i).chunks.size();
        int cap = Integer.highestOneBit(Math.max(32, chunks)) << 2;
        if (keys.length < cap) {
            keys = new long[cap];
            stamp = new int[cap];
            oldest = new int[cap];
            prev = new int[cap];
            latest = new int[cap];
            gen = 1;
        } else if (++gen == 0) {
            java.util.Arrays.fill(stamp, 0);
            gen = 1;
        }
        int g = gen, mask = keys.length - 1;
        long[] ks = keys;
        int[] st = stamp, ol = oldest, pr = prev, la = latest;
        for (int i = 0; i < n; i++) {
            List<ClientChunkRequest.Chunk> l = waiting.get(i).chunks;
            for (int j = 0, m = l.size(); j < m; j++) {
                ClientChunkRequest.Chunk c = l.get(j);
                long k = key(c.wx, c.wy);
                int s = (int) (k * 0x9E3779B97F4A7C15L >>> 32) & mask;
                while (st[s] == g && ks[s] != k) s = (s + 1) & mask;
                if (st[s] != g) {
                    st[s] = g;
                    ks[s] = k;
                    ol[s] = i;
                    pr[s] = -1;
                    la[s] = i;
                } else if (la[s] < i) {
                    pr[s] = la[s];
                    la[s] = i;
                }
            }
        }
        ready = true;
    }

    private static long key(int wx, int wy) { return (long) wx << 32 | wy & 0xFFFFFFFFL; }

    /** The highest older request index to compare with, or -1 (none) when no older request wants this chunk. */
    public static int first(int i, ClientChunkRequest.Chunk c) {
        if (!ready) { stopAt = 0; return i - 1; }
        long k = key(c.wx, c.wy);
        int g = gen, mask = keys.length - 1;
        long[] ks = keys;
        int[] st = stamp;
        int s = (int) (k * 0x9E3779B97F4A7C15L >>> 32) & mask;
        while (st[s] == g && ks[s] != k) s = (s + 1) & mask;
        if (st[s] != g) { stopAt = 0; return -1; }
        int o = oldest[s];
        if (o >= i) { stopAt = 0; return -1; }
        stopAt = o;
        int l = latest[s];
        if (l < i) return l;
        if (l == i) return prev[s];
        int p = prev[s];
        return p >= 0 && p < i ? p : i - 1;
    }

    /** Lower bound of the inner k loop for the active chunk (0 when not ready). */
    public static int step(int k) { return k <= stopAt ? -1 : k - 1; }

    private static boolean dedupe(java.lang.classfile.MethodModel m) { return m.methodName().equalsString("removeOlderDuplicateRequests"); }

    /** Finds {@code k = i - 1} (int local, 1, isub -> istore k) and the loop decrement {@code k--} (iinc k, -1). */
    private static final class Finder {
        private Instruction a, b;
        private boolean cast, expectK;
        int chunk = -1, kSlot = -1;

        boolean step(CodeElement e) {
            if (!(e instanceof Instruction in)) return false;
            if (expectK) {
                expectK = false;
                if (in instanceof StoreInstruction s && s.typeKind() == TypeKind.INT) kSlot = s.slot();
            }
            if (cast && in instanceof StoreInstruction s && s.typeKind() == TypeKind.REFERENCE) chunk = s.slot();
            cast = in instanceof TypeCheckInstruction t && t.opcode() == Opcode.CHECKCAST && t.type().asInternalName().equals(CHUNK);
            boolean hit = in instanceof OperatorInstruction o && o.opcode() == Opcode.ISUB && a instanceof LoadInstruction l && l.typeKind() == TypeKind.INT
                && b instanceof ConstantInstruction c && Integer.valueOf(1).equals(c.constantValue());
            if (hit) expectK = true;
            a = b;
            b = in;
            return hit;
        }
    }

    /** Null unless the method has exactly one {@code k = i - 1} after a chunk was taken into a local, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("DownloadDedupe.rewrite: m == null");
        int found = 0, kSlot = -1;
        for (var mm : m.methods()) if (dedupe(mm) && mm.code().isPresent()) {
            Finder f = new Finder();
            for (var e : mm.code().get().elementList()) if (f.step(e)) { if (f.chunk < 0) return Miss.because("DownloadDedupe.rewrite: no chunk local"); found++; }
            kSlot = f.kSlot;
        }
        if (found != 1) return Miss.because("DownloadDedupe.rewrite: found != 1");
        final int kLocal = kSlot;
        ClassDesc me = ClassDesc.of("pzbutter.DownloadDedupe"), self = ClassDesc.ofInternalName(CLS), chunk = ClassDesc.ofInternalName(CHUNK);
        return Rewrites.apply(m, loader, DownloadDedupe::dedupe, new CodeTransform() {
            private final Finder f = new Finder();
            @Override public void atStart(CodeBuilder cb) { cb.aload(0).invokestatic(me, "begin", MethodTypeDesc.of(ConstantDescs.CD_void, self)); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (f.step(e)) cb.pop().aload(f.chunk).invokestatic(me, "first", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int, chunk));
                else if (kLocal >= 0 && e instanceof java.lang.classfile.instruction.IncrementInstruction inc && inc.slot() == kLocal && inc.constant() == -1)
                    cb.iload(kLocal).invokestatic(me, "step", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int)).istore(kLocal);
                else cb.with(e);
            }
        });
    }
}
