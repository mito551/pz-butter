package pzbutter;

import se.krka.kahlua.vm.Prototype;

/** File names on a prototype, on every version of the game: Prototype.origin since 42.23, two fields before. */
final class Protos {
    private Protos() {}

    static void name(Prototype p, String file, String full, String mod) {
        try {
            if (GameCompat.HAS_ORIGIN) {
                Object o = Class.forName("se.krka.kahlua.vm.ChunkOrigin").getConstructor(String.class, String.class, String.class).newInstance(file, full, mod);
                Prototype.class.getField("origin").set(p, o);
            } else {
                Prototype.class.getField("file").set(p, file);
                Prototype.class.getField("filename").set(p, full);
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
