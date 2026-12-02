package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaTable;
import bw.lua.LuaVM;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedList;

/**
 * The Graphics object the scripts draw with (gCApp:GetGraphics(), image:GetGraphics()).
 * Mirrors the PopCap API surface actually used by the .luc files.
 */
public final class Gfx implements LuaObject {
    private final Surface target;

    private int cr = 255, cg = 255, cb = 255, ca = 255;
    private boolean colorize;
    private int drawMode = Surface.MODE_NORMAL;
    private int tx, ty;
    private int lineSpacing = 1;
    private FontRes font;

    private final Deque<int[]> state = new ArrayDeque<>();
    // LinkedList, not ArrayDeque: the font stack starts out empty (the saved font is null) and
    // ArrayDeque rejects null push, which is what the first PushState in the draw path does.
    private final Deque<FontRes> fontState = new LinkedList<>();

    public Gfx(Surface target) {
        this.target = target;
    }

    public Surface target() { return target; }

    /** the draw state the scripts push around their own drawing (translate to a tile, draw, pop) */
    public void pushState() {
        state.push(new int[]{cr, cg, cb, ca, tx, ty, colorize ? 1 : 0, drawMode});
        fontState.push(font);
    }

    public void popState() {
        int[] s = state.poll();
        if (s != null) { cr = s[0]; cg = s[1]; cb = s[2]; ca = s[3]; tx = s[4]; ty = s[5]; colorize = s[6] != 0; drawMode = s[7]; }
        font = fontState.poll();
    }

    public void translate(int dx, int dy) { tx += dx; ty += dy; }


    public void setFont(FontRes f) { this.font = f; }

    @Override
    public Object index(Object key) {
        if (!(key instanceof String)) return null;
        final String m = (String) key;
        return (LuaFunction) (vm, a) -> call(vm, m, a);
    }

    private Object[] call(LuaVM vm, String m, Object[] a) {
        // the original binding registers these as methods, so the scripts call them with ':' and
        // the object itself arrives as argument 0. Plain-call style also works.
        if (a.length > 0 && (a[0] == this || (a[0] instanceof LuaTable && ((LuaTable) a[0]).fallback == this)))
            a = java.util.Arrays.copyOfRange(a, 1, a.length);
        switch (m) {
            case "SetColor":
                cr = argb(a, 0, cr); cg = argb(a, 1, cg); cb = argb(a, 2, cb); ca = argb(a, 3, ca);
                return NONE;
            case "GetColor": return new Object[]{cr, cg, cb, ca};
            case "SetColorizeImages": colorize = truthy(a, 0); return NONE;
            case "GetColorizeImages": return new Object[]{colorize};
            case "SetDrawMode": drawMode = num(a, 0, 0); return NONE;
            case "Clear": java.util.Arrays.fill(target.px, 0); target.resetClip(); return NONE;
            case "GetDrawMode": return new Object[]{drawMode};
            case "FillRect": {
                if (a.length >= 5) target.fillRect(x(num(a, 0, 0)), y(num(a, 1, 0)), num(a, 2, 0), num(a, 3, 0), color());
                else target.fillRect(x(num(a, 0, 0)), y(num(a, 1, 0)), num(a, 2, 0), num(a, 3, 0), color());
                return NONE;
            }
            case "DrawRect": {
                int x0 = x(num(a, 0, 0)), y0 = y(num(a, 1, 0)), w = num(a, 2, 0), h = num(a, 3, 0);
                int c = color();
                target.fillRect(x0, y0, w, 1, c);
                target.fillRect(x0, y0 + h - 1, w, 1, c);
                target.fillRect(x0, y0, 1, h, c);
                target.fillRect(x0 + w - 1, y0, 1, h, c);
                return NONE;
            }
            case "SetFont": font = fontOf(a.length > 0 ? a[0] : null); return NONE;
            case "GetFont": return new Object[]{font};
            case "GetAscent": return new Object[]{font == null ? 0 : font.ascent};
            case "StringWidth": return new Object[]{font == null ? 0 : font.width(vm, a.length > 0 ? a[0] : null)};
            case "DrawString": {
                if (font != null) font.draw(this, vm, a.length > 0 ? a[0] : null, x(num(a, 1, 0)), y(num(a, 2, 0)));
                return NONE;
            }
            case "WriteWordWrapped": {
                if (font != null) font.writeWrapped(this, vm, a);
                return NONE;
            }
            case "GetWordWrappedHeight": return new Object[]{font == null ? 0 : font.wrappedHeight(vm, a)};
            case "BreakupString": return new Object[]{font == null ? 0 : font.wrappedHeight(vm, a)};
            case "DrawImage": {
                Object raw = a.length > 0 ? a[0] : null;
                Object img = raw;
                if (img instanceof LuaTable) img = ((LuaTable) img).fallback;
                if (img instanceof ImageRes) drawImage((ImageRes) img, 0, num(a, 1, 0), num(a, 2, 0));
                else App.unimplemented.merge("DrawImage(" + raw + ")", 1, Integer::sum);
                return NONE;
            }
            case "DrawImageCel": {
                Object img = a.length > 0 ? a[0] : null;
                if (img instanceof LuaTable) img = ((LuaTable) img).fallback;
                if (img instanceof ImageRes) drawImage((ImageRes) img, num(a, 3, 0), num(a, 1, 0), num(a, 2, 0));
                return NONE;
            }
            case "DrawImageMirror": {
                Object img = a.length > 0 ? a[0] : null;
                if (img instanceof LuaTable) img = ((LuaTable) img).fallback;
                if (img instanceof ImageRes) {
                    ImageRes im = (ImageRes) img;
                    int[] r = im.celRect(num(a, 3, 0));
                    target.blitMirrored(im.px, im.w, im.h, r[0], r[1], r[2], r[3],
                            x(num(a, 1, 0)), y(num(a, 2, 0)), drawMode, colorize, cr, cg, cb, alphaOf(im));
                }
                return NONE;
            }
            case "DrawImageRotated": case "DrawImageRotatedF": {
                Object img = a.length > 0 ? a[0] : null;
                if (img instanceof LuaTable) img = ((LuaTable) img).fallback;
                if (img instanceof ImageRes) {
                    ImageRes im = (ImageRes) img;
                    double deg = a.length > 3 ? LuaVM.toNumber(a[3]).doubleValue() : 0;
                    int[] r = im.celRect(a.length > 4 ? num(a, 4, 0) : 0);
                    target.blitRotated(im.px, im.w, im.h, r[0], r[1], r[2], r[3],
                            x(num(a, 1, 0)), y(num(a, 2, 0)), deg, colorize, cr, cg, cb, alphaOf(im));
                }
                return NONE;
            }
            case "DrawImageTiled": {
                Object img = a.length > 0 ? a[0] : null;
                if (img instanceof LuaTable) img = ((LuaTable) img).fallback;
                if (img instanceof ImageRes) {
                    ImageRes im = (ImageRes) img;
                    int dx = x(num(a, 1, 0)), dy = y(num(a, 2, 0)), dw = num(a, 3, im.w), dh = num(a, 4, im.h);
                    for (int yy = 0; yy < dh; yy += im.h)
                        for (int xx = 0; xx < dw; xx += im.w)
                            target.blit(im.px, im.w, im.h, 0, 0, im.w, im.h, dx + xx, dy + yy, drawMode, colorize, cr, cg, cb, alphaOf(im));
                }
                return NONE;
            }
            case "DrawImageBox": {
                // 3x3 stretched frame: corners 1:1, edges and centre stretched
                Object img = a.length > 0 ? a[0] : null;
                if (img instanceof LuaTable) img = ((LuaTable) img).fallback;
                if (img instanceof ImageRes) drawBox((ImageRes) img, a);
                return NONE;
            }
            case "ClipRect":
                target.setClip(x(num(a, 0, 0)), y(num(a, 1, 0)), num(a, 2, 0), num(a, 3, 0));
                return NONE;
            case "ClearClipRect": case "SetClipRect":
                if (m.equals("SetClipRect")) target.setClip(x(num(a, 0, 0)), y(num(a, 1, 0)), num(a, 2, 0), num(a, 3, 0));
                else target.resetClip();
                return NONE;
            case "PushState": state.push(new int[]{cr, cg, cb, ca, tx, ty, colorize ? 1 : 0, drawMode}); fontState.push(font); return NONE;
            case "PopState": {
                int[] s = state.poll();
                if (s != null) { cr = s[0]; cg = s[1]; cb = s[2]; ca = s[3]; tx = s[4]; ty = s[5]; colorize = s[6] != 0; drawMode = s[7]; }
                font = fontState.poll();
                return NONE;
            }
            case "Translate": tx += num(a, 0, 0); ty += num(a, 1, 0); return NONE;
            case "SetLineSpacing": case "SetLineSpacingOffset": lineSpacing = num(a, 0, 1); return NONE;
            case "DrawLine": {
                int x0 = x(num(a, 0, 0)), y0 = y(num(a, 1, 0));
                int x1 = x(num(a, 2, 0)), y1 = y(num(a, 3, 0)), c = color();
                int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
                int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1, err = dx - dy;
                for (;;) {
                    target.fillRect(x0, y0, 1, 1, c);
                    if (x0 == x1 && y0 == y1) break;
                    int e2 = 2 * err;
                    if (e2 > -dy) { err -= dy; x0 += sx; }
                    if (e2 < dx) { err += dx; y0 += sy; }
                }
                return NONE;
            }
            default:
                App.unimplemented.merge("Graphics." + m, 1, Integer::sum);
                return NONE;
        }
    }

    /**
     * Draws one glyph: the font atlas is a coverage mask, so the glyph takes the colour the scripts
     * set with SetColor() and the graphics alpha.
     */
    void drawCelRaw(ImageRes im, int[] r, int dx, int dy) {
        im.ensure();
        target.blit(im.px, im.w, im.h, r[0], r[1], r[2], r[3], x(dx), y(dy), drawMode, true, cr, cg, cb, ca);
    }

    /** BW_TRACE=1: the first frames' image list, to see what the screen is actually made of */
    public static final boolean TRACE = System.getenv("BW_TRACE") != null;
    public static int traceBudget;

    private void drawImage(ImageRes im, int cel, int dx, int dy) {
        if (TRACE && traceBudget > 0) {
            traceBudget--;
            System.out.println("[draw] " + im.name + " cel=" + cel + " at " + dx + "," + dy
                    + " size=" + im.w + "x" + im.h + " alpha=" + alphaOf(im) + " colorize=" + colorize);
        }
        im.ensure();
        int[] r = im.celRect(cel);
        target.blit(im.px, im.w, im.h, r[0], r[1], r[2], r[3], x(dx), y(dy), drawMode, colorize, cr, cg, cb, alphaOf(im));
    }

    /** PopCap DrawImageBox(img, x, y, w, h[, srcX, srcY, srcW, srcH]) */
    private void drawBox(ImageRes im, Object[] a) {
        int dx = x(num(a, 1, 0)), dy = y(num(a, 2, 0));
        int dw = num(a, 3, im.w), dh = num(a, 4, im.h);
        int sx = a.length > 5 ? num(a, 5, 0) : 0, sy = a.length > 6 ? num(a, 6, 0) : 0;
        int sww = a.length > 7 ? num(a, 7, im.w) : im.w, shh = a.length > 8 ? num(a, 8, im.h) : im.h;
        int cw = Math.max(1, Math.min(sww / 3, 16)), ch = Math.max(1, Math.min(shh / 3, 16));
        // corners
        target.blit(im.px, im.w, im.h, sx, sy, cw, ch, dx, dy, drawMode, colorize, cr, cg, cb, alphaOf(im));
        target.blit(im.px, im.w, im.h, sx + sww - cw, sy, cw, ch, dx + dw - cw, dy, drawMode, colorize, cr, cg, cb, alphaOf(im));
        target.blit(im.px, im.w, im.h, sx, sy + shh - ch, cw, ch, dx, dy + dh - ch, drawMode, colorize, cr, cg, cb, alphaOf(im));
        target.blit(im.px, im.w, im.h, sx + sww - cw, sy + shh - ch, cw, ch, dx + dw - cw, dy + dh - ch, drawMode, colorize, cr, cg, cb, alphaOf(im));
        // edges and centre are stretched one pixel column at a time
        for (int i = cw; i < dw - cw; i += Math.max(1, cw)) {
            int sw2 = Math.min(cw, dw - cw - i);
            target.blit(im.px, im.w, im.h, sx + cw, sy, 1, ch, dx + i, dy, drawMode, colorize, cr, cg, cb, alphaOf(im));
            target.blit(im.px, im.w, im.h, sx + cw, sy + shh - ch, 1, ch, dx + i, dy + dh - ch, drawMode, colorize, cr, cg, cb, alphaOf(im));
            if (sw2 <= 0) break;
        }
        for (int j = ch; j < dh - ch; j += Math.max(1, ch)) {
            target.blit(im.px, im.w, im.h, sx, sy + ch, cw, 1, dx, dy + j, drawMode, colorize, cr, cg, cb, alphaOf(im));
            target.blit(im.px, im.w, im.h, sx + sww - cw, sy + ch, cw, 1, dx + dw - cw, dy + j, drawMode, colorize, cr, cg, cb, alphaOf(im));
        }
        for (int j = ch; j < dh - ch; j += Math.max(1, ch))
            for (int i = cw; i < dw - cw; i += Math.max(1, cw))
                target.blit(im.px, im.w, im.h, sx + cw, sy + ch, 1, 1, dx + i, dy + j, drawMode, colorize, cr, cg, cb, alphaOf(im));
    }

    /** the draw alpha for an image: the graphics alpha scaled by the image's own fade. */
    private int alphaOf(ImageRes im) { return ca * Math.max(0, Math.min(255, im.alpha)) / 255; }

    private int x(int v) { return v + tx; }
    private int y(int v) { return v + ty; }
    private int color() { return (ca << 24) | (cr << 16) | (cg << 8) | cb; }

    private static FontRes fontOf(Object o) {
        if (o instanceof FontRes) return (FontRes) o;
        if (o instanceof LuaTable && ((LuaTable) o).fallback instanceof FontRes) return (FontRes) ((LuaTable) o).fallback;
        return null;
    }

    private static final Object[] NONE = new Object[0];

    private static int num(Object[] a, int n, int def) {
        if (n >= a.length) return def;
        Number v = LuaVM.toNumber(a[n]);
        return v == null ? def : (int) Math.round(v.doubleValue());
    }

    private static int argb(Object[] a, int n, int def) {
        if (n >= a.length) return def;
        Number v = LuaVM.toNumber(a[n]);
        return v == null ? def : Math.max(0, Math.min(255, (int) Math.round(v.doubleValue())));
    }

    private static boolean truthy(Object[] a, int n) {
        return n < a.length && LuaVM.truthy(a[n]);
    }
}
