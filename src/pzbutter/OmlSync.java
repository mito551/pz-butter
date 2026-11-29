package pzbutter;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * vblankLockFrame Beat (Plan 33 F5): the display's own vblank time from GLX_OML_sync_control (glXGetSyncValuesOML: the time of the last vblank
 * in microseconds, normally CLOCK_MONOTONIC), so the frame lock aims at the real vblank instead of at "the swap returned + one period", which
 * is only as exact as the driver's blocking swap. Vendor neutral (Mesa and NVIDIA on X11). Off, one log line, when the extension is missing or the
 * time does not look like this process's clock. Render thread only. Never throws.
 */
final class OmlSync {
    private OmlSync() {}

    private static MethodHandle get;
    private static long dpy, drawable;
    static volatile boolean ok;

    /** The first vblank after nowNs on the grid anchorNs + k * periodNs (the anchor may be any past vblank). */
    static long nextVblank(long anchorNs, long nowNs, long periodNs) {
        return anchorNs + (Math.floorDiv(nowNs - anchorNs, periodNs) + 1) * periodNs;
    }

    /** Whether a UST (ns) is this process's monotonic clock to within 10 s. */
    static boolean plausible(long ustNs, long nowNs) { return Math.abs(nowNs - ustNs) < 10_000_000_000L; }

    static void init(long display, long window) {
        try {
            Linker l = Linker.nativeLinker();
            SymbolLookup gl = SymbolLookup.libraryLookup("libGL.so.1", Arena.global());
            MemorySegment gpa = gl.find("glXGetProcAddressARB").or(() -> gl.find("glXGetProcAddress")).orElse(null);
            if (gpa == null) return;
            MethodHandle lookup = l.downcallHandle(gpa, FunctionDescriptor.of(ADDRESS, ADDRESS));
            try (Arena a = Arena.ofConfined()) {
                MemorySegment fn = (MemorySegment) lookup.invoke(a.allocateFrom("glXGetSyncValuesOML"));
                if (fn.equals(MemorySegment.NULL)) return;
                get = l.downcallHandle(fn, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS, ADDRESS));
            }
            dpy = display;
            drawable = window;
            ok = lastVblankNs() > 0;
            Log.say(ok ? "vblankLockFrame: vblank time from GLX_OML_sync_control" : "vblankLockFrame: GLX_OML_sync_control gives no usable time, swap end + period is used");
        } catch (Throwable t) { ok = false; }
    }

    /** The last vblank as System.nanoTime(), or 0 when unavailable. */
    static long lastVblankNs() {
        if (get == null) return 0;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment ust = a.allocate(8), msc = a.allocate(8), sbc = a.allocate(8);
            int r = (int) get.invoke(MemorySegment.ofAddress(dpy), drawable, ust, msc, sbc);
            long ns = ust.get(JAVA_LONG, 0) * 1000;
            if (r == 0 || !plausible(ns, System.nanoTime())) { ok = false; return 0; }
            return ns;
        } catch (Throwable t) { ok = false; return 0; }
    }
}
