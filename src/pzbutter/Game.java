package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

/**
 * Access to private game members. The game and the mod share the system class loader's unnamed module.
 * Each lookup returns null (with one log line) when the member is not there.
 */
final class Game {
    private Game() {}

    static VarHandle staticLong(Class<?> owner, String field) { return staticField(owner, field, long.class); }

    static VarHandle staticField(Class<?> owner, String field, Class<?> type) {
        try { return lookup(owner).findStaticVarHandle(owner, field, type); }
        catch (Throwable t) { return missing(owner, field, t); }
    }

    static VarHandle field(Class<?> owner, String field, Class<?> type) {
        try { return lookup(owner).findVarHandle(owner, field, type); }
        catch (Throwable t) { return missing(owner, field, t); }
    }

    /** The named field, private or static too, made accessible; IllegalStateException when absent. */
    static java.lang.reflect.Field fieldOf(Class<?> owner, String field) {
        try { java.lang.reflect.Field f = owner.getDeclaredField(field); f.setAccessible(true); return f; }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** A field's value by name ({@code on} null for a static one). For cold paths: a hot path binds a VarHandle with {@link #field}. */
    static Object peek(Class<?> owner, String field, Object on) {
        try { return fieldOf(owner, field).get(on); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    /** Sets a field by name. */
    static void poke(Class<?> owner, String field, Object on, Object v) {
        try { fieldOf(owner, field).set(on, v); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    static MethodHandle method(Class<?> owner, String name, MethodType type) {
        try { return lookup(owner).findVirtual(owner, name, type); }
        catch (Throwable t) { return missing(owner, name, t); }
    }

    /** The private lookup every PZ Butter class uses for a game class (one place for the unnamed-module rule). */
    static MethodHandles.Lookup lookup(Class<?> owner) throws IllegalAccessException {
        return MethodHandles.privateLookupIn(owner, MethodHandles.lookup());
    }

    private static <T> T missing(Class<?> owner, String name, Throwable t) {
        Log.say("no member " + owner.getName() + "." + name + ": " + t);
        return null;
    }
}
