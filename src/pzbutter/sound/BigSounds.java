package pzbutter;

import java.util.HashMap;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * soundStreamMb: a sound file that a mod ships (not one from the game's banks) is read and unpacked in full the first time it plays, and stays in
 * memory until the game ends. Files of this size and more are played from disk instead. The sound library can play one stream only once at a
 * time, so each play takes the next of up to four streams of the file; a fifth play at the same moment restarts the first.
 */
@On(Threads.Kind.ANY)
public final class BigSounds {
    private BigSounds() {}

    public static final Guard guard = new Guard("soundStreamMb");
    static final int STREAMS = 4;
    static final long MODE_3D = 16, MODE_LOOP = 2, MODE_STREAM = 128;
    private static long minBytes;

    static void init() {
        int mb = Settings.num("soundStreamMb");
        minBytes = (long) mb << 20;
        guard.on = Settings.enabled && mb > 0;
    }

    /** Opens a file with a mode, 0 when it cannot. Replaced in tests. */
    interface Opener { long open(String file, long mode); }
    static Opener opener = fmod.javafmod::FMOD_System_CreateSound;

    private static final class Streams { final long[] handles = new long[STREAMS]; int next; }
    private static final Streams SMALL = new Streams();
    private static final HashMap<String, Streams> files = new HashMap<>();

    /** The stream for this play, 0 when the game shall load the file as always (a small one, or one that does not open as a stream). */
    static synchronized long stream(String path, boolean looped, long min) {
        String key = looped ? path + "|loop" : path;
        Streams s = files.get(key);
        if (s == null) files.put(key, s = new java.io.File(path).length() >= min ? new Streams() : SMALL);
        if (s == SMALL) return 0;
        int i = s.next;
        if (s.handles[i] == 0) {
            s.handles[i] = opener.open(path, MODE_3D | MODE_STREAM | (looped ? MODE_LOOP : 0));
            if (s.handles[i] == 0) { files.put(key, SMALL); return 0; }
            if (i == 0) Log.say("soundStreamMb: " + new java.io.File(path).getName() + " plays from disk");
        }
        s.next = (i + 1) % STREAMS;
        return s.handles[i];
    }

    @Guarded(value = "guard", orElse = "0", check = true)
    public static long open(String file, boolean looped) {
        String path = file == null ? null : zombie.ZomboidFileSystem.instance.getAbsolutePath(file);
        return path == null ? 0 : stream(path, looped, minBytes);
    }

    /** For tests: forget every file. */
    static synchronized void forget() { files.clear(); }

    /** Both overloads: with and without the loop flag. */
    @Patch(className = "fmod.fmod.FMODManager", methodName = "loadSound")
    @Uses({"soundStreamMb"})
    public static class LoadSound {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.AllArguments Object[] args, @Patch.Local("h") long h) {
            h = open((String) args[0], args.length > 1 && (Boolean) args[1]);
            return h != 0;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) long ret, @Patch.Local("h") long h) { if (h != 0) ret = h; }
    }
}
