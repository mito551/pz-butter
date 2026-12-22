package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Prints what the Plan 23 golden files pin. Usage: Dump defaults | keys | coord | rewrites | settings [--check] | targets | upgrade FILE. */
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
            case "keys" -> {   // every registered key: name type dflt side stockOn group kind role unit(seed) stock needs min max skip(1 = a group or unit switch, or a key that is declared but not written) gated unsafe resets choices
                java.util.Set<String> loop = new java.util.HashSet<>();
                for (Keys.Group g : Keys.Group.values()) if (Overrides.groupSwitch(g) != null) loop.add(Overrides.groupSwitch(g));
                for (Unit u : Unit.values()) if (u != Unit.LUABUDGET) loop.add(u.key());   // luaBudget is declared on its own
                for (Keys.Key k : Keys.BY_NAME.values())
                    System.out.println(String.join("\t", k.name(), k.type().name(), k.dflt(), k.side().name(), String.valueOf(k.stockOn()), k.group().name(), k.kind().name(),
                        k.role().name().toLowerCase(), k.unit() == null ? "" : k.unit().seed(), k.stockValue(), String.join(",", k.needs()),
                        String.valueOf(k.min()), String.valueOf(k.max()), loop.contains(k.name()) || k.doc() == null ? "1" : "0",
                        k.revisionGated() ? "gated" : "", k.knownUnsafe() ? "unsafe" : "",
                        Keys.DEFAULT_RESETS.entrySet().stream().filter(e -> e.getValue().contains(k.name())).map(e -> String.valueOf(e.getKey())).sorted().collect(java.util.stream.Collectors.joining(",")),
                        String.join("|", Keys.choices(k.name()))));
            }
            case "coord" -> {   // the coordination tables' default sides: chad|lugli, part, SIDE
                for (ChadCoord.Row r : ChadCoord.TABLE) System.out.println("chad\t" + r.part() + "\t" + r.winner());
                for (LugliCoord.Row r : LugliCoord.TABLE) System.out.println("lugli\t" + r.lugliProp().substring(r.lugliProp().lastIndexOf('.') + 1) + "\t" + r.winner());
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
            case "rewrites" -> {   // every Rewrites row applied to the installed game's class: key, class, SHA-256 of the output (none: no change; a failure by name)
                ClassLoader l = ClassLoader.getSystemClassLoader();
                for (Rewrites.R r : Rewrites.ALL) {
                    String out;
                    try (var in = l.getResourceAsStream(r.cls() + ".class")) {
                        byte[] made = in == null ? null : r.fn().apply(in.readAllBytes(), l);
                        out = in == null ? "absent" : made == null ? "none" : java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(made));
                    } catch (Throwable t) { out = t.getClass().getSimpleName() + " " + t.getMessage(); }
                    System.out.println(r.key() + "\t" + r.cls() + "\t" + out);
                }
            }
            default -> throw new IllegalArgumentException(a[0]);
        }
    }
}
