package vpp.perf;

import java.io.InputStream;

/** ZombieBuddy's entry point. */
public final class Main {
    public static void main(String[] args) {
        Compat.install();   // first: the target's classes must not run before they are rewritten
        try {
            try { GateConfig.found = String.valueOf(Gate.cls("vpp.Main").getField("VERSION").get(null)); } catch (Throwable ignored) { }
            Targets.check(Main::bytes);
        } catch (Throwable t) {
            System.out.println("[PZ Butter VPP] target check failed: " + t);
        }
    }

    private static byte[] bytes(String cls) {
        String path = cls.replace('.', '/') + ".class";
        for (ClassLoader l : new ClassLoader[] {Main.class.getClassLoader(), Thread.currentThread().getContextClassLoader(), ClassLoader.getSystemClassLoader()}) {
            if (l == null) continue;
            try (InputStream in = l.getResourceAsStream(path)) {
                if (in != null) return in.readAllBytes();
            } catch (java.io.IOException ignored) { }
        }
        return null;
    }

    private Main() {}
}
