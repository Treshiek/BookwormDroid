package bw.lua;

/**
 * Lua 5.0 pattern matcher, ported from lstrlib.c semantics because the scripts use string.find/gsub
 * with real patterns (character classes, sets, captures).
 */
final class LuaPattern {
    private static final int MAX_CAPTURES = 32;
    private static final int CAP_UNFINISHED = -1;
    private static final int CAP_POSITION = -2;

    private final String src;
    private final String pat;
    /** number of captures in the current attempt (0 = no captures, the whole match is result 0). */
    int level;
    /** where the successful match actually started (the scan may skip ahead of the requested start). */
    int matchStart;
    private final int[] capInit = new int[MAX_CAPTURES];
    private final int[] capLen = new int[MAX_CAPTURES];

    LuaPattern(String src, String pat) {
        this.src = src;
        this.pat = pat;
    }

    /** Returns the end index of the first match at or after {@code s}, or -1. */
    int match(int s, int anchor) {
        for (int st = s; st <= src.length(); st++) {
            level = 0;
            java.util.Arrays.fill(capLen, 0, MAX_CAPTURES, 0);
            int e = doMatch(st, 0);
            if (e >= 0) { matchStart = st; return e; }
            if (anchor > 0) break;
        }
        return -1;
    }

    int numCaptures(boolean all) {
        return level == 0 ? 1 : level;
    }

    Object capture(int i, int s, int e) {
        if (level == 0) return src.substring(s, e);
        if (capLen[i] == CAP_POSITION) return capInit[i];
        if (capLen[i] == CAP_UNFINISHED) return "";
        return src.substring(capInit[i], capInit[i] + capLen[i]);
    }

    // ------------------------------------------------------------------ matcher
    private int doMatch(int s, int p) {
        for (;;) {
            if (p >= pat.length()) return s;
            char c = pat.charAt(p);
            switch (c) {
                case '(':
                    if (p + 1 < pat.length() && pat.charAt(p + 1) == ')') return startCapture(s, p + 2, true);
                    return startCapture(s, p + 1, false);
                case ')':
                    return endCapture(s, p + 1);
                case '$':
                    if (p + 1 == pat.length()) return s == src.length() ? s : -1;
                    break;
                case '%':
                    if (p + 1 < pat.length()) {
                        char d = pat.charAt(p + 1);
                        if (d == 'b') {
                            int s2 = matchBalance(s, p + 2);
                            if (s2 < 0) return -1;
                            s = s2;
                            p += 4;
                            continue;
                        }
                        if (d == 'f') {
                            int q = p + 2;
                            if (q >= pat.length() || pat.charAt(q) != '[')
                                throw new LuaError("missing '[' after '%f' in pattern");
                            int ec = classEnd(q);
                            char prev = s == 0 ? '\0' : src.charAt(s - 1);
                            char cur = s < src.length() ? src.charAt(s) : '\0';
                            if (matchSet(prev, q, ec) || !matchSet(cur, q, ec)) return -1;
                            p = ec;
                            continue;
                        }
                        if (d >= '1' && d <= '9') {
                            s = matchCapture(s, d - '1');
                            if (s < 0) return -1;
                            p += 2;
                            continue;
                        }
                    }
                    break;
                default:
                    break;
            }
            // a single item, possibly followed by a quantifier
            int ep = classEnd(p);
            if (!singleMatch(s, p, ep)) return -1;
            char q = ep < pat.length() ? pat.charAt(ep) : 0;
            switch (q) {
                case '?': {
                    int e = doMatch(s + 1, ep + 1);
                    if (e >= 0) return e;
                    p = ep + 1;
                    continue;
                }
                case '+': {
                    int e = doMatch(s + 1, ep + 1);
                    if (e >= 0) return e;
                    return maxExpand(s + 1, p, ep + 1);
                }
                case '*':
                    return maxExpand(s, p, ep + 1);
                case '-':
                    return minExpand(s, p, ep + 1);
                default:
                    s++;
                    p = ep;
                    continue;
            }
        }
    }

    /** {@code ep} is the index just past the quantifier; the item ends at {@code ep - 1}. */
    private int maxExpand(int s, int p, int ep) {
        int i = 0;
        while (singleMatch(s + i, p, ep - 1)) i++;
        for (; i >= 0; i--) {
            int e = doMatch(s + i, ep);
            if (e >= 0) return e;
        }
        return -1;
    }

    private int minExpand(int s, int p, int ep) {
        for (;;) {
            int e = doMatch(s, ep);
            if (e >= 0) return e;
            if (!singleMatch(s, p, ep - 1)) return -1;
            s++;
        }
    }

    private int startCapture(int s, int p, boolean position) {
        if (level >= MAX_CAPTURES) throw new LuaError("too many captures");
        capInit[level] = s;
        capLen[level] = position ? CAP_POSITION : CAP_UNFINISHED;
        level++;
        int res = doMatch(s, p);
        if (res < 0) level--;
        return res;
    }

    private int endCapture(int s, int p) {
        int l = level - 1;
        while (l >= 0 && capLen[l] != CAP_UNFINISHED) l--;
        if (l < 0) throw new LuaError("invalid pattern capture");
        capLen[l] = s - capInit[l];
        int res = doMatch(s, p);
        if (res < 0) capLen[l] = CAP_UNFINISHED;
        return res;
    }

    private int matchCapture(int s, int l) {
        if (l < 0 || l >= level || capLen[l] == CAP_UNFINISHED) throw new LuaError("invalid capture index");
        int len = capLen[l];
        if (s + len > src.length()) return -1;
        for (int i = 0; i < len; i++) if (src.charAt(capInit[l] + i) != src.charAt(s + i)) return -1;
        return s + len;
    }

    private int matchBalance(int s, int p) {
        if (p + 1 >= pat.length()) throw new LuaError("malformed pattern (missing arguments to '%b')");
        if (s >= src.length() || src.charAt(s) != pat.charAt(p)) return -1;
        char open = pat.charAt(p), close = pat.charAt(p + 1);
        int depth = 1;
        for (int i = s + 1; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == close) {
                if (--depth == 0) return i + 1;
            } else if (c == open) depth++;
        }
        return -1;
    }

    /** index just past the single pattern item starting at {@code p}. */
    private int classEnd(int p) {
        char c = pat.charAt(p++);
        if (c == '%') {
            if (p >= pat.length()) throw new LuaError("malformed pattern (ends with '%')");
            return p + 1;
        }
        if (c == '[') {
            if (p < pat.length() && pat.charAt(p) == '^') p++;
            while (true) {
                if (p >= pat.length()) throw new LuaError("malformed pattern (missing ']')");
                char d = pat.charAt(p++);
                if (d == '%') {
                    if (p >= pat.length()) throw new LuaError("malformed pattern (ends with '%')");
                    p++;
                } else if (d == ']') return p;
            }
        }
        return p;
    }

    private boolean singleMatch(int s, int p, int ep) {
        if (s >= src.length()) return false;
        char c = src.charAt(s);
        switch (pat.charAt(p)) {
            case '.': return true;
            case '%': return matchClass(c, pat.charAt(p + 1));
            case '[': return matchSet(c, p, ep);
            default: return pat.charAt(p) == c;
        }
    }

    private static boolean matchClass(char c, char cl) {
        boolean res;
        switch (Character.toLowerCase(cl)) {
            case 'a': res = Character.isLetter(c); break;
            case 'c': res = Character.isISOControl(c); break;
            case 'd': res = c >= '0' && c <= '9'; break;
            case 'l': res = c >= 'a' && c <= 'z'; break;
            case 'p': res = !Character.isLetterOrDigit(c) && !Character.isWhitespace(c) && !Character.isISOControl(c); break;
            case 's': res = c == ' ' || (c >= '\t' && c <= '\r'); break;
            case 'u': res = c >= 'A' && c <= 'Z'; break;
            case 'w': res = Character.isLetterOrDigit(c); break;
            case 'x': res = Character.digit(c, 16) >= 0; break;
            case 'z': res = c == '\0'; break;
            default: return cl == c;
        }
        return Character.isUpperCase(cl) ? !res : res;
    }

    private boolean matchSet(char c, int p, int ec) {
        boolean negate = false;
        p++;
        if (p < pat.length() && pat.charAt(p) == '^') { negate = true; p++; }
        boolean found = false;
        while (p < ec - 1) {
            char d = pat.charAt(p++);
            if (d == '%') {
                if (matchClass(c, pat.charAt(p++))) found = true;
            } else if (p < ec - 1 && pat.charAt(p) == '-') {
                p++;
                if (c >= d && c <= pat.charAt(p++)) found = true;
            } else if (d == c) found = true;
        }
        return negate ? !found : found;
    }
}
