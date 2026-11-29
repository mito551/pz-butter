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
 * borderlessBypass (Plan 33 F7 Beat): _NET_WM_BYPASS_COMPOSITOR = 1 on the game's window (X11), so a compositor that honours it unredirects the
 * window (full speed, and VRR where the driver grants it) without switching it to a monitor window and its focus and alt-tab quirks. The EWMH
 * value 1 means "prefer bypass". One XChangeProperty on the render thread's display connection. Never throws.
 */
final class X11Hint {
    private X11Hint() {}

    static final String ATOM = "_NET_WM_BYPASS_COMPOSITOR";
    static final int XA_CARDINAL = 6, PROP_MODE_REPLACE = 0;

    /** The 32-bit property value as XChangeProperty wants it for format 32: a C long per item. */
    static long value(boolean bypass) { return bypass ? 1L : 0L; }

    /** True when the property was set. */
    static boolean setBypass(long display, long window, boolean bypass) {
        try {
            Linker l = Linker.nativeLinker();
            SymbolLookup x = SymbolLookup.libraryLookup("libX11.so.6", Arena.global());
            MethodHandle intern = l.downcallHandle(x.find("XInternAtom").orElseThrow(), FunctionDescriptor.of(JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT));
            MethodHandle change = l.downcallHandle(x.find("XChangeProperty").orElseThrow(),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
            MethodHandle flush = l.downcallHandle(x.find("XFlush").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS));
            try (Arena a = Arena.ofConfined()) {
                MemorySegment dpy = MemorySegment.ofAddress(display);
                long atom = (long) intern.invoke(dpy, a.allocateFrom(ATOM), 0);
                if (atom == 0) return false;
                MemorySegment v = a.allocate(8);
                v.set(JAVA_LONG, 0, value(bypass));
                int r = (int) change.invoke(dpy, window, atom, (long) XA_CARDINAL, 32, PROP_MODE_REPLACE, v, 1);
                flush.invoke(dpy);
                return r == 1;   // XChangeProperty returns 1 (Success of the request queueing)
            }
        } catch (Throwable t) { return false; }
    }
}
