package pzbutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ZombieBuddy runs preload jars in the order of config.json's preload_mods (a LinkedHashMap, appended in approval order). Another
 * preload's patch setup can load game classes before PZ Butter's rewrites are installed, so PZ Butter moves its own entry first,
 * for the next launch. Only the member order changes; every member keeps its text. Anything unexpected: no change.
 */
final class ZbOrder {
    private ZbOrder() {}

    private static final Pattern OPEN = Pattern.compile("\"preload_mods\"\\s*:\\s*\\{");

    /** The file text with id's member first in preload_mods, or null when nothing needs to change or the text is not understood. */
    static String first(String json, String id) {
        Matcher m = OPEN.matcher(json);
        if (!m.find()) return null;
        int open = m.end() - 1, depth = 0, start = -1;
        List<int[]> members = new ArrayList<>();   // [from, to): the key quote up to the value's last character
        int last = -1;
        for (int i = open; i < json.length(); i++) {
            char c = json.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if (c == '"') {
                int end = i + 1;
                while (end < json.length() && json.charAt(end) != '"') end += json.charAt(end) == '\\' ? 2 : 1;
                if (end >= json.length()) return null;
                if (start < 0) start = i;
                i = end;
                last = end;
                continue;
            }
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') depth--;
            if (depth == 0 || (depth == 1 && c == ',')) {
                if (start >= 0) members.add(new int[]{start, last + 1});
                start = -1;
                if (depth == 0) return reorder(json, members, id);
            } else {
                last = i;
            }
        }
        return null;
    }

    private static String reorder(String json, List<int[]> members, String id) {
        for (int k = 1; k < members.size(); k++) {
            if (!json.startsWith("\"" + id + "\"", members.get(k)[0])) continue;
            List<int[]> order = new ArrayList<>(members);
            order.add(0, order.remove(k));
            StringBuilder out = new StringBuilder(json.length());
            int from = 0;
            for (int i = 0; i < members.size(); i++) {   // member texts move, the separators between the slots stay
                out.append(json, from, members.get(i)[0]).append(json, order.get(i)[0], order.get(i)[1]);
                from = members.get(i)[1];
            }
            return out.append(json, from, json.length()).toString();
        }
        return null;
    }

    /** ZombieBuddy's own answer (its config_dir agent argument moves the file); nothing is written when it cannot be asked. */
    static void install() {
        try {
            var m = Class.forName("me.zed_0xff.zombie_buddy.Config").getDeclaredMethod("jsonPath");
            m.setAccessible(true);
            run((Path) m.invoke(null));
        } catch (Throwable t) {
            Log.say("zbOrder: ZombieBuddy's config path unknown: " + t);
        }
    }

    /** True when the file was rewritten. Never throws. */
    static boolean run(Path config) {
        try {
            if (!Files.isRegularFile(config)) return false;
            String nu = first(Files.readString(config), "PZButter");
            if (nu == null) return false;
            JvmJson.writeAtomic(config, nu);
            Log.say("zbOrder: moved PZButter first in ZombieBuddy's preload order, for the next launch");
            return true;
        } catch (IOException | RuntimeException e) {
            Log.say("zbOrder: " + config + " left alone: " + e);
            return false;
        }
    }
}
