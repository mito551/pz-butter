package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Prints what the Plan 23 golden files pin. Usage: Dump defaults | uses | upgrade FILE. */
public final class Dump {
    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "defaults" -> {
                File f = File.createTempFile("pzb", ".properties");
                f.delete();
                Settings.load(f);
                System.out.print(Files.readString(f.toPath()));
                f.delete();
            }
            case "uses" -> {
                List<String> lines = new ArrayList<>();
                ModCompat.KEYS.forEach((h, ks) -> lines.add(h + "\t" + String.join(",", ks)));
                java.util.Collections.sort(lines);
                for (String l : lines) System.out.println(l);
            }
            case "keys" -> {
                for (Keys.Key k : Keys.BY_NAME.values())
                    if (k.doc() != null) System.out.println(k.name() + "\t" + k.type() + "\t" + k.dflt() + "\t" + k.side() + "\t" + k.stockOn());
            }
            case "settings" -> {   // Dump settings [--check]: SETTINGS.md from Keys; --check writes nothing and exits 1 when it is stale
                java.nio.file.Path md = java.nio.file.Path.of("SETTINGS.md");
                String old = Files.readString(md), now = SettingsPage.render(old);
                if (a.length > 1 && a[1].equals("--check")) System.exit(now.equals(old) ? 0 : 1);
                if (!now.equals(old)) Files.writeString(md, now);
            }
            case "targets" -> {
                List<String> lines = new ArrayList<>();
                for (ModCompat.Target t : ModCompat.ours())
                    lines.add(t.where() + "\t" + t.className() + "\t" + t.methodName() + "\t" + t.mode() + "\t" + t.replaces() + "\t" + t.owner());
                java.util.Collections.sort(lines);
                for (String l : lines) System.out.println(l);
            }
            case "upgrade" -> {
                File f = File.createTempFile("pzb", ".properties");
                Files.copy(new File(a[1]).toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Settings.load(f);
                System.out.print(Files.readString(f.toPath()));
                f.delete();
            }
            default -> throw new IllegalArgumentException(a[0]);
        }
    }
}
