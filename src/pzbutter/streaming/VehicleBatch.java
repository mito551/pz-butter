package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.logger.ExceptionLogger;

/**
 * vehicleSaveBatch (audit B-08, the batching part): stock commits after every single vehicle it writes. Here the commit waits
 * until the streamer thread has emptied its queue (or an unloading chunk's vehicles are written, or the database closes), so
 * one pass is one transaction. A statement that fails leaves nothing behind in SQLite, so stock's rollback of that one
 * vehicle becomes a commit of the ones before it. Trade-off: a crash in the middle of a pass loses that pass.
 */
@On(Threads.Kind.ANY)
public final class VehicleBatch {
    private VehicleBatch() {}

    static final String CLS = "zombie/vehicles/VehiclesDB2$SQLStore";
    private static final Set<String> METHODS = Set.of("addToDB", "updateDB", "removeVehicle", "rollback", "Reset");
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("vehicleSaveBatch");
    private static Connection pending;

    /** In place of the per-vehicle commit. */
    public static synchronized void commit(Connection c) throws SQLException {
        if (pending != null && pending != c) flush();
        pending = c;
        WORK.increment();
    }

    /** In place of stock's rollback after a failed write: what earlier vehicles wrote is kept. */
    public static synchronized void rollback(Connection c) throws SQLException {
        if (pending != c) { c.rollback(); return; }
        pending = null;
        try { c.commit(); } catch (SQLException e) { c.rollback(); throw e; }
    }

    /** In place of close(). */
    public static synchronized void close(Connection c) throws SQLException {
        if (pending == c) flush();
        c.close();
    }

    public static synchronized void flush() {
        Connection c = pending;
        if (c == null) return;
        pending = null;
        try { c.commit(); } catch (SQLException e) {
            ExceptionLogger.logException(e);
            try { c.rollback(); } catch (SQLException e2) { ExceptionLogger.logException(e2); }
        }
    }

    @Patch(className = "zombie.vehicles.VehiclesDB2$WorldStreamerThread", methodName = "update", strictMatch = true)
    @Uses({"vehicleSaveBatch"})
    public static class Pass {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { flush(); }
    }

    @Patch(className = "zombie.vehicles.VehiclesDB2$WorldStreamerThread", methodName = "unloadChunk", strictMatch = true)
    @Uses({"vehicleSaveBatch"})
    public static class Unload {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { flush(); }
    }

    private static boolean isJdbc(CodeElement e, String name) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEINTERFACE
            && i.owner().asInternalName().equals("java/sql/Connection") && i.name().equalsString(name) && i.type().equalsString("()V");
    }

    /** Null unless SQLStore has the calls described above (changed game, or already rewritten). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return null;
        int commits = 0, rollbacks = 0, closes = 0;
        for (var mm : m.methods()) {
            if (mm.code().isEmpty() || !METHODS.contains(mm.methodName().stringValue())) continue;
            for (var e : mm.code().get().elementList()) {
                if (isJdbc(e, "commit")) commits++;
                if (isJdbc(e, "rollback")) rollbacks++;
                if (isJdbc(e, "close")) closes++;
            }
        }
        if (commits != 3 || rollbacks != 1 || closes != 1) return null;
        ClassDesc me = ClassDesc.of("pzbutter.VehicleBatch");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("java.sql.Connection"));
        return Rewrites.apply(m, loader, mm -> METHODS.contains(mm.methodName().stringValue()), (cb, e) -> {
            if (isJdbc(e, "commit")) cb.invokestatic(me, "commit", t);
            else if (isJdbc(e, "rollback")) cb.invokestatic(me, "rollback", t);
            else if (isJdbc(e, "close")) cb.invokestatic(me, "close", t);
            else cb.with(e);
        });
    }
}
