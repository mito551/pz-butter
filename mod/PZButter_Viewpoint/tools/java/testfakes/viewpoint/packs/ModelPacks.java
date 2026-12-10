package viewpoint.packs;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Test fake mirroring the shape PackCache touches: add/unregister, nested Pack, nested Located record. */
public final class ModelPacks {
    public static final List<Object> packs = new ArrayList<>();
    public static final List<String> unregistered = new ArrayList<>();

    private ModelPacks() {}

    static void add(Pack pack) { packs.add(pack); }

    public static void unregister(String name) { unregistered.add(name); }

    public static class Pack {
        public final String modId;
        public final String manifest;
        public final String id;
        public final String name;
        public final Map<String, Object> binds = new HashMap<>();
        public final Map<String, Object> models = new HashMap<>();
        public final List<Object> groups = new ArrayList<>();
        public final Path root;
        public boolean legacy;
        boolean on = true;

        public Pack(String modId, String manifest, String id, String name, Path root) {
            this.modId = modId; this.manifest = manifest; this.id = id; this.name = name; this.root = root;
        }
    }

    public record Located(File file, Path root) { }
}
