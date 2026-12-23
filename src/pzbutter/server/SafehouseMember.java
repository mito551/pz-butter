package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import zombie.iso.areas.SafeHouse;
import zombie.network.packets.INetworkPacket;

/**
 * safehouseSecondMember: the anti-cheat looks up only the first safehouse a player belongs to, so a member of two is reported when using the
 * second. The one the packet names is looked up instead. Only its id is taken from the packet: owner and members come from the server's own list.
 */
@On(Threads.Kind.ANY)
public final class SafehouseMember {
    private SafehouseMember() {}

    public static final Guard guard = new Guard("safehouseSecondMember");
    static final String CLS = "zombie/network/anticheats/AntiCheatSafeHouseMember";

    @Guarded("guard")
    static void init() { guard.arm(); }

    static boolean member(String name, String owner, List<String> players) {
        return name != null && (name.equals(owner) || players != null && players.contains(name));
    }

    /** The named safehouse when the player belongs to it, else the game's own answer. Public: the rewritten class calls it. */
    public static SafeHouse find(String name, INetworkPacket packet) {
        if (guard.on) try {
            SafeHouse asked = packet.getSafehouse();
            if (asked != null)
                for (SafeHouse s : SafeHouse.getSafehouseList())
                    if (s.getOnlineID() == asked.getOnlineID() && member(name, s.getOwner(), s.getPlayers())) return s;
        } catch (Throwable t) { guard.fail(t); }
        return SafeHouse.hasSafehouse(name);
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("SafehouseMember.rewrite: not AntiCheatSafeHouseMember");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("hasSafehouse") && i.type().equalsString("(Ljava/lang/String;)Lzombie/iso/areas/SafeHouse;")) {
                hits[0]++;
                cb.aload(2).invokestatic(ClassDesc.of("pzbutter.SafehouseMember"), "find",
                    MethodTypeDesc.ofDescriptor("(Ljava/lang/String;Lzombie/network/packets/INetworkPacket;)Lzombie/iso/areas/SafeHouse;"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("validate"), ct);
        return hits[0] == 1 ? out : Miss.because("SafehouseMember.rewrite: expected 1 hasSafehouse, found " + hits[0]);
    }
}
