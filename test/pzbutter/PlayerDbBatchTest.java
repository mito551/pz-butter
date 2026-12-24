package pzbutter;

import java.lang.classfile.ClassFile;
import java.sql.Connection;

/** playerDbBatch: oracle on a real SQLite file (one failed player leaves the others, one commit at the end) and probe (the class rewrites, verifies, once). */
public final class PlayerDbBatchTest {
    public static void run() throws Exception {
        var file = java.io.File.createTempFile("pzb-batch", ".db");
        file.deleteOnExit();
        String url = "jdbc:sqlite:" + file.getAbsolutePath();
        try (Connection c = java.sql.DriverManager.getConnection(url); Connection other = java.sql.DriverManager.getConnection(url)) {
            try (var st = c.createStatement()) { st.executeUpdate("CREATE TABLE p (n INTEGER)"); }
            c.setAutoCommit(false);
            PlayerDbBatch.begin();
            for (int n = 1; n <= 3; n++) {
                PlayerDbBatch.mark(c);
                try (var st = c.createStatement()) { st.executeUpdate("INSERT INTO p VALUES (" + n + ")"); }
                if (n == 2) PlayerDbBatch.rollback(c); else PlayerDbBatch.commit(c);
            }
            assert count(other) == 0 : "nothing committed before the end of the batch";
            PlayerDbBatch.end(c);
            assert count(other) == 2 : "players 1 and 3 committed, 2 rolled back";
            try (var st = c.createStatement()) { st.executeUpdate("INSERT INTO p VALUES (4)"); }
            PlayerDbBatch.mark(c);
            PlayerDbBatch.commit(c);
            assert count(other) == 3 : "outside a batch: stock commit";
        }
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(PlayerDbBatch.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = PlayerDbBatch.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert PlayerDbBatch.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("PlayerDbBatchTest ok");
    }

    private static int count(Connection c) throws java.sql.SQLException {
        try (var st = c.createStatement(); var rs = st.executeQuery("SELECT COUNT(*) FROM p")) { rs.next(); return rs.getInt(1); }
    }
}
