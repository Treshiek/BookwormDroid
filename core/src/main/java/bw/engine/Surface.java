package bw.engine;

/**
 * Software ARGB drawing target. The Android GLES renderer implements the same operations.
 *
 * <p>Coordinates are clipped to the surface and to the current clip rectangle. PopCap's two draw
 * modes are supported: normal alpha blending and additive.
 */
public final class Surface {
    public static final int MODE_NORMAL = 0;
    public static final int MODE_ADDITIVE = 1;

    public final int w, h;
    public final int[] px;
    /** diagnostics: how many blits reached a surface (0 means the draw path never touched pixels) */
    public static int blitCalls;

    private int cx0, cy0, cx1, cy1;

    public Surface(int w, int h) {
        this.w = Math.max(1, w);
        this.h = Math.max(1, h);
        this.px = new int[this.w * this.h];
        resetClip();
    }

    public void resetClip() {
        cx0 = 0; cy0 = 0; cx1 = w; cy1 = h;
    }

    public void setClip(int x, int y, int cw, int ch) {
        cx0 = Math.max(0, x);
        cy0 = Math.max(0, y);
        cx1 = Math.min(w, x + cw);
        cy1 = Math.min(h, y + ch);
        if (cx1 < cx0) cx1 = cx0;
        if (cy1 < cy0) cy1 = cy0;
    }

    public void fillRect(int x, int y, int rw, int rh, int argb) {
        int x0 = Math.max(cx0, x), y0 = Math.max(cy0, y);
        int x1 = Math.min(cx1, x + rw), y1 = Math.min(cy1, y + rh);
        if (x0 >= x1 || y0 >= y1) return;
        int sr = (argb >> 16) & 0xFF, sg = (argb >> 8) & 0xFF, sb = argb & 0xFF, sa = (argb >>> 24) & 0xFF;
        if (sa == 255) {
            int v = argb;
            for (int yy = y0; yy < y1; yy++) {
                int o = yy * w;
                for (int xx = x0; xx < x1; xx++) px[o + xx] = v;
            }
            return;
        }
        for (int yy = y0; yy < y1; yy++) {
            int o = yy * w;
            for (int xx = x0; xx < x1; xx++) px[o + xx] = blend(px[o + xx], sr, sg, sb, sa);
        }
    }

    /**
     * Copies a rectangle of a source pixel buffer.
     *
     * @param tintAlpha 0..255 alpha multiplier
     * @param tr,tg,tb  colour multiplier used when {@code colorize} is set
     */
    public void blit(int[] src, int sw, int sh, int sx, int sy, int cw, int ch,
                     int dx, int dy, int mode, boolean colorize, int tr, int tg, int tb, int tintAlpha) {
        blitCalls++;
        int x0 = Math.max(cx0, dx), y0 = Math.max(cy0, dy);
        int x1 = Math.min(cx1, dx + cw), y1 = Math.min(cy1, dy + ch);
        for (int yy = y0; yy < y1; yy++) {
            int syy = sy + (yy - dy);
            if (syy < 0 || syy >= sh) continue;
            int soff = syy * sw, doff = yy * w;
            for (int xx = x0; xx < x1; xx++) {
                int sxx = sx + (xx - dx);
                if (sxx < 0 || sxx >= sw) continue;
                int s = src[soff + sxx];
                int a = (s >>> 24) & 0xFF;
                if (a == 0) continue;
                if (tintAlpha != 255) a = a * tintAlpha / 255;
                int r = (s >> 16) & 0xFF, g = (s >> 8) & 0xFF, b = s & 0xFF;
                if (colorize) {
                    r = r * tr / 255; g = g * tg / 255; b = b * tb / 255;
                }
                int d = doff + xx;
                px[d] = mode == MODE_ADDITIVE ? add(px[d], r, g, b, a) : blend(px[d], r, g, b, a);
            }
        }
    }

    public void blitMirrored(int[] src, int sw, int sh, int sx, int sy, int cw, int ch,
                             int dx, int dy, int mode, boolean colorize, int tr, int tg, int tb, int tintAlpha) {
        blitCalls++;
        int x0 = Math.max(cx0, dx), y0 = Math.max(cy0, dy);
        int x1 = Math.min(cx1, dx + cw), y1 = Math.min(cy1, dy + ch);
        for (int yy = y0; yy < y1; yy++) {
            int syy = sy + (yy - dy);
            if (syy < 0 || syy >= sh) continue;
            int soff = syy * sw, doff = yy * w;
            for (int xx = x0; xx < x1; xx++) {
                int sxx = sx + (cw - 1 - (xx - dx));
                if (sxx < 0 || sxx >= sw) continue;
                int s = src[soff + sxx];
                int a = (s >>> 24) & 0xFF;
                if (a == 0) continue;
                if (tintAlpha != 255) a = a * tintAlpha / 255;
                int r = (s >> 16) & 0xFF, g = (s >> 8) & 0xFF, b = s & 0xFF;
                if (colorize) { r = r * tr / 255; g = g * tg / 255; b = b * tb / 255; }
                int d = doff + xx;
                px[d] = mode == MODE_ADDITIVE ? add(px[d], r, g, b, a) : blend(px[d], r, g, b, a);
            }
        }
    }

    /** nearest-neighbour rotated copy, angle in degrees */
    public void blitRotated(int[] src, int sw, int sh, int sx, int sy, int cw, int ch,
                            int dx, int dy, double degrees, boolean colorize, int tr, int tg, int tb, int tintAlpha) {
        double rad = Math.toRadians(degrees);
        double cos = Math.cos(rad), sin = Math.sin(rad);
        double hw = cw / 2.0, hh = ch / 2.0;
        for (int yy = Math.max(cx0, dy - ch); yy < Math.min(cy1, dy + ch * 2); yy++) {
            for (int xx = Math.max(cx0, dx - cw); xx < Math.min(cx1, dx + cw * 2); xx++) {
                double px0 = xx - (dx + 0.5 * cw), py0 = yy - (dy + 0.5 * ch);
                int ux = (int) Math.round(px0 * cos + py0 * sin + hw);
                int uy = (int) Math.round(-px0 * sin + py0 * cos + hh);
                if (ux < 0 || uy < 0 || ux >= cw || uy >= ch) continue;
                int sxp = sx + ux, syp = sy + uy;
                if (sxp < 0 || syp < 0 || sxp >= sw || syp >= sh) continue;
                int s = src[syp * sw + sxp];
                int a = (s >>> 24) & 0xFF;
                if (a == 0) continue;
                if (tintAlpha != 255) a = a * tintAlpha / 255;
                int r = (s >> 16) & 0xFF, g = (s >> 8) & 0xFF, b = s & 0xFF;
                if (colorize) { r = r * tr / 255; g = g * tg / 255; b = b * tb / 255; }
                px[yy * w + xx] = blend(px[yy * w + xx], r, g, b, a);
            }
        }
    }

    private static int blend(int dst, int r, int g, int b, int a) {
        if (a >= 255) return (255 << 24) | (r << 16) | (g << 8) | b;
        int da = (dst >>> 24) & 0xFF;
        int dr = (dst >> 16) & 0xFF, dg = (dst >> 8) & 0xFF, db = dst & 0xFF;
        int ia = 255 - a;
        int oa = a + da * ia / 255;
        if (oa == 0) return 0;
        int or = (r * a + dr * da * ia / 255) / oa;
        int og = (g * a + dg * da * ia / 255) / oa;
        int ob = (b * a + db * da * ia / 255) / oa;
        return (oa << 24) | (or << 16) | (og << 8) | ob;
    }

    private static int add(int dst, int r, int g, int b, int a) {
        int da = (dst >>> 24) & 0xFF;
        int dr = (dst >> 16) & 0xFF, dg = (dst >> 8) & 0xFF, db = dst & 0xFF;
        int ar = Math.min(255, dr + r * a / 255);
        int ag = Math.min(255, dg + g * a / 255);
        int ab = Math.min(255, db + b * a / 255);
        return (Math.max(da, a) << 24) | (ar << 16) | (ag << 8) | ab;
    }
}
