package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Phase K (worker pipeline) hook holders. */
public final class PipePatches {
    private PipePatches() {}

    /** MovingObjectUpdateSchedulerUpdateBucket.update(int): entityUpdateParallel runs the bucket's frame itself. */
    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "update", strictMatch = true)
    @Uses({"entityUpdateParallel", "separateParallel", "devSepCheck"})
    @On(Threads.Kind.MAIN)
    public static class Bucket {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int frame) {
            SepBatch.prepare(self, frame);
            return UpdateBatch.onBucket(self, frame);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { SepBatch.finish(); }
    }

    /** IsoMovingObject.separate(): separateParallel replays a zombie's push-apart from the list the workers made. */
    @Patch(className = "zombie.iso.IsoMovingObject", methodName = "separate", strictMatch = true)
    @Uses({"separateParallel"})
    @On(Threads.Kind.ANY)
    public static class Separate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return SepBatch.onSeparate(self); }
    }

    /** IsoGameCharacter.updateBallisticsTarget (private): physicsDefer queues it on a batch task. Forced on with entityUpdateParallel. */
    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "updateBallisticsTarget", strictMatch = true)
    @Uses({"entityUpdateParallel"})
    @On(Threads.Kind.ANY)
    public static class Ballistics {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return UpdateBatch.deferBallistics(self); }
    }

    /** RagdollController.vehicleCollision: physicsDefer queues the contact test on a batch task. */
    @Patch(className = "zombie.core.physics.RagdollController", methodName = "vehicleCollision", strictMatch = true)
    @Uses({"entityUpdateParallel"})
    @On(Threads.Kind.ANY)
    public static class RagdollVehicle {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object zombie, @Patch.Argument(1) Object vehicle) {
            return UpdateBatch.deferRagdollVehicle(self, zombie, vehicle);
        }
    }
}
