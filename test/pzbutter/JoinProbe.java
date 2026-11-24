package pzbutter;

/** A stand-in for IsoChunk.doLoadGridsquare: two z / y / x walks over 8 x 8 squares with live locals of every kind between them. */
public class JoinProbe {
    public long total;
    public final StringBuilder log = new StringBuilder();

    public void doLoad() {
        int pre = 5;            // 1
        float fl = 1.5f;        // 2
        long lg = 123456789012L;// 3-4
        double db = 0.25;       // 5-6
        String s = "p";         // 7
        Object nothing = null;  // 8
        int z, y, x;            // 9, 10, 11
        log.append("first;");
        for (z = 0; z < 3; z++) {
            for (y = 0; y < 8; y++) {
                for (x = 0; x < 8; x++) {
                    total += (long) (z * 100 + y * 10 + x) + pre + (long) fl + lg % 7 + (long) db;
                    fl += 0.5f; lg += x; db += 0.125; s = s.length() < 6 ? s + x : "p";
                    if (x == 3 && y == 2) log.append("event").append(z).append(s).append(';');
                }
            }
        }
        log.append("middle").append(pre).append(fl).append(lg).append(db).append(s).append(nothing).append(';');
        for (z = 0; z < 2; z++) {
            for (y = 0; y < 8; y++) {
                for (x = 0; x < 8; x++) {
                    total ^= (long) (x + y * 8 + z * 64) * 31 + pre;
                    fl -= 0.25f; db *= 1.0001;
                }
            }
        }
        log.append("end").append(total).append(fl).append(db).append(';');
    }
}
