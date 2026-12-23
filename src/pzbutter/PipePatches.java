package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/** Phase K (worker pipeline) hook holders. */
public final class PipePatches {
    private PipePatches() {}

    /** MovingObjectUpdateScheduler.update(): entityUpdatePipeline latches the frame combined at the entry and flies the queue at the exit. */
    @Patch(className = "zombie.MovingObjectUpdateScheduler", methodName = "update", strictMatch = true)
    @Uses({"entity", "frameThreadsAuto"})
    @On(Threads.Kind.MAIN)
    public static class Scheduler {
        @Patch.OnEnter
        public static void enter() { UpdateBatch.begin(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { UpdateBatch.end(); }
    }

    /** MovingObjectUpdateSchedulerUpdateBucket.update(int): entityUpdateParallel runs the bucket's frame itself. */
    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "update", strictMatch = true)
    @Uses({"entity", "devSepCheck", "hordeSched"})
    @On(Threads.Kind.MAIN)
    public static class Bucket {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int frame, @Patch.Local("h") boolean h) {
            h = pzbutter.horde.HordeHooks.update(self, frame);   // the horde scheduler runs the bucket's frame itself (one patch per method)
            if (h) return true;
            SepBatch.prepare(self, frame);
            return UpdateBatch.onBucket(self, frame);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("h") boolean h) { if (!h) SepBatch.finish(); }
    }

    /**
     * DebugLogStream.printException, the four-argument one every exception print goes through: entityUpdateParallel takes an
     * exception the game catches inside a task for that task's failure.
     */
    @Patch(className = "zombie.debug.DebugLogStream", methodName = "printException", strictMatch = true)
    @Uses({"entity"})
    @On(Threads.Kind.ANY)
    public static class Swallowed {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Throwable thrown, @Patch.Argument(1) String message, @Patch.Argument(2) String other,
                @Patch.Argument(3) zombie.debug.LogSeverity severity) {
            UpdateBatch.swallowed(thrown);
        }
    }

    /** The zombie post-update bucket: postupdateParallel runs the zombies' movement on the workers before the loop. */
    @Patch(className = "zombie.MovingObjectUpdateSchedulerUpdateBucket", methodName = "postupdate", strictMatch = true)
    @Uses({"entity", "devActionEvalCheck", "characters", "hordeSched"})
    @On(Threads.Kind.MAIN)
    public static class PostBucket {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int frame, @Patch.Local("h") boolean h) {
            h = pzbutter.horde.HordeHooks.postupdate(self, frame);   // the horde scheduler's post-update replaces the bucket's (one patch per method)
            if (h) return true;
            PostBatch.prepare(self, frame); ActionBatch.begin(self);
            return false;
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("h") boolean h) { if (h) return; ActionBatch.flush(); PostBatch.finish(); }
    }

    /** IsoMovingObject.postupdate (the movement body): skipped for a zombie whose movement a worker already did. */
    @Patch(className = "zombie.iso.IsoMovingObject", methodName = "postupdate", strictMatch = true)
    @Uses({"entity", "devPostupdateCheck"})
    @On(Threads.Kind.ANY)
    public static class Move {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return PostBatch.onMove(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { PostBatch.onMoveExit(self); }
    }

    /** IsoMovingObject.separate(): separateParallel replays a zombie's push-apart from the list the workers made. */
    @Patch(className = "zombie.iso.IsoMovingObject", methodName = "separate", strictMatch = true)
    @Uses({"entity", "hordeSched"})
    @On(Threads.Kind.ANY)
    public static class Separate {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return pzbutter.horde.HordeHooks.separate(self) || SepBatch.onSeparate(self); }
    }

    /** IsoGameCharacter.updateBallisticsTarget (private): physicsDefer queues it on a batch task. Forced on with entityUpdateParallel. */
    @Patch(className = "zombie.characters.IsoGameCharacter", methodName = "updateBallisticsTarget", strictMatch = true)
    @Uses({"entity", "devEntityBE"})
    @On(Threads.Kind.ANY)
    public static class Ballistics {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { UpdateBatch.beBallEnter(); return UpdateBatch.deferBallistics(self); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { UpdateBatch.beBallExit(); }
    }

    /** RagdollController.vehicleCollision: physicsDefer queues the contact test on a batch task. */
    @Patch(className = "zombie.core.physics.RagdollController", methodName = "vehicleCollision", strictMatch = true)
    @Uses({"entity"})
    @On(Threads.Kind.ANY)
    public static class RagdollVehicle {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object zombie, @Patch.Argument(1) Object vehicle) {
            return UpdateBatch.deferRagdollVehicle(self, zombie, vehicle);
        }
    }
}
