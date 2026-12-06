package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.List;

/** XEG's own lookup and accessors on the installed Viewpoint, with the advice woven by the real ZombieBuddy. */
final class XegWeaveTest {
    public static void main(String[] args) throws Throwable {
        if (!List.of(args).contains("--unpatched")) weave();
        Class<?> look = Class.forName("xeg.camera.XEGLook");
        assert (boolean) look.getMethod("available").invoke(null) : "XEG finds every Viewpoint member it reads";

        Object rows = get(Class.forName("viewpoint.interact.LootMenu"), "rows", null);
        @SuppressWarnings("unchecked") List<Object> list = (List<Object>) get(rows.getClass(), "rows", rows);
        Class<?> rowClass = Class.forName("viewpoint.interact.LootRows$Row");
        Constructor<?> make = rowClass.getDeclaredConstructor();
        make.setAccessible(true);
        Object row = make.newInstance();
        set(rowClass, "weight", row, 1.5f);
        set(rowClass, "action", row, -1);
        list.add(row);
        assert "1.50".equals(call(look, "weight", 0)) : call(look, "weight", 0);
        assert (int) call(look, "left", 0) == 0 : "no items, none left";
        assert (float) call(look, "progress", 0) == 0f;
        assert !(boolean) look.getMethod("locked").invoke(null) : "an unlocked container";
        set(rowClass, "locked", row, true);
        assert (boolean) look.getMethod("locked").invoke(null) : "Viewpoint marks the row of a locked container";
        System.out.println("XegWeaveTest ok");
    }

    static Object call(Class<?> look, String name, int i) throws Exception {
        return look.getMethod(name, int.class).invoke(null, i);
    }

    static Object get(Class<?> c, String name, Object on) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(on);
    }

    static void set(Class<?> c, String name, Object on, Object v) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.set(on, v);
    }

    static void weave() throws Throwable {
        Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        Class.forName("xeg.camera.XEGLook", false, XegWeaveTest.class.getClassLoader());
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", XegWeaveTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
        assert !log.contains("ERROR") && !log.contains("Exception") && log.contains("Transformed: xeg.camera.XEGLook") : log;
    }
}
