package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).

/** The handler fingerprints (Events.hash) whose code was checked. A mod updated - a different fingerprint - its handler is called every time again. */
final class Known {
    private Known() {}

    static final String BOSS_ID = "794502a3c94dcd1";

    /**
     * The fingerprint of a handler that pz-luajit compiled, from its file's SHA-256 and the line its function starts on; "" when unknown. Only filters that
     * do not read the handler's up-values: pz-luajit does not show those to Java.
     */
    static String byFile(se.krka.kahlua.vm.Prototype p) {
        String file = pzbutter.GameCompat.fullName(p);
        if (file == null || p.lines == null || p.lines.length == 0) return "";
        String want = file.endsWith("CombatText.lua") ? COMBAT : file.endsWith("RagdollsInMP_DeathRagdoll.lua") ? RAGDOLL : null;
        if (want == null) return "";
        String[] w = want.split(" ");
        return p.lines[0] == Integer.parseInt(w[1]) && w[0].equals(pzbutter.Callbacks.sha256(file)) ? w[2] : "";
    }

    /** SHA-256 of the file, line of the handler's "function" (LuaJIT's; Kahlua gives the first instruction's), its fingerprint in kind(). ModFilterTest checks them against the installed mods. */
    static final String COMBAT = "955957c00dac8e0da7fd631b789f6e3773d09e580cbd100e9c48bbdefcb5be2c 66 cb97a75650945c6f",
        RAGDOLL = "d3cc49c3e15c8e1b7260737b7c77bbc2de0453e75e5a5e583a3db13ce489ce9a 51 b55c431ebbe09bd3";

    static String kind(String h) {
        return switch (h) {
            case "cb97a75650945c6f" -> "CombatText";
            case "dc4b5cd20f6c5229" -> "SoundIndicator";
            case "b55c431ebbe09bd3" -> "Ragdoll";
            case "d066de72ddc3276f" -> "TchernoLib";
            case "2e67b30a39f970f5" -> "BHZ";
            case "3fdfe04ea8511a1b" -> "Cheval";
            case "85c001e33d9e832f" -> "Marz";
            case "e4d7577a7edfc92d" -> "Fire";
            case "ee842ee3f7415fe0" -> "Boss";
            case "69518553335226ff" -> "RTRClient1";
            case "cec6bdc3de696a54" -> "RTRServer";
            case "c4efd4162126adda" -> "Encounter";
            case "7c3576ce05751487" -> "Alien";
            case "fc16f3b8bcea5cf2" -> "BMCWrap";
            case "20870ecabff46141" -> "ZomVis";
            case "aa3608ba21560171", "b44a750d595882db" -> "PZMCollide";
            case "bc04025dba0404b0" -> "RTRClient2";
            default -> "";
        };
    }
}
