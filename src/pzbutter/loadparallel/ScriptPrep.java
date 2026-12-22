package pzbutter;

import java.io.BufferedReader;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * scriptParserParallel (with scriptParserFast), Plan 33 I5 beat: as soon as ScriptManager.loadScripts has its file list, a few threads read every file and do
 * its comment stripping and top-level tokenising ahead of the game's loop. A result is handed out only for text equal to what the
 * game itself read, so a file read differently, or not yet finished, is simply done on the game thread. The threads call no game
 * code: paths are resolved before they start, and both functions are PZ Butter's own pure copies of the game's.
 */
@On(Threads.Kind.ANY)
public final class ScriptPrep {
    private ScriptPrep() {}

    static final Guard guard = new Guard("scriptParserParallel");
    static final String MANAGER = "zombie/scripting/ScriptManager";
    private static final ConcurrentHashMap<String, String> stripped = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ArrayList<String>> tokens = new ConcurrentHashMap<>();
    private static volatile ExecutorService pool;
    private static volatile int used;

    /** In loadScripts, before its loop over the file names. */
    public static void start(ArrayList<String> names) {
        if (!guard.on || !ScriptComments.guard.on || !Threads.main()) return;
        try {
            var paths = new ArrayList<Path>(names.size());
            for (String n : names) paths.add(Path.of(zombie.ZomboidFileSystem.instance.getAbsolutePath(n)));
            begin(paths, Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2)));
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    static ExecutorService begin(List<Path> paths, int threads) {
        stop();
        used = 0;
        ExecutorService p = Threads.daemonPool(threads, "pzb-script-prep", Thread.NORM_PRIORITY);
        pool = p;
        for (Path path : paths) p.execute(() -> prepare(path, p));
        p.shutdown();
        return p;
    }

    private static void prepare(Path path, ExecutorService from) {
        if (pool != from) return;
        try {
            String text = read(path);
            String s = ScriptComments.strip(text);
            ArrayList<String> t = ScriptComments.tokens(s);
            if (pool != from) return;
            stripped.put(text, s);
            tokens.put(s, t);
        } catch (Exception e) {
            // the game reads the file itself and reports what is wrong with it
        }
    }

    /** The text ScriptManager.LoadFile builds: each line followed by a newline. */
    static String read(Path path) throws java.io.IOException {
        StringBuilder b = new StringBuilder();
        try (BufferedReader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            for (String line; (line = r.readLine()) != null; ) b.append(line).append('\n');
        }
        return b.toString();
    }

    /** The prepared stripped text for exactly this input, once; or null. */
    static String takeStripped(String input) {
        if (pool == null) return null;
        String s = stripped.remove(input);
        if (s != null) used++;
        return s;
    }

    /** The prepared tokens for exactly this input, once (the caller owns the list); or null. */
    static ArrayList<String> takeTokens(String input) { return pool == null ? null : tokens.remove(input); }

    /** At each return of loadScripts: whatever was not asked for is dropped. */
    public static void stop() {
        ExecutorService p = pool;
        if (p == null) return;
        pool = null;
        p.shutdownNow();
        stripped.clear();
        tokens.clear();
        if (used > 0) Log.say("scriptParserFast: " + used + " files stripped ahead of the game's loop");
    }

    /** loadScripts hands its file list to start() as it takes the iterator, and stops the threads before it returns. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(MANAGER)) return pzbutter.Miss.because("ScriptPrep.rewrite: !m.thisClass().asInternalName().equals(MANAGER)");
        ClassDesc self = ClassDesc.of("pzbutter.ScriptPrep"), list = ClassDesc.of("java.util.ArrayList");
        int[] seen = new int[2];   // the file list, returns
        CodeTransform ct = new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof ReturnInstruction) { seen[1]++; cb.invokestatic(self, "stop", MethodTypeDesc.of(ConstantDescs.CD_void)); }
                cb.with(e);
                if (e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD && f.name().equalsString("loadFileNames")) {
                    seen[0]++;
                    cb.dup().invokestatic(self, "start", MethodTypeDesc.of(ConstantDescs.CD_void, list));
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("loadScripts"), ct));
        if (seen[0] != 1 || seen[1] < 1) return pzbutter.Miss.because("ScriptPrep.rewrite: seen[0] != 1 || seen[1] < 1");
        guard.arm();   // the rewrite runs only when the key is on
        return out;
    }
}
