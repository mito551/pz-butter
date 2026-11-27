package pzbutter;

/** What playerLosFast's rewrite adds to IsoMovingObject: one membership stamp per local player slot (see SpottedStack). */
public interface Stamped {
    int[] pzb$spotGen();
}
