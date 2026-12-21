package pzbutter;

/** mapVisitedPartial: oracle (pending rows are the union, clamped; a new texture or size takes the full path) and guard off. */
public final class MapVisitedUploadTest {
    static void run() {
        var r = new MapVisitedUpload.Rows();
        Object tex = new Object(), other = new Object();
        r.add(1, 100);
        assert r.take(tex, 50, 102) == null : "first upload allocates the texture";
        r.add(10, 12);
        r.add(40, 41);
        int[] s = r.take(tex, 50, 102);
        assert s[0] == 10 && s[1] == 32 : "union of the pending rows";
        assert r.take(tex, 50, 102) == null : "nothing recorded: game path";
        r.add(-5, 500);
        s = r.take(tex, 50, 102);
        assert s[0] == 0 && s[1] == 102 : "clamped to the texture";
        r.add(3, 3);
        assert r.take(other, 50, 102) == null : "new texture";
        r.add(3, 3);
        assert r.take(other, 60, 102) == null : "new size";
        boolean was = MapVisitedUpload.guard.on;
        MapVisitedUpload.guard.on = false;
        try { assert !MapVisitedUpload.upload(null) : "guard off: stock"; } finally { MapVisitedUpload.guard.on = was; }
        System.out.println("MapVisitedUploadTest ok");
    }
}
