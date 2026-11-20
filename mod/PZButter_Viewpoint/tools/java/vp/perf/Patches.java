package vp.perf;

import me.zed_0xff.zombie_buddy.Patch;

import java.nio.file.Path;

/** One holder per Viewpoint item. PackPath.real(Path) answered from Memo. Every advice body is swallowed on failure: it never reaches Viewpoint's code. */
public final class Patches {
    private Patches() {}

    @Patch(className = "viewpoint.platform.PackPath", methodName = "real")
    public static class PackPathReal {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Path p, @Patch.Local("r") Path r) {
            try { r = Memo.lookup(p); } catch (Throwable ignored) { r = null; }
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Path p, @Patch.Return(readOnly = false) Path ret, @Patch.Local("r") Path r) {
            try {
                if (r != null) ret = r;
                else Memo.store(p, ret);
            } catch (Throwable ignored) { }
        }
    }
}
