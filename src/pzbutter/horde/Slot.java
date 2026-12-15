package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import zombie.characters.IsoZombie;

/** A place in the atlas, pinned to one zombie. Everything but ready, miss and light is written and read by the game thread. */
final class Slot {
    final Page page; final int ix, px, py;           // px,py - the tile's lower left corner in the texture
    IsoZombie zombie; ZState z;
    volatile int gen;                                // the owner's number: an order for a previous owner must not declare the picture ready
    int dir;                                         // where it looks: for substituting a similar picture
    long at; float ang;                              // when the picture was ordered (ns) and the model's angle in it (radians)
    long litAt; int litGen; Object litBy;            // when, for which owner and which model the light was computed
    Slot lent; int lentGen;                          // whose picture is shown while its own is not (the render thread)
    int seen, drawn;                                 // the last frame the zombie was in frame / the picture was ordered
    float lr = 0, mr = 1, mg = 1, mb = 1;            // the picture's point light; the factors towards the current light. Written and read by the render thread with the picture itself
    Slot next; int nextGen;                          // the place for a picture of another size: while it is not ready, this one shows
    volatile boolean miss;                           // the order was skipped, the picture stayed the old one
    float w = 0.65f, fm = 1.4f, bm = 1.125f;         // the shadow
    volatile boolean bad;                            // the model failed to draw into the picture
    volatile boolean ready;                          // the picture is drawn (the render thread writes it)

    Slot(Page p, int i) { page = p; ix = i; px = (i % p.cols) * p.tw; py = (i / p.cols) * p.th; }
}
