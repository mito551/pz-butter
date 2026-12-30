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
      copyOrder();
    }
    System.out.println("FloorBcTest ok");
  }

  private static final java.util.List<String> CALLS = new java.util.ArrayList<>();

  /** Stands in for every graphics call: writes it down, answers 1. */
  static Object call(String name, Object[] a) { CALLS.add(name + java.util.Arrays.toString(a)); return 1; }

  /** As Viewpoint calls it: from the page just drawn (7) into the array (9), number 35 = its fourth layer. */
  private static void copyOrder() throws Exception {
    var l = java.lang.invoke.MethodHandles.lookup();
    var call = l.findStatic(VpFloorBcTest.class, "call", java.lang.invoke.MethodType.methodType(Object.class, String.class, Object[].class));
    for (var f : VpFloorBc.class.getDeclaredFields()) if (f.getType() == java.lang.invoke.MethodHandle.class) {
      f.setAccessible(true);
      var t = ((java.lang.invoke.MethodHandle) f.get(null)).type();
      f.set(null, java.lang.invoke.MethodHandles.insertArguments(call, 0, f.getName()).asCollector(Object[].class, t.parameterCount()).asType(t));
    }
    var make = Class.forName("viewpoint.render.FloorSlices").getDeclaredConstructor(int.class, int.class, int.class, boolean.class);
    make.setAccessible(true);
    GlShadow.driver = new GlShadow.Driver() {   // no graphics card here
      public int integer(int pname) { return 1; }
      public void viewport(int[] out4) {}
      public void activeTexture(int unitEnum) {}
    };
    VpFloorBc.gate.on = true;
    VpT.check(VpPatches.FloorCopy.enter(7, 9, make.newInstance(64, 2, 4, false), 35), "handled: " + CALLS);
    VpT.check(CALLS.stream().filter(c -> c.startsWith("glBindImageTexture[2, 7,")).count() == 2, "both levels are read from the page: " + CALLS);
    VpT.check(CALLS.stream().anyMatch(c -> c.equals("glBindTexture[" + 0x8C1A + ", 9]")), "and go into the array: " + CALLS);
    VpT.check(CALLS.stream().filter(c -> c.startsWith("compressedTexSubImage3D[" + 0x8C1A) && c.contains(", 0, 0, 3, ")).count() == 2, "layer 3: " + CALLS);
  }
}
