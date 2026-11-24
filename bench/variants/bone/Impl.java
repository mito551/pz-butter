import java.util.HashMap;
/** One per animation player; used on one thread only. Same answers as: map != null && name != null && map.containsKey(name) ? map.get(name) : dflt. */
final class Impl {
    /** Remembers up to 8 (name -> index) answers per bone map; a different map instance forgets them. A name the map lacks returns dflt and is NOT remembered. */
    int index(HashMap<String, Integer> map, String name, int dflt) { throw new UnsupportedOperationException(); }
}
