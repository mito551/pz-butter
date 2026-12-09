package pzbutter.vaf;

import java.util.concurrent.ConcurrentHashMap;
import zombie.debug.DebugLog;

final class Log {
    private Log() {}

    private static final ConcurrentHashMap<String, Boolean> SEEN = new ConcurrentHashMap<>();

    static void info(String s) {
        try { DebugLog.log("[PZButterVAF] " + s); } catch (Throwable ignored) { System.out.println("[PZButterVAF] " + s); }
    }

    static void once(String key, String s) {
        if (SEEN.putIfAbsent(key, Boolean.TRUE) == null) info(s);
    }
}
