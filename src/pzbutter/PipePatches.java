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

    /** The zombie post-update bucket: postupdateParallel runs the zombies' movement on the workers before the loop. */
    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "postupdate", strictMatch = true)
    @Uses({"postupdateParallel", "actionEvalParallel", "devActionEvalCheck", "animatorParallel"})
    @On(Threads.Kind.MAIN)
    public static class PostBucket {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) int frame) { PostBatch.prepare(self, frame); ActionBatch.begin(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { ActionBatch.flush(); PostBatch.finish(); }
    }

    /** IsoMovingObject.postupdate (the movement body): skipped for a zombie whose movement a worker already did. */
    @Patch(className = "zombie.iso.IsoMovingObject", methodName = "postupdate", strictMatch = true)
    @Uses({"postupdateParallel", "devPostupdateCheck"})
    @On(Threads.Kind.ANY)
    public static class Move {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return PostBatch.onMove(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { PostBatch.onMoveExit(self); }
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
