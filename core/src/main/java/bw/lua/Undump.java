package bw.lua;

import java.nio.charset.StandardCharsets;

/**
 * Loader for the modified Lua 5.0 chunks (.luc) shipped by Bookworm Adventures Deluxe.
 * Format recovered from the original exe; see LUC_FORMAT_NOTES.md.
 *
 * <p>Header: {@code 1B 4C 75 61 | 56 01 01 | 04 04 04 | 06 08 09 09 | 08 | 8-byte test number} (23 bytes).
 * A function is: source, linedefined, lastlinedefined, nups, nparams, is_vararg, maxstack,
 * lineinfo[], locvars[], upvalue names[], constants[], child functions[], code[].
 */
public final class Undump {
    private Undump() {}

    public static Proto load(byte[] chunk) {
        Reader r = new Reader(chunk, 23);
        return function(r, null);
    }

    /**
     * @param parentSource the enclosing function's source; the dumper writes it only for the main
     *                     function of a chunk, so nested prototypes inherit it (otherwise every error
     *                     inside a closure is reported as "?")
     */
    private static Proto function(Reader r, String parentSource) {
        Proto p = new Proto();
        String source = r.str();
        p.source = source != null ? source : parentSource;
        p.lineDefined = (int) r.u32();
        p.lastLineDefined = (int) r.u32();
        p.nups = r.u8();
        p.nparams = r.u8();
        p.isVararg = r.u8();
        p.maxStack = r.u8();

        int n = (int) r.u32();
        p.lineInfo = new int[n];
        for (int i = 0; i < n; i++) p.lineInfo[i] = (int) r.u32();

        int nloc = (int) r.u32();
        String firstName = null;
        for (int i = 0; i < nloc; i++) {
            String name = r.str();
            if (i == 0) firstName = name;
            r.u32(); r.u32();
        }
        p.isMethod = "self".equals(firstName);

        int nup = (int) r.u32();
        for (int i = 0; i < nup; i++) r.str();

        int nk = (int) r.u32();
        p.k = new Object[nk];
        p.kMember = new boolean[nk];
        for (int i = 0; i < nk; i++) {
            int tag = r.u8();
            Object v;
            switch (tag) {
                case 0: v = null; break;
                case 1: v = r.u8() != 0; break;
                case 3: v = r.f64(); break;
                case 4: v = r.i32(); break;
                case 5: v = r.str(); break;
                default: throw new LuaError("bad constant tag " + tag + " in " + p.source);
            }
            p.k[i] = v;
            p.kMember[i] = isMemberName(v);
        }

        int np = (int) r.u32();
        p.protos = new Proto[np];
        for (int i = 0; i < np; i++) p.protos[i] = function(r, p.source);

        int nc = (int) r.u32();
        p.code = new int[nc];
        for (int i = 0; i < nc; i++) p.code[i] = (int) r.u32();
        return p;
    }

    /** "m" followed by a capital is a field of the method's self rather than a global. */
    private static boolean isMemberName(Object v) {
        if (!(v instanceof String)) return false;
        String s = (String) v;
        return s.length() > 1 && s.charAt(0) == 'm' && Character.isUpperCase(s.charAt(1));
    }

    private static final class Reader {
        private final byte[] d;
        private int p;

        Reader(byte[] d, int start) { this.d = d; this.p = start; }

        int u8() {
            if (p >= d.length) throw new LuaError("truncated chunk");
            return d[p++] & 0xFF;
        }

        /** little-endian u32; returned unsigned. */
        long u32() {
            long v = (d[p] & 0xFFL) | (d[p + 1] & 0xFFL) << 8 | (d[p + 2] & 0xFFL) << 16 | (d[p + 3] & 0xFFL) << 24;
            p += 4;
            return v;
        }

        int i32() { return (int) u32(); }

        double f64() {
            long bits = 0;
            for (int i = 0; i < 8; i++) bits |= (d[p + i] & 0xFFL) << (8 * i);
            p += 8;
            return Double.longBitsToDouble(bits);
        }

        /** length-prefixed string including its NUL terminator; 0 means nil. */
        String str() {
            long n = u32();
            if (n == 0) return null;
            String s = new String(d, p, (int) n - 1, StandardCharsets.ISO_8859_1);
            p += (int) n;
            return s;
        }
    }
}
