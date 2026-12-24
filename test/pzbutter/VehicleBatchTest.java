package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** vehicleSaveBatch: on a real database a failed write keeps the earlier ones, close commits, and SQLStore rewrites once. */
public final class VehicleBatchTest {
    public static void run() throws Exception {
        Path db = Files.createTempDirectory("vb").resolve("v.db");
        Class.forName("org.sqlite.JDBC");
        String url = "jdbc:sqlite:" + db;
        Connection c = DriverManager.getConnection(url);
        try (var s = c.createStatement()) { s.execute("CREATE TABLE v(id INTEGER PRIMARY KEY)"); }
        c.setAutoCommit(false);
        insert(c, 1);
        VehicleBatch.commit(c);
        assert count(url) == 0 : "not committed yet";
        try { insert(c, 1); throw new AssertionError("duplicate accepted"); } catch (SQLException expected) { VehicleBatch.rollback(c); }
        assert count(url) == 1 : "the vehicle before the failed one is kept";
        insert(c, 2);
        VehicleBatch.commit(c);
        VehicleBatch.flush();
        assert count(url) == 2;
        insert(c, 3);
        VehicleBatch.commit(c);
        VehicleBatch.close(c);
        assert count(url) == 3 && c.isClosed();

        byte[] bytes;
        try (var st = ClassLoader.getSystemResourceAsStream(VehicleBatch.CLS + ".class")) { bytes = st.readAllBytes(); }
        byte[] out = VehicleBatch.rewrite(bytes, ClassLoader.getSystemClassLoader());
        assert out != null;
        assert java.lang.classfile.ClassFile.of().verify(out).isEmpty();
        assert VehicleBatch.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("VehicleBatchTest ok");
    }

    private static void insert(Connection c, int id) throws SQLException {
        try (var p = c.prepareStatement("INSERT INTO v(id) VALUES(?)")) { p.setInt(1, id); p.executeUpdate(); }
    }

    private static int count(String url) throws SQLException {
        try (var other = DriverManager.getConnection(url); var s = other.createStatement(); var r = s.executeQuery("SELECT COUNT(*) FROM v")) {
            r.next();
            return r.getInt(1);
        }
    }
}
