package pzbutter;

import se.krka.kahlua.vm.KahluaException;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaUtil;
import se.krka.kahlua.vm.LuaCallFrame;

// TODO: Variant rounds (V-004)
/**
 * C2 luaPatternFast: string.find, match, gmatch (which calls those two) and gsub on int positions instead of one StringPointer
 * object per matching step. A port of Kahlua's StringLib matcher, read from the game's bytecode: same steps, same quirks (a NUL in a
 * pattern or a read past the end of the subject is the end), same error texts. A pattern with a back-reference ('%' and a digit)
 * and every call while the key is off go to the stock code.
 *
 * Hooked at the top of StringLib.findAux / gsub (outer: no pooled Allocations are taken; luaPatternNoPool) and findAuxInner / gsub
 * (inner: the pool is already paid). {@code find} and {@code gsub} return -1 when the stock path must run.
 */
public final class LuaPattern {
    private LuaPattern() {}

    static volatile boolean on, noPool, single;

    static void init() {
        on = Settings.flag("luaPatternFast");
        noPool = Settings.flag("luaPatternNoPool");
        single = Settings.flag("luaPatternSingle");
    }

    private static final int CAP_UNFINISHED = -1, CAP_POSITION = -2, MAXCAP = 32;
    private static final String SPECIALS = "^$*+?.([%-";

    /** The fast matcher runs this pattern: no '%' followed by a digit (a back-reference, or a Unicode digit stock reads as one). */
    static boolean applies(String p) {
        for (int i = p.indexOf('%'); i >= 0 && i + 1 < p.length(); i = p.indexOf('%', i + 1))
            if (Character.isDigit(p.charAt(i + 1))) return false;
        return true;
    }

    private static boolean noSpecialChars(String p) {
        for (int i = 0; i < p.length(); i++) if (SPECIALS.indexOf(p.charAt(i)) >= 0) return false;
        return true;
    }

    /** The hook of findAux / findAuxInner: the call's results are pushed and their count returned, or -1 for stock. */
    public static int find(LuaCallFrame f, boolean find, boolean outer) {
        if (!on || (outer && !noPool)) return -1;
        if (!outer) return findImpl(f, find);   // inner: stock's findAux wraps what this throws
        try {
            return findImpl(f, find);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static int findImpl(LuaCallFrame f, boolean find) {
        String name = find ? "find" : "match";
        String s = KahluaUtil.getStringArg(f, 1, name);
        String p = KahluaUtil.getStringArg(f, 2, name);
        Double initArg = KahluaUtil.getOptionalNumberArg(f, 3);
        boolean plain = KahluaUtil.boolEval(KahluaUtil.getOptionalArg(f, 4));
        int init = initArg == null ? 0 : initArg.intValue() - 1;
        if (init < 0) { init += s.length(); if (init < 0) init = 0; }
        else if (init > s.length()) init = s.length();
        if (find && (plain || noSpecialChars(p))) {
            int idx = s.indexOf(p, init);
            if (idx > -1) return f.push(KahluaUtil.toDouble((long) (idx + 1)), KahluaUtil.toDouble((long) (idx + p.length())));
            return f.pushNil();
        }
        if (!applies(p)) return -1;
        boolean anchor = at(p, 0) == '^';
        M m = new M(f, s, p, s.length());
        int pi = anchor ? 1 : 0;
        int si = init;
        do {
            m.level = 0;
            int e = m.match(si, pi);
            if (e >= 0) {
                if (find) return f.push(Double.valueOf((double) (si + 1)), Double.valueOf((double) e)) + m.pushCaptures(-1, -1);
                return m.pushCaptures(si, e);
            }
        } while (si++ < m.end && !anchor);
        return f.pushNil();
    }

    /** The hook of gsub (both): -1 for stock. */
    public static int gsub(LuaCallFrame f, boolean outer) {
        if (!on || (outer && !noPool)) return -1;
        if (!outer) return gsubImpl(f);
        try {
            return gsubImpl(f);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static int gsubImpl(LuaCallFrame f) {
        String src = KahluaUtil.getStringArg(f, 1, "gsub");
        String pat = KahluaUtil.getStringArg(f, 2, "gsub");
        Object repl = KahluaUtil.getArg(f, 3, "gsub");
        String rs = KahluaUtil.rawTostring(repl);
        if (rs != null) repl = rs;
        Double maxArg = KahluaUtil.getOptionalNumberArg(f, 4);
        int maxS = maxArg == null ? Integer.MAX_VALUE : maxArg.intValue();
        if (!applies(pat)) return -1;
        boolean anchor = at(pat, 0) == '^';
        int pi = anchor ? 1 : 0;
        if (!(repl instanceof Double) && !(repl instanceof String) && !(repl instanceof se.krka.kahlua.vm.LuaClosure)
            && !(repl instanceof se.krka.kahlua.vm.JavaFunction) && !(repl instanceof KahluaTable))
            KahluaUtil.fail("string/function/table expected, got " + String.valueOf(repl));
        M m = new M(f, src, pat, src.length());
        int si = 0, n = 0;
        StringBuilder sb = new StringBuilder();
        while (n < maxS) {
            m.level = 0;
            int e = m.match(si, pi);
            if (e >= 0) { n++; m.addValue(repl, sb, si, e); }
            if (e >= 0 && e > si) si = e;
            else if (si < m.end) sb.append(at(src, si++));
            else break;
            if (anchor) break;
        }
        return f.push(sb.append(src, si, src.length()).toString(), Double.valueOf((double) n));
    }

    /** Stock StringPointer.getChar: NUL past the end. */
    private static char at(String s, int i) { return i < s.length() ? s.charAt(i) : '\0'; }

    // ---- character classes ----

    static boolean matchClass(char cl, char c) {
        char lower = Character.toLowerCase(cl);
        boolean res;
        switch (lower) {
            case 'a': res = Character.isLowerCase(c) || Character.isUpperCase(c); break;
            case 'c': res = c >= 0 && c <= 31 || c == 127; break;
            case 'd': res = Character.isDigit(c); break;
            case 'l': res = Character.isLowerCase(c); break;
            case 'p': res = c >= 33 && c <= 47 || c >= 58 && c <= 64 || c >= 91 && c <= 96 || c >= 123 && c <= 126; break;
            case 's': res = c >= 9 && c <= 13 || c == 32; break;
            case 'u': res = Character.isUpperCase(c); break;
            case 'w': res = Character.isLowerCase(c) || Character.isUpperCase(c) || Character.isDigit(c); break;
            case 'x': res = c >= '0' && c <= '9' || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F'; break;
            case 'z': res = c == 0; break;
            default: return cl == c;
        }
        return (lower == cl) == res;
    }

    /** One entry per single-item pattern: byte per char below 256, 0 unknown, 1 no, 2 yes. */
    private static final class Single {
        final String pat; final byte[] t = new byte[256];
        Single(String pat) { this.pat = pat; }
    }

    private static final Single[] CACHE = new Single[128];

    private static Single table(String p) {
        int i = p.hashCode() & 127;
        Single e = CACHE[i];
        if (e == null || !e.pat.equals(p)) { e = new Single(p); CACHE[i] = e; }
        return e;
    }

    // ---- the matcher ----

    private static final class M {
        final LuaCallFrame f; final String s, p; final int end;
        int level;
        int[] ci = new int[4], cl = new int[4];
        byte[] tbl; boolean tried; final int p0;

        M(LuaCallFrame f, String s, String p, int end) {
            this.f = f; this.s = s; this.p = p; this.end = end;
            this.p0 = at(p, 0) == '^' ? 1 : 0;
        }

        char sc(int i) { return at(s, i); }
        char pc(int i) { return at(p, i); }

        int classEnd(int pi) {
            char c = pc(pi++);
            if (c == '%') {
                KahluaUtil.luaAssert(pc(pi) != 0, "malformed pattern (ends with '%')");
                return pi + 1;
            }
            if (c == '[') {
                if (pc(pi) == '^') pi++;
                do {
                    KahluaUtil.luaAssert(pc(pi) != 0, "malformed pattern (missing ']')");
                    char x = pc(pi++);
                    if (x == '%' && pc(pi) != 0) pi++;
                } while (pc(pi) != ']');
                return pi + 1;
            }
            return pi;
        }

        boolean singleMatch(char c, int pi, int ep) {
            byte[] t = tbl;
            if (t != null && c < 256) {
                int v = t[c];
                if (v == 0) { v = singleMatch0(c, pi, ep) ? 2 : 1; t[c] = (byte) v; }
                return v == 2;
            }
            return singleMatch0(c, pi, ep);
        }

        private boolean singleMatch0(char c, int pi, int ep) {
            switch (pc(pi)) {
                case '%': return matchClass(pc(pi + 1), c);
                case '.': return true;
                case '[': return matchBracketClass(c, pi, ep - 1);
                default: return pc(pi) == c;
            }
        }

        boolean matchBracketClass(char c, int pi, int ec) {
            boolean sig = true;
            if (pc(pi + 1) == '^') { sig = false; pi++; }
            while (++pi < ec) {
                if (pc(pi) == '%') {
                    pi++;
                    if (matchClass(pc(pi), c)) return sig;
                } else if (pc(pi + 1) == '-' && pi + 2 < ec) {
                    pi += 2;
                    if (pc(pi - 2) <= c && c <= pc(pi)) return sig;
                } else if (pc(pi) == c) return sig;
            }
            return !sig;
        }

        int matchBalance(int si, int pi) {
            KahluaUtil.luaAssert(pc(pi) != 0 && pc(pi + 1) != 0, "unbalanced pattern");
            if (sc(si) != pc(pi)) return -1;
            char b = pc(pi), e = pc(pi + 1);
            int cont = 1;
            while (++si < end) {
                if (sc(si) == e) { if (--cont == 0) return si + 1; }
                else if (sc(si) == b) cont++;
            }
            return -1;
        }

        int maxExpand(int si, int pi, int ep) {
            int i = 0;
            while (si + i < end && singleMatch(sc(si + i), pi, ep)) i++;
            while (i >= 0) {
                int r = match(si + i, ep + 1);
                if (r >= 0) return r;
                i--;
            }
            return -1;
        }

        int minExpand(int si, int pi, int ep) {
            for (;;) {
                int r = match(si, ep + 1);
                if (r >= 0) return r;
                if (si < end && singleMatch(sc(si), pi, ep)) si++;
                else return -1;
            }
        }

        int startCapture(int si, int pi, int what) {
            int l = level;
            KahluaUtil.luaAssert(l < MAXCAP, "too many captures");
            if (l >= ci.length) { ci = java.util.Arrays.copyOf(ci, MAXCAP); cl = java.util.Arrays.copyOf(cl, MAXCAP); }
            ci[l] = si;
            cl[l] = what;
            level = l + 1;
            int r = match(si, pi);
            if (r < 0) level--;
            return r;
        }

        int captureToClose() {
            int l = level;
            for (l--; l >= 0; l--) if (cl[l] == CAP_UNFINISHED) return l;
            throw new RuntimeException("invalid pattern capture");
        }

        int endCapture(int si, int pi) {
            int l = captureToClose();
            cl[l] = si - ci[l];
            int r = match(si, pi);
            if (r < 0) cl[l] = CAP_UNFINISHED;
            return r;
        }

        /** The end index of a match of pattern index pi at subject index si, or -1. */
        int match(int si, int pi) {
            for (;;) {
                boolean dflt = false;
                switch (pc(pi)) {
                    case 0: return si;
                    case '(':
                        if (pc(pi + 1) == ')') return startCapture(si, pi + 2, CAP_POSITION);
                        return startCapture(si, pi + 1, CAP_UNFINISHED);
                    case ')': return endCapture(si, pi + 1);
                    case '$':
                        if (pc(pi + 1) == 0) return si == end ? si : -1;
                        dflt = true;
                        break;
                    case '%':
                        char n = pc(pi + 1);
                        if (n == 'b') {
                            si = matchBalance(si, pi + 2);
                            if (si < 0) return -1;
                            pi += 4;
                            continue;
                        }
                        if (n == 'f') {
                            pi += 2;
                            KahluaUtil.luaAssert(pc(pi) == '[', "missing '[' after '%%f' in pattern");
                            int ep = classEnd(pi);
                            char prev = si == 0 ? 0 : sc(si - 1);
                            if (matchBracketClass(prev, pi, ep - 1) || !matchBracketClass(sc(si), pi, ep - 1)) return -1;
                            pi = ep;
                            continue;
                        }
                        if (Character.isDigit(n)) throw new IllegalStateException("back-reference reached the fast matcher");
                        dflt = true;
                        break;
                    default: dflt = true;
                }
                if (!dflt) continue;
                int ep = classEnd(pi);
                if (single && !tried) {
                    tried = true;
                    if (pi == p0 && (ep == p.length() || ep + 1 == p.length() && "*+-?".indexOf(pc(ep)) >= 0)) tbl = table(p).t;
                }
                boolean m = si < end && singleMatch(sc(si), pi, ep);
                switch (pc(ep)) {
                    case '?':
                        if (m) { int r = match(si + 1, ep + 1); if (r >= 0) return r; }
                        pi = ep + 1;
                        continue;
                    case '*': return maxExpand(si, pi, ep);
                    case '+': return m ? maxExpand(si + 1, pi, ep) : -1;
                    case '-': return minExpand(si, pi, ep);
                    default:
                        if (!m) return -1;
                        si++;
                        pi = ep;
                }
            }
        }

        // ---- results ----

        Object getCapture(int i) {
            if (i >= level) return null;
            int l = cl[i];
            if (l == CAP_POSITION) return Double.valueOf((double) (ci[i] + 1));
            return s.substring(ci[i], ci[i] + l);
        }

        void pushOne(int i, int si, int e) {
            if (i >= level) {
                if (i == 0) { f.push(s.substring(si, e)); return; }
                throw new RuntimeException("invalid capture index");
            }
            int l = cl[i];
            if (l == CAP_UNFINISHED) throw new RuntimeException("unfinished capture");
            if (l == CAP_POSITION) { f.push(zombie.core.BoxedStaticValues.toDouble((double) (ci[i] + 1))); return; }
            f.push(s.substring(ci[i], ci[i] + l));
        }

        int pushCaptures(int si, int e) {
            int n = level == 0 && si >= 0 ? 1 : level;
            KahluaUtil.luaAssert(n <= MAXCAP, "too many captures");
            for (int i = 0; i < n; i++) pushOne(i, si, e);
            return n;
        }

        void addValue(Object repl, StringBuilder sb, int si, int e) {
            String rs = KahluaUtil.rawTostring(repl);
            if (rs != null) { addString(rs, sb, si, e); return; }
            Object c0 = getCapture(0);
            String key = c0 != null ? KahluaUtil.rawTostring(c0) : s.substring(si, e);
            Object v;
            if (repl instanceof KahluaTable t) v = t.rawget(key);
            else v = f.getThread().call(repl, key, null, null);
            if (v == null) v = key;
            sb.append(KahluaUtil.rawTostring(v));
        }

        void addString(String r, StringBuilder sb, int si, int e) {
            for (int i = 0; i < r.length(); i++) {
                char c = r.charAt(i);
                if (c != '%') { sb.append(c); continue; }
                c = at(r, ++i);
                if (!Character.isDigit(c)) { sb.append(c); continue; }
                if (c == '0') { sb.append(s, si, e); continue; }
                Object v = getCapture(c - '1');
                if (v == null) throw new KahluaException("invalid capture index");
                sb.append(KahluaUtil.tostring(v, null));
            }
        }
    }
}
