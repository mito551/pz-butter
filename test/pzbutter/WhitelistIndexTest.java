package pzbutter;

/** whitelistIndex: probe (SQLite uses the index for the game's LOWER(username) query) and guard off. */
public final class WhitelistIndexTest {
    static void run() throws Exception {
        boolean was = WhitelistIndex.guard.on;
        WhitelistIndex.guard.on = false;
        int f = WhitelistIndex.guard.failures();
        try { WhitelistIndex.opened(null); } finally { WhitelistIndex.guard.on = was; }
        assert WhitelistIndex.guard.failures() == f : "guard off: the hook does not run";
        try (var conn = java.sql.DriverManager.getConnection("jdbc:sqlite::memory:"); var st = conn.createStatement()) {
            st.executeUpdate("CREATE TABLE whitelist (id INTEGER PRIMARY KEY, world TEXT, username TEXT)");
            st.executeUpdate("CREATE UNIQUE INDEX username ON whitelist(username)");
            WhitelistIndex.create(conn);
            WhitelistIndex.create(conn);
            var rs = st.executeQuery("EXPLAIN QUERY PLAN SELECT id FROM whitelist WHERE LOWER(username) = LOWER('a') AND world = 'w'");
            assert rs.next() && rs.getString("detail").contains("pzb_whitelist_lower_user") : "the query seeks the new index";
        }
        System.out.println("WhitelistIndexTest ok");
    }
}
