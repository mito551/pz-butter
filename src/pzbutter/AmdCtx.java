package pzbutter;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * gpuPstateCtx backend (Plan 33 H2): a stable pstate for one amdgpu context, set with DRM_IOCTL_AMDGPU_CTX on the render node. It needs no
 * root; the kernel puts the card back to its own choice when the fd closes. The ABI is from the kernel header amdgpu_drm.h:
 * union drm_amdgpu_ctx { in {u32 op, flags, ctx_id, priority}; out {...} } (16 bytes, read-write), ioctl number _IOWR('d', 0x40 + 0x02, 16),
 * ops ALLOC_CTX 1, FREE_CTX 2, SET_STABLE_PSTATE 6 (the pstate in flags), the allocated id at offset 0 of the answer.
 * Never throws.
 */
final class AmdCtx implements AutoCloseable {
    static final int OP_ALLOC = 1, OP_FREE = 2, OP_SET_STABLE_PSTATE = 6;
    static final int SIZE = 16;

    /** _IOWR('d', 0x42, 16): direction read|write = 3 in the top two bits, size, type 'd', number. */
    static long ioctlNumber() { return (3L << 30) | ((long) SIZE << 16) | ((long) 'd' << 8) | (0x40 + 0x02); }

    static byte[] in(int op, int flags, int ctxId) {
        return ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN).putInt(0, op).putInt(4, flags).putInt(8, ctxId).putInt(12, 0).array();
    }

    static int ctxIdOut(byte[] answer) { return ByteBuffer.wrap(answer).order(ByteOrder.LITTLE_ENDIAN).getInt(0); }

    /** The render node of the first amdgpu card (PCI vendor 0x1002) under a drm root such as /sys/class/drm, as the /dev/dri path. Null when none. */
    static String renderNode(Path drmRoot) {
        try (var s = Files.list(drmRoot)) {
            for (Path p : (Iterable<Path>) s.filter(x -> x.getFileName().toString().matches("renderD\\d+")).sorted()::iterator) {
                try {
                    if (Files.readString(p.resolve("device/vendor")).trim().equalsIgnoreCase("0x1002")) return "/dev/dri/" + p.getFileName();
                } catch (Exception e) { /* next node */ }
            }
        } catch (Exception e) { /* none */ }
        return null;
    }

    private final int fd;
    private int ctx = -1;
    private final MethodHandle ioctl;

    private AmdCtx(int fd, MethodHandle ioctl) { this.fd = fd; this.ioctl = ioctl; }

    /** Opens the node and allocates a context; null on any failure. */
    static AmdCtx open(String node) {
        try {
            Linker l = Linker.nativeLinker();
            var lib = l.defaultLookup();
            MethodHandle open = l.downcallHandle(lib.find("open").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT), Linker.Option.firstVariadicArg(2));
            MethodHandle ioctl = l.downcallHandle(lib.find("ioctl").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS), Linker.Option.firstVariadicArg(2));
            int fd;
            try (Arena a = Arena.ofConfined()) { fd = (int) open.invokeExact(a.allocateFrom(node), 2); }   // O_RDWR
            if (fd < 0) return null;
            AmdCtx c = new AmdCtx(fd, ioctl);
            byte[] ans = c.call(in(OP_ALLOC, 0, 0));
            if (ans == null) { c.close(); return null; }
            c.ctx = ctxIdOut(ans);
            return c;
        } catch (Throwable t) { return null; }
    }

    private byte[] call(byte[] request) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment seg = a.allocate(SIZE);
            MemorySegment.copy(request, 0, seg, JAVA_BYTE, 0, SIZE);
            if ((int) ioctl.invokeExact(fd, ioctlNumber(), seg) != 0) return null;
            byte[] out = new byte[SIZE];
            MemorySegment.copy(seg, JAVA_BYTE, 0, out, 0, SIZE);
            return out;
        } catch (Throwable t) { return null; }
    }

    /** pstate: an AMDGPU_CTX_STABLE_PSTATE_* value (0 = none: the driver's own choice). */
    boolean setPstate(int pstate) { return ctx >= 0 && call(in(OP_SET_STABLE_PSTATE, pstate, ctx)) != null; }

    @Override public void close() {
        try {
            var l = Linker.nativeLinker();
            if (ctx >= 0) call(in(OP_FREE, 0, ctx));
            MethodHandle c = l.downcallHandle(l.defaultLookup().find("close").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT));
            int ignored = (int) c.invokeExact(fd);
        } catch (Throwable t) { /* gone with the process */ }
    }
}
