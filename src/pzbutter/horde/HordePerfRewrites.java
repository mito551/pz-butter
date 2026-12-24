package pzbutter.horde;

import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.util.ArrayList;
import java.util.List;
import pzbutter.Edit;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).

/** The perf module's call-site swaps (pz-horde's Patches.call ops): every invocation of one game method inside one caller's body
 *  becomes an invokestatic whose first argument is the call's receiver. The original method elsewhere stays as it is. */
public final class HordePerfRewrites {
    private HordePerfRewrites() {}

    /** One swap: in owner.method, each call to calleeName goes to target.targetName. */
    record Swap(String cls, String method, String calleeName, String target, String targetName, String owner) {
        Swap(String cls, String method, String calleeName, String target, String targetName) { this(cls, method, calleeName, target, targetName, null); }
    }

    static final List<Swap> SWAPS = List.of(
        new Swap("zombie/core/Core", "StartFrameUI", "getOptionUIRenderFPS", "pzbutter.horde.Ui", "fps"),
        new Swap("zombie/core/Core", "EndFrameUI", "getOptionUIRenderFPS", "pzbutter.horde.Ui", "fps"),
        // only the UIElementInterface calls: UIManager.render also calls FadeInfo.render and ObjectTooltip.render, which Panels.element(UIElementInterface) cannot take
        new Swap("zombie/ui/UIManager", "render", "render", "pzbutter.horde.Panels", "element", "zombie/ui/UIElementInterface"),
        new Swap("zombie/iso/IsoChunk", "addBloodSplat", "invalidateRenderChunkLevel", "pzbutter.horde.Blood", "dirty"),
        new Swap("zombie/iso/fboRenderChunk/FBORenderCell", "renderOneLevel_Blood", "renderBloodSplat", "pzbutter.horde.Blood", "splat"),
        new Swap("zombie/iso/objects/IsoMannequin", "render", "setModelData", "pzbutter.horde.Dolls", "set"));

    public static byte[] swap(byte[] cf, ClassLoader loader, Swap s) {
        return Edit.in(cf, loader, s.cls(), s.method(), Edit.at(Edit.atLeast(1), new Edit.Spot("call of " + s.calleeName(), e -> e instanceof InvokeInstruction i
            && i.name().equalsString(s.calleeName()) && i.opcode() != Opcode.INVOKESTATIC && (s.owner() == null || i.owner().asInternalName().equals(s.owner()))), (cb, e, _) -> {
                var i = (InvokeInstruction) e;   // (receiver, args...) -> static(receiver, args...), the return type stays
                cb.invokestatic(ClassDesc.of(s.target()), s.targetName(), i.typeSymbol().insertParameterTypes(0, ClassDesc.ofInternalName(i.owner().asInternalName())));
            }));
    }

    /** One rewrite fn per swap, keyed by the swap's class. */
    public static byte[] coreStartFrameUI(byte[] cf, ClassLoader loader) { return swap(cf, loader, SWAPS.get(0)); }
    public static byte[] coreEndFrameUI(byte[] cf, ClassLoader loader) { return swap(cf, loader, SWAPS.get(1)); }
    public static byte[] uiManagerRender(byte[] cf, ClassLoader loader) { return swap(cf, loader, SWAPS.get(2)); }
    public static byte[] chunkBloodSplat(byte[] cf, ClassLoader loader) { return swap(cf, loader, SWAPS.get(3)); }
    public static byte[] bloodSplatCall(byte[] cf, ClassLoader loader) { return swap(cf, loader, SWAPS.get(4)); }
    public static byte[] mannequinRender(byte[] cf, ClassLoader loader) { return swap(cf, loader, SWAPS.get(5)); }

    /** The KahluaTableImpl rawget patch (pz-horde's raw op). */
    public static byte[] kahluaTable(byte[] cf, ClassLoader loader) { return Tab.patch(cf, loader); }
}
