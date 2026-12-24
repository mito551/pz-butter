package pzbutter;

import java.util.List;

/** VpShaderFast: the four files change once and as a whole, anything else stays. That old and new give the same picture is measured on a card, not here. */
public final class VpShaderFastTest {
    private static final String OWN = "/viewpoint/shaders/", PACK = "/viewpoint/shaderpacks/default/shaders/";

    public static void run() throws Exception {
        for (var f : VpShaderFast.FILES.values()) assert !f.gate().on : "held without its property";
        try {
            for (var f : VpShaderFast.FILES.values()) f.gate().on = true;
            unknownTextStays();
            lampShortcutIsExact();
            installedMod();
        } finally { for (var f : VpShaderFast.FILES.values()) f.gate().on = false; }
        System.out.println("VpShaderFastTest ok");
    }

    static void unknownTextStays() {
        for (String path : VpShaderFast.FILES.keySet()) {
            String own = "#version 330\nvoid main() {}\n";
            assert VpShaderFast.patch(path, own) == own : path;
        }
        String two = "  return min(lampField(i, pos, n), lampShadow(i, pos, n));\n";
        assert VpShaderFast.patch("lib/lamp_shadow.glsl", two + two).equals(two + two) : "not found once: which one is meant?";
        assert VpShaderFast.patch("other.frag", two) == two && VpShaderFast.patch("gtao.frag", null) == null;
    }

    /** min(field, shadow) for every field the shortcut answers, and why its limit is 0: another caller takes the value without the floor. */
    static void lampShortcutIsExact() {
        for (float shadow = 0; shadow <= 1; shadow += 0.01f) assert Math.min(0f, shadow) == 0;
        assert Math.min(0.05f, 0.01f) != 0.05f : "from the floor (0.1) down it would not be the same";
    }

    private static int count(String s, String what) { int n = 0; for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + 1)) n++; return n; }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpShaderFastTest")) return;
        try (var l = new VpJar.Loader()) {
            for (var e : VpShaderFast.FILES.entrySet()) {
                String path = e.getKey();
                java.net.URL at = l.findResource((path.equals("light.frag") || path.equals("lib/clouds.glsl") ? PACK : OWN).substring(1) + path);
                String was = new String(at.openStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8), is = VpShaderFast.patch(path, was);
                assert !is.equals(was) : path + " is another text than the one these edits were tested with: test them on the card again";
                assert VpShaderFast.patch(path, is) == is : "twice is once";
                for (String[] pair : new String[][] {{"{", "}"}, {"(", ")"}}) assert count(is, pair[0]) == count(is, pair[1]) : path + " " + pair[0];
                assert count(is, "\n#if") == count(is, "\n#endif") && count(is, "void main()") == count(was, "void main()");
                e.getValue().gate().on = false;
                assert VpShaderFast.patch(path, was) == was;
                e.getValue().gate().on = true;
            }
            // derivatives (waterSpan) stay before the first return
            String light = VpShaderFast.patch("light.frag", new String(l.findResource(PACK.substring(1) + "light.frag").openStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            assert light.indexOf("waterSpan(pos)") < light.indexOf("if (uDebugView == 1)") && light.indexOf("textureSize(uDepth") > light.indexOf("if (snow) {");
            // the other packs that come with the mod: changed only where the text is the same
            for (String pack : List.of("somber", "vivid", "normal")) {
                var other = l.findResource("viewpoint/shaderpacks/" + pack + "/shaders/light.frag");
                if (other != null) { String t = new String(other.openStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); assert VpShaderFast.patch("light.frag", t) == t : pack; }
            }
        }
    }
}
