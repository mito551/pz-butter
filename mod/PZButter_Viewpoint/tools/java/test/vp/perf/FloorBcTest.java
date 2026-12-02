package vp.perf;

/** FloorBc pure rules; the jar-gated part only checks that bind() resolves against the installed jar. */
public class FloorBcTest {
  public static void main(String[] args) throws Exception {
    T.check(!FloorBc.eligible(60, 64, false, 1) && !FloorBc.eligible(66, 64, false, 1) && FloorBc.eligible(64, 64, false, 1), "< 64 or not a multiple of 4: stock");
    T.check(!FloorBc.eligible(64, 64, true, 1) && FloorBc.eligible(64, 64, true, 2), "surface arrays only in BC7");
    T.check(FloorBc.sliceBytes(64, 64, 1, false) == 4096 && FloorBc.sliceBytes(64, 64, 1, true) == 8192, "compressed size, x2 for surface arrays");
    boolean jar = true;
    try {
      Class.forName("viewpoint.render.FloorSlices");
    } catch (ClassNotFoundException e) {
      jar = false;
    }
    if (jar) {
      FloorBc.bind();
    }
    System.out.println("FloorBcTest ok");
  }
}
