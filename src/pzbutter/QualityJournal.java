package pzbutter;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * The quality governor's journal (Plan 24g): the player's baseline, written dirty the first time a tier reduces anything,
 * clean when the tier returns to 0. A crash while reduced leaves a dirty file, and the next start restores it.
 */
final class QualityJournal {
    private QualityJournal() {}

    static final String SCHEMA = "1";

    private static QualityOptions.Values lastValues;
    private static Boolean lastDirty;
    private static File lastFile;

    /** {@link #write} unless this file already holds exactly these values: a tier change or a menu visit rewrites nothing. */
    static synchronized void writeIfChanged(File f, QualityOptions.Values v, boolean dirty) throws IOException {
        if (f.equals(lastFile) && v.equals(lastValues) && Boolean.valueOf(dirty).equals(lastDirty) && f.isFile()) return;
        write(f, v, dirty);
    }

    /** Writes the file through a temp file and an atomic move: a crash mid-write leaves the old file intact. */
    static void write(File f, QualityOptions.Values v, boolean dirty) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        File parent = f.getParentFile();   // ~/Zomboid/PZButter exists only if something else made it first
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        Properties p = new Properties();
        p.setProperty("schema", SCHEMA);
        p.setProperty("dirty", Boolean.toString(dirty));
        p.setProperty("blood", Integer.toString(v.blood()));
        p.setProperty("puddles", Integer.toString(v.puddles()));
        p.setProperty("skybox", Integer.toString(v.skybox()));
        p.setProperty("reflections", Boolean.toString(v.reflections()));
        p.setProperty("lighting", Integer.toString(v.lighting()));
        try (java.io.OutputStream out = Files.newOutputStream(tmp.toPath())) {
            p.store(out, "PZ Butter quality baseline");
        }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        synchronized (QualityJournal.class) { lastFile = f; lastValues = v; lastDirty = dirty; }
    }

    /** The stored baseline when the file is dirty and this schema's, else null. Never throws. */
    static QualityOptions.Values readDirty(File f) {
        try {
            if (f == null || !f.isFile()) return null;
            Properties p = new Properties();
            try (java.io.InputStream in = Files.newInputStream(f.toPath())) { p.load(in); }
            if (!SCHEMA.equals(p.getProperty("schema"))) return null;
            if (!Boolean.parseBoolean(p.getProperty("dirty"))) return null;
            return new QualityOptions.Values(
                Integer.parseInt(p.getProperty("blood").trim()),
                Integer.parseInt(p.getProperty("puddles").trim()),
                Integer.parseInt(p.getProperty("skybox").trim()),
                Boolean.parseBoolean(p.getProperty("reflections")),
                Integer.parseInt(p.getProperty("lighting", "0").trim()));   // 0: a file from before 1.1, the rate stays
        } catch (Throwable t) { return null; }
    }
}
