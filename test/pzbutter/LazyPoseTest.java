package pzbutter;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;

/** The stock AnimationTrack and the rewritten one (in its own class loader) must answer get(bone) alike. */
final class LazyPoseTest {
    private static final String NAME = "zombie.core.skinnedmodel.animation.AnimationTrack";

    static void run() throws Exception {
        boolean was = LazyPose.guard.on;
        byte[] stockBytes = FastTest.bytes(LazyPose.TRACK + ".class");
        ClassLoader app = ClassLoader.getSystemClassLoader();
        byte[] out = LazyPose.rewrite(stockBytes, app);
        try {
            check(out != null, "the installed game has the known shape");
            check(FastTransform.verifyError(out, app) == null, "rewritten class verifies: " + FastTransform.verifyError(out, app));
            check(LazyPose.rewrite(out, app) == null, "already rewritten: left alone");
            check(LazyPose.rewrite(FastTest.bytes("zombie/GameWindow.class"), app) == null, "another class");
            LazyPose.guard.on = true;
            sameAnswers(load(out));
        } finally {
            LazyPose.guard.on = was;
        }
    }

    /** AnimationTrack and its nested classes from one loader: the rewritten bytes for the outer class, the game's for the rest. */
    private static Class<?> load(byte[] rewritten) throws Exception {
        ClassLoader loader = new ClassLoader(LazyPoseTest.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.equals(NAME) && !name.startsWith(NAME + "$")) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) {
                        byte[] b = name.equals(NAME) ? rewritten : FastTest.bytes(name.replace('.', '/') + ".class");
                        c = defineClass(name, b, 0, b.length);
                    }
                    return c;
                }
            }
        };
        return loader.loadClass(NAME);
    }

    /** One track of either class, driven by reflection. */
    private static final class Track {
        final Object it;
        final Method update, get;
        final Field time, clip;

        Track(Class<?> c) throws Exception {
            Constructor<?> k = c.getDeclaredConstructor();
            k.setAccessible(true);
            it = k.newInstance();
            update = method(c, "updatePoseInternal");
            get = method(c, "get", int.class, Vector3f.class, Quaternion.class, Vector3f.class);
            time = c.getDeclaredField("currentTimeValue");
            time.setAccessible(true);
            clip = c.getDeclaredField("currentClip");
            clip.setAccessible(true);
        }

        private static Method method(Class<?> c, String n, Class<?>... args) throws Exception {
            Method m = c.getDeclaredMethod(n, args);
            m.setAccessible(true);
            return m;
        }

        void tick(float t) throws Exception {
            time.setFloat(it, t);
            update.invoke(it);
        }

        String pose(int bone) throws Exception {
            Vector3f p = new Vector3f(), s = new Vector3f();
            Quaternion r = new Quaternion();
            get.invoke(it, bone, p, r, s);
            return p.x + " " + p.y + " " + p.z + " " + r.x + " " + r.y + " " + r.z + " " + r.w + " " + s.x + " " + s.y + " " + s.z;
        }
    }

    private static zombie.core.skinnedmodel.animation.AnimationClip clip(Random r, int seed) {
        List<zombie.core.skinnedmodel.animation.Keyframe> frames = new ArrayList<>();
        for (int bone = 0; bone < 40; bone++) {   // bones 40..59 have no keyframes
            int n = 1 + r.nextInt(12);
            for (int i = 0; i < n; i++) {
                var f = new zombie.core.skinnedmodel.animation.Keyframe(new Vector3f(r.nextFloat(), r.nextFloat(), seed),
                    new Quaternion(r.nextFloat(), r.nextFloat(), r.nextFloat(), 1f), new Vector3f(1f, 1f, 1f));
                f.bone = bone;
                f.boneName = "b" + bone;
                f.time = 2f * i / n;
                frames.add(f);
            }
        }
        return new zombie.core.skinnedmodel.animation.AnimationClip(2f, frames, "clip" + seed, true);
    }

    private static void sameAnswers(Class<?> rewritten) throws Exception {
        Random r = new Random(34);
        var a = clip(r, 1);
        var b = clip(r, 2);
        Track stock = new Track(zombie.core.skinnedmodel.animation.AnimationTrack.class), lazy = new Track(rewritten);
        stock.clip.set(stock.it, a);
        lazy.clip.set(lazy.it, a);
        float t = 0f;
        for (int tick = 0; tick < 3000; tick++) {
            int what = r.nextInt(20);
            if (what == 0) t = r.nextFloat() * 2f;             // a seek, forwards or back
            else if (what == 1) t = Math.max(0f, t - 0.3f);    // reverse
            else t = (t + r.nextFloat() * 0.1f) % 2f;          // forward, looping
            stock.tick(t);
            lazy.tick(t);
            for (int reads = r.nextInt(4); reads > 0; reads--) {   // most bones are not read in most ticks
                int bone = r.nextInt(60);
                String want = stock.pose(bone), got = lazy.pose(bone);
                check(want.equals(got), "tick " + tick + " t " + t + " bone " + bone + ": stock " + want + ", lazy " + got);
                check(want.equals(lazy.pose(bone)), "a second read of the same tick");
            }
        }
        // switched off in a running game: the stock loop fills everything and no stale bit survives it
        LazyPose.guard.on = false;
        stock.tick(1.1f);
        lazy.tick(1.1f);
        LazyPose.guard.on = true;
        for (int bone = 0; bone < 60; bone++) check(stock.pose(bone).equals(lazy.pose(bone)), "after off, bone " + bone);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("LazyPoseTest: " + what);
    }
}
