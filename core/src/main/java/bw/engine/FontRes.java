package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaVM;

import java.util.ArrayList;
import java.util.List;

/**
 * A PopCap ImageFont: a bitmap plus a descriptor text file listing each glyph's advance, source
 * rectangle and draw offset.
 *
 * <pre>
 * Define CharList  ( 'A', 'B', ... );
 * Define WidthList ( 17, 14, ... );
 * Define RectList  ( (0, 0, 25, 31), ... );
 * </pre>
 */
public final class FontRes implements LuaObject {
    public final String name;
    public final ImageRes image;
    private final char[] chars;
    private final int[] widths;
    private final int[][] rects;
    private final int[][] offsets;
    public int ascent, height;
    /** distance from one line's origin to the next: the font's ascent, as PopCap's ImageFont does */
    public int lineSpacing;
    /** advance for characters the atlas does not carry a glyph for (the space is one of them) */
    public int spaceWidth;

    private FontRes(String name, ImageRes image, char[] chars, int[] widths, int[][] rects, int[][] offsets) {
        this.name = name;
        this.image = image;
        this.chars = chars;
        this.widths = widths;
        this.rects = rects;
        this.offsets = offsets;
        for (int[] r : rects) height = Math.max(height, r[3]);
        ascent = height;
        lineSpacing = height;
    }

    public static FontRes parse(String name, String txt, ImageRes image) {
        List<String> charSection = null, widthSection = null, rectSection = null, offsetSection = null;
        String[] lines = txt.split("\r?\n");
        String current = null;
        StringBuilder buf = new StringBuilder();
        for (String line : lines) {
            String t = line.trim();
            if (t.toLowerCase().startsWith("define ")) {
                current = t.substring(7).trim().toLowerCase();
                buf.setLength(0);
                continue;
            }
            if (current != null) buf.append(t).append('\n');
            if (current != null && t.endsWith(");")) {
                String body = buf.toString();
                switch (current) {
                    case "charlist": charSection = split(body); break;
                    case "widthlist": widthSection = split(body); break;
                    case "rectlist": rectSection = split(body); break;
                    case "offsetlist": offsetSection = split(body); break;
                    default: break;
                }
                current = null;
            }
        }
        List<Character> cs = new ArrayList<>();
        if (charSection != null) {
            for (String s : charSection) {
                String q = s.trim();
                if (q.length() >= 3 && (q.charAt(0) == '\'' || q.charAt(0) == '"')) cs.add(q.charAt(1));
                else if (!q.isEmpty() && Character.isDigit(q.charAt(0))) cs.add((char) Integer.parseInt(q));
            }
        }
        int[] widths = new int[cs.size()];
        int[][] rects = new int[cs.size()][];
        int[][] offs = new int[cs.size()][];
        if (widthSection != null) {
            for (int i = 0; i < widths.length && i < widthSection.size(); i++) widths[i] = Integer.parseInt(widthSection.get(i).trim());
        }
        if (rectSection != null) {
            for (int i = 0; i < rects.length && i < rectSection.size(); i++) rects[i] = ints(rectSection.get(i));
        }
        if (offsetSection != null) {
            for (int i = 0; i < offs.length && i < offsetSection.size(); i++) offs[i] = ints(offsetSection.get(i));
        }
        for (int i = 0; i < rects.length; i++) {
            if (rects[i] == null) rects[i] = new int[]{0, 0, widths[i], 1};
            if (offs[i] == null) offs[i] = new int[]{0, 0};
        }
        int spaceWidth = 0, ascent = 0, ascentPad = 0;
        for (String line : lines) {
            String t = line.trim();
            java.util.regex.Matcher lm = java.util.regex.Pattern
                    .compile("^LayerSet(Ascent|AscentPadding)\\s+\\w+\\s+(-?\\d+)").matcher(t);
            if (lm.find()) {
                int val = Integer.parseInt(lm.group(2));
                if ("AscentPadding".equals(lm.group(1))) ascentPad = val;
                else ascent = val;
            }
            // LayerSetCharWidths Main (' ') (5);  -- the atlas carries no glyph for a space
            if (t.startsWith("LayerSetCharWidths")) {
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\\(\\s*'(.)'\\s*\\)\\s*\\(\\s*(-?\\d+)").matcher(t);
                if (m.find() && m.group(1).charAt(0) == ' ') spaceWidth = Integer.parseInt(m.group(2));
            }
        }
        char[] c = new char[cs.size()];
        for (int i = 0; i < c.length; i++) c[i] = cs.get(i);
        FontRes f = new FontRes(name, image, c, widths, rects, offs);
        f.spaceWidth = spaceWidth;
        // the font's own metrics: ascent is the distance between baselines, the ascent plus its
        // padding is the height of one drawn line (the atlas rectangles carry extra blank rows)
        if (ascent > 0) {
            f.ascent = ascent;
            f.height = ascent + ascentPad;
            f.lineSpacing = ascent;
        }
        return f;
    }

    /** splits "a, b, (1, 2), c" at top-level commas */
    private static List<String> split(String body) {
        int open = body.indexOf('(');
        int close = body.lastIndexOf(')');
        String inner = open >= 0 && close > open ? body.substring(open + 1, close) : body;
        List<String> out = new ArrayList<>();
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < inner.length(); i++) {
            char ch = inner.charAt(i);
            if (ch == '(') depth++;
            if (ch == ')') depth--;
            if (ch == ',' && depth == 0) {
                out.add(cur.toString());
                cur.setLength(0);
            } else cur.append(ch);
        }
        if (cur.toString().trim().length() > 0) out.add(cur.toString());
        return out;
    }

    private static int[] ints(String s) {
        List<Integer> v = new ArrayList<>();
        StringBuilder num = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '-' || Character.isDigit(c)) num.append(c);
            else if (num.length() > 0) { v.add(Integer.parseInt(num.toString())); num.setLength(0); }
        }
        if (num.length() > 0) v.add(Integer.parseInt(num.toString()));
        int[] r = new int[v.size()];
        for (int i = 0; i < r.length; i++) r[i] = v.get(i);
        return r;
    }

    private int indexOf(char c) {
        for (int i = 0; i < chars.length; i++) if (chars[i] == c) return i;
        return -1;
    }

    public int width(LuaVM vm, Object text) {
        String s = LuaVM.tostr(text);
        int w = 0;
        for (int i = 0; i < s.length(); i++) {
            int g = indexOf(s.charAt(i));
            w += g < 0 ? spaceWidth : widths[g];
        }
        return w;
    }

    public void draw(Gfx gfx, LuaVM vm, Object text, int x, int y) {
        String s = LuaVM.tostr(text);
        int cx = x;
        for (int i = 0; i < s.length(); i++) {
            int gi = indexOf(s.charAt(i));
            if (gi < 0) { cx += spaceWidth; continue; }
            int[] r = rects[gi];
            gfx.drawCelRaw(image, r, cx + offsets[gi][0], y + offsets[gi][1]);
            cx += widths[gi];
        }
    }

    public void writeWrapped(Gfx gfx, LuaVM vm, Object[] a) {
        String s = LuaVM.tostr(a.length > 0 ? a[0] : "");
        int x = a.length > 1 ? (int) LuaVM.toNumber(a[1]).doubleValue() : 0;
        int y = a.length > 2 ? (int) LuaVM.toNumber(a[2]).doubleValue() : 0;
        int wrap = a.length > 3 && LuaVM.toNumber(a[3]) != null ? (int) LuaVM.toNumber(a[3]).doubleValue() : 0;
        // WriteWordWrapped(text, x, y, width, maxHeight, lineSpacing[, flags])
        int lineH = lineSpacing + (a.length > 5 && LuaVM.toNumber(a[5]) != null ? (int) LuaVM.toNumber(a[5]).doubleValue() : 0);
        for (String line : wrapLines(s, wrap)) {
            draw(gfx, vm, line, x, y);
            y += lineH;
        }
    }

    public int wrappedHeight(LuaVM vm, Object[] a) {
        String s = LuaVM.tostr(a.length > 0 ? a[0] : "");
        int wrap = a.length > 1 && LuaVM.toNumber(a[1]) != null ? (int) LuaVM.toNumber(a[1]).doubleValue() : 0;
        int lineH = lineSpacing + (a.length > 3 && LuaVM.toNumber(a[3]) != null ? (int) LuaVM.toNumber(a[3]).doubleValue() : 0);
        return wrapLines(s, wrap).size() * lineH;
    }

    private List<String> wrapLines(String s, int wrap) {
        List<String> out = new ArrayList<>();
        for (String para : s.split("\n", -1)) {
            if (wrap <= 0) { out.add(para); continue; }
            String[] words = para.split(" ");
            StringBuilder line = new StringBuilder();
            for (String word : words) {
                String test = line.length() == 0 ? word : line + " " + word;
                if (width(null, test) > wrap && line.length() > 0) {
                    out.add(line.toString());
                    line = new StringBuilder(word);
                } else line = new StringBuilder(test);
            }
            out.add(line.toString());
        }
        return out;
    }

    @Override
    public Object index(Object key) {
        if (!(key instanceof String)) return null;
        switch ((String) key) {
            case "GetHeight": return (LuaFunction) (vm, a) -> new Object[]{height};
            case "GetAscent": return (LuaFunction) (vm, a) -> new Object[]{ascent};
            case "GetWidth": return (LuaFunction) (vm, a) -> new Object[]{image.w};
            // the scripts measure text straight off the font object as well as off a Graphics
            case "StringWidth": return (LuaFunction) (vm, a) ->
                    new Object[]{width(vm, a.length > 0 ? a[0] : null)};
            case "GetStringWidth": return (LuaFunction) (vm, a) ->
                    new Object[]{width(vm, a.length > 0 ? a[0] : null)};
            case "GetCharWidth": return (LuaFunction) (vm, a) -> new Object[]{0};
            default: return null;
        }
    }
}
