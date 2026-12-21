package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.ConstantInstruction;

/** sqliteWal: probe (each database class has the WAL pragma text and no TRUNCATE one, and verifies; a second pass finds nothing). */
public final class SqliteWalTest {
    static void run() throws Exception {
        for (String cls : SqliteWal.CLASSES) {
            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { in = s.readAllBytes(); }
            byte[] out = SqliteWal.rewrite(in, ClassLoader.getSystemClassLoader(), cls);
            assert out != null : cls;
            int wal = 0, stock = 0;
            for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
                for (var e : mm.code().get().elementList()) if (e instanceof ConstantInstruction.LoadConstantInstruction c) {
                    if (SqliteWal.WAL.equals(c.constantValue())) wal++;
                    if (SqliteWal.STOCK.equals(c.constantValue())) stock++;
                }
            assert wal == 1 && stock == 0 : cls;
            assert ClassFile.of().verify(out).isEmpty() : cls + ClassFile.of().verify(out);
            assert SqliteWal.rewrite(out, ClassLoader.getSystemClassLoader(), cls) == null;
        }
        System.out.println("SqliteWalTest ok");
    }
}
