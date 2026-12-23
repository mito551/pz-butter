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
    private static int[] oldest = new int[64];   // index of the oldest request + 1; 0 = free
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
        if (keys.length < cap) { keys = new long[cap]; oldest = new int[cap]; }
        else java.util.Arrays.fill(oldest, 0);
        for (int i = 0; i < n; i++) {
            List<ClientChunkRequest.Chunk> l = waiting.get(i).chunks;
            for (int j = 0; j < l.size(); j++) {
                ClientChunkRequest.Chunk c = l.get(j);
                int s = slot(c.wx, c.wy);
                if (oldest[s] == 0) { oldest[s] = i + 1; keys[s] = key(c.wx, c.wy); }
            }
        }
        ready = true;
    }

    private static long key(int wx, int wy) { return (long) wx << 32 | wy & 0xFFFFFFFFL; }

    private static int slot(int wx, int wy) {
        long k = key(wx, wy);
        int mask = keys.length - 1, s = (int) (k * 0x9E3779B97F4A7C15L >>> 32) & mask;
        while (oldest[s] != 0 && keys[s] != k) s = s + 1 & mask;
        return s;
    }

    /** The first older request to compare with: the game's i - 1, or -1 (none) when no older request wants this chunk. */
    public static int first(int i, ClientChunkRequest.Chunk c) {
        if (!ready) return i - 1;
        int o = oldest[slot(c.wx, c.wy)];
        return o == 0 || o - 1 < i ? i - 1 : -1;
    }

    private static boolean dedupe(java.lang.classfile.MethodModel m) { return m.methodName().equalsString("removeOlderDuplicateRequests"); }

    /** Finds {@code k = i - 1}: an int local, 1, isub. {@code i = size() - 1} starts with a call, not a local. */
    private static final class Finder {
        private Instruction a, b;
        private boolean cast;
        int chunk = -1;

        boolean step(CodeElement e) {
            if (!(e instanceof Instruction in)) return false;
            if (cast && in instanceof StoreInstruction s && s.typeKind() == TypeKind.REFERENCE) chunk = s.slot();
            cast = in instanceof TypeCheckInstruction t && t.opcode() == Opcode.CHECKCAST && t.type().asInternalName().equals(CHUNK);
            boolean hit = in instanceof OperatorInstruction o && o.opcode() == Opcode.ISUB && a instanceof LoadInstruction l && l.typeKind() == TypeKind.INT
                && b instanceof ConstantInstruction c && Integer.valueOf(1).equals(c.constantValue());
            a = b;
            b = in;
            return hit;
        }
    }

    /** Null unless the method has exactly one {@code k = i - 1} after a chunk was taken into a local, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("DownloadDedupe.rewrite: m == null");
        int found = 0;
        for (var mm : m.methods()) if (dedupe(mm) && mm.code().isPresent()) {
            Finder f = new Finder();
            for (var e : mm.code().get().elementList()) if (f.step(e)) { if (f.chunk < 0) return Miss.because("DownloadDedupe.rewrite: no chunk local"); found++; }
        }
        if (found != 1) return Miss.because("DownloadDedupe.rewrite: found != 1");
        ClassDesc me = ClassDesc.of("pzbutter.DownloadDedupe"), self = ClassDesc.ofInternalName(CLS), chunk = ClassDesc.ofInternalName(CHUNK);
        return Rewrites.apply(m, loader, DownloadDedupe::dedupe, new CodeTransform() {
            private final Finder f = new Finder();
            @Override public void atStart(CodeBuilder cb) { cb.aload(0).invokestatic(me, "begin", MethodTypeDesc.of(ConstantDescs.CD_void, self)); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (f.step(e)) cb.pop().aload(f.chunk).invokestatic(me, "first", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int, chunk));
                else cb.with(e);
            }
        });
    }
}
