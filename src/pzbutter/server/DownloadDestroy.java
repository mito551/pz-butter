package pzbutter;


/**
 * downloadNoWait (audit N-03, destroy half): when a player disconnects, PlayerDownloadServer.destroy asks its worker thread to quit
 * and then sleeps on the server's main thread until the worker has finished whatever chunks it was sending. With the key on the wait
 * loop is skipped: the worker finishes on its own, using only that connection's own buffers, and ends at the quit command.
 */
@On(Threads.Kind.ANY)
public final class DownloadDestroy {
    private DownloadDestroy() {}

    static final String CLS = "zombie/network/PlayerDownloadServer";

    /** Null unless destroy() has exactly one isAlive(), or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, CLS, "destroy", Edit.at(1, Edit.call(null, "isAlive", "()Z"), (cb, _, _) -> cb.pop().iconst_0()));
    }
}
