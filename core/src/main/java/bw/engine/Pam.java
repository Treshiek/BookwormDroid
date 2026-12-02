package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaTable;
import bw.lua.LuaVM;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PopCap's animation format (.PAM) and the animator the scripts drive through {@code sexy.*}.
 *
 * <p>Layout (all little endian): {@code u32 magic 0xBAF01954}, {@code i32 version}, {@code u8 frame
 * rate}, canvas position and size as {@code i16} twentieths, an image list (name plus the v1
 * rotation/translation), a sprite list, and the main sprite. Every sprite is a list of frames; a
 * frame removes, adds and moves the images that are on stage. The images themselves live next to the
 * .pam under {@code images/pam/images/} and are ordinary resources, masks and all.
 *
 * <p>{@link Anims} keeps one playing instance per animation id, which is exactly what the scripts
 * address with {@code sexy.LoadPAMFile/ClonePAM/PlayPopAnim/DrawPopAnim}.
 */
public final class Pam {
    private static final long MAGIC = 0xBAF01954L;

    public static final class Img {
        public String name;
        /** a, b, c, d, tx, ty — the image's placement inside the animation canvas */
        public double[] m = {1, 0, 0, 1, 0, 0};
    }

    public static final class Move {
        public int index;
        public double[] m = {1, 0, 0, 1, 0, 0};
        public boolean hasMatrix;
        public int[] srcRect;
        public int[] color;
        public int animFrame;
    }

    public static final class Add {
        public int index;
        public boolean sprite, additive;
        public int resource;
        public String name;
    }

    public static final class Frame {
        public String clip;
        public boolean stop;
        public int[] removes = new int[0];
        public Add[] adds = new Add[0];
        public Move[] moves = new Move[0];
        public String[][] commands = new String[0][];
    }

    public static final class Sprite {
        public String name;
        public Frame[] frames = new Frame[0];
        public Map<String, Integer> labels = new HashMap<>();
    }

    public final int version;
    public final int frameRate;
    public final double canvasX, canvasY, canvasW, canvasH;
    public final Img[] images;
    public final Sprite[] sprites;
    public final Sprite main;

    private final byte[] b;
    private int p;

    private Pam(byte[] b) {
        this.b = b;
        u32(); // magic, checked by parse
        version = i32();
        frameRate = u8();
        canvasX = i16() / 20.0;
        canvasY = i16() / 20.0;
        canvasW = i16() / 20.0;
        canvasH = i16() / 20.0;

        int imageCount = i16();
        images = new Img[Math.max(0, imageCount)];
        for (int i = 0; i < images.length; i++) images[i] = readImage();

        int spriteCount = i16();
        sprites = new Sprite[Math.max(0, spriteCount)];
        for (int i = 0; i < sprites.length; i++) sprites[i] = readSprite();

        Sprite m = null;
        if (version <= 3 || u8() != 0) m = readSprite();
        main = m;
    }

    public static Pam parse(byte[] data) {
        if (data == null || data.length < 16) return null;
        Pam p = new Pam(data);
        long magic = (p.b[0] & 0xFFL) | (p.b[1] & 0xFFL) << 8 | (p.b[2] & 0xFFL) << 16 | (p.b[3] & 0xFFL) << 24;
        if (magic != MAGIC) return null;
        return p;
    }

    private Img readImage() {
        Img im = new Img();
        im.name = string();
        if (version >= 4) { i16(); i16(); }
        if (version == 1) {
            double r = i16() / 1000.0;
            double tx = i16() / 20.0;
            double ty = i16() / 20.0;
            im.m = new double[]{Math.cos(r), Math.sin(r), -Math.sin(r), Math.cos(r), tx, ty};
        } else {
            double a = i32() / 1310720.0, b2 = i32() / 1310720.0, c = i32() / 1310720.0, d = i32() / 1310720.0;
            double tx = i16() / 20.0, ty = i16() / 20.0;
            im.m = new double[]{a, b2, c, d, tx, ty};
        }
        return im;
    }

    private Sprite readSprite() {
        Sprite s = new Sprite();
        double rate = frameRate;
        if (version >= 4) {
            s.name = string();
            if (version >= 6) string();
            rate = i32() / 65536.0;
        }
        int frameCount = i16();
        if (version >= 5) { i16(); i16(); }
        s.frames = new Frame[Math.max(0, frameCount)];
        for (int i = 0; i < s.frames.length; i++) {
            s.frames[i] = readFrame();
            String clip = s.frames[i].clip;
            if (clip != null && !s.labels.containsKey(clip)) s.labels.put(clip, i);
        }
        return s;
    }

    private Frame readFrame() {
        Frame f = new Frame();
        int flags = u8();
        if ((flags & 0x01) != 0) {
            int n = count();
            f.removes = new int[n];
            for (int i = 0; i < n; i++) {
                int idx = i16();
                f.removes[i] = idx >= 2047 ? i32() : idx;
            }
        }
        if ((flags & 0x02) != 0) {
            int n = count();
            f.adds = new Add[n];
            for (int i = 0; i < n; i++) {
                Add add = new Add();
                int af = u16();
                add.index = af & 2047;
                if (add.index == 2047) add.index = i32();
                add.sprite = (af & 32768) != 0;
                add.additive = (af & 16384) != 0;
                add.resource = u8();
                if (version >= 6 && add.resource == 255) add.resource = i16();
                if ((af & 8192) != 0) i16();
                if ((af & 4096) != 0) add.name = string();
                if ((af & 2048) != 0) i32();
                f.adds[i] = add;
            }
        }
        if ((flags & 0x04) != 0) {
            int n = count();
            f.moves = new Move[n];
            for (int i = 0; i < n; i++) f.moves[i] = readMove();
        }
        if ((flags & 0x08) != 0) f.clip = string();
        f.stop = (flags & 0x10) != 0;
        if ((flags & 0x20) != 0) {
            int n = u8();
            f.commands = new String[n][];
            for (int i = 0; i < n; i++) f.commands[i] = new String[]{string(), string()};
        }
        return f;
    }

    private Move readMove() {
        Move m = new Move();
        int flags = u16();
        m.index = flags & 1023;
        if (m.index == 1023) m.index = i32();
        double tx, ty;
        if ((flags & 4096) != 0) {
            double a = i32() / 65536.0, b2 = i32() / 65536.0, c = i32() / 65536.0, d = i32() / 65536.0;
            m.m = new double[6];
            m.m[0] = a; m.m[1] = b2; m.m[2] = c; m.m[3] = d;
            m.hasMatrix = true;
        } else if ((flags & 16384) != 0) {
            double r = i16() / 1000.0;
            m.m = new double[]{Math.cos(r), Math.sin(r), -Math.sin(r), Math.cos(r), 0, 0};
            m.hasMatrix = true;
        } else {
            m.m = new double[]{1, 0, 0, 1, 0, 0};
        }
        if ((flags & 2048) != 0) { tx = i32() / 20.0; ty = i32() / 20.0; }
        else { tx = i16() / 20.0; ty = i16() / 20.0; }
        m.m[4] = tx;
        m.m[5] = ty;
        if ((flags & 32768) != 0)
            m.srcRect = new int[]{i16() / 20, i16() / 20, i16() / 20, i16() / 20};
        if ((flags & 8192) != 0)
            m.color = new int[]{u8(), u8(), u8(), u8()};
        if ((flags & 1024) != 0) m.animFrame = i16();
        return m;
    }

    // ---------------------------------------------------------------- primitives

    private int u8() { return b[p++] & 0xFF; }
    private int u16() { int v = (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8; p += 2; return v; }
    private short i16() { return (short) u16(); }
    private int i32() {
        int v = (b[p] & 0xFF) | (b[p + 1] & 0xFF) << 8 | (b[p + 2] & 0xFF) << 16 | (b[p + 3] & 0xFF) << 24;
        p += 4;
        return v;
    }
    private long u32() { return i32() & 0xFFFFFFFFL; }
    private int count() { int n = u8(); return n == 255 ? i16() : n; }
    private String string() {
        int len = u16();
        String s = new String(b, p, len, StandardCharsets.UTF_8);
        p += len;
        return s;
    }

    // ---------------------------------------------------------------- one playing animation

    /** One animation instance: the play head, the list of images on stage and the blend colour. */
    public static final class Inst {
        public final Pam pam;
        public String file;
        public int id;
        public String callback;
        public int frame = -1;
        public double ticks;
        public boolean done = true;
        public boolean playing;
        public String clip;
        public int[] color = {255, 255, 255, 255};

        private final List<Object[]> stage = new ArrayList<>(); // {Img, transform double[6], srcRect, color}

        Inst(Pam pam, String file, int id, String callback) {
            this.pam = pam;
            this.file = file;
            this.id = id;
            this.callback = callback;
        }

        Inst cloneTo(int newId, String cb) {
            Inst c = new Inst(pam, file, newId, cb);
            c.frame = frame;
            c.ticks = ticks;
            c.done = done;
            c.playing = playing;
            c.clip = clip;
            c.color = color.clone();
            for (Object[] e : stage) c.stage.add(e.clone());
            return c;
        }

        public int labelFrame(String label) {
            if (pam.main == null || label == null) return -1;
            Integer i = pam.main.labels.get(label);
            return i == null ? -1 : i;
        }

        /** Play(label): rewind to the frame the label names and start running from there. */
        public void play(String label) {
            if (pam.main == null || pam.main.frames.length == 0) { done = true; return; }
            int start = labelFrame(label);
            if (start < 0) start = 0;
            clip = label;
            stage.clear();
            // a label mid-way assumes the images added by earlier frames are already on stage, so
            // replay the frames before it without drawing them
            for (int i = 0; i <= start; i++) apply(pam.main.frames[i]);
            frame = start;
            ticks = 0;
            done = false;
            playing = true;
        }

        public void reset() {
            stage.clear();
            frame = -1;
            ticks = 0;
            done = true;
            playing = false;
        }

        private void apply(Frame f) {
            for (int idx : f.removes) {
                // the index names the stage slot; PopAnim removes by position
                if (idx >= 0 && idx < stage.size()) stage.remove(idx);
                else stage.clear();
            }
            for (Add a : f.adds) {
                double[] m = {1, 0, 0, 1, 0, 0};
                int[] src = null;
                int[] col = null;
                if (a.resource >= 0 && a.resource < pam.images.length) {
                    Img im = pam.images[a.resource];
                    m = im.m.clone();
                }
                stage.add(new Object[]{a.resource, m, src, col, a});
            }
            for (Move mv : f.moves) {
                if (mv.index < 0 || mv.index >= stage.size()) continue;
                Object[] e = stage.get(mv.index);
                e[1] = mv.m.clone();
                if (mv.srcRect != null) e[2] = mv.srcRect;
                if (mv.color != null) e[3] = mv.color;
            }
        }

        /** one update tick (the app runs at the same 100 Hz the scripts assume) */
        public boolean update() {
            if (!playing || done) return false;
            Sprite s = pam.main;
            if (s == null) return false;
            double perFrame = pam.frameRate > 0 ? 100.0 / pam.frameRate : 1;
            ticks += 1;
            while (ticks >= perFrame && playing) {
                ticks -= perFrame;
                int next = frame + 1;
                if (next >= s.frames.length) {
                    playing = false;
                    done = true;
                    return true;
                }
                frame = next;
                apply(s.frames[frame]);
                if (s.frames[frame].stop) {
                    playing = false;
                    done = true;
                    return true;
                }
            }
            return false;
        }

        private final java.util.Set<String> missing = new java.util.HashSet<>();
        private boolean firstDraw = true;

        /** draws the stage at (x, y); the animation canvas' origin is the draw point */
        public void draw(Gfx g, Surface target, Resources res, int x, int y) {
            for (Object[] e : stage) {
                int resource = (Integer) e[0];
                if (resource < 0 || resource >= pam.images.length) continue;
                Img im = pam.images[resource];
                ImageRes img = res.imageByPath("images/pam/images/" + im.name);
                if (img == null) img = res.image(im.name);
                if (img == null) {
                    if (System.getenv("BW_TRACE") != null && missing.add(im.name))
                        System.out.println("[pam] missing image " + im.name);
                    continue;
                }
                img.ensure();
                if (System.getenv("BW_TRACE") != null && firstDraw) {
                    firstDraw = false;
                    int opaque = 0;
                    for (int q = 0; q < img.px.length; q++) if ((img.px[q] >>> 24) != 0) opaque++;
                    System.out.println("[pam] img '" + im.name + "' -> '" + img.name + "' " + img.w + "x" + img.h
                            + " opaque=" + opaque + "/" + img.px.length + " cols=" + img.cols + " rows=" + img.rows);
                }
                double[] m = (double[]) e[1];
                int[] src = (int[]) e[2];
                int[] col = (int[]) e[3];
                int cel = 0;
                int[] r = img.celRect(cel);
                if (src != null && src[2] > 0 && src[3] > 0) r = new int[]{src[0], src[1], src[2], src[3]};
                double deg = Math.toDegrees(Math.atan2(m[1], m[0]));
                int dx = (int) Math.round(x + m[4]);
                int dy = (int) Math.round(y + m[5]);
                int alpha = col == null ? 255 : col[3];
                int tr = col == null ? 255 : col[0];
                int tg = col == null ? 255 : col[1];
                int tb = col == null ? 255 : col[2];
                if (Math.abs(deg) < 0.01) {
                    target.blit(img.px, img.w, img.h, r[0], r[1], r[2], r[3], dx, dy,
                            Surface.MODE_NORMAL, true, tr, tg, tb, alpha * this.color[3] / 255);
                } else {
                    target.blitRotated(img.px, img.w, img.h, r[0], r[1], r[2], r[3], dx, dy, -deg,
                            true, tr, tg, tb, alpha * this.color[3] / 255);
                }
            }
        }
    }

    // ---------------------------------------------------------------- the sexy.* animator table

    /** The animation slots the scripts address by id; one per {@code PAMAnimator}. */
    public static final class Anims {
        public static Anims INSTANCE;

        private final Resources res;
        private final Gfx gfx;
        private final Surface target;
        private LuaVM vm;
        private final Map<Integer, Inst> insts = new LinkedHashMap<>();
        private final Map<String, Pam> cache = new HashMap<>();
        public int drawCalls;

        public Anims(Resources res, Gfx gfx, Surface target) {
            this.res = res;
            this.gfx = gfx;
            this.target = target;
        }

        public void bind(LuaVM vm) { this.vm = vm; }

        private Pam load(String file) {
            String key = file.replace('\\', '/').toLowerCase();
            if (cache.containsKey(key)) return cache.get(key);
            byte[] data = null;
            for (Map.Entry<String, byte[]> e : res.files.entrySet()) {
                if (e.getKey().replace('\\', '/').toLowerCase().equals(key)) { data = e.getValue(); break; }
            }
            if (data == null) {
                String withRoot = key.startsWith("images/") ? key : "images/pam/" + key;
                for (Map.Entry<String, byte[]> e : res.files.entrySet()) {
                    if (e.getKey().replace('\\', '/').toLowerCase().equals(withRoot)) { data = e.getValue(); break; }
                }
            }
            Pam pam = Pam.parse(data);
            cache.put(key, pam);
            return pam;
        }

        /**
         * The animation slot a chapter resource entry belongs to. The book's own entries carry the
         * animator's listener string rather than its id, so the slot is the first animator with that
         * listener that has no PAM loaded yet.
         */
        public int claimSlot(LuaVM vm, String callback) {
            Object cls = vm == null ? null : vm.globals.get("PAMAnimator");
            Object map = cls instanceof LuaTable ? vm.index(cls, "mAnimMap") : null;
            if (!(map instanceof LuaTable)) return -1;
            LuaTable animMap = (LuaTable) map;
            int best = -1;
            for (Object key : animMap.keys()) {
                Number k = LuaVM.toNumber(key);
                if (k == null) continue;
                int id = k.intValue();
                if (insts.containsKey(id)) continue;
                Object anim = animMap.get(key);
                if (!(anim instanceof LuaTable)) continue;
                if (callback != null && !callback.equals(((LuaTable) anim).get("mCallbackFuncStr"))) continue;
                if (best < 0 || id < best) best = id;
            }
            return best;
        }

        public void loadFile(String file, String cb, int id) {
            Pam pam = load(file);
            Inst inst = new Inst(pam, file, id, cb);
            insts.put(id, inst);
        }

        public void clone_(int src, int dst, String cb) {
            Inst from = insts.get(src);
            if (from == null) return;
            insts.put(dst, from.cloneTo(dst, cb));
        }

        public Inst get(int id) { return insts.get(id); }

        public void delete(int id) { insts.remove(id); }

        public void play(int id, String label) {
            if (System.getenv("BW_DEBUG") != null) System.out.println("[pam] play id=" + id + " label=" + label
                    + " known=" + (insts.containsKey(id)));
            Inst i = insts.get(id);
            if (i != null) i.play(label);
        }

        public void update(int id) {
            Inst i = insts.get(id);
            if (i == null) return;
            if (i.update()) notifyStopped(i);
        }

        private void notifyStopped(Inst i) {
            if (vm == null) return;
            Object cls = vm.globals.get("PAMAnimator");
            if (!(cls instanceof LuaTable)) return;
            Object fn = vm.index(cls, "PAMListener");
            if (fn instanceof LuaFunction) {
                try { vm.call(fn, i.id, "stopped"); }
                catch (RuntimeException e) { System.out.println("[pam] listener failed: " + e.getMessage()); }
            }
        }

        /** BW_TRACE: the next animator draws, to see what the battle PAMs put on screen */
        public static int traceBudget;

        /**
         * Draws an animator into the surface the script's first argument addresses. The scripts pass
         * whatever graphics object they were handed - the screen, a widget's, or an offscreen image's
         * (the arena caches its backdrop that way) - so the draw has to follow it rather than always
         * painting the frame.
         */
        public void draw(Object graphics, int id, int x, int y) {
            Inst i = insts.get(id);
            if (i == null) return;
            Surface to = surfaceOf(graphics);
            if (to != null && to != target) {
                Gfx into = new Gfx(to);
                drawInto(i, into, to, x, y);
                return;
            }
            draw(id, x, y);
        }

        private static Surface surfaceOf(Object graphics) {
            if (graphics instanceof Gfx) return ((Gfx) graphics).target();
            if (graphics instanceof LuaTable) {
                Object f = ((LuaTable) graphics).fallback;
                if (f instanceof Gfx) return ((Gfx) f).target();
                if (f instanceof Surface) return (Surface) f;
            }
            if (graphics instanceof Surface) return (Surface) graphics;
            return null;
        }

        private void drawInto(Inst i, Gfx into, Surface to, int x, int y) {
            drawCalls++;
            i.draw(into, to, res, x, y);
        }

        public void draw(int id, int x, int y) {
            Inst i = insts.get(id);
            if (i == null) return;
            drawCalls++;
            if (traceBudget > 0) {
                traceBudget--;
                StringBuilder sb = new StringBuilder("[pam] file=" + i.file + " sprites=" + i.pam.sprites.length
                        + " main=" + (i.pam.main == null ? "nil" : i.pam.main.frames.length + "f")
                        + " id=" + id + " at " + x + "," + y
                        + " frame=" + i.frame + " stage=" + i.stage.size());
                for (Object[] e : i.stage) {
                    int res = (Integer) e[0];
                    if (res < 0 || res >= i.pam.images.length) continue;
                    double[] m = (double[]) e[1];
                    sb.append(" [").append(i.pam.images[res].name).append(" src=").append(java.util.Arrays.toString((int[]) e[2]))
                      .append(" pos=").append(Math.round(m[4])).append(',').append(Math.round(m[5])).append(']');
                }
                System.out.println(sb);
            }
            i.draw(gfx, target, res, x, y);
        }
    }
}
