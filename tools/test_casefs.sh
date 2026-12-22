#!/usr/bin/env bash
# C-319: tools/native/casefs.c, built here and run under LD_PRELOAD against cat, stat, ls and a JVM. Skipped without gcc or off Linux.
set -u
HERE="$(cd "$(dirname "$0")/.." && pwd)"
[[ "$(uname -s)" == Linux ]] || { echo "test_casefs: skipped (not Linux)"; exit 0; }
command -v gcc >/dev/null 2>&1 || { echo "test_casefs: skipped (no gcc)"; exit 0; }
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
gcc -shared -fPIC -O2 -Wall -Wextra -Werror -o "$T/casefs.so" "$HERE/tools/native/casefs.c" || { echo "test_casefs: casefs.c does not build" >&2; exit 1; }
R="$T/root"; O="$T/outside"; W="$T/write"
mkdir -p "$R/Models/Smoltv" "$R/dup" "$O/Models"
echo png > "$R/Models/Smoltv/smoltvnew.png"
echo a > "$R/dup/a.txt"; echo b > "$R/dup/A.txt"
echo out > "$O/Models/x.png"
fail=0
ok() { echo "ok $1"; }
bad() { echo "not ok $1"; fail=1; }
run() { LD_PRELOAD="$T/casefs.so" PZB_CASEFS_ROOTS="${ROOTS-$R:$W}" "$@"; }

[[ "$(run cat "$R/Models/Smoltv/Smoltvnew.png" 2>&1)" == png ]] && ok "open: file name in another case" || bad "open: file name in another case"
[[ "$(run cat "$R/models/SMOLTV/SMOLTVNEW.PNG" 2>&1)" == png ]] && ok "open: folders in another case" || bad "open: folders in another case"
run stat -c %s "$R/MODELS/smoltv/Smoltvnew.png" >/dev/null 2>&1 && ok "statx: another case" || bad "statx: another case"
run /usr/bin/test -e "$R/Models/Smoltv/SMOLTVNEW.PNG" && ok "stat: another case" || bad "stat: another case"
run /usr/bin/test -r "$R/Models/Smoltv/SMOLTVNEW.PNG" && ok "access: another case" || bad "access: another case"
[[ "$(cd "$R" && run cat "models/smoltv/Smoltvnew.png" 2>&1)" == png ]] && ok "relative path from the working folder" || bad "relative path from the working folder"
[[ "$(run ls "$R/MODELS/smoltv" 2>&1)" == smoltvnew.png ]] && ok "opendir: another case" || bad "opendir: another case"
[[ "$(run cat "$R/Models/Smoltv/smoltvnew.png" 2>&1)" == png ]] && ok "an exact name is untouched" || bad "an exact name is untouched"
run cat "$R/dup/A.TXT" >/dev/null 2>&1 && bad "two names that differ only in case stay missing" || ok "two names that differ only in case stay missing"
run cat "$R/Models/Smoltv/nothing.png" >/dev/null 2>&1 && bad "a missing file stays missing" || ok "a missing file stays missing"
run cat "$O/models/X.PNG" >/dev/null 2>&1 && bad "outside the roots nothing is fixed" || ok "outside the roots nothing is fixed"
ROOTS="" run cat "$R/Models/Smoltv/Smoltvnew.png" >/dev/null 2>&1 && bad "no roots: off" || ok "no roots: off"
W="$T/write"; mkdir -p "$W"; echo old > "$W/data.txt"
( run bash -c "echo new > '$W/DATA.TXT'" ) 2>/dev/null
[[ -f "$W/DATA.TXT" && "$(cat "$W/data.txt")" == old ]] && ok "writing under another case creates a new file, never overwrites" || bad "writing under another case creates a new file, never overwrites"
PZB_CASEFS_LOG="$T/fixes.log" run cat "$R/Models/Smoltv/Smoltvnew.png" >/dev/null 2>&1
grep -q "Smoltvnew.png -> .*smoltvnew.png" "$T/fixes.log" 2>/dev/null && ok "the fix is logged" || bad "the fix is logged"

if command -v java >/dev/null 2>&1; then
    cat > "$T/J.java" <<J
import java.io.*;
import java.nio.file.*;
public class J {
    public static void main(String[] a) throws Exception {
        Path p = Path.of(a[0], "Models/Smoltv/Smoltvnew.png");
        boolean[] r = { Files.exists(p), new File(p.toString()).exists(), Files.readString(p).trim().equals("png"),
            new FileInputStream(p.toString()).read() == 'p', new File(a[0], "MODELS").isDirectory(), new File(a[0], "MODELS").list() != null,
            new File(a[0], "MODELS/smoltv").getCanonicalPath().endsWith("Models/Smoltv"), !Files.exists(Path.of(a[1], "models/X.PNG")) };
        String bad = "";
        for (int i = 0; i < r.length; i++) if (!r[i]) bad += " " + i;
        System.out.println(bad.isEmpty() ? "java ok" : "java FAIL" + bad + ", canonical " + new File(a[0], "MODELS/smoltv").getCanonicalPath() + ", jdk " + System.getProperty("java.version"));
    }
}
J
    out="$(LD_PRELOAD="$T/casefs.so" PZB_CASEFS_ROOTS="$R" java -Xshare:auto "$T/J.java" "$R" "$O" 2>&1 | tail -1)"
    [[ "$out" == "java ok" ]] && ok "a JVM: Files, File, FileInputStream, list" || bad "a JVM: Files, File, FileInputStream, list ($out)"
fi
exit "$fail"
