package bw.lua;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Random;

/** Base / string / table / math / bit libraries (Lua 5.0 flavour plus the PopCap additions seen in the scripts). */
public final class StdLib {
    private StdLib() {}

    public static PrintStream out = System.out;

    interface Fn { Object[] f(LuaVM vm, Object[] a); }

    private static void reg(LuaTable t, String name, Fn fn) {
        t.put(name, (LuaFunction) (vm, a) -> fn.f(vm, a));
    }

    static Object[] ret(Object... v) { return v; }

    /** called after every dofile(): the host halves a class expects to exist before it is used */
    public static java.util.function.Consumer<LuaVM> dofileHook;
    static final Object[] NONE = new Object[0];

    static Object arg(Object[] a, int i) { return i < a.length ? a[i] : null; }

    static LuaTable tbl(Object[] a, int i, String fn) {
        Object o = arg(a, i);
        if (!(o instanceof LuaTable)) throw new LuaError("bad argument #" + (i + 1) + " to '" + fn + "' (table expected, got " + LuaVM.typeName(o) + ")");
        return (LuaTable) o;
    }

    static String str(Object[] a, int i, String fn) {
        Object o = arg(a, i);
        if (o instanceof String) return (String) o;
        if (o instanceof Integer || o instanceof Double) return LuaVM.tostr(o);
        throw new LuaError("bad argument #" + (i + 1) + " to '" + fn + "' (string expected, got " + LuaVM.typeName(o) + ")");
    }

    static double num(Object[] a, int i, String fn) {
        Number n = LuaVM.toNumber(arg(a, i));
        if (n == null) throw new LuaError("bad argument #" + (i + 1) + " to '" + fn + "' (number expected, got " + LuaVM.typeName(arg(a, i)) + ")");
        return n.doubleValue();
    }

    static int intArg(Object[] a, int i, String fn, int def) {
        if (arg(a, i) == null) return def;
        return (int) num(a, i, fn);
    }

    static Object numResult(double d) {
        return (d == Math.rint(d) && Math.abs(d) < 2e9) ? (Object) (int) d : (Object) d;
    }

    public static void open(LuaVM vm, java.util.function.Function<String, byte[]> chunkLoader) {
        LuaTable g = vm.globals;
        g.put("_G", g);
        g.put("_VERSION", "Lua 5.0");
        LuaTable loaded = new LuaTable();
        g.put("_LOADED", loaded);

        reg(g, "print", (v, a) -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append('\t'); sb.append(LuaVM.tostr(a[i])); }
            out.println(sb);
            return NONE;
        });
        reg(g, "dprint", (v, a) -> NONE);
        reg(g, "type", (v, a) -> ret(LuaVM.typeName(arg(a, 0))));
        reg(g, "tostring", (v, a) -> ret(LuaVM.tostr(arg(a, 0))));
        reg(g, "tonumber", (v, a) -> {
            Object o = arg(a, 0);
            if (arg(a, 1) != null) {
                try { return ret(Integer.parseInt(LuaVM.tostr(o).trim(), (int) num(a, 1, "tonumber"))); }
                catch (NumberFormatException e) { return ret((Object) null); }
            }
            if (o instanceof Integer || o instanceof Double) return ret(o);
            return ret(LuaVM.toNumber(o));
        });
        reg(g, "rawget", (v, a) -> ret(tbl(a, 0, "rawget").get(arg(a, 1))));
        reg(g, "rawset", (v, a) -> { tbl(a, 0, "rawset").put(arg(a, 1), arg(a, 2)); return ret(a[0]); });
        reg(g, "rawequal", (v, a) -> ret(arg(a, 0) == arg(a, 1) || (arg(a, 0) != null && arg(a, 0).equals(arg(a, 1)))));
        reg(g, "setmetatable", (v, a) -> {
            Object m = arg(a, 1);
            if (m != null && !(m instanceof LuaTable)) throw new LuaError("bad argument #2 to 'setmetatable' (nil or table expected)");
            tbl(a, 0, "setmetatable").meta = (LuaTable) m;
            return ret(a[0]);
        });
        reg(g, "getmetatable", (v, a) -> {
            Object o = arg(a, 0);
            return ret(o instanceof LuaTable ? ((LuaTable) o).meta : null);
        });
        reg(g, "next", (v, a) -> {
            Object[] r = tbl(a, 0, "next").next(arg(a, 1));
            return r == null ? ret((Object) null) : r;
        });
        reg(g, "unpack", (v, a) -> {
            LuaTable t = tbl(a, 0, "unpack");
            int n = t.length();
            Object[] r = new Object[n];
            for (int i = 0; i < n; i++) r[i] = t.get(i);
            return r;
        });
        reg(g, "error", (v, a) -> { throw new LuaError(arg(a, 0), true); });
        reg(g, "assert", (v, a) -> {
            if (!LuaVM.truthy(arg(a, 0))) throw new LuaError(a.length > 1 ? a[1] : "assertion failed!", true);
            return a;
        });
        reg(g, "pcall", (v, a) -> {
            try {
                Object[] r = v.call(a[0], Arrays.copyOfRange(a, 1, a.length));
                Object[] o = new Object[r.length + 1];
                o[0] = true; System.arraycopy(r, 0, o, 1, r.length);
                return o;
            } catch (LuaError e) { return ret(false, e.value); }
        });
        reg(g, "collectgarbage", (v, a) -> ret(0));
        reg(g, "setprot", (v, a) -> NONE);
        reg(g, "getclass", (v, a) -> ret(arg(a, 0) instanceof String ? v.globals.get((String) a[0]) : arg(a, 0)));
        reg(g, "FixString", (v, a) -> ret(arg(a, 0)));
        reg(g, "require", (v, a) -> {
            String name = str(a, 0, "require");
            Object done = loaded.get(name);
            if (done != null) return ret(done);
            byte[] chunk = chunkLoader.apply(name);
            if (chunk == null) throw new LuaError("could not load package '" + name + "'");
            LuaVM.Closure c = v.load(chunk);
            Object[] r = c.call(v, new Object[]{name});
            Object val = r.length > 0 && r[0] != null ? r[0] : Boolean.TRUE;
            if (loaded.get(name) == null) loaded.put(name, val);
            return ret(loaded.get(name));
        });
        reg(g, "dofile", (v, a) -> {
            String name = str(a, 0, "dofile");
            byte[] chunk = chunkLoader.apply(name);
            if (chunk == null) throw new LuaError("cannot open " + name);
            Object[] r = v.load(chunk).call(v, new Object[0]);
            // a script that just defined a class may need the native half of that class to exist
            // before the game constructs an instance (the C++ base classes do this at load time)
            if (dofileHook != null) dofileHook.accept(v);
            return r;
        });
        reg(g, "loadstring", (v, a) -> {
            try { return ret(LuaEval.compile(v, str(a, 0, "loadstring"))); }
            catch (LuaError e) { if (System.getenv("BW_DEBUG") != null) System.err.println("[loadstring failed] " + a[0] + " -> " + e.value); return ret(null, e.value); }
        });

        openMath(g);
        openTable(g);
        openString(vm, g);
        openBit(g);

        LuaTable io = new LuaTable();
        reg(io, "open", (v, a) -> ret(null, "io.open not available"));
        reg(io, "close", (v, a) -> NONE);
        g.put("io", io);
        LuaTable dbg = new LuaTable();
        reg(dbg, "getinfo", (v, a) -> {
            int level = arg(a, 0) instanceof Number ? ((Number) a[0]).intValue() : 1;
            Proto p = v.protoAtLevel(level);
            if (p == null) return ret((Object) null);
            LuaTable t = new LuaTable();
            String src = p.source == null ? "?" : p.source.startsWith("@") ? p.source.substring(1) : p.source;
            t.put("short_src", src); t.put("source", p.source == null ? "?" : p.source);
            t.put("currentline", 0); t.put("what", "Lua");
            return ret(t);
        });
        g.put("debug", dbg);
    }

    // ------------------------------------------------------------------ math
    private static void openMath(LuaTable g) {
        LuaTable m = new LuaTable();
        Random rnd = new Random(12345);
        reg(m, "abs", (v, a) -> { Object o = arg(a, 0); return ret(o instanceof Integer ? (Object) Math.abs((Integer) o) : (Object) Math.abs(num(a, 0, "abs"))); });
        reg(m, "floor", (v, a) -> ret(numResult(Math.floor(num(a, 0, "floor")))));
        reg(m, "ceil", (v, a) -> ret(numResult(Math.ceil(num(a, 0, "ceil")))));
        reg(m, "round", (v, a) -> ret(numResult(Math.floor(num(a, 0, "round") + 0.5))));
        reg(m, "sqrt", (v, a) -> ret(Math.sqrt(num(a, 0, "sqrt"))));
        reg(m, "sin", (v, a) -> ret(Math.sin(num(a, 0, "sin"))));
        reg(m, "cos", (v, a) -> ret(Math.cos(num(a, 0, "cos"))));
        reg(m, "tan", (v, a) -> ret(Math.tan(num(a, 0, "tan"))));
        reg(m, "atan", (v, a) -> ret(Math.atan(num(a, 0, "atan"))));
        reg(m, "atan2", (v, a) -> ret(Math.atan2(num(a, 0, "atan2"), num(a, 1, "atan2"))));
        reg(m, "exp", (v, a) -> ret(Math.exp(num(a, 0, "exp"))));
        reg(m, "log", (v, a) -> ret(Math.log(num(a, 0, "log"))));
        reg(m, "pow", (v, a) -> ret(Math.pow(num(a, 0, "pow"), num(a, 1, "pow"))));
        reg(m, "mod", (v, a) -> {
            if (arg(a, 0) instanceof Integer && arg(a, 1) instanceof Integer && (Integer) a[1] != 0) return ret((Integer) a[0] % (Integer) a[1]);
            return ret(num(a, 0, "mod") % num(a, 1, "mod"));
        });
        reg(m, "max", (v, a) -> {
            Object best = a[0];
            for (int i = 1; i < a.length; i++) if (v.lessThan(best, a[i])) best = a[i];
            return ret(best);
        });
        reg(m, "min", (v, a) -> {
            Object best = a[0];
            for (int i = 1; i < a.length; i++) if (v.lessThan(a[i], best)) best = a[i];
            return ret(best);
        });
        reg(m, "random", (v, a) -> {
            if (a.length == 0) return ret(rnd.nextDouble());
            int lo = a.length > 1 ? (int) num(a, 0, "random") : 1;
            int hi = (int) num(a, a.length > 1 ? 1 : 0, "random");
            return ret(lo + rnd.nextInt(Math.max(1, hi - lo + 1)));
        });
        reg(m, "randomseed", (v, a) -> { rnd.setSeed((long) num(a, 0, "randomseed")); return NONE; });
        m.put("pi", Math.PI);
        m.put("huge", Double.POSITIVE_INFINITY);
        g.put("math", m);
        LuaTable M = new LuaTable();           // capital "Math" table used by the scripts
        for (Object[] e = m.next(null); e != null; e = m.next(e[0])) M.put(e[0], e[1]);   // the capital Math table mirrors math
        g.put("Math", M);
    }

    // ------------------------------------------------------------------ table
    private static void openTable(LuaTable g) {
        LuaTable t = new LuaTable();
        reg(t, "getn", (v, a) -> ret(tbl(a, 0, "getn").length()));
        reg(t, "setn", (v, a) -> NONE);
        reg(t, "insert", (v, a) -> {
            LuaTable tb = tbl(a, 0, "insert");
            int n = tb.length();
            if (a.length >= 3) {
                int pos = (int) num(a, 1, "insert");
                for (int i = n - 1; i >= pos; i--) tb.put(i + 1, tb.get(i));
                tb.put(pos, a[2]);
            } else tb.put(n, arg(a, 1));
            return NONE;
        });
        Fn remove = (v, a) -> {
            LuaTable tb = tbl(a, 0, "remove");
            int n = tb.length();
            int pos = intArg(a, 1, "remove", n - 1);
            if (n == 0 || pos < 0 || pos >= n) return ret((Object) null);
            Object old = tb.get(pos);
            for (int i = pos; i < n - 1; i++) tb.put(i, tb.get(i + 1));
            tb.put(n - 1, null);
            return ret(old);
        };
        reg(t, "remove", remove);
        reg(t, "removeidx", remove);
        reg(t, "sort", (v, a) -> {
            LuaTable tb = tbl(a, 0, "sort");
            int n = tb.length();
            Object[] arr = new Object[n];
            for (int i = 0; i < n; i++) arr[i] = tb.get(i);
            Object cmp = arg(a, 1);
            Comparator<Object> c = cmp == null
                ? (x, y) -> v.lessThan(x, y) ? -1 : v.lessThan(y, x) ? 1 : 0
                : (x, y) -> LuaVM.truthy(LuaVM.first(v.call(cmp, x, y))) ? -1 : LuaVM.truthy(LuaVM.first(v.call(cmp, y, x))) ? 1 : 0;
            try { Arrays.sort(arr, c); } catch (IllegalArgumentException e) { /* inconsistent comparator: keep partial order */ }
            for (int i = 0; i < n; i++) tb.put(i, arr[i]);
            return NONE;
        });
        reg(t, "concat", (v, a) -> {
            LuaTable tb = tbl(a, 0, "concat");
            String sep = arg(a, 1) == null ? "" : str(a, 1, "concat");
            int i = intArg(a, 2, "concat", 0), j = intArg(a, 3, "concat", tb.length() - 1);
            StringBuilder sb = new StringBuilder();
            for (int k = i; k <= j; k++) { if (k > i) sb.append(sep); sb.append(LuaVM.tostr(tb.get(k))); }
            return ret(sb.toString());
        });
        reg(t, "foreach", (v, a) -> {
            LuaTable tb = tbl(a, 0, "foreach");
            for (Object[] e = tb.next(null); e != null; e = tb.next(e[0])) {
                Object[] r = v.call(a[1], e[0], e[1]);
                if (r.length > 0 && r[0] != null) return ret(r[0]);
            }
            return NONE;
        });
        reg(t, "foreachi", (v, a) -> {
            LuaTable tb = tbl(a, 0, "foreachi");
            for (int i = 0, n = tb.length(); i < n; i++) {
                Object[] r = v.call(a[1], i, tb.get(i));
                if (r.length > 0 && r[0] != null) return ret(r[0]);
            }
            return NONE;
        });
        // PopCap additions (semantics inferred from names): value / key membership tests
        reg(t, "contains", (v, a) -> {
            LuaTable tb = tbl(a, 0, "contains");
            for (Object[] e = tb.next(null); e != null; e = tb.next(e[0])) if (v.equal(e[1], arg(a, 1))) return ret(e[0]);
            return ret((Object) null);
        });
        reg(t, "rawcontains", (v, a) -> {
            LuaTable tb = tbl(a, 0, "rawcontains");
            for (Object[] e = tb.next(null); e != null; e = tb.next(e[0])) if (e[1] == arg(a, 1) || (e[1] != null && e[1].equals(arg(a, 1)))) return ret(e[0]);
            return ret((Object) null);
        });
        g.put("table", t);
    }

    // ------------------------------------------------------------------ bit
    private static void openBit(LuaTable g) {
        LuaTable b = new LuaTable();
        reg(b, "band", (v, a) -> ret((int) num(a, 0, "band") & (int) num(a, 1, "band")));
        reg(b, "bor", (v, a) -> ret((int) num(a, 0, "bor") | (int) num(a, 1, "bor")));
        reg(b, "bxor", (v, a) -> ret((int) num(a, 0, "bxor") ^ (int) num(a, 1, "bxor")));
        g.put("bit", b);
    }

    // ------------------------------------------------------------------ string
    private static int posrel(int pos, int len) { return pos >= 0 ? pos : (-pos > len ? 0 : len + pos + 1); }

    private static void openString(LuaVM vm, LuaTable g) {
        LuaTable s = new LuaTable();
        reg(s, "len", (v, a) -> ret(str(a, 0, "len").length()));
        // verified against the exe (0x4CE440): C++ substr semantics, 0-based start, third argument is a LENGTH
        reg(s, "sub", (v, a) -> {
            String x = str(a, 0, "sub");
            int len = x.length();
            int start = (int) num(a, 1, "sub");
            if (start < 0) start = len + start;
            int n = arg(a, 2) == null ? len - start : (int) num(a, 2, "sub");
            if (start < 0) start = 0;
            if (start + n >= len) n = len - start;
            return ret(n > 0 ? x.substring(start, start + n) : "");
        });
        reg(s, "upper", (v, a) -> ret(str(a, 0, "upper").toUpperCase()));
        reg(s, "lower", (v, a) -> ret(str(a, 0, "lower").toLowerCase()));
        reg(s, "rep", (v, a) -> ret(str(a, 0, "rep").repeat(Math.max(0, intArg(a, 1, "rep", 0)))));
        reg(s, "byte", (v, a) -> {
            String x = str(a, 0, "byte");
            int i = intArg(a, 1, "byte", 0); if (i < 0) i += x.length();
            int j = intArg(a, 2, "byte", i); if (j < 0) j += x.length();
            ArrayList<Object> r = new ArrayList<>();
            for (int k = Math.max(i, 0); k <= j && k < x.length(); k++) r.add((int) x.charAt(k));
            return r.toArray();
        });
        reg(s, "char", (v, a) -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length; i++) sb.append((char) (int) num(a, i, "char"));
            return ret(sb.toString());
        });
        reg(s, "tonum", (v, a) -> ret(LuaVM.toNumber(arg(a, 0))));
        reg(s, "addslashes", (v, a) -> ret(str(a, 0, "addslashes").replace("\\", "\\\\").replace("'", "\\'").replace("\"", "\\\"")));
        reg(s, "format", (v, a) -> ret(format(str(a, 0, "format"), a)));
        reg(s, "find", (v, a) -> find(str(a, 0, "find"), str(a, 1, "find"), intArg(a, 2, "find", 0) + 1, LuaVM.truthy(arg(a, 3)), true));
        reg(s, "match", (v, a) -> find(str(a, 0, "match"), str(a, 1, "match"), intArg(a, 2, "match", 1), false, false));
        reg(s, "gsub", (v, a) -> gsub(v, a));
        reg(s, "gfind", (v, a) -> {
            String src = str(a, 0, "gfind"), pat = str(a, 1, "gfind");
            int[] pos = {0};
            return ret((LuaFunction) (vv, aa) -> {
                while (pos[0] <= src.length()) {
                    LuaPattern m = new LuaPattern(src, pat);
                    int e = m.match(pos[0], 0);
                    if (e != -1) {
                        int st = pos[0];
                        pos[0] = e == st ? e + 1 : e;
                        int n = m.numCaptures(true);
                        Object[] r = new Object[n];
                        for (int i = 0; i < n; i++) r[i] = m.capture(i, st, e);
                        return r;
                    }
                    pos[0]++;
                }
                return ret((Object) null);
            });
        });
        g.put("string", s);
        vm.stringLib = s;
    }

    private static Object[] find(String src, String pat, int init, boolean plain, boolean wantIndices) {
        int l = src.length();
        init = posrel(init, l);
        if (init < 1) init = 1;
        if (init > l + 1) return ret((Object) null);
        boolean special = pat.matches(".*[\\^$*+?.\\(\\)\\[\\]%-].*");
        if (wantIndices && (plain || !special)) {
            int i = src.indexOf(pat, init - 1);
            return i < 0 ? ret((Object) null) : ret(i, i + pat.length() - 1);
        }
        boolean anchor = pat.startsWith("^");
        int s = init - 1;
        do {
            LuaPattern m = new LuaPattern(src, pat);
            int e = m.match(s, anchor ? 1 : 0);
            if (e != -1) {
                // the match may start later than the requested position, so report where it really began
                int st = m.matchStart;
                int n = m.numCaptures(!wantIndices);
                Object[] r;
                if (wantIndices) {
                    r = new Object[2 + m.level];
                    r[0] = st; r[1] = e - 1;
                    for (int i = 0; i < m.level; i++) r[2 + i] = m.capture(i, st, e);
                } else {
                    r = new Object[n];
                    for (int i = 0; i < n; i++) r[i] = m.capture(i, st, e);
                }
                return r;
            }
        } while (s++ < l && !anchor);
        return ret((Object) null);
    }

    private static Object[] gsub(LuaVM vm, Object[] a) {
        String src = str(a, 0, "gsub"), pat = str(a, 1, "gsub");
        Object repl = arg(a, 2);
        int maxN = arg(a, 3) == null ? Integer.MAX_VALUE : (int) num(a, 3, "gsub");
        boolean anchor = pat.startsWith("^");
        StringBuilder sb = new StringBuilder();
        int s = 0, n = 0;
        while (n < maxN) {
            LuaPattern m = new LuaPattern(src, pat);
            int e = m.match(s, anchor ? 1 : 0);
            int st = e != -1 ? m.matchStart : s;
            if (e != -1) {
                if (st > s) sb.append(src, s, st);
                n++;
                String whole = src.substring(st, e);
                Object val;
                if (repl instanceof String) {
                    String r = (String) repl;
                    StringBuilder rb = new StringBuilder();
                    for (int i = 0; i < r.length(); i++) {
                        char c = r.charAt(i);
                        if (c != '%') { rb.append(c); continue; }
                        i++;
                        char d = i < r.length() ? r.charAt(i) : '%';
                        if (d >= '0' && d <= '9') rb.append(d == '0' ? whole : LuaVM.tostr(m.capture(d - '1', st, e)));
                        else rb.append(d);
                    }
                    val = rb.toString();
                } else if (repl instanceof LuaTable) {
                    val = vm.index(repl, m.capture(0, st, e));
                } else if (repl instanceof LuaFunction) {
                    int nc = m.numCaptures(true);
                    Object[] ca = new Object[nc];
                    for (int i = 0; i < nc; i++) ca[i] = m.capture(i, st, e);
                    val = LuaVM.first(((LuaFunction) repl).call(vm, ca));
                } else throw new LuaError("bad argument #3 to 'gsub' (string/function/table expected)");
                sb.append(val == null || Boolean.FALSE.equals(val) ? whole : LuaVM.tostr(val));
            }
            if (e != -1 && e > s) s = e;
            else if (s < src.length()) sb.append(src.charAt(s++));
            else break;
            if (anchor) break;
        }
        if (s < src.length()) sb.append(src, s, src.length());
        return ret(sb.toString(), n);
    }

    private static String format(String f, Object[] a) {
        StringBuilder sb = new StringBuilder();
        int ai = 1;
        for (int i = 0; i < f.length(); i++) {
            char c = f.charAt(i);
            if (c != '%') { sb.append(c); continue; }
            i++;
            if (i >= f.length()) throw new LuaError("invalid format string to 'format'");
            if (f.charAt(i) == '%') { sb.append('%'); continue; }
            int st = i;
            while (i < f.length() && "-+ #0123456789.".indexOf(f.charAt(i)) >= 0) i++;
            String spec = f.substring(st, i);
            char conv = f.charAt(i);
            switch (conv) {
                case 'd': case 'i': case 'u':
                    sb.append(String.format("%" + spec + "d", (long) num(a, ai++, "format"))); break;
                case 'x': sb.append(String.format("%" + spec + "x", (long) num(a, ai++, "format"))); break;
                case 'X': sb.append(String.format("%" + spec + "X", (long) num(a, ai++, "format"))); break;
                case 'c': sb.append((char) (int) num(a, ai++, "format")); break;
                case 'f': case 'e': case 'E':
                    sb.append(String.format("%" + spec + conv, num(a, ai++, "format"))); break;
                case 'g': case 'G': {
                    double d = num(a, ai++, "format");
                    sb.append(spec.isEmpty() ? LuaVM.fmtNum(d) : String.format("%" + spec + "f", d)); break;
                }
                case 's': {
                    String s = LuaVM.tostr(arg(a, ai++));
                    sb.append(spec.isEmpty() ? s : String.format("%" + spec + "s", s)); break;
                }
                default: throw new LuaError("invalid option '%" + conv + "' to 'format'");
            }
        }
        return sb.toString();
    }
}
