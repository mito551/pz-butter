package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.zip.Deflater;

/**
 * downloadDeflateFast (audit N-03, compression half): a server compresses every chunk it sends to a client with zlib level 6 (the
 * {@code new Deflater()} of PlayerDownloadServer's worker thread). With the key on it uses level 1: several times less CPU per chunk
 * for a somewhat larger packet. The stream stays ordinary zlib, so any client inflates it to the same bytes.
 */
@On(Threads.Kind.ANY)
public final class DownloadDeflate {
    private DownloadDeflate() {}

    static final String CLS = "zombie/network/PlayerDownloadServer$WorkerThread";

    /** The level the worker's Deflater is built with. Public: the rewritten class calls it. */
    public static int level() {
        try { return Settings.flag("downloadDeflateFast") ? Deflater.BEST_SPEED : Deflater.DEFAULT_COMPRESSION; } catch (Throwable t) { return Deflater.DEFAULT_COMPRESSION; }
    }

    private static boolean isNewDeflater(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/zip/Deflater") && i.name().equalsString("<init>") && i.type().equalsString("()V");
    }

    /** Null unless the constructor builds exactly one {@code new Deflater()}, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return pzbutter.Miss.because("DownloadDeflate.rewrite: m == null");
        int found = 0;
        for (var mm : m.methods()) if (mm.methodName().equalsString("<init>") && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (isNewDeflater(e)) found++;
        if (found != 1) return pzbutter.Miss.because("DownloadDeflate.rewrite: found != 1");
        ClassDesc me = ClassDesc.of("pzbutter.DownloadDeflate"), deflater = ClassDesc.of("java.util.zip.Deflater");
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("<init>"), new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (isNewDeflater(e)) {
                    cb.invokestatic(me, "level", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cb.invokespecial(deflater, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
                } else cb.with(e);
            }
        });
    }
}
