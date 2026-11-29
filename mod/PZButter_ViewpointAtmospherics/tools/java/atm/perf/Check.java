package atm.perf;

/** Runtime proof that a swapped helper answers like the original: proven after `needed` matches in a row; one mismatch switches the item off. */
public final class Check {
    private final Gate gate;
    private final int needed;
    private volatile int matches;

    public Check(Gate gate, int needed) { this.gate = gate; this.needed = needed; }

    public boolean proven() { return gate.on && matches >= needed; }

    public void observe(boolean match) {
        if (!match) gate.off("mismatch after " + matches + " calls");
        else if (matches < needed) matches++;
    }
}
