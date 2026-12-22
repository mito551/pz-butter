package pzbutter;

/** Why a rewrite left its class stock (C-441): the rewrite says so where it gives up, FastTransform reads it. No static state besides this. */
public final class Miss {
    private static final ThreadLocal<String> WHY = new ThreadLocal<>();

    /** Records why (the first reason wins: it is the innermost) and returns the "leave stock" answer. */
    public static byte[] because(String why) {
        if (WHY.get() == null) WHY.set(why);
        return null;
    }

    /** The recorded reason, or {@code otherwise}; forgets it. */
    static String take(String otherwise) {
        String why = WHY.get();
        WHY.remove();
        return why != null ? why : otherwise;
    }
}
