/** Interface stub. */
public class Impl {
    /**
     * True when the box of the edge (px,py)-(qx,qy), grown by one tile, cannot touch the box of the segment (x0,y0)-(x1,y1):
     * max(x0,x1)+1 < min(px,qx) || min(x0,x1)-1 > max(px,qx) || the same on y. Float arithmetic as written. NaN inputs may answer anything.
     */
    static boolean edgeOutside(float x0, float y0, float x1, float y1, float px, float py, float qx, float qy) {
        throw new UnsupportedOperationException("not implemented");
    }
}
