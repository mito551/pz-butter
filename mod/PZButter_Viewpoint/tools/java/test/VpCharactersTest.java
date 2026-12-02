import java.lang.reflect.Method;

/** poseThin and speedCull rules; with Viewpoint.jar on the path, every member they bind. */
public class VpCharactersTest {
    public static void main(String[] args) throws Exception {
        Class<?> c = Class.forName("vp.perf.VpCharacters");
        Method thin = of(c, "thin", float.class, long.class, int.class), factor = of(c, "cullFactor", float.class),
            culled = of(c, "culled", float.class, float.class);
        for (long f = 0; f < 16; f++) check(!(boolean) thin.invoke(null, 25.9f, f, 7), "near zombies pose every frame");
        check(count(thin, 30, 7) == 12, "one frame in four poses from 26 tiles");
        check(count(thin, 42, 7) == 14, "one in eight from 42");
        check((boolean) thin.invoke(null, 30f, 0L, 1) && !(boolean) thin.invoke(null, 30f, 0L, 4), "ids spread the posing frames");
        check((float) factor.invoke(null, 5.5f) == 1f && Math.abs((float) factor.invoke(null, 22f) - 0.58f) < 1e-4 && (float) factor.invoke(null, 99f) == (float) factor.invoke(null, 22f), "speed factor");
        check((float) culled.invoke(null, 100f, 0.58f) == 58f && (float) culled.invoke(null, 80f, 0.58f) == 55f, "floor of 55");
        check((float) culled.invoke(null, 40f, 0.58f) == 40f && (float) culled.invoke(null, 0f, 0.58f) == 0f, "never above Viewpoint's own, off stays off");
        Class<?> pose;
        try { pose = Class.forName("viewpoint.models.ModelCapture$Pose", false, VpCharactersTest.class.getClassLoader()); }
        catch (ClassNotFoundException e) { System.out.println("VpCharactersTest ok (no Viewpoint.jar: members not checked)"); return; }
        of(c, "bind", Class.class).invoke(null, pose);
        Class<?> cull = Class.forName("viewpoint.models.ModelCull", false, VpCharactersTest.class.getClassLoader());
        check(cull.getDeclaredField("range").getType() == float.class, "ModelCull.range");
        Class<?> rate = Class.forName("viewpoint.models.CharacterRate", false, VpCharactersTest.class.getClassLoader());
        int found = 0;
        for (Method m : rate.getDeclaredMethods())
            if (m.getName().equals("begin") && m.getParameterCount() == 1
                || m.getName().equals("pose") && m.getParameterCount() == 4 && m.getParameterTypes()[2] == float.class && m.getParameterTypes()[3] == boolean.class) found++;
        check(found == 2, "CharacterRate.begin(long) and pose(.., float, boolean)");
        System.out.println("VpCharactersTest ok");
    }

    private static int count(Method thin, float d, int id) throws Exception {
        int n = 0;
        for (long f = 0; f < 16; f++) if ((boolean) thin.invoke(null, d, f, id)) n++;
        return n;
    }

    private static Method of(Class<?> c, String name, Class<?>... p) throws Exception {
        Method m = c.getDeclaredMethod(name, p);
        m.setAccessible(true);
        return m;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
