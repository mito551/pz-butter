package revivalfix.fakes;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import se.krka.kahlua.vm.KahluaTable;

/** KahluaTable backed by a HashMap via Proxy (only rawget(Object) is behaviour; other methods no-op). */
public final class FakeTable {
    private FakeTable() {}

    private static final Map<Object, Object> empty = Map.of();

    public static KahluaTable of(Map<Object, Object> backing) {
        return (KahluaTable) Proxy.newProxyInstance(
                FakeTable.class.getClassLoader(),
                new Class<?>[] { KahluaTable.class },
                (proxy, method, args) -> {
                    String n = method.getName();
                    if ("rawget".equals(n) && args != null && args.length == 1 && !(args[0] instanceof Integer)) {
                        return backing.get(args[0]);
                    }
                    if ("rawset".equals(n) && args != null && args.length == 2) {
                        backing.put(args[0], args[1]);
                        return null;
                    }
                    if ("size".equals(n)) return backing.size();
                    return def(method.getReturnType());
                });
    }

    public static KahluaTable empty() { return of(empty); }

    public static KahluaTable flag(Object v) {
        Map<Object, Object> m = new HashMap<>();
        m.put("JaxeRevival_Incapacitated", v);
        return of(m);
    }

    private static Object def(Class<?> r) {
        if (r == boolean.class) return false;
        if (r == int.class) return 0;
        if (r == double.class) return 0d;
        return null;
    }
}
