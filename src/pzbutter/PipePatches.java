package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Phase K (worker pipeline) hook holders. */
public final class PipePatches {
    private PipePatches() {}

    /** MovingObjectUpdateSchedulerUpdateBucket.update(int): entityUpdateParallel runs the bucket's frame itself. */
    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "update", strictMatch = true)
    @Uses({"entityUpdateParallel"})
    @On(Threads.Kind.MAIN)
    public static class Bucket {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int frame) { return UpdateBatch.onBucket(self, frame); }
    }
}
