package pzbutter;

/** VpFloorBc pure rules; the jar-gated part only checks that bind() resolves against the installed jar. */
final class VpFloorBcTest {
  public static void main(String[] args) throws Exception {
    VpT.check(!VpFloorBc.eligible(60, 64, false, 1) && !VpFloorBc.eligible(66, 64, false, 1) && VpFloorBc.eligible(64, 64, false, 1), "< 64 or not a multiple of 4: stock");
    VpT.check(!VpFloorBc.eligible(64, 64, true, 1) && VpFloorBc.eligible(64, 64, true, 2), "surface arrays only in BC7");
    VpT.check(VpFloorBc.sliceBytes(64, 64, 1, false) == 4096 && VpFloorBc.sliceBytes(64, 64, 1, true) == 8192, "compressed size, x2 for surface arrays");
    boolean jar = true;
    try {
      Class.forName("viewpoint.render.FloorSlices");
    } catch (ClassNotFoundException e) {
      jar = false;
    }
    if (jar) {
      VpFloorBc.bind();
    }
    System.out.println("FloorBcTest ok");
  }
}
