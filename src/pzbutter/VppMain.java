package pzbutter;

import java.io.InputStream;

/** ZombieBuddy's entry point. */
public final class VppMain {
    public static void main(String[] args) {
        VppCompat.install();   // first: the target's classes must not run before they are rewritten
        try {
            try { VppGateConfig.found = String.valueOf(AddonGate.cls("vpp.Main").getField("VERSION").get(null)); } catch (Throwable ignored) { }
            VppTargets.check(VppMain::bytes);
        } catch (Throwable t) {
            System.out.println("[PZ Butter VPP] target check failed: " + t);
        }
    }

    private static byte[] bytes(String cls) {
        String path = cls.replace('.', '/') + ".class";
        for (ClassLoader l : new ClassLoader[] {VppMain.class.getClassLoader(), Thread.currentThread().getContextClassLoader(), ClassLoader.getSystemClassLoader()}) {
            if (l == null) continue;
            try (InputStream in = l.getResourceAsStream(path)) {
                if (in != null) return in.readAllBytes();
            } catch (java.io.IOException ignored) { }
        }
        return null;
    }

    private VppMain() {}
}
