package pzbutter;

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
        return Edit.in(classFile, loader, CLS, "validate", Edit.at(1, Edit.call(null, "hasSafehouse", "(Ljava/lang/String;)Lzombie/iso/areas/SafeHouse;"),
            (cb, _, _) -> cb.aload(2).invokestatic(ClassDesc.of("pzbutter.SafehouseMember"), "find", MethodTypeDesc.ofDescriptor("(Ljava/lang/String;Lzombie/network/packets/INetworkPacket;)Lzombie/iso/areas/SafeHouse;"))));
    }
}
