package bw.lua;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Small evaluator for the Lua source snippets the scripts pass to loadstring
 * (e.g. "return Foo:new()", "return gBattleEngine.mX", "X = nil", "if ... then ... end").
 * Supports expressions, calls, method calls, table constructors, assignment, local, return, if/while.
 */
final class LuaEval {
    interface Node { Object[] eval(Scope s); }
    interface Expr { Object eval(Scope s); }

    static final class Scope {
        final LuaVM vm; final HashMap<String, Object[]> locals = new HashMap<>();
        Object[] ret;
        boolean returned;
        Scope(LuaVM vm) { this.vm = vm; }
    }

    private final String src; private int pos; private final LuaVM vm;
    private LuaEval(LuaVM vm, String src) { this.vm = vm; this.src = src; }

    static LuaFunction compile(LuaVM vm, String src) {
        LuaEval p = new LuaEval(vm, src);
        List<Stmt> body = p.block();
        p.skip();
        if (p.pos < src.length()) throw new LuaError("[string]: unexpected symbol near '" + src.charAt(p.pos) + "'");
        return (v, args) -> {
            Scope s = new Scope(v);
            for (Stmt st : body) { st.run(s); if (s.returned) return s.ret; }
            return new Object[0];
        };
    }

    interface Stmt { void run(Scope s); }

    // ------------------------------------------------------------ lexer helpers
    private void skip() {
        for (;;) {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
            if (src.startsWith("--", pos)) { while (pos < src.length() && src.charAt(pos) != '\n') pos++; } else return;
        }
    }
    private boolean peek(String t) {
        skip();
        if (!src.startsWith(t, pos)) return false;
        if (Character.isLetter(t.charAt(0))) {
            int e = pos + t.length();
            return e >= src.length() || !(Character.isLetterOrDigit(src.charAt(e)) || src.charAt(e) == '_');
        }
        return true;
    }
    private boolean accept(String t) { if (peek(t)) { pos += t.length(); return true; } return false; }
    private void expect(String t) { if (!accept(t)) throw new LuaError("[string]: '" + t + "' expected near position " + pos); }
    private String name() {
        skip();
        int st = pos;
        while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) pos++;
        if (st == pos) throw new LuaError("[string]: <name> expected near position " + pos);
        return src.substring(st, pos);
    }
    private static final java.util.Set<String> KW = java.util.Set.of("and", "or", "not", "nil", "true", "false", "return", "local",
        "function", "end", "if", "then", "else", "elseif", "while", "do", "for", "in", "repeat", "until", "break");

    // ------------------------------------------------------------ statements
    private List<Stmt> block() {
        List<Stmt> out = new ArrayList<>();
        for (;;) {
            skip();
            if (pos >= src.length() || peek("end") || peek("else") || peek("elseif") || peek("until")) return out;
            if (accept(";")) continue;
            if (accept("return")) {
                List<Expr> es = new ArrayList<>();
                skip();
                if (pos < src.length() && !peek("end") && !peek("else") && !peek("elseif") && !peek(";")) es = exprList();
                accept(";");
                final List<Expr> fes = es;
                out.add(s -> { s.ret = evalList(fes, s); s.returned = true; });
                return out;
            }
            if (accept("local")) {
                List<String> names = new ArrayList<>();
                do names.add(name()); while (accept(","));
                List<Expr> es = new ArrayList<>();
                if (accept("=")) es = exprList();
                final List<Expr> fes = es;
                out.add(s -> { Object[] v = evalList(fes, s); for (int i = 0; i < names.size(); i++) s.locals.put(names.get(i), new Object[]{i < v.length ? v[i] : null}); });
                continue;
            }
            if (accept("if")) {
                Expr c = expr(); expect("then");
                List<Stmt> t = block(), e = new ArrayList<>();
                if (accept("elseif")) e = List.of(ifTail());
                else if (accept("else")) e = block();
                expect("end");
                final List<Stmt> fe = e;
                out.add(s -> runAll(LuaVM.truthy(c.eval(s)) ? t : fe, s));
                continue;
            }
            if (accept("while")) {
                Expr c = expr(); expect("do"); List<Stmt> b = block(); expect("end");
                out.add(s -> { while (LuaVM.truthy(c.eval(s)) && !s.returned) runAll(b, s); });
                continue;
            }
            if (accept("do")) { List<Stmt> b = block(); expect("end"); out.add(s -> runAll(b, s)); continue; }
            out.add(simple());
        }
    }

    private Stmt ifTail() {   // after consuming "else" of "elseif"
        Expr c = expr(); expect("then");
        List<Stmt> t = block(), e = new ArrayList<>();
        if (accept("elseif")) e = List.of(ifTail());
        else if (accept("else")) e = block();
        final List<Stmt> fe = e;
        return s -> runAll(LuaVM.truthy(c.eval(s)) ? t : fe, s);
    }

    private static void runAll(List<Stmt> l, Scope s) { for (Stmt st : l) { st.run(s); if (s.returned) return; } }

    private Stmt simple() {
        Expr first = suffixed();
        if (peek("=") || peek(",")) {
            List<Expr> targets = new ArrayList<>(); targets.add(first);
            while (accept(",")) targets.add(suffixed());
            expect("=");
            List<Expr> es = exprList();
            return s -> {
                Object[] v = evalList(es, s);
                for (int i = 0; i < targets.size(); i++) assign(targets.get(i), i < v.length ? v[i] : null, s);
            };
        }
        return s -> first.eval(s);
    }

    // assignment targets are expressions produced by suffixed(); they register themselves in ASSIGN
    private final java.util.IdentityHashMap<Expr, Object[]> targets = new java.util.IdentityHashMap<>();
    private void assign(Expr t, Object val, Scope s) {
        Object[] d = targets.get(t);
        if (d == null) throw new LuaError("[string]: cannot assign");
        if (d[0] instanceof String) {
            String n = (String) d[0];
            Object[] cell = s.locals.get(n);
            if (cell != null) cell[0] = val;
            else if (n.length() > 1 && n.charAt(0) == 'm' && Character.isUpperCase(n.charAt(1))) throw new LuaError("[string]: member assignment needs self");
            else s.vm.setindex(s.vm.globals, n, val);
        } else {
            Expr obj = (Expr) d[0]; Expr key = (Expr) d[1];
            s.vm.setindex(obj.eval(s), key.eval(s), val);
        }
    }

    // ------------------------------------------------------------ expressions
    private List<Expr> exprList() { List<Expr> l = new ArrayList<>(); l.add(expr()); while (accept(",")) l.add(expr()); return l; }

    private final java.util.IdentityHashMap<Expr, Boolean> multi = new java.util.IdentityHashMap<>();
    private final java.util.IdentityHashMap<Expr, MultiExpr> multiImpl = new java.util.IdentityHashMap<>();
    interface MultiExpr { Object[] evalMulti(Scope s); }

    private Object[] evalList(List<Expr> es, Scope s) {
        ArrayList<Object> out = new ArrayList<>();
        for (int i = 0; i < es.size(); i++) {
            Expr e = es.get(i);
            MultiExpr m = multiImpl.get(e);
            if (m != null && i == es.size() - 1) { for (Object o : m.evalMulti(s)) out.add(o); }
            else out.add(e.eval(s));
        }
        return out.toArray();
    }

    private Expr expr() { return orExpr(); }
    private Expr orExpr() {
        Expr l = andExpr();
        while (peek("or")) { pos += 2; Expr a = l, b = andExpr(); l = s -> { Object x = a.eval(s); return LuaVM.truthy(x) ? x : b.eval(s); }; }
        return l;
    }
    private Expr andExpr() {
        Expr l = cmpExpr();
        while (peek("and")) { pos += 3; Expr a = l, b = cmpExpr(); l = s -> { Object x = a.eval(s); return !LuaVM.truthy(x) ? x : b.eval(s); }; }
        return l;
    }
    private Expr cmpExpr() {
        Expr l = concatExpr();
        for (;;) {
            skip();
            String op = null;
            for (String o : new String[]{"==", "~=", "<=", ">=", "<", ">"}) if (src.startsWith(o, pos)) { op = o; break; }
            if (op == null) return l;
            pos += op.length();
            Expr a = l, b = concatExpr(); final String fop = op;
            l = s -> {
                Object x = a.eval(s), y = b.eval(s);
                switch (fop) {
                    case "==": return s.vm.equal(x, y);
                    case "~=": return !s.vm.equal(x, y);
                    case "<": return s.vm.lessThan(x, y);
                    case ">": return s.vm.lessThan(y, x);
                    case "<=": return s.vm.lessEqual(x, y);
                    default: return s.vm.lessEqual(y, x);
                }
            };
        }
    }
    private Expr concatExpr() {
        Expr l = addExpr();
        skip();
        if (src.startsWith("..", pos) && !src.startsWith("...", pos)) { pos += 2; Expr a = l, b = concatExpr(); return s -> s.vm.concat(a.eval(s), b.eval(s)); }
        return l;
    }
    private Expr addExpr() {
        Expr l = mulExpr();
        for (;;) {
            skip();
            if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-') && !src.startsWith("--", pos)) {
                int op = src.charAt(pos++) == '+' ? LuaVM.ADD : LuaVM.SUB;
                Expr a = l, b = mulExpr(); l = s -> s.vm.arith(op, a.eval(s), b.eval(s));
            } else return l;
        }
    }
    private Expr mulExpr() {
        Expr l = unary();
        for (;;) {
            skip();
            if (pos < src.length() && "*/%".indexOf(src.charAt(pos)) >= 0) {
                char c = src.charAt(pos++);
                int op = c == '*' ? LuaVM.MUL : c == '/' ? LuaVM.DIV : LuaVM.MOD;
                Expr a = l, b = unary(); l = s -> s.vm.arith(op, a.eval(s), b.eval(s));
            } else return l;
        }
    }
    private Expr unary() {
        if (accept("not")) { Expr e = unary(); return s -> !LuaVM.truthy(e.eval(s)); }
        skip();
        if (pos < src.length() && src.charAt(pos) == '-' && !src.startsWith("--", pos)) { pos++; Expr e = unary(); return s -> s.vm.arith(LuaVM.SUB, 0, e.eval(s)); }
        if (accept("#")) { Expr e = unary(); return s -> { Object o = e.eval(s); return o instanceof LuaTable ? (Object) ((LuaTable) o).length() : (Object) ((String) o).length(); }; }
        return power();
    }
    private Expr power() {
        Expr b = suffixed();
        skip();
        if (pos < src.length() && src.charAt(pos) == '^') { pos++; Expr e = unary(); return s -> s.vm.arith(LuaVM.POW, b.eval(s), e.eval(s)); }
        return b;
    }

    private Expr suffixed() {
        Expr e = primary();
        for (;;) {
            skip();
            if (pos >= src.length()) return e;
            char c = src.charAt(pos);
            if (c == '.' && !src.startsWith("..", pos)) {
                pos++; String n = name(); final Expr o = e;
                Expr nx = s -> s.vm.index(o.eval(s), n);
                targets.put(nx, new Object[]{o, (Expr) s -> n});
                e = nx;
            } else if (c == '[') {
                pos++; Expr k = expr(); expect("]"); final Expr o = e;
                Expr nx = s -> s.vm.index(o.eval(s), k.eval(s));
                targets.put(nx, new Object[]{o, k});
                e = nx;
            } else if (c == ':') {
                pos++; String n = name(); List<Expr> args = callArgs(); final Expr o = e;
                MultiExpr m = s -> { Object self = o.eval(s); Object f = s.vm.index(self, n);
                    Object[] a = evalList(args, s); Object[] full = new Object[a.length + 1]; full[0] = self; System.arraycopy(a, 0, full, 1, a.length);
                    return s.vm.call(f, full); };
                e = multiOf(m);
            } else if (c == '(' || c == '"' || c == '\'' || c == '{') {
                List<Expr> args = callArgs(); final Expr f = e;
                MultiExpr m = s -> s.vm.call(f.eval(s), evalList(args, s));
                e = multiOf(m);
            } else return e;
        }
    }

    private Expr multiOf(MultiExpr m) {
        Expr x = s -> { Object[] r = m.evalMulti(s); return r.length > 0 ? r[0] : null; };
        multiImpl.put(x, m);
        return x;
    }

    private List<Expr> callArgs() {
        skip();
        if (accept("(")) { List<Expr> l = new ArrayList<>(); if (!accept(")")) { l = exprList(); expect(")"); } return l; }
        List<Expr> l = new ArrayList<>(); l.add(primary()); return l;
    }

    private Expr primary() {
        skip();
        if (pos >= src.length()) throw new LuaError("[string]: unexpected end of source");
        char c = src.charAt(pos);
        if (c == '(') { pos++; Expr e = expr(); expect(")"); return s -> e.eval(s); }
        if (c == '"' || c == '\'') { String str = string(); return s -> str; }
        if (c == '{') return table();
        if (Character.isDigit(c) || (c == '.' && pos + 1 < src.length() && Character.isDigit(src.charAt(pos + 1)))) {
            int st = pos;
            while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '.')) pos++;
            String t = src.substring(st, pos);
            Object v = t.matches("-?\\d+") ? (Object) Integer.parseInt(t) : (Object) Double.parseDouble(t);
            return s -> v;
        }
        String n = name();
        switch (n) {
            case "nil": return s -> null;
            case "true": return s -> Boolean.TRUE;
            case "false": return s -> Boolean.FALSE;
            default: break;
        }
        if (KW.contains(n)) throw new LuaError("[string]: unexpected symbol near '" + n + "'");
        Expr e = s -> { Object[] cell = s.locals.get(n); if (cell != null) return cell[0]; return s.vm.index(s.vm.globals, n); };
        targets.put(e, new Object[]{n});
        return e;
    }

    private String string() {
        char q = src.charAt(pos++);
        StringBuilder sb = new StringBuilder();
        while (pos < src.length() && src.charAt(pos) != q) {
            char c = src.charAt(pos++);
            if (c == '\\' && pos < src.length()) {
                char d = src.charAt(pos++);
                sb.append(d == 'n' ? '\n' : d == 't' ? '\t' : d == 'r' ? '\r' : d);
            } else sb.append(c);
        }
        pos++;
        return sb.toString();
    }

    private Expr table() {
        expect("{");
        List<Object[]> items = new ArrayList<>();   // {keyExpr or null, valueExpr}
        while (!accept("}")) {
            skip();
            int save = pos;
            Object[] it;
            if (pos < src.length() && src.charAt(pos) == '[') {
                pos++; Expr k = expr(); expect("]"); expect("="); it = new Object[]{k, expr()};
            } else {
                boolean named = false; String n = null;
                if (Character.isLetter(src.charAt(pos)) || src.charAt(pos) == '_') {
                    n = name(); skip();
                    named = pos < src.length() && src.charAt(pos) == '=' && !src.startsWith("==", pos);
                    if (!named) pos = save;
                }
                if (named) { pos++; final String fn = n; it = new Object[]{(Expr) s -> fn, expr()}; }
                else it = new Object[]{null, expr()};
            }
            items.add(it);
            if (!accept(",") && !accept(";")) { expect("}"); break; }
        }
        return s -> {
            LuaTable t = new LuaTable(); int idx = 0;
            for (int i = 0; i < items.size(); i++) {
                Object[] it = items.get(i);
                if (it[0] != null) t.put(((Expr) it[0]).eval(s), ((Expr) it[1]).eval(s));
                else {
                    Expr ve = (Expr) it[1];
                    MultiExpr m = multiImpl.get(ve);
                    if (m != null && i == items.size() - 1) for (Object o : m.evalMulti(s)) t.put(idx++, o);
                    else t.put(idx++, ve.eval(s));
                }
            }
            return t;
        };
    }
}
