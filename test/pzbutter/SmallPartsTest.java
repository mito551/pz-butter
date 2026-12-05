package pzbutter;

/** Lugli-gap small parts: luaStringPool, queryCache, tileGeoPrefetch (the cheap units). */
final class SmallPartsTest {
    static void run() {
        StringPool.resetForTest();
        QueryCache.resetForTest();
        TileGeo.resetForTest();
        stringPoolSkip();
        stringPoolFresh();
        queryCacheFirstRunsThenServes();
        queryCacheDisplayModeDefers();
        tileGeoNoWorkerIsStock();
        StringPool.resetForTest();
        QueryCache.resetForTest();
        TileGeo.resetForTest();
    }

    static void stringPoolSkip() {
        StringPool.guard.on = true;
        assert StringPool.skip() : "guard on: pool off during load";
        StringPool.loadingFinished();
        assert !StringPool.skip() : "play: engine pool in play";
        StringPool.resetForTest();
        StringPool.guard.on = true;
        StringPool.broken = true;
        assert !StringPool.skip() : "broken: engine path resumes";
    }

    static void stringPoolFresh() {
        StringPool.resetForTest();
        assert StringPool.unpooled == 0 : "no pointers handed out yet";
        se.krka.kahlua.stdlib.StringLib.StringPointer p = StringPool.fresh(new Object());
        assert p != null : "a fresh pointer";
        assert StringPool.unpooled == 1 : "handed out one";
    }

    static void queryCacheFirstRunsThenServes() {
        QueryCache.guard.on = true;
        QueryCache.texCompression = -1;
        assert !QueryCache.texCompressionSkip() : "first call runs the stock body";
        assert QueryCache.texCompressionAnswer(true) : "first answer is the stock one";
        assert QueryCache.texCompression == 1 : "answer kept";
        assert QueryCache.texCompressionSkip() : "later calls skip";
        assert QueryCache.texCompressionAnswer(false) : "later calls are served the kept answer";
        assert QueryCache.served == 1 : "one answer served from the cache";
        QueryCache.texCompressionAnswer(false);
        assert QueryCache.served == 2 : "and again";
    }

    static void queryCacheDisplayModeDefers() {
        QueryCache.guard.on = true;
        // no LWJGL display in the test JVM: anything unexpected defers to the engine
        assert !QueryCache.displayModeSame(1920, 1080, false) : "no live display: let the engine do it";
    }

    static void tileGeoNoWorkerIsStock() {
        TileGeo.guard.on = true;
        assert !TileGeo.join() : "no worker: the engine parses";
        TileGeo.verify();   // no worker: no-op, must not throw
        TileGeo.worker = new Thread(() -> { });
        assert TileGeo.join() : "worker present and not failed: the parse is served";
        assert !TileGeo.join() : "consumed: the engine path does not join twice";
        TileGeo.resetForTest();
        TileGeo.guard.on = false;
        assert !TileGeo.join() : "guard off: the engine parses";
    }
}
