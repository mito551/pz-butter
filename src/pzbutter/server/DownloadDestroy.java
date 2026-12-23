package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;

/**
 * downloadNoWait (audit N-03, destroy half): when a player disconnects, PlayerDownloadServer.destroy asks its worker thread to quit
 * and then sleeps on the server's main thread until the worker has finished whatever chunks it was sending. With the key on the wait
 * loop is skipped: the worker finishes on its own, using only that connection's own buffers, and ends at the quit command.
 */
@On(Threads.Kind.ANY)
public final class DownloadDestroy {
    private DownloadDestroy() {}

    static final String CLS = "zombie/network/PlayerDownloadServer";

    private static boolean isAlive(CodeElement e) { return e instanceof InvokeInstruction i && i.name().equalsString("isAlive") && i.type().equalsString("()Z"); }

    /** Null unless destroy() has exactly one isAlive(), or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return null;
        int found = 0;
        for (var mm : m.methods()) if (mm.methodName().equalsString("destroy") && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (isAlive(e)) found++;
        if (found != 1) return null;
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("destroy"), (cb, e) -> {
            if (isAlive(e)) cb.pop().iconst_0(); else cb.with(e);
        });
    }
}
