package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.concurrent.atomic.LongAdder;

/**
 * playerDbBatch (audit N-06, commit half): ServerPlayerDB.process commits, and so syncs the disk, once per queued player on the
 * server's main thread. With the key on the players of one process() call share one commit. Each player has a savepoint, so a failed
 * save rolls back only that player, as the game's own per-player rollback does. A crash during the call loses the whole call's saves
 * where stock would have kept the earlier ones. Calls outside process() commit as stock.
 */
@On(Threads.Kind.ANY)
public final class PlayerDbBatch {
    private PlayerDbBatch() {}

    static final String CLS = "zombie/savefile/ServerPlayerDB";
    private static final String SAVE = "serverUpdateNetworkCharacterInt";
    private static final LongAdder WORK = Work.counter("playerDbBatch");

    private static final class Batch {
        Savepoint player;
    }

    private static final ThreadLocal<Batch> BATCH = new ThreadLocal<>();

    /** process() entry. Public (all of these): the rewritten class calls them. */
    public static void begin() { BATCH.set(new Batch()); }

    /** A player's save starts. */
    public static void mark(Connection conn) throws SQLException {
        Batch b = BATCH.get();
        if (b != null && conn != null) b.player = conn.setSavepoint();
    }

    /** Stands for {@code conn.commit()} inside the player's save. */
    public static void commit(Connection conn) throws SQLException {
        Batch b = BATCH.get();
        if (b == null || b.player == null) { conn.commit(); return; }
        conn.releaseSavepoint(b.player);
        b.player = null;
        WORK.increment();
    }

    /** Stands for {@code PlayerDBHelper.rollback(conn)} inside the player's save: only this player inside a batch. */
    public static void rollback(Connection conn) {
        if (conn == null) return;
        Batch b = BATCH.get();
        try {
            if (b == null || b.player == null) { conn.rollback(); return; }
            conn.rollback(b.player);
            conn.releaseSavepoint(b.player);
            b.player = null;
        } catch (SQLException e) { Log.say("playerDbBatch: rollback failed: " + e); }
    }

    /** process() returns: the one commit. */
    public static void end(Connection conn) {
        if (BATCH.get() == null) return;
        BATCH.remove();
        if (conn == null) return;
        try { conn.commit(); }
        catch (SQLException e) {
            Log.say("playerDbBatch: commit failed: " + e);
            try { conn.rollback(); } catch (SQLException again) { Log.say("playerDbBatch: rollback failed: " + again); }
        }
    }

    private static boolean isCommit(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/sql/Connection") && i.name().equalsString("commit");
    }

    private static boolean isRollback(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("zombie/savefile/PlayerDBHelper") && i.name().equalsString("rollback");
    }

    /** Null unless process() exists and the player save holds its commits and rollback, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return null;
        int process = 0, commits = 0, rollbacks = 0;
        for (var mm : m.methods()) {
            if (mm.code().isEmpty()) continue;
            boolean save = mm.methodName().equalsString(SAVE);
            if (mm.methodName().equalsString("process")) process++;
            for (var e : mm.code().get().elementList()) {
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/PlayerDbBatch")) return null;
                if (save && isCommit(e)) commits++;
                if (save && isRollback(e)) rollbacks++;
            }
        }
        if (process != 1 || commits < 1 || rollbacks < 1) return null;
        ClassDesc me = ClassDesc.of("pzbutter.PlayerDbBatch"), conn = ClassDesc.of("java.sql.Connection"), owner = ClassDesc.ofInternalName(CLS);
        MethodTypeDesc taking = MethodTypeDesc.of(ConstantDescs.CD_void, conn), none = MethodTypeDesc.of(ConstantDescs.CD_void);
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString(SAVE), new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.aload(0).getfield(owner, "conn", conn).invokestatic(me, "mark", taking); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (isCommit(e)) cb.invokestatic(me, "commit", taking);
                else if (isRollback(e)) cb.invokestatic(me, "rollback", taking);
                else cb.with(e);
            }
        });
        if (out == null) return null;
        return Rewrites.apply(Rewrites.parseAs(out, CLS), loader, x -> x.methodName().equalsString("process"), new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.invokestatic(me, "begin", none); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof ReturnInstruction) cb.aload(0).getfield(owner, "conn", conn).invokestatic(me, "end", taking);
                cb.with(e);
            }
        });
    }
}
