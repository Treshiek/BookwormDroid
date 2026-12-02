package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaVM;

/**
 * A PopCap image resource: an ARGB bitmap, optionally a cel sheet (N columns), and — for images the
 * scripts create at runtime — a writable surface with its own Graphics.
 *
 * <p>The shipped art is split into `name.gif` plus `name_.gif`, where the second file carries the
 * alpha mask. {@link Resources} merges them on load.
 */
public final class ImageRes implements LuaObject {
    public final String name;
    public int w, h;
    public int[] px = new int[0];
    public int cols = 1, rows = 1;
    /** 0..255 fade applied when this image is drawn (the scripts fade chapter icons in and out). */
    public int alpha = 255;

    private Surface surface;
    private Gfx graphics;

    public interface Loader { Decoder.Image load(); }
    private final Loader loader;
    private boolean tried;

    public ImageRes(String name) { this.name = name; this.loader = null; }

    /** lazily decoded resource: the pixels are only pulled in when something draws the image */
    public ImageRes(String name, int declaredCols, Loader loader) {
        this.name = name;
        this.cols = Math.max(1, declaredCols);
        this.loader = loader;
    }

    public void ensure() {
        if (px.length != 0 || loader == null || tried) return;
        tried = true;
        Decoder.Image im = loader.load();
        if (im != null) { w = im.w; h = im.h; px = im.px; }
    }

    public ImageRes(String name, int w, int h, int[] px, int cols) {
        this.name = name;
        this.w = w;
        this.h = h;
        this.px = px;
        this.cols = Math.max(1, cols);
        this.loader = null;
    }

    // the layout scripts call these while building the screen, before anything has drawn the image,
    // so the cel size must pull the bitmap in first (otherwise every coordinate is computed from 0)
    public int celW() { ensure(); return cols <= 1 ? w : w / cols; }
    public int celH() { ensure(); return rows <= 1 ? h : h / rows; }
    public int numCels() { ensure(); return cols * rows; }

    /** {x, y, w, h} of a cel, clamped to the image. */
    public int[] celRect(int cel) {
        int cw = celW(), ch = celH();
        int c = Math.max(0, Math.min(numCels() - 1, cel));
        int cx = (c % cols) * cw, cy = (c / cols) * ch;
        if (cx + cw > w) cw = Math.max(0, w - cx);
        if (cy + ch > h) ch = Math.max(0, h - cy);
        return new int[]{cx, cy, cw, ch};
    }

    public void create(int cw, int ch) {
        this.w = Math.max(1, cw);
        this.h = Math.max(1, ch);
        this.surface = new Surface(this.w, this.h);
        this.px = surface.px;
        this.cols = 1;
        this.rows = 1;
        this.graphics = new Gfx(surface);
    }

    public Surface surface() {
        if (surface == null) {
            surface = new Surface(w, h);
            surface.px.getClass();
            System.arraycopy(px, 0, surface.px, 0, Math.min(px.length, surface.px.length));
            px = surface.px;
            graphics = new Gfx(surface);
        }
        return surface;
    }

    public Gfx graphics() {
        if (graphics == null) graphics = new Gfx(surface());
        return graphics;
    }

    @Override
    public Object index(Object key) {
        Object raw = rawIndex(key);
        if (!(raw instanceof LuaFunction)) return raw;
        LuaFunction fn = (LuaFunction) raw;
        // the scripts call these as methods (':'), so the image itself - or the Lua table wrapping
        // it - arrives as the first argument
        return (LuaFunction) (vm, a) -> fn.call(vm, a.length > 0 && isSelf(a[0])
                ? java.util.Arrays.copyOfRange(a, 1, a.length) : a);
    }

    private boolean isSelf(Object o) {
        return o == this || (o instanceof bw.lua.LuaTable && ((bw.lua.LuaTable) o).fallback == this);
    }

    private Object rawIndex(Object key) {
        if (!(key instanceof String)) return null;
        switch ((String) key) {
            case "Create": return (LuaFunction) (vm, a) -> { create(i(a, 0, w), i(a, 1, h)); return new Object[0]; };
            case "Clear": return (LuaFunction) (vm, a) -> {
                Surface s = surface();
                java.util.Arrays.fill(s.px, 0);
                return new Object[0];
            };
            case "GetGraphics": return (LuaFunction) (vm, a) -> new Object[]{graphics()};
            // the original converts the buffer to a palette; nothing to do for a true-colour target
            case "Palletize": return (LuaFunction) (vm, a) -> new Object[0];
            case "SetAlpha": return (LuaFunction) (vm, a) -> {
                alpha = Math.max(0, Math.min(255, i(a, 0, 255)));
                return new Object[0];
            };
            case "GetAlpha": return (LuaFunction) (vm, a) -> new Object[]{alpha};
            case "GetWidth": return (LuaFunction) (vm, a) -> { ensure(); return new Object[]{w}; };
            case "GetHeight": return (LuaFunction) (vm, a) -> { ensure(); return new Object[]{h}; };
            case "GetCelWidth": return (LuaFunction) (vm, a) -> new Object[]{celW()};
            case "GetCelHeight": return (LuaFunction) (vm, a) -> new Object[]{celH()};
            case "GetNumCels": return (LuaFunction) (vm, a) -> new Object[]{numCels()};
            case "GetNumCols": return (LuaFunction) (vm, a) -> new Object[]{cols};
            case "GetCelRect": return (LuaFunction) (vm, a) -> {
                int[] r = celRect(i(a, 0, 0));
                return new Object[]{r[0], r[1], r[2], r[3]};
            };
            case "SetCel": return (LuaFunction) (vm, a) -> new Object[0];
            // the status icons arrive as one strip; the battle lays them out in 21 columns
            case "SetNumCols": return (LuaFunction) (vm, a) -> {
                cols = Math.max(1, i(a, 0, cols));
                return new Object[0];
            };
            case "SetNumRows": return (LuaFunction) (vm, a) -> {
                rows = Math.max(1, i(a, 0, rows));
                return new Object[0];
            };
            default: return null;
        }
    }

    /** accepts the image itself or the Lua table wrapping it (the scripts keep them as tables). */
    public static ImageRes of(Object o) {
        if (o instanceof ImageRes) return (ImageRes) o;
        if (o instanceof bw.lua.LuaTable && ((bw.lua.LuaTable) o).fallback instanceof ImageRes)
            return (ImageRes) ((bw.lua.LuaTable) o).fallback;
        return null;
    }

    /** {xOff, yOff, width, height} of the opaque part of the image, or the whole image if empty. */
    public int[] offsetRect() {
        ensure();
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int yy = 0; yy < h; yy++)
            for (int xx = 0; xx < w; xx++) {
                if ((px[yy * w + xx] >>> 24) == 0) continue;
                if (xx < x0) x0 = xx;
                if (yy < y0) y0 = yy;
                if (xx > x1) x1 = xx;
                if (yy > y1) y1 = yy;
            }
        if (x1 < 0) return new int[]{0, 0, w, h};
        return new int[]{x0, y0, x1 - x0 + 1, y1 - y0 + 1};
    }

    private static int i(Object[] a, int n, int def) {
        return n < a.length && a[n] instanceof Number ? ((Number) a[n]).intValue() : def;
    }

    @Override
    public String toString() { return name + "(" + w + "x" + h + ")"; }

    static Object[] noResult() { return new Object[0]; }

    static LuaVM unused() { return null; }
}
