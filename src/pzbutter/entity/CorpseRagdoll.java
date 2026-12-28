package pzbutter;

import java.lang.constant.ClassDesc;

/**
 * corpseNoRagdoll: once a dead character has its corpse, it can no longer become a ragdoll. The corpse has copied the pose by then, so a ragdoll
 * started later (a second hit, a dead player's own animation) moved nobody and held one of the few simulations the game allows.
 */
final class CorpseRagdoll {
    private CorpseRagdoll() {}

    static final String CHARACTER = "zombie/characters/IsoGameCharacter";

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, CHARACTER, "canRagdoll()Z", Edit.start(b -> {
            var alive = b.newLabel();
            b.aload(0).getfield(ClassDesc.ofInternalName(CHARACTER), "diedBody", ClassDesc.of("zombie.iso.objects.IsoDeadBody")).ifnull(alive).iconst_0().ireturn().labelBinding(alive);
        }));
    }
}
