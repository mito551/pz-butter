package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.ConstantInstruction;

/**
 * sqliteWal (audit B-08, the tradeoff half): the vehicle and player databases open with PRAGMA JOURNAL_MODE=TRUNCATE, which
 * truncates a journal file and syncs on every commit (the vehicle store commits once per vehicle). With WAL a commit appends to
 * a log and syncs once. synchronous stays FULL, so a committed vehicle survives a crash; the cost is two extra files
 * (vehicles.db-wal and -shm) beside the database while the world is open, which a backup tool that copies only the .db file
 * would miss. The pragma text is swapped; nothing else changes.
 */
public final class SqliteWal {
    private SqliteWal() {}

    static final String[] CLASSES = {"zombie/vehicles/VehiclesDB2$SQLStore", "zombie/savefile/PlayerDBHelper"};
    static final String STOCK = "PRAGMA JOURNAL_MODE=TRUNCATE;", WAL = "PRAGMA JOURNAL_MODE=WAL;";

    private static boolean isStock(CodeElement e) { return e instanceof ConstantInstruction.LoadConstantInstruction c && STOCK.equals(c.constantValue()); }

    /** Null unless the class has exactly one pragma text to swap. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null || Rewrites.count(m, SqliteWal::isStock) != 1) return pzbutter.Miss.because("SqliteWal.rewrite: m == null || Rewrites.count(m, SqliteWal::isStock) != 1");
        return Rewrites.apply(m, loader, null, (cb, e) -> { if (isStock(e)) cb.ldc(WAL); else cb.with(e); });
    }
}
