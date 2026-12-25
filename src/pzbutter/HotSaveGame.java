package pzbutter;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import zombie.iso.SaveBufferMap;

/** The game side of {@link HotSaveStages}: stock's six calls, and ChunkSaveWorker's private buffer and disk writer. */
@On(Threads.Kind.ANY)
final class HotSaveGame {
    private HotSaveGame() {}

    private static final SaveBufferMap BUFFER;
    private static final Method WRITE;

    static {
        try {
            Class<?> worker = Class.forName("zombie.iso.ChunkSaveWorker");
            Field f = worker.getDeclaredField("saveBufferMap");
            f.setAccessible(true);
            BUFFER = (SaveBufferMap) f.get(null);
            WRITE = worker.getDeclaredMethod("writeBufferToDisk", String.class, zombie.util.ByteBufferPooledObject.class);
            WRITE.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static final Runnable[] STAGES = {
        () -> zombie.iso.IsoWorld.instance.metaGrid.saveToBufferMap(BUFFER),
        () -> zombie.characters.animals.AnimalPopulationManager.getInstance().saveToBufferMap(BUFFER),
        () -> zombie.GameTime.instance.saveToBufferMap(BUFFER),
        () -> zombie.inventory.types.MapItem.SaveWorldMapToBufferMap(BUFFER),
        () -> zombie.worldMap.WorldMapVisited.getInstance().saveToBufferMap(BUFFER),
        () -> zombie.entity.GameEntityManager.saveToBufferMap(BUFFER),
    };

    /** Writes what the finished stages buffered, via bulk channel write (or stock fallback), and empties the buffer. */
    static void flush() {
        try {
            if (zombie.core.Core.getInstance().isNoSave()) return;
            BUFFER.save((name, data) -> ChunkSave.write(name, data.slice()));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally {
            BUFFER.clear();
        }
    }
}
