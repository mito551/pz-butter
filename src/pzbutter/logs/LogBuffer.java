package pzbutter;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import me.zed_0xff.zombie_buddy.Patch;

/** logFileBuffer: every line in the game's Logs files is its own disk write and a look at the file size, on the thread that logs. Lines are collected and written about 13 times a second; errors are written at once. */
@On(Threads.Kind.ANY)
public final class LogBuffer {
    private LogBuffer() {}

    public static final Guard guard = new Guard("logFileBuffer");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "zombie/core/logger/ZLogger";
    static final int BYTES = 64 * 1024;
    private static final long EVERY_MS = 75;
    private static final Set<Out> open = ConcurrentHashMap.newKeySet();
    private static boolean started;

    /** One log file's buffer. PrintStream and the writer thread share it, so its methods lock. */
    private static final class Out extends BufferedOutputStream {
        Out(File f) throws FileNotFoundException { super(new FileOutputStream(f), BYTES); }
        void push() { try { synchronized (this) { if (count > 0) super.flush(); } } catch (IOException e) { /* closed or disk full: as the game, which ignores it */ } }
        @Override public synchronized void flush() { /* PrintStream flushes per line; the writer thread does it */ }
        @Override public void close() throws IOException { open.remove(this); push(); synchronized (this) { out.close(); } }
    }

    /** In place of PrintStream's own file stream. Public: the rewritten class calls it. */
    public static OutputStream open(File f) throws FileNotFoundException {
        if (!guard.on) return new FileOutputStream(f);
        Out o = new Out(f);
        open.add(o);
        start();
        return o;
    }

    private static synchronized void start() {
        if (started) return;
        started = true;
        Threads.daemon(() -> { while (true) { try { Thread.sleep(EVERY_MS); } catch (InterruptedException e) { return; } flushAll(); } }, "PZ Butter log writer").start();
        Runtime.getRuntime().addShutdownHook(new Thread(LogBuffer::flushAll, "PZ Butter log end"));
    }

    @Guarded("guard")
    public static void flushAll() { for (Out o : open) o.push(); }

    /** The size check stats the file after every line; one in 64 is enough for a 10 MB limit. */
    private static final AtomicInteger checks = new AtomicInteger();

    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean skipCheck() { return (checks.incrementAndGet() & 63) != 0; }

    /** new PrintStream(File) becomes new PrintStream(open(File)), at both places a log file is opened. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("LogBuffer.rewrite: not ZLogger");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/io/PrintStream") && i.name().equalsString("<init>") && i.type().equalsString("(Ljava/io/File;)V")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.LogBuffer"), "open", MethodTypeDesc.ofDescriptor("(Ljava/io/File;)Ljava/io/OutputStream;"))
                  .invokespecial(ClassDesc.of("java.io.PrintStream"), "<init>", MethodTypeDesc.ofDescriptor("(Ljava/io/OutputStream;)V"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, null, ct);
        return hits[0] == 2 ? out : Miss.because("LogBuffer.rewrite: expected 2 log files opened, found " + hits[0]);
    }

    @Patch(className = "zombie.core.logger.ZLogger", methodName = "checkSizeUnsafe", strictMatch = true)
    @Uses({"logFileBuffer"})
    public static class CheckSize {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return skipCheck(); }
    }

    /** write(Throwable): an error must be on disk even if the game dies next. */
    @Patch(className = "zombie.core.logger.ZLogger", methodName = "write", strictMatch = true)
    @Uses({"logFileBuffer"})
    public static class WriteError {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) Throwable error) { flushAll(); }
    }
}
