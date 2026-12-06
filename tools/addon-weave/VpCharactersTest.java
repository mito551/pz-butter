package pzbutter;

import java.lang.reflect.Method;

/** poseThin and speedCull rules; with Viewpoint.jar on the path, every member they bind. */
final class VpCharactersTest {
    public static void main(String[] args) throws Exception {
        Class<?> c = Class.forName("pzbutter.VpCharacters");
        Method thin = of(c, "thin", float.class, long.class, int.class, boolean.class), factor = of(c, "cullFactor", float.class, int.class, float.class),
            culled = of(c, "culled", float.class, float.class);
        for (long f = 0; f < 16; f++) check(!(boolean) thin.invoke(null, 25.9f, f, 7, false), "near zombies pose every frame");
        check(count(thin, 30, 7, false) == 12, "one frame in four poses from 26 tiles");
        check(count(thin, 42, 7, false) == 14, "one in eight from 42");
        check((boolean) thin.invoke(null, 30f, 0L, 1, false) && !(boolean) thin.invoke(null, 30f, 0L, 4, false), "ids spread the posing frames");
        check((float) factor.invoke(null, 5.5f, 0, 1f) == 1f && Math.abs((float) factor.invoke(null, 22f, 0, 1f) - 0.58f) < 1e-4 && (float) factor.invoke(null, 99f, 0, 1f) == (float) factor.invoke(null, 22f, 0, 1f), "speed factor");
        check(count(thin, 21, 7, true) == 14 && count(thin, 21, 7, false) == 0, "throttled: from 20 tiles");
        check(count(thin, 17, 7, true) == 0, "never below 18 tiles");
        check(count(thin, 30, 7, true) == 14, "one in 6 throttled: (f + 7) % 6 == 0 at f = 5, 11");
        check(count(thin, 37, 7, true) == 15, "one in 12 from 36 tiles throttled: f = 5");
        check((float) factor.invoke(null, 5f, 1, 1f) == 0.82f && (float) factor.invoke(null, 5f, 2, 1f) == 0.68f, "throttle 1 / 2 at rest");
        check(Math.abs((float) factor.invoke(null, 5f, 0, 0f) - 0.72f) < 1e-6, "full render-CPU pressure: 0.72");
        check(Math.abs((float) factor.invoke(null, 22f, 0, 1f) - 0.58f) < 1e-4, "no throttle, no pressure: the old speed factor");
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

    private static int count(Method thin, float d, int id, boolean throttled) throws Exception {
        int n = 0;
        for (long f = 0; f < 16; f++) if ((boolean) thin.invoke(null, d, f, id, throttled)) n++;
        return n;
    }

    private static Method of(Class<?> c, String name, Class<?>... p) throws Exception {
        Method m = c.getDeclaredMethod(name, p);
        m.setAccessible(true);
        return m;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
