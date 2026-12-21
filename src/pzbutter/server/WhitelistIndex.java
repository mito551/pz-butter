package pzbutter;

import java.sql.Connection;
import java.sql.Statement;
import me.zed_0xff.zombie_buddy.Patch;

/**
 * whitelistIndex (audit N-06, login half): the server looks players up with {@code WHERE LOWER(username) = LOWER(?) AND world = ?},
 * which the existing UNIQUE INDEX on username cannot serve, so every login scans the whitelist table. With the key on an index on
 * (LOWER(username), world) is created when the database is opened. It stays in the server's database file and is harmless there.
 */
@On(Threads.Kind.ANY)
public final class WhitelistIndex {
    private WhitelistIndex() {}

    public static final Guard guard = new Guard("whitelistIndex");
    static final String SQL = "CREATE INDEX IF NOT EXISTS pzb_whitelist_lower_user ON whitelist(LOWER(username), world)";

    @Guarded("guard")
    public static void init() { guard.arm(); }

    static void create(Connection conn) throws java.sql.SQLException {
        try (Statement st = conn.createStatement()) { st.executeUpdate(SQL); }
    }

    /** ServerWorldDatabase.create returned: add the index on its connection. */
    @Guarded(value = "guard", check = true)
    public static void opened(Object database) {
        Connection conn = (Connection) Game.peek(database.getClass(), "conn", database);
        if (conn == null) return;
        try {
            create(conn);
            if (!conn.getAutoCommit()) conn.commit();
            Log.say("whitelistIndex: index on LOWER(username) present");
        } catch (java.sql.SQLException e) { guard.fail(e); }
    }

    @Patch(className = "zombie.network.ServerWorldDatabase", methodName = "create", strictMatch = true)
    @Uses({"whitelistIndex"})
    public static class Create {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { WhitelistIndex.opened(self); }
    }
}
