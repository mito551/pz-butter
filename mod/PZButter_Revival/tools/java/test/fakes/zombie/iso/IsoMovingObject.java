package zombie.iso;

/** Fake standing in for the real IsoMovingObject; only what revivalfix.Zombies touches. */
public class IsoMovingObject {
    public IsoMovingObject target;
    public IsoMovingObject eatBody;
    public boolean eatBodyFull;

    public IsoMovingObject getTarget() { return target; }
    public void setTarget(IsoMovingObject t) { target = t; }
    public void setEatBodyTarget(IsoMovingObject t, boolean full) { eatBody = t; eatBodyFull = full; }
}
