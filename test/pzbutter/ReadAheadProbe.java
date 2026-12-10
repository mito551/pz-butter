package pzbutter;

/** Read by ClassReadAheadTest.noInit: its static initialiser (which sets a property) must not run when the class is only read. */
public final class ReadAheadProbe {
    static { System.setProperty("pzb.readahead.init", "1"); }
}
