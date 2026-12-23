package pzbutter;

/** poolReturnGuard: only a second hand-back is ignored. */
public final class PoolReturnGuardTest {
    private PoolReturnGuardTest() {}

    public static void run() throws Exception {
        boolean was = PoolReturnGuard.guard.on;
        try {
            PoolReturnGuard.guard.on = true;
            boolean[] free = {true};
            zombie.util.IPooledObject o = (zombie.util.IPooledObject) java.lang.reflect.Proxy.newProxyInstance(PoolReturnGuardTest.class.getClassLoader(),
                new Class<?>[] {zombie.util.IPooledObject.class}, (p, m, a) -> m.getName().equals("isFree") ? free[0] : null);
            assert PoolReturnGuard.again(o) : "already free: ignored";
            free[0] = false;
            assert !PoolReturnGuard.again(o) : "in use: the pool takes it";
            free[0] = true;
            PoolReturnGuard.guard.on = false;
            assert !PoolReturnGuard.again(o) : "off: stock";
        } finally { PoolReturnGuard.guard.on = was; }
    }
}
