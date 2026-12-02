package bw.lua;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Interpreter for the modified Lua 5.0.2 VM of Bookworm Adventures Deluxe.
 * Opcode semantics were recovered from the original interpreter (see analysis/LUC_FORMAT_NOTES.md).
 */
public final class LuaVM {
    public final LuaTable globals = new LuaTable();
    /** executing Lua functions, innermost last (used by debug.getinfo) */
    private Proto[] callStack = new Proto[256];
    private int depth;

    /** source name of the Lua function at the given level (1 = the function that called the native), or null */
    public Proto protoAtLevel(int level) {
        int i = depth - level;
        return i >= 0 && i < depth ? callStack[i] : null;
    }
    public LuaTable stringLib;
    /** called for each GETGLOBAL miss (diagnostics hook, may be null). */
    public java.util.function.Consumer<String> missingGlobalHook;
    /** called after every assignment to a real global (engine uses it to link gMiniGame to the Board widget) */
    public java.util.function.BiConsumer<String, Object> globalSetHook;

    // canonical opcodes
    static final int MOVE = 0, LOADK = 1, LOADBOOL = 2, LOADNIL = 3, GETUPVAL = 4, GETGLOBAL = 5, GETTABLE = 6,
            SETGLOBAL = 7, SETUPVAL = 8, SETTABLE = 9, NEWTABLE = 10, SELF = 11, ADD = 12, SUB = 13, MUL = 14,
            DIV = 15, POW = 16, MOD = 17, UNM = 18, NOT = 19, LEN = 20, CONCAT = 21, JMP = 22, EQ = 23, LT = 24,
            LE = 25, TEST = 26, CALL = 27, TAILCALL = 28, RETURN = 29, FOR = 30, TFORLOOP = 31, TFORPREP = 32,
            SETLIST = 33, SETLISTO = 34, CLOSE = 35, CLOSURE = 36, TOINT = 37, GETTABLE_M = 38,
            GETGLOBAL_S = 39, SETGLOBAL_S = 40, SELF_G = 41, CALL_NS = 42;

    /** file opcode slot (0..48) -> canonical opcode. */
    static final int[] CANON = new int[64];
    static {
        Arrays.fill(CANON, -1);
        int[][] m = {
            {0, MOVE}, {1, LOADK}, {2, LOADBOOL}, {3, LOADNIL}, {4, GETUPVAL}, {5, GETGLOBAL}, {6, GETTABLE},
            {7, SETGLOBAL}, {8, SETUPVAL}, {9, SETTABLE}, {10, NEWTABLE}, {11, SELF}, {12, ADD}, {13, SUB},
            {14, MUL}, {15, DIV}, {16, POW}, {17, MOD}, {18, UNM}, {19, NOT}, {20, LEN}, {21, CONCAT}, {22, JMP},
            {23, EQ}, {24, LT}, {25, LE}, {26, TEST}, {27, CALL}, {28, CALL}, {29, RETURN}, {30, FOR},
            {31, TFORLOOP}, {32, TFORPREP}, {33, SETLIST}, {34, SETLISTO}, {35, CLOSE}, {36, GETTABLE_M},
            {37, SETGLOBAL}, {38, SETTABLE}, {39, SETGLOBAL}, {40, SETTABLE}, {41, SETGLOBAL_S}, {42, GETGLOBAL_S},
            {43, SELF_G}, {44, CALL_NS}, {45, CALL_NS}, {46, TOINT}, {48, CLOSURE}};
        for (int[] e : m) CANON[e[0]] = e[1];
    }

    static final class Frame { Object[] R; }

    static final class UpVal {
        Frame f; int idx; Object closed; boolean open = true;
        Object get() { return open ? f.R[idx] : closed; }
        void set(Object v) { if (open) f.R[idx] = v; else closed = v; }
        void close() { if (open) { closed = f.R[idx]; open = false; f = null; } }
    }

    public static final class Closure implements LuaFunction {
        public final Proto p; final UpVal[] up;
        Closure(Proto p, UpVal[] up) { this.p = p; this.up = up; }
        public Object[] call(LuaVM vm, Object[] args) { return vm.execute(this, args); }
    }

    public Closure load(byte[] chunk) { Proto p = Undump.load(chunk); return new Closure(p, new UpVal[p.nups]); }

    private Object getGlobal(String key) {
        Object v = globals.get(key);
        if (v == null) {
            if (globals.meta != null) v = index(globals, key);
            if (v == null && missingGlobalHook != null) missingGlobalHook.accept(key);
        }
        return v;
    }

    public Object[] call(Object f, Object... args) {
        if (f instanceof Closure) return ((Closure) f).call(this, args);
        if (f instanceof LuaFunction) {
            try { return ((LuaFunction) f).call(this, args); }
            catch (LuaError e) { throw e; }
            catch (RuntimeException e) {   // host bug or bad script argument: report as a Lua error with the Lua call chain
                StackTraceElement[] st = e.getStackTrace();
                throw new LuaError("native function failed: " + e + (st.length > 0 ? " at " + st[0] : ""));
            }
        }
        Object h = metaGet(f, "__call");
        if (h instanceof LuaFunction) {
            Object[] a = new Object[args.length + 1];
            a[0] = f; System.arraycopy(args, 0, a, 1, args.length);
            return ((LuaFunction) h).call(this, a);
        }
        throw new LuaError("attempt to call a " + typeName(f) + " value");
    }

    // ---------------------------------------------------------------- execution
    Object[] execute(Closure cl, Object[] args) {
        final Proto p = cl.p;
        final int[] code = p.code;
        final Object[] K = p.k;
        final Frame fr = new Frame();
        Object[] R = fr.R = new Object[p.maxStack + 16];
        final int np = p.nparams;
        System.arraycopy(args, 0, R, 0, Math.min(np, args.length));
        if (p.isVararg != 0) {
            LuaTable t = new LuaTable();
            for (int i = np; i < args.length; i++) t.put(i - np, args[i]);
            t.put("n", Math.max(0, args.length - np));
            R[np] = t;
        }
        ArrayList<UpVal> open = null;
        int pc = 0, top = 0, lastMove = 0;
        if (depth == callStack.length) callStack = Arrays.copyOf(callStack, depth * 2);
        callStack[depth++] = p;
        try {
            for (;;) {
                final int i = code[pc++];
                final int op = CANON[i & 63];
                final int A = i >>> 24;
                switch (op) {
                    case MOVE: R[A] = R[(i >>> 15) & 511]; lastMove = A; break;
                    case LOADK: R[A] = K[(i >>> 6) & 0x3FFFF]; break;
                    case LOADBOOL: R[A] = ((i >>> 15) & 511) != 0; if (((i >>> 6) & 511) != 0) pc++; break;
                    case LOADNIL: for (int j = A, e = (i >>> 15) & 511; j <= e; j++) R[j] = null; break;
                    case GETUPVAL: R[A] = cl.up[(i >>> 15) & 511].get(); break;
                    case SETUPVAL: cl.up[(i >>> 15) & 511].set(R[A]); break;
                    case GETGLOBAL: {
                        int bx = (i >>> 6) & 0x3FFFF;
                        Object key = K[bx];
                        R[A] = getGlobal((String) key);
                        break;
                    }
                    case GETGLOBAL_S: {   // slot 42: mXxx names are members of the method's self, anything else is a global
                        int bx = (i >>> 6) & 0x3FFFF;
                        Object key = K[bx];
                        if (p.kMember[bx] && R[0] instanceof LuaTable) R[A] = index(R[0], key);
                        else R[A] = getGlobal((String) key);
                        break;
                    }
                    case SETGLOBAL_S: {   // slot 41: same rule for assignment
                        int bx = (i >>> 6) & 0x3FFFF;
                        if (p.kMember[bx] && R[0] instanceof LuaTable) setindex(R[0], K[bx], R[A]); else setindex(globals, K[bx], R[A]);
                        break;
                    }
                    case SETGLOBAL: {
                        int bx = (i >>> 6) & 0x3FFFF;
                        setindex(globals, K[bx], R[A]);
                        if (globalSetHook != null) globalSetHook.accept((String) K[bx], R[A]);
                        break;
                    }
                    case GETTABLE: {
                        int c = (i >>> 6) & 511;
                        R[A] = index(R[(i >>> 15) & 511], c >= 250 ? K[c - 250] : R[c]);
                        break;
                    }
                    case GETTABLE_M: {
                        // slot 36: R(A+1) := R(dest of the last MOVE); R(A) := R(B)[RK(C)]  (verified in the exe at 0x4E15D3)
                        R[A + 1] = R[lastMove];
                        int c = (i >>> 6) & 511;
                        R[A] = index(R[(i >>> 15) & 511], c >= 250 ? K[c - 250] : R[c]);
                        break;
                    }
                    case SETTABLE: {
                        int b = (i >>> 15) & 511, c = (i >>> 6) & 511;
                        setindex(R[A], b >= 250 ? K[b - 250] : R[b], c >= 250 ? K[c - 250] : R[c]);
                        break;
                    }
                    case NEWTABLE: R[A] = new LuaTable(); break;
                    case SELF: {
                        int c = (i >>> 6) & 511;
                        Object o = R[(i >>> 15) & 511];
                        R[A + 1] = o;
                        R[A] = index(o, c >= 250 ? K[c - 250] : R[c]);
                        break;
                    }
                    case SELF_G: {        // slot 43: like SELF, but a missing member falls back to the global (paired with CALL_NS)
                        int c = (i >>> 6) & 511;
                        Object o = R[(i >>> 15) & 511];
                        R[A + 1] = o;
                        Object key = c >= 250 ? K[c - 250] : R[c];
                        Object f = (o instanceof LuaTable || o instanceof LuaObject) ? index(o, key) : null;
                        R[A] = f != null ? f : getGlobal(LuaVM.tostr(key));
                        break;
                    }
                    case ADD: case SUB: case MUL: case DIV: case POW: case MOD: {
                        int b = (i >>> 15) & 511, c = (i >>> 6) & 511;
                        R[A] = arith(op, b >= 250 ? K[b - 250] : R[b], c >= 250 ? K[c - 250] : R[c]);
                        break;
                    }
                    case UNM: {
                        Object x = R[(i >>> 15) & 511];
                        if (x instanceof Integer) R[A] = -(Integer) x;
                        else if (x instanceof Double) R[A] = -(Double) x;
                        else {
                            Number n = toNumber(x);
                            if (n != null) R[A] = n instanceof Integer ? (Object) (-(Integer) n) : (Object) (-n.doubleValue());
                            else {
                                Object h = metaGet(x, "__unm");
                                if (h == null) throw new LuaError("attempt to perform arithmetic on a " + typeName(x) + " value");
                                R[A] = first(call(h, x, x));
                            }
                        }
                        break;
                    }
                    case TOINT: {
                        Object x = R[(i >>> 15) & 511];
                        if (x instanceof Integer) R[A] = x;
                        else {
                            Number n = toNumber(x);
                            if (n == null) throw new LuaError("attempt to perform arithmetic on a " + typeName(x) + " value");
                            R[A] = n instanceof Integer ? n : (Object) (int) n.doubleValue();
                        }
                        break;
                    }
                    case NOT: { Object x = R[(i >>> 15) & 511]; R[A] = x == null || Boolean.FALSE.equals(x); break; }
                    case LEN: {
                        Object x = R[(i >>> 15) & 511];
                        if (x instanceof LuaTable) R[A] = ((LuaTable) x).length();
                        else if (x instanceof String) R[A] = ((String) x).length();
                        else {
                            Object h = metaGet(x, "__len");
                            if (h == null) throw new LuaError("attempt to get length of a " + typeName(x) + " value");
                            R[A] = first(call(h, x));
                        }
                        break;
                    }
                    case CONCAT: {
                        int b = (i >>> 15) & 511, c = (i >>> 6) & 511;
                        Object r = R[c];
                        for (int j = c - 1; j >= b; j--) r = concat(R[j], r);
                        R[A] = r;
                        break;
                    }
                    case JMP: pc += ((i >>> 6) & 0x3FFFF) - 131071; break;
                    case EQ: case LT: case LE: {
                        int b = (i >>> 15) & 511, c = (i >>> 6) & 511;
                        Object x = b >= 250 ? K[b - 250] : R[b], y = c >= 250 ? K[c - 250] : R[c];
                        boolean res = op == EQ ? equal(x, y) : op == LT ? lessThan(x, y) : lessEqual(x, y);
                        // this VM jumps when (result == A); stock Lua 5.0 is the opposite.
                        if (res == (A != 0)) pc += ((code[pc] >>> 6) & 0x3FFFF) - 131071 + 1; else pc++;
                        break;
                    }
                    case TEST: {
                        Object x = R[(i >>> 15) & 511];
                        boolean isFalse = x == null || Boolean.FALSE.equals(x);
                        if (isFalse == (((i >>> 6) & 511) != 0)) pc++;
                        else { R[A] = x; pc += ((code[pc] >>> 6) & 0x3FFFF) - 131071 + 1; }
                        break;
                    }
                    case CALL_NS: {
                        // slots 44/45 follow SELF slot 43: pass the object only if the callee is a method
                        // (Lua function whose first local is "self"); plain functions/natives do not receive it.
                        int b = (i >>> 15) & 511, c = (i >>> 6) & 511;
                        int total = b != 0 ? b - 1 : top - A - 1;
                        Object fn = R[A];
                        boolean passSelf = fn instanceof Closure && ((Closure) fn).p.isMethod;
                        int n = passSelf ? total : Math.max(0, total - 1);
                        Object[] a = new Object[n];
                        System.arraycopy(R, passSelf ? A + 1 : A + 2, a, 0, n);
                        if (fn == null) throw new LuaError("attempt to call a nil value (" + describe(p, pc - 1, A) + ")");
                        Object[] res = call(fn, a);
                        if (c == 0) {
                            if (A + res.length + 1 > R.length) fr.R = R = Arrays.copyOf(R, A + res.length + 16);
                            System.arraycopy(res, 0, R, A, res.length);
                            top = A + res.length;
                        } else {
                            int want = c - 1;
                            for (int j = 0; j < want; j++) R[A + j] = j < res.length ? res[j] : null;
                        }
                        break;
                    }
                    case CALL: case TAILCALL: {
                        int b = (i >>> 15) & 511, c = (i >>> 6) & 511;
                        int n = b != 0 ? b - 1 : top - A - 1;
                        Object[] a = new Object[n];
                        System.arraycopy(R, A + 1, a, 0, n);
                        if (R[A] == null) throw new LuaError("attempt to call a nil value (" + describe(p, pc - 1, A) + ")");
                        Object[] res = call(R[A], a);
                        if (op == TAILCALL) return res;
                        if (c == 0) {
                            if (A + res.length + 1 > R.length) fr.R = R = Arrays.copyOf(R, A + res.length + 16);
                            System.arraycopy(res, 0, R, A, res.length);
                            top = A + res.length;
                        } else {
                            int want = c - 1;
                            for (int j = 0; j < want; j++) R[A + j] = j < res.length ? res[j] : null;
                        }
                        break;
                    }
                    case RETURN: {
                        int b = (i >>> 15) & 511;
                        int n = b != 0 ? b - 1 : top - A;
                        Object[] res = new Object[n];
                        System.arraycopy(R, A, res, 0, n);
                        return res;
                    }
                    case FOR: {
                        Object idx = R[A], lim = R[A + 1], stp = R[A + 2];
                        boolean cont;
                        Object nidx;
                        if (idx instanceof Integer && lim instanceof Integer && stp instanceof Integer) {
                            int s = (Integer) stp, v = (Integer) idx + s;
                            cont = s > 0 ? v <= (Integer) lim : v >= (Integer) lim;
                            nidx = v;
                        } else {
                            Number a0 = toNumber(idx), l0 = toNumber(lim), s0 = toNumber(stp);
                            if (a0 == null) throw new LuaError("'for' initial value must be a number");
                            if (l0 == null) throw new LuaError("'for' limit must be a number");
                            if (s0 == null) throw new LuaError("'for' step must be a number");
                            double s = s0.doubleValue(), v = a0.doubleValue() + s;
                            cont = s > 0 ? v <= l0.doubleValue() : v >= l0.doubleValue();
                            nidx = v;
                        }
                        if (cont) { R[A] = nidx; pc += ((i >>> 6) & 0x3FFFF) - 131071; }
                        break;
                    }
                    case TFORPREP: {
                        if (R[A] instanceof LuaTable) { R[A + 1] = R[A]; R[A] = globals.get("next"); }
                        pc += ((i >>> 6) & 0x3FFFF) - 131071;
                        break;
                    }
                    case TFORLOOP: {
                        // verified against the original (0x4E2619): C+1 results land in R(A+2..A+2+C);
                        // R(A+2) is the control (key), R(A+3).. are the visible loop variables.
                        int c = (i >>> 6) & 511;
                        Object[] res = call(R[A], R[A + 1], R[A + 2]);
                        for (int j = 0; j <= c; j++) R[A + 2 + j] = j < res.length ? res[j] : null;
                        if (R[A + 2] != null) pc += ((code[pc] >>> 6) & 0x3FFFF) - 131071 + 1;
                        else pc++;
                        break;
                    }
                    case SETLIST: case SETLISTO: {
                        int bc = (i >>> 6) & 0x3FFFF;
                        int n = op == SETLIST ? (bc & 31) + 1 : top - A - 1;
                        int base = (bc >> 5) * 32;
                        LuaTable t = (LuaTable) R[A];
                        for (int j = 1; j <= n; j++) t.put(base + j - 1, R[A + j]);
                        break;
                    }
                    case CLOSE: if (open != null) closeUpvals(open, A); break;
                    case CLOSURE: {
                        Proto np2 = p.protos[(i >>> 6) & 0x3FFFF];
                        UpVal[] ups = new UpVal[np2.nups];
                        for (int j = 0; j < np2.nups; j++) {
                            int pi = code[pc++];
                            int b = (pi >>> 15) & 511;
                            if (CANON[pi & 63] == MOVE) {
                                UpVal found = null;
                                if (open == null) open = new ArrayList<>();
                                for (UpVal u : open) if (u.idx == b) { found = u; break; }
                                if (found == null) { found = new UpVal(); found.f = fr; found.idx = b; open.add(found); }
                                ups[j] = found;
                            } else ups[j] = cl.up[b];
                        }
                        R[A] = new Closure(np2, ups);
                        break;
                    }
                    default:
                        throw new LuaError("bad opcode " + (i & 63));
                }
            }
        } catch (LuaError e) {
            if (e.positioned) { if (e.trace.length() < 3000) e.trace.append("\n    at ").append(where(p, pc - 1)); throw e; }
            LuaError ne = new LuaError(where(p, pc - 1) + e.value, true);
            ne.trace.append("\n    at ").append(where(p, pc - 1));
            throw ne;
        } finally {
            depth--;
            if (open != null) closeUpvals(open, 0);
        }
    }

    /** names the value in register r for error messages (looks at the instruction that loaded it). */
    private static String describe(Proto p, int pc, int r) {
        for (int q = pc - 1; q >= 0 && q > pc - 12; q--) {
            int i = p.code[q];
            int op = CANON[i & 63], A = i >>> 24, C = (i >>> 6) & 511, Bx = (i >>> 6) & 0x3FFFF;
            if (A != r) continue;
            if (op == GETGLOBAL) return "global '" + p.k[Bx] + "'";
            if (op == GETGLOBAL_S) return "global '" + p.k[Bx] + "'";
            if ((op == GETTABLE || op == GETTABLE_M || op == SELF || op == SELF_G) && C >= 250) return ((op == SELF || op == SELF_G) ? "method '" : "field '") + p.k[C - 250] + "'";
            return "register " + r;
        }
        return "register " + r;
    }

    private static void closeUpvals(ArrayList<UpVal> open, int level) {
        for (int j = open.size() - 1; j >= 0; j--) {
            UpVal u = open.get(j);
            if (u.idx >= level) { u.close(); open.remove(j); }
        }
    }

    private static String where(Proto p, int pc) {
        int line = pc >= 0 && pc < p.lineInfo.length ? p.lineInfo[pc] : 0;
        return (p.source == null ? "?" : p.source.startsWith("@") ? p.source.substring(1) : p.source) + ":" + line + ": ";
    }

    // ---------------------------------------------------------------- values
    public static Object first(Object[] r) { return r.length > 0 ? r[0] : null; }

    public static String typeName(Object o) {
        if (o == null) return "nil";
        if (o instanceof Boolean) return "boolean";
        if (o instanceof Integer || o instanceof Double) return "number";
        if (o instanceof String) return "string";
        if (o instanceof LuaTable) return "table";
        if (o instanceof LuaFunction) return "function";
        return "userdata";
    }

    public static boolean truthy(Object o) { return !(o == null || Boolean.FALSE.equals(o)); }

    public static Number toNumber(Object o) {
        if (o instanceof Integer || o instanceof Double) return (Number) o;
        if (o instanceof String) {
            String s = ((String) o).trim();
            try {
                if (s.startsWith("0x") || s.startsWith("0X")) return (double) Long.parseLong(s.substring(2), 16);
                return Double.parseDouble(s);
            } catch (NumberFormatException e) { return null; }
        }
        return null;
    }

    public static String fmtNum(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return Long.toString((long) d);
        if (Double.isNaN(d)) return "nan";
        if (Double.isInfinite(d)) return d > 0 ? "inf" : "-inf";
        java.math.BigDecimal bd = new java.math.BigDecimal(d).round(new java.math.MathContext(14));
        int exp = bd.precision() - bd.scale() - 1;
        if (exp < -5 || exp >= 14) {
            String u = bd.unscaledValue().abs().toString().replaceAll("0+$", "");
            String m = u.length() > 1 ? u.charAt(0) + "." + u.substring(1) : u;
            return (d < 0 ? "-" : "") + m + "e" + (exp < 0 ? "-" : "+") + (Math.abs(exp) < 10 ? "0" : "") + Math.abs(exp);
        }
        String s = bd.toPlainString();
        if (s.indexOf('.') >= 0) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s;
    }

    public static String tostr(Object o) {
        if (o == null) return "nil";
        if (o instanceof String) return (String) o;
        if (o instanceof Integer) return o.toString();
        if (o instanceof Double) return fmtNum((Double) o);
        if (o instanceof Boolean) return o.toString();
        if (o instanceof LuaTable) return "table: 0x" + Integer.toHexString(System.identityHashCode(o));
        if (o instanceof LuaFunction) return "function: 0x" + Integer.toHexString(System.identityHashCode(o));
        return "userdata: 0x" + Integer.toHexString(System.identityHashCode(o));
    }

    private Object metaGet(Object o, String ev) {
        LuaTable m = o instanceof LuaTable ? ((LuaTable) o).meta : null;
        return m == null ? null : m.get(ev);
    }

    public Object index(Object o, Object k) {
        // every table has an implicit setprot(class, instance[, level]) in the original VM: it makes the
        // instance inherit the class (Bookworm's scripts build objects that way)
        if (o instanceof LuaTable && "setprot".equals(k)) {
            Object raw = ((LuaTable) o).get(k);
            if (raw != null) return raw;
            return SETPROT_FN;
        }
        LuaObject fb = null;                       // linked host object of the first table in the chain
        java.util.IdentityHashMap<Object, Boolean> seen = null;
        for (int loop = 0; loop < 1000; loop++) {
            if (o instanceof LuaTable) {
                LuaTable t = (LuaTable) o;
                // the class tables of this game inherit from their own metatable, so the chain can
                // cycle; a repeated table ends it, and this dialect looks the rest up in the globals
                // (the screens read self.mFadeVal, self.State_* and other _G constants that way)
                if (seen == null) seen = new java.util.IdentityHashMap<>();
                if (seen.put(t, Boolean.TRUE) != null)
                    return fb == null ? globalFallback(t, k) : fb.lookup(k);
                if (fb == null) fb = t.fallback;
                Object v = t.get(k);
                if (v != null) return v;
                LuaTable m = t.meta;
                if (m == null) return fb == null ? globalFallback(t, k) : fb.lookup(k);
                Object h = m.get("__index");
                if (h == null) return fb == null ? globalFallback(t, k) : fb.lookup(k);
                if (h instanceof LuaFunction) {
                    Object r = first(((LuaFunction) h).call(this, new Object[]{t, k}));
                    return r != null || fb == null ? r : fb.lookup(k);
                }
                o = h;
            } else if (o instanceof LuaObject) {
                return ((LuaObject) o).index(k);
            } else if (o instanceof String && stringLib != null) {
                return stringLib.get(k);
            } else {
                throw new LuaError("attempt to index a " + typeName(o) + " value" + (k instanceof String ? " (field '" + k + "')" : ""));
            }
        }
        throw new LuaError("loop in gettable");
    }

    private static final LuaFunction NOOP = (vm, a) -> new Object[0];

    /**
     * setprot(class, instance): the instance gets the class as its prototype.
     *
     * <p>The game's object model also lets an instance read constants that only exist as globals:
     * the screens test {@code self.State_MapSlideIn}, read {@code self.mFadeVal} and so on, and those
     * names live in {@code _G}. So the class ends its own chain at the globals table. Without this,
     * such a test silently compares nil and the branch it guards never runs.
     */
    public static void setProt(LuaVM vm, LuaTable cls, LuaTable inst) {
        if (inst.meta == null) inst.meta = new LuaTable();
        inst.meta.put("__index", cls);
        if (cls != vm.globals && cls != inst && (cls.meta == null || cls.meta.get("__index") == null)) {
            if (cls.meta == null) cls.meta = new LuaTable();
            cls.meta.put("__index", vm.globals);
        }
    }

    private static final LuaFunction SETPROT_FN = (vm, a) -> {
        if (a.length >= 2 && a[0] instanceof LuaTable && a[1] instanceof LuaTable && a[0] != a[1])
            setProt(vm, (LuaTable) a[0], (LuaTable) a[1]);
        return new Object[0];
    };

    /** final step of a field lookup: this build of Lua keeps the screens' fields and the constants
     *  they compare against in the same namespace, so a missing field is looked up in _G. */
    private Object globalFallback(LuaTable from, Object k) {
        if (from == globals || !(k instanceof String)) return null;
        return globals.get(k);
    }

    public void setindex(Object o, Object k, Object v) {
        // the shipped scripts contain assignments like `t.mAltarPAMS[i] = nil` on a nil field (typo for mAltarPAMs);
        // clearing something that does not exist is harmless, so do not raise an error for it.
        if (o == null && v == null) return;
        for (int loop = 0; loop < 100; loop++) {
            if (!(o instanceof LuaTable)) throw new LuaError("attempt to index a " + typeName(o) + " value" + (k instanceof String ? " (field '" + k + "')" : ""));
            LuaTable t = (LuaTable) o;
            LuaTable m = t.meta;
            Object h = m == null ? null : m.get("__newindex");
            if (h == null || t.get(k) != null) { t.put(k, v); return; }
            if (h instanceof LuaFunction) { ((LuaFunction) h).call(this, new Object[]{t, k, v}); return; }
            o = h;
        }
        throw new LuaError("loop in settable");
    }

    Object arith(int op, Object x, Object y) {
        if (x instanceof Integer && y instanceof Integer) {
            int a = (Integer) x, b = (Integer) y;
            switch (op) {
                case ADD: return a + b;
                case SUB: return a - b;
                case MUL: return a * b;
                case DIV: if (b == 0) throw new LuaError("attempt to divide by zero"); return a / b;
                case MOD: if (b == 0) throw new LuaError("attempt to perform 'n%%0'"); return a % b;
                default: return Math.pow(a, b);
            }
        }
        Number a = toNumber(x), b = toNumber(y);
        if (a == null || b == null) {
            String ev = op == ADD ? "__add" : op == SUB ? "__sub" : op == MUL ? "__mul" : op == DIV ? "__div" : op == MOD ? "__mod" : "__pow";
            Object h = metaGet(x, ev);
            if (h == null) h = metaGet(y, ev);
            if (h != null) return first(call(h, x, y));
            Object bad = a == null ? x : y;
            throw new LuaError("attempt to perform arithmetic on a " + typeName(bad) + " value");
        }
        double p = a.doubleValue(), q = b.doubleValue();
        switch (op) {
            case ADD: return p + q;
            case SUB: return p - q;
            case MUL: return p * q;
            case DIV: return p / q;
            case MOD: return p - Math.floor(p / q) * q;
            default: return Math.pow(p, q);
        }
    }

    Object concat(Object x, Object y) {
        if ((x instanceof String || x instanceof Integer || x instanceof Double)
                && (y instanceof String || y instanceof Integer || y instanceof Double)) return tostr(x) + tostr(y);
        Object h = metaGet(x, "__concat");
        if (h == null) h = metaGet(y, "__concat");
        if (h == null) throw new LuaError("attempt to concatenate a " + typeName(x instanceof String || x instanceof Number ? y : x) + " value");
        return first(call(h, x, y));
    }

    public boolean equal(Object x, Object y) {
        if (x == y) return true;
        if (x == null || y == null) return false;
        if ((x instanceof Integer || x instanceof Double) && (y instanceof Integer || y instanceof Double))
            return ((Number) x).doubleValue() == ((Number) y).doubleValue();
        if (x instanceof LuaTable && y instanceof LuaTable) {
            Object h = metaGet(x, "__eq");
            if (h != null && h == metaGet(y, "__eq")) return truthy(first(call(h, x, y)));
            return false;
        }
        return x.equals(y);
    }

    /** BW_DEBUG: names the values involved in a failed comparison */
    private static String dbg(Object x, Object y) {
        if (System.getenv("BW_DEBUG") == null) return "";
        StringBuilder sb = new StringBuilder(" [");
        for (Object o : new Object[]{x, y}) {
            if (o instanceof Closure) sb.append("closure ").append(((Closure) o).p.source).append(':')
                    .append(((Closure) o).p.lineDefined).append(' ');
            else sb.append(o).append(' ');
        }
        return sb.append(']').toString();
    }

    public boolean lessThan(Object x, Object y) {
        if (x instanceof Integer && y instanceof Integer) return (Integer) x < (Integer) y;
        if ((x instanceof Integer || x instanceof Double) && (y instanceof Integer || y instanceof Double))
            return ((Number) x).doubleValue() < ((Number) y).doubleValue();
        if (x instanceof String && y instanceof String) return ((String) x).compareTo((String) y) < 0;
        Object h = metaGet(x, "__lt");
        if (h == null) h = metaGet(y, "__lt");
        if (h != null) return truthy(first(call(h, x, y)));
        throw new LuaError("attempt to compare " + typeName(x) + " with " + typeName(y) + dbg(x, y));
    }

    public boolean lessEqual(Object x, Object y) {
        if (x instanceof Integer && y instanceof Integer) return (Integer) x <= (Integer) y;
        if ((x instanceof Integer || x instanceof Double) && (y instanceof Integer || y instanceof Double))
            return ((Number) x).doubleValue() <= ((Number) y).doubleValue();
        if (x instanceof String && y instanceof String) return ((String) x).compareTo((String) y) <= 0;
        Object h = metaGet(x, "__le");
        if (h == null) h = metaGet(y, "__le");
        if (h != null) return truthy(first(call(h, x, y)));
        h = metaGet(y, "__lt");
        if (h == null) h = metaGet(x, "__lt");
        if (h != null) return !truthy(first(call(h, y, x)));
        throw new LuaError("attempt to compare " + typeName(x) + " with " + typeName(y) + dbg(x, y));
    }
}
