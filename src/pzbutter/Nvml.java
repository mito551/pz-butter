package pzbutter;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * reflexBoost through NVML (Plan 33 F8): the power-mizer mode of GPU 0 is read and set in this process
 * (nvmlDeviceGetPowerMizerMode_v1 / nvmlDeviceSetPowerMizerMode_v1 on the struct {currentMode, mode, supportedModes}, three unsigned ints;
 * checked live on driver 620.70: reads the current mode, sets it without root). Linux only; any failure reads as "not available" so the
 * caller falls back to nvidia-settings. Never throws.
 */
final class Nvml {
    private Nvml() {}

    static final ReflexBoost.Mode MODE = new ReflexBoost.Mode() {
        public Integer read() { return readMode(); }
        public boolean write(int mode) { return writeMode(mode); }
        public String name() { return "NVML"; }
    };

    private record Api(MethodHandle byIndex, MethodHandle get, MethodHandle set) {}
    private static volatile Api api;
    private static volatile boolean tried, up;

    /** nvmlInit once; the handles of the calls. Null when the library or a symbol is missing or init fails. */
    private static synchronized Api api() {
        if (tried) return api;
        tried = true;
        try {
            if (!System.getProperty("os.name", "").toLowerCase().contains("linux")) return null;
            Linker l = Linker.nativeLinker();
            SymbolLookup lib = SymbolLookup.libraryLookup("libnvidia-ml.so.1", Arena.global());
            MethodHandle init = l.downcallHandle(lib.find("nvmlInit_v2").orElseThrow(), FunctionDescriptor.of(JAVA_INT));
            if ((int) init.invokeExact() != 0) return null;
            up = true;
            api = new Api(
                l.downcallHandle(lib.find("nvmlDeviceGetHandleByIndex_v2").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS)),
                l.downcallHandle(lib.find("nvmlDeviceGetPowerMizerMode_v1").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS)),
                l.downcallHandle(lib.find("nvmlDeviceSetPowerMizerMode_v1").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS)));
        } catch (Throwable t) { api = null; }
        return api;
    }

    /** The struct as the calls take it: current, wanted mode, supported-modes mask. */
    static void pack(MemorySegment st, int mode) { st.set(JAVA_INT, 0, 0); st.set(JAVA_INT, 4, mode); st.set(JAVA_INT, 8, 0); }
    static int modeOf(MemorySegment st) { return st.get(JAVA_INT, 4); }

    static Integer readMode() {
        Api a = api();
        if (a == null) return null;
        try (Arena ar = Arena.ofConfined()) {
            MemorySegment dev = ar.allocate(ADDRESS), st = ar.allocate(12);
            if ((int) a.byIndex().invokeExact(0, dev) != 0) return null;
            if ((int) a.get().invokeExact(dev.get(ADDRESS, 0), st) != 0) return null;
            return modeOf(st);
        } catch (Throwable t) { return null; }
    }

    static boolean writeMode(int mode) {
        Api a = api();
        if (a == null) return false;
        try (Arena ar = Arena.ofConfined()) {
            MemorySegment dev = ar.allocate(ADDRESS), st = ar.allocate(12);
            if ((int) a.byIndex().invokeExact(0, dev) != 0) return false;
            pack(st, mode);
            return (int) a.set().invokeExact(dev.get(ADDRESS, 0), st) == 0;
        } catch (Throwable t) { return false; }
    }
}
