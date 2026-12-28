package pzbutter;

final class LuaVmTest {
    static void run() throws Exception {
        stringFastNoPoolUse();
        patternRewriteShape();
        patternParityCorpus();
        patternBackrefStock();
        dispatchRewriteShape();
        dispatchSameOrderWithMutation();
        convertRewriteShape();
        convertCachedSameResult();
        convertEpochInvalidates();
        convertNullResultNull();
        convertManyClasses();
    }

    private static java.util.List<String> calls(byte[] cls, String method) {
        var m = java.lang.classfile.ClassFile.of().parse(cls);
        return m.methods().stream().filter(x -> x.methodName().equalsString(method)).findFirst().orElseThrow().code().orElseThrow().elementList().stream()
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction || e instanceof java.lang.classfile.instruction.NewObjectInstruction)
            .map(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i ? i.owner().asInternalName() + "." + i.name().stringValue() : "new " + ((java.lang.classfile.instruction.NewObjectInstruction) e).className().asInternalName())
            .toList();
    }

    static void stringFastNoPoolUse() {
        byte[] orig = FastTest.bytes(LuaRewrites.ALLOCS + ".class");
        byte[] tr = LuaRewrites.stringFast(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr) : "fails the verifier";
        String pc = "se/krka/kahlua/stdlib/StringLib$StringPointer";
        assert calls(orig, "allocStringPointer").stream().anyMatch(c -> c.equals("zombie/popman/ObjectPool.alloc")) : "stock takes from the pool";
        var after = calls(tr, "allocStringPointer");
        assert after.equals(java.util.List.of("new " + pc, pc + ".<init>")) : "fresh object, no pool, no list: " + after;
        assert calls(tr, "allocMatchState").equals(calls(orig, "allocMatchState")) : "match states stay pooled";
        assert calls(tr, "release").equals(calls(orig, "release")) : "release untouched";
        assert LuaRewrites.stringFast(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    // ---- C2 luaPatternFast ----

    static void patternRewriteShape() {
        byte[] orig = FastTest.bytes(LuaRewrites.STRINGLIB + ".class");
        byte[] tr = LuaRewrites.patternFast(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr) : "fails the verifier";
        String lp = "pzbutter/LuaPattern";
        assert calls(tr, "findAux").subList(0, 1).equals(java.util.List.of(lp + ".find")) : "outer find asks before the pool: " + calls(tr, "findAux");
        assert calls(tr, "gsub").subList(0, 1).equals(java.util.List.of(lp + ".gsub")) : calls(tr, "gsub");
        assert LuaRewrites.patternFast(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
        // inner overloads are told apart by descriptor: each of the four methods got exactly one call
        var m = java.lang.classfile.ClassFile.of().parse(tr);
        long asks = m.methods().stream().filter(x -> x.code().isPresent()).flatMap(x -> x.code().get().elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals(lp)).count();
        assert asks == 4 : "four hook calls: " + asks;
    }

    private static final String[] PIECES = {"a", "b", "c", ".", "%a", "%d", "%s", "%w", "%p", "%u", "%l", "%c", "%x", "%z", "%A", "%S", "%W", "[abc]", "[^abc]",
        "[a-c]", "[%d_]", "[%a-]", "[]]", "[^]]", "(", ")", "()", "*", "+", "-", "?", "^", "$", "%b()", "%bab", "%f[%w]", "%f[%W]", "%%", "%.", "[", "]", "%", "\0", "x", "_", " ",
        "[a-", "[%", "%f", "%b", "%b(", "é", "[é-ü]"};
    private static final String[] SUBJECTS = {"", "a", "abc", "hello world 123", "aaa", "(a(b)c)", "the quick, brown fox.", "a\0b", "x_y-z", "  pad  ", "AbC dEf", "]]a[", "é-ü", "ab ba", "123.456", "a.b.c", "%d", "((()))"};

    private static se.krka.kahlua.vm.JavaFunction fast(String kind, boolean on) {
        return (cf, n) -> {
            int r = kind.equals("gsub") ? LuaPattern.gsub(cf, true) : LuaPattern.find(cf, kind.equals("find"), true);
            if (r < 0) throw new RuntimeException("declined " + kind);
            return r;
        };
    }

    private static String show(Object[] r) {
        if (r == null) return "null";
        if (r.length > 0 && Boolean.FALSE.equals(r[0])) return ("error " + r[1]).replaceAll(" in (gsub|find|match|pzbutter\\S+) ", " in F ");
        return java.util.Arrays.deepToString(r);
    }

    static void patternParityCorpus() throws Exception {
        var pf = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        var env = pf.newTable();
        se.krka.kahlua.stdlib.StringLib.register(pf, env);
        var kt = new se.krka.kahlua.vm.KahluaThread(pf, env);
        kt.debugOwnerThread = Thread.currentThread();
        var str = (se.krka.kahlua.vm.KahluaTable) env.rawget("string");
        var fns = new java.util.HashMap<String, Object>();
        for (String k : new String[] {"find", "match", "gsub"}) fns.put(k, str.rawget(k));
        var tbl = pf.newTable();
        tbl.rawset("a", "A"); tbl.rawset("é", 7.0); tbl.rawset("abc", "<abc>");
        Object upper = (se.krka.kahlua.vm.JavaFunction) (cf, n) -> cf.push(String.valueOf(cf.get(0)).toUpperCase());
        Object[] repls = {"<%0>", "%1", "x", "%", "%%", "[%2]", tbl, upper, 5.0};
        var rnd = new java.util.Random(31);
        java.util.List<String> pats = new java.util.ArrayList<>();
        for (String a : PIECES) pats.add(a);
        for (String a : PIECES) for (String b : PIECES) pats.add(a + b);
        for (int i = 0; i < 4000; i++) { var sb = new StringBuilder(); for (int k = 1 + rnd.nextInt(5); k > 0; k--) sb.append(PIECES[rnd.nextInt(PIECES.length)]); pats.add(sb.toString()); }
        int[] compared = {0}, errors = {0};
        for (boolean single : new boolean[] {false, true}) {
            LuaPattern.single = single;
            for (String p : pats) {
                if (!LuaPattern.applies(p)) continue;
                for (String s : SUBJECTS) {
                    for (String kind : new String[] {"find", "match"}) {
                        for (Object[] args : new Object[][] {{s, p}, {s, p, 2.0}, {s, p, -2.0}, {s, p, 99.0}, {s, p, 1.0, true}}) {
                            same(kt, fns.get(kind), fast(kind, true), args, kind, compared, errors);
                        }
                    }
                    Object r = repls[rnd.nextInt(repls.length)];
                    same(kt, fns.get("gsub"), fast("gsub", true), new Object[] {s, p, r}, "gsub", compared, errors);
                    same(kt, fns.get("gsub"), fast("gsub", true), new Object[] {s, p, r, 1.0}, "gsub", compared, errors);
                }
            }
        }
        LuaPattern.single = false;
        assert compared[0] >= 2000 : "corpus size " + compared[0];
        assert errors[0] > 50 : "error cases are part of the corpus: " + errors[0];
    }

    private static void same(se.krka.kahlua.vm.KahluaThread kt, Object stock, Object fast, Object[] args, String kind, int[] compared, int[] errors) {
        LuaPattern.on = true; LuaPattern.noPool = true;
        String what = java.util.Arrays.deepToString(args);
        String a = show(kt.pcall(stock, args.clone())), b = show(kt.pcall(fast, args.clone()));
        compared[0]++;
        if (a.startsWith("error")) errors[0]++;
        assert a.equals(b) : kind + what + "\n stock: " + a + "\n fast:  " + b;
    }

    static void patternBackrefStock() {
        assert !LuaPattern.applies("(a)%1") && !LuaPattern.applies("%%%2") && !LuaPattern.applies("%٣");
        assert LuaPattern.applies("%a+%%") && LuaPattern.applies("100%") && LuaPattern.applies("[%1]") == false : "a '%' before a digit anywhere goes to stock";
        LuaPattern.on = false;
        var pf = se.krka.kahlua.j2se.J2SEPlatform.getInstance();
        var env = pf.newTable();
        se.krka.kahlua.stdlib.StringLib.register(pf, env);
        var kt = new se.krka.kahlua.vm.KahluaThread(pf, env);
        kt.debugOwnerThread = Thread.currentThread();
        var f = fast("find", true);
        var r = kt.pcall(f, new Object[] {"abab", "(ab)%1"});
        assert Boolean.FALSE.equals(r[0]) : "off key: the hook declines (the test function turns -1 into an error): " + show(r);
        LuaPattern.on = true; LuaPattern.noPool = true;
        r = kt.pcall(f, new Object[] {"abab", "(ab)%1"});
        assert Boolean.FALSE.equals(r[0]) : "a back-reference declines: " + show(r);
        LuaPattern.on = false;
    }

    // ---- C3 luaEventDispatchFast ----

    static void dispatchRewriteShape() {
        byte[] orig = FastTest.bytes(LuaRewrites.EVENT + ".class");
        byte[] tr = LuaRewrites.eventFast(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr) : "fails the verifier";
        var before = calls(orig, "trigger");
        var after = calls(tr, "trigger");
        assert before.stream().filter(c -> c.equals("java/util/ArrayList.contains")).count() == 2 : "stock asks contains in both loops";
        assert after.stream().noneMatch(c -> c.equals("java/util/ArrayList.contains")) : after;
        assert after.stream().filter(c -> c.equals("pzbutter/LuaRewrites.present")).count() == 2 : after;
        assert after.stream().filter(c -> c.equals("pzbutter/LuaRewrites.area")).count() == 2 && after.stream().noneMatch(c -> c.equals("zombie/GameProfiler.profile")) : after;
        var m = java.lang.classfile.ClassFile.of().parse(tr);
        long indy = m.methods().stream().filter(x -> x.methodName().equalsString("trigger")).flatMap(x -> x.code().get().elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction).count();
        assert indy == 0 : "no label concat left: " + indy;
        // The index handed to present is the loop's own index (the int loaded for callbacks.get), found in the code, not a fixed slot.
        var els = m.methods().stream().filter(x -> x.methodName().equalsString("trigger") && x.methodType().equalsString(
            "(Lse/krka/kahlua/vm/KahluaTable;Lse/krka/kahlua/integration/LuaCaller;[Ljava/lang/Object;)Z")).findFirst().get().code().get().elementList()
            .stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
        int getIdx = -1, checked = 0;
        for (int i = 1; i < els.size(); i++) {
            if (els.get(i) instanceof java.lang.classfile.instruction.InvokeInstruction c && c.name().equalsString("get") && c.owner().asInternalName().equals("java/util/ArrayList")
                && els.get(i - 1) instanceof java.lang.classfile.instruction.LoadInstruction l) getIdx = l.slot();
            if (els.get(i) instanceof java.lang.classfile.instruction.InvokeInstruction c && c.name().equalsString("present")) {
                assert els.get(i - 1) instanceof java.lang.classfile.instruction.LoadInstruction l && l.slot() == getIdx && getIdx >= 0 : "present gets the loop index";
                checked++;
            }
        }
        assert checked == 2 : checked;
        assert LuaRewrites.eventFast(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** The stock loop against the slot-first loop, with handlers that add, remove, replace and clear the list while it runs. */
    static void dispatchSameOrderWithMutation() {
        var rnd = new java.util.Random(7);
        for (int round = 0; round < 20000; round++) {
            long seed = rnd.nextLong();
            var a = loop(seed, false);
            var b = loop(seed, true);
            assert a.equals(b) : "seed " + seed + "\n stock " + a + "\n fast  " + b;
        }
    }

    private static java.util.List<Integer> loop(long seed, boolean fast) {
        var r = new java.util.Random(seed);
        var cbs = new java.util.ArrayList<Object>();
        int next = 0;
        for (int n = r.nextInt(8); n > 0; n--) cbs.add(new Object[] {next++});
        var called = new java.util.ArrayList<Integer>();
        int[] ctr = {next};
        int i = 0, guard = 0;
        while (i < cbs.size() && guard++ < 200) {
            Object c = cbs.get(i);
            called.add((Integer) ((Object[]) c)[0]);
            switch (r.nextInt(7)) {   // what the handler does to the list
                case 0 -> cbs.add(new Object[] {ctr[0]++});
                case 1 -> { if (!cbs.isEmpty()) cbs.remove(r.nextInt(cbs.size())); }
                case 2 -> cbs.remove(c);
                case 3 -> { if (!cbs.isEmpty()) cbs.set(r.nextInt(cbs.size()), new Object[] {ctr[0]++}); }
                case 4 -> { if (r.nextInt(4) == 0) cbs.clear(); }
                case 5 -> { cbs.add(r.nextInt(cbs.size() + 1), c); }
                default -> { }
            }
            boolean there = fast ? LuaRewrites.present(cbs, c, i) : cbs.contains(c);
            if (!there) i--;
            i++;
        }
        return called;
    }

    // ---- C4 luaJavaConvertCache ----

    static void convertRewriteShape() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] push = LuaRewrites.convertPush(FastTest.bytes(LuaRewrites.RETVALS + ".class"), cl);
        assert push != null && ZombieMemoTest.verified(push);
        assert calls(push, "push").contains("pzbutter/LuaConvert.toLua") && !calls(push, "push").contains(LuaRewrites.CONVMGR + ".fromJavaToLua") : calls(push, "push");
        byte[] mgr = LuaRewrites.convertEpoch(FastTest.bytes(LuaRewrites.CONVMGR + ".class"), cl);
        assert mgr != null && ZombieMemoTest.verified(mgr);
        var bumps = calls(mgr, "addJavaConverter").stream().filter(c -> c.equals("pzbutter/LuaConvert.bump")).count();
        assert bumps >= 2 : "entry and each return: " + bumps;
        assert LuaRewrites.convertPush(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert LuaRewrites.convertEpoch(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    private static final class Probe { }

    private static se.krka.kahlua.converter.JavaToLuaConverter conv(Class<?> c, Object answer) {
        return new se.krka.kahlua.converter.JavaToLuaConverter() {
            @Override public Object fromJavaToLua(Object o) { return answer; }
            @Override public Class getJavaType() { return c; }
        };
    }

    static void convertCachedSameResult() {
        var mgr = new se.krka.kahlua.converter.KahluaConverterManager();
        mgr.addJavaConverter(conv(Probe.class, "probe"));
        mgr.addJavaConverter(conv(Number.class, 1.5));
        Object[] objs = {new Probe(), "str", 7, 2.5f, new java.util.ArrayList<>(), new int[2], Boolean.TRUE, new Object()};
        for (int round = 0; round < 3; round++)   // the second and third rounds answer from the cache
            for (Object o : objs) assert java.util.Objects.equals(LuaConvert.convert(mgr, o), mgr.fromJavaToLua(o)) : o + " round " + round;
    }

    static void convertEpochInvalidates() {
        var mgr = new se.krka.kahlua.converter.KahluaConverterManager();
        var o = new Probe();
        assert LuaConvert.convert(mgr, o) == o : "no converter: the object itself";
        mgr.addJavaConverter(conv(Probe.class, "late"));
        LuaConvert.bump();   // what the rewritten addJavaConverter does
        assert "late".equals(LuaConvert.convert(mgr, o)) : "the converter added after caching is used";
        var other = new se.krka.kahlua.converter.KahluaConverterManager();
        assert LuaConvert.convert(other, o) == o : "the cache is per manager";
    }

    /** More classes than the quick table has places, two managers in turn, converters added in between: always the manager's own answer. */
    static void convertManyClasses() {
        boolean armed = LuaRewrites.convertArmed;
        LuaRewrites.convertArmed = true;
        try {
            var one = new se.krka.kahlua.converter.KahluaConverterManager();
            var two = new se.krka.kahlua.converter.KahluaConverterManager();
            Object[] objs = new Object[250];
            for (int d = 0; d < objs.length; d++) objs[d] = java.lang.reflect.Array.newInstance(int.class, new int[d + 1]);   // int[], int[][], ...: a class each
            for (int round = 0; round < 8; round++) {
                if (round % 2 == 1) {
                    (round % 4 == 1 ? one : two).addJavaConverter(conv(objs[round * 7].getClass(), "class " + round));
                    LuaConvert.bump();
                }
                for (Object o : objs) for (var mgr : java.util.List.of(one, two)) {
                    assert java.util.Objects.equals(LuaConvert.convert(mgr, o), mgr.fromJavaToLua(o)) : "convert " + o.getClass().getName().length() + " round " + round;
                    assert java.util.Objects.equals(LuaConvert.toLua(mgr, o), mgr.fromJavaToLua(o)) : "toLua " + o.getClass().getName().length() + " round " + round;
                }
            }
        } finally { LuaRewrites.convertArmed = armed; }
    }

    static void convertNullResultNull() {
        var mgr = new se.krka.kahlua.converter.KahluaConverterManager();
        assert LuaConvert.toLua(mgr, null) == null;
        var o = new Probe();
        mgr.addJavaConverter(conv(Probe.class, null));
        LuaConvert.bump();
        assert LuaConvert.convert(mgr, o) == o : "a converter that answers null leaves the object";
    }
}
