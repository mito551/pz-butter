package pzbutter;

import java.lang.instrument.ClassFileTransformer;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The one premain transformer for third-party mod classes (Atmospheric Light, Real Water, any mod that pops GL attribs, outdated
 * mods compiled against 42.22). Each {@link Rule} is a pure bytes-to-bytes rewrite; this class owns what they shared: first
 * definition only, the bytecode check on every output (a class that does not verify stays stock), the log line, and the one
 * registration through {@link FastTransform.Registrar} wrapped by {@link WovenJar}.
 */
final class ModPremain implements ClassFileTransformer {
    /** apply: the rewritten class, or null when this rule does not touch the class. May throw: the class then stays as it was. */
    interface Rule {
        String tag();
        byte[] apply(String name, byte[] bytes, ClassLoader loader) throws Exception;
    }

    private final List<Rule> rules;
    private final Consumer<String> log;

    ModPremain(List<Rule> rules, Consumer<String> log) { this.rules = List.copyOf(rules); this.log = log; }

    /** The rules whose switch is on this launch. */
    static List<Rule> activeRules() {
        List<Rule> out = new ArrayList<>();
        if (!Settings.enabled) return out;
        if (!"false".equals(Settings.overrideValue("al.publicTypes"))) out.add(AtmoLightAccess.RULE);
        if (!"false".equals(Settings.overrideValue("rw.sync"))) out.add(RealWaterCoord.RULE);
        if (GlPops.MORE) out.add(GlPops.WRAPPERS);
        if (GlPops.wanted()) out.add(GlPops.RULE);   // the same condition as the game-class pass: the mod-class pass is for the same caches
        if (ModPorts.fileRule || ModPorts.playersRule || ModPorts.listRule) out.add(ModPorts.RULE);
        return out;
    }

    /** Premain, before any mod jar loads (changing a class's flags needs its first definition). Never throws. */
    static void install(FastTransform.Registrar reg) {
        try {
            List<Rule> rules = activeRules();
            if (reg == null || rules.isEmpty()) return;
            reg.addTransformer(WovenJar.wrap(new ModPremain(rules, Log::say), name -> false), false);
        } catch (Throwable t) { try { Log.say("modPremain install " + t); } catch (Throwable ignored) { } }
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        if (redefining != null || name == null || bytes == null) return null;
        ClassLoader l = loader == null ? ClassLoader.getSystemClassLoader() : loader;
        byte[] cur = bytes;
        for (Rule r : rules) {
            try {
                byte[] out = r.apply(name, cur, l);
                if (out == null) continue;
                String bad = FastTransform.verifyError(out, l);
                if (bad != null) { log.accept(r.tag() + ": " + name + " does not verify, left stock: " + bad); continue; }
                cur = out;
            } catch (Throwable t) {
                log.accept(r.tag() + ": " + name + " left stock: " + t);
            }
        }
        return cur == bytes ? null : cur;
    }

    /** Premain-safe class-name filter: everything that is not the game, ours, the JDK, LWJGL, ZombieBuddy, Byte Buddy or Kahlua. */
    static boolean isModClass(String name) {
        if (name == null) return false;
        return !(name.startsWith("zombie/") || name.startsWith("pzbutter/") || name.startsWith("java/") || name.startsWith("javax/")
            || name.startsWith("jdk/") || name.startsWith("sun/") || name.startsWith("org/lwjgl/")
            || name.startsWith("me/zed_0xff/") || name.startsWith("net/bytebuddy/") || name.startsWith("se/krka/"));
    }

    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }

    /** True when needle occurs in hay (a cheap pre-filter before parsing a class file). */
    static boolean containsAscii(byte[] hay, byte[] needle) {
        if (hay == null) return false;
        outer:
        for (int i = 0, last = hay.length - needle.length; i <= last; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }
}
