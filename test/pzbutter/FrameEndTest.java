package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The end of a frame: steps join from their own file, one that throws harms no other, and a clash on the frame step finds every joined key. */
final class FrameEndTest {
    private FrameEndTest() {}

    static void run() throws Exception {
        stepsAreIsolated();
        joinsAreFoundForAClash();
        hookRunsClockThenStepsThenHarness();
        System.out.println("[test] FrameEndTest ok");
    }

    static void stepsAreIsolated() {
        var saved = FrameEnd.steps;
        var all = List.copyOf(Guard.ALL);
        Thread main = FrameClock.mainThread;
        try {
            FrameClock.mainThread = Thread.currentThread();
            FrameEnd.steps = new FrameEnd.Joined[0];
            List<String> ran = new ArrayList<>();
            Guard bad = new Guard("bad step"), good = new Guard("good step");
            bad.on = good.on = true;
            FrameEnd.joinLast(good, now -> ran.add("last"));
            FrameEnd.join(good, now -> { assert now != 0; ran.add("good"); });
            FrameEnd.join(bad, now -> { if (bad.on) throw new IllegalStateException("x"); });
            String log = ArchTest.capture(() -> { for (int i = 0; i < 6; i++) FrameEnd.run(); });
            assert ran.equals(java.util.Collections.nCopies(6, List.of("good", "last")).stream().flatMap(List::stream).toList()) : ran;
            assert !bad.on && good.on && log.lines().count() == 1 && log.contains("bad step off after repeated failures") : log;
            int before = ran.size();
            FrameClock.mainThread = new Thread();
            String off = ArchTest.capture(FrameEnd::run);
            assert ran.size() == before && off.contains("off the main thread") : "another thread runs no step: " + off;
        } finally {
            FrameEnd.steps = saved;
            FrameClock.mainThread = main;
            Guard.ALL.retainAll(all);
        }
    }

    /** HolderKeys.frameEnd reads static initializers only: a join anywhere else would be missed on a clash. */
    static void joinsAreFoundForAClash() throws Exception {
        Path root = Path.of(FrameEnd.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        int joins = 0;
        List<String> elsewhere = new ArrayList<>();
        try (var walk = Files.walk(root.resolve("pzbutter"))) {
            for (Path p : walk.filter(x -> x.toString().endsWith(".class") && !x.getFileName().toString().startsWith("FrameEnd")).toList()) {
                byte[] b = Files.readAllBytes(p);
                if (!new String(b, java.nio.charset.StandardCharsets.ISO_8859_1).contains("pzbutter/FrameEnd")) continue;
                var m = ClassFile.of().parse(b);
                for (var mm : m.methods()) for (var e : mm.code().map(c -> c.elementList()).orElse(List.of()))
                    if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/FrameEnd") && i.name().stringValue().startsWith("join")) {
                        joins++;
                        if (!mm.methodName().equalsString("<clinit>")) elsewhere.add(m.thisClass().asInternalName() + "." + mm.methodName().stringValue());
                    }
            }
        }
        assert elsewhere.isEmpty() : "join from a static block: " + elsewhere;
        assert joins >= 14 : "the scan found too little: " + joins;
        var keys = HolderKeys.frameEnd();
        for (String k : new String[] {"lootDefer", "luaMinuteSpread", "luaBudget", "luaTickHz", "softHeapAdaptive", "gcForced", "nativeMemTrim", "entityTiming", "luaZombieLod"})
            assert keys.contains(k) : k + " is not found: " + keys;
        assert !keys.contains("limiterSleep") && keys.stream().allMatch(Keys.BY_NAME::containsKey) : keys;
    }

    static void hookRunsClockThenStepsThenHarness() throws Exception {
        byte[] b;
        try (var in = Patches.Frame.class.getResourceAsStream("Patches$Frame.class")) { b = in.readAllBytes(); }
        List<String> calls = new ArrayList<>();
        for (var mm : ClassFile.of().parse(b).methods()) if (mm.methodName().equalsString("exit"))
            for (var e : mm.code().orElseThrow()) if (e instanceof InvokeInstruction i) calls.add(i.owner().asInternalName().replace("pzbutter/", "") + "." + i.name().stringValue());
        assert calls.equals(List.of("FrameClock.exit", "FrameEnd.run", "Patches.onFrameEnd")) : calls;
    }
}
