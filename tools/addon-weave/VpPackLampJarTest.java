package pzbutter;


/** The edit against the installed Viewpoint's own loader (include expansion plus its vp_ prefixing). Needs Viewpoint.jar on the class path. */
final class VpPackLampJarTest {
    public static void main(String[] args) throws Exception {
        Class<?> c = Class.forName("viewpoint.render.IrisLibrary");
        var u = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        u.setAccessible(true);
        Object lib = ((sun.misc.Unsafe) u.get(null)).allocateInstance(c);   // its constructor needs a live shader pack
        var macros = c.getDeclaredField("macros");
        macros.setAccessible(true);
        macros.set(lib, new java.util.HashMap<>());
        var load = c.getDeclaredMethod("load", String.class);
        load.setAccessible(true);
        String stock = (String) load.invoke(lib, "iris/mesh_fragment.glsl");
        VpPatches.PackLamp.gate.on = true;
        String edited = VpPatches.PackLamp.patch("iris/mesh_fragment.glsl", stock);
        assert !edited.equals(stock) : "the lamp line is not in the loaded piece";
        assert !edited.contains("min(vp_lampField(") && edited.contains("float vp_lampField(") : "only the call goes; the function stays";
        assert VpPatches.PackLamp.patch("iris/mesh_fragment.glsl", edited).equals(edited) : "idempotent";
        System.out.println("PackLampJarTest ok");
    }
}
