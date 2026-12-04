package bw.engine;

import bw.lua.LuaTable;
import bw.lua.LuaVM;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads the PopCap resource manifests (properties/*.xml) and resolves the IMAGE_/SOUND_/FONT_
 * globals the scripts use.
 *
 * <p>Art is stored as {@code name.gif} plus {@code name_.gif} (the alpha mask), so a resource is a
 * pair of files merged on load. Everything is decoded lazily: the manifests declare 1,118 resources
 * but a screen only touches a few dozen.
 */
public final class Resources {
    public final Map<String, byte[]> files;
    public final Decoder decoder;

    public static final class Entry {
        public final String id, path;
        public final int cols;
        Entry(String id, String path, int cols) { this.id = id; this.path = path; this.cols = cols; }
    }

    public final Map<String, Entry> images = new TreeMap<>();
    public final Map<String, Entry> fonts = new TreeMap<>();
    public final Map<String, Entry> sounds = new TreeMap<>();

    private final Map<String, ImageRes> imageCache = new LinkedHashMap<>();
    private final Map<String, FontRes> fontCache = new LinkedHashMap<>();
    public int decodeFailures, decodedImages;

    private Resources(Map<String, byte[]> files, Decoder decoder) {
        this.files = files;
        this.decoder = decoder;
    }

    public static Resources load(Map<String, byte[]> files, Decoder decoder) {
        Resources r = new Resources(files, decoder);
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            String k = e.getKey().toLowerCase();
            if (!k.startsWith("properties/") || !k.endsWith(".xml")) continue;
            r.parseManifest(new String(e.getValue(), java.nio.charset.StandardCharsets.ISO_8859_1));
        }
        if (System.getenv("BW_TRACE") != null) {
            int n = 0;
            for (Map.Entry<String, Entry> e : r.images.entrySet()) {
                if (!e.getKey().toLowerCase().contains("shadow")) continue;
                System.out.println("[res] entry " + e.getKey() + " -> " + e.getValue().path);
                if (++n >= 6) break;
            }
            System.out.println("[res] images=" + r.images.size());
            int m = 0;
            for (String k : r.files.keySet()) {
                String lk = k.replace('\\', '/').toLowerCase();
                if (!lk.contains("pam/")) continue;
                if (!(lk.contains("shadow") || lk.endsWith(".jpg"))) continue;
                System.out.println("[res] file " + k);
                if (++m >= 8) break;
            }
        }
        return r;
    }

    private void parseManifest(String xml) {
        String path = "", prefix = "";
        int i = 0;
        while (true) {
            int lt = xml.indexOf('<', i);
            if (lt < 0) break;
            int gt = xml.indexOf('>', lt);
            if (gt < 0) break;
            String tag = xml.substring(lt + 1, gt);
            i = gt + 1;
            if (tag.startsWith("!--") || tag.startsWith("/") || tag.startsWith("?")) continue;
            String name = tag.split("\\s+")[0];
            Map<String, String> at = attributes(tag);
            if (name.equals("SetDefaults")) {
                if (at.containsKey("path")) path = at.get("path");
                if (at.containsKey("idprefix")) prefix = at.get("idprefix");
                continue;
            }
            String id = at.get("id");
            if (id == null) continue;
            String full = prefix + id;
            int cols = 1;
            if (at.containsKey("cols")) {
                try { cols = Integer.parseInt(at.get("cols").trim()); } catch (NumberFormatException ignored) { }
            }
            String p = at.getOrDefault("path", id).replace('\\', '/');
            if (!path.isEmpty()) p = path.replace('\\', '/') + "/" + p;
            // a few manifests spell their base path "images\\\\mainmenu", which becomes a double slash
            // after the separator fix above; the pak keys never have one
            while (p.contains("//")) p = p.replace("//", "/");
            switch (name) {
                case "Image": images.put(full, new Entry(full, p, cols)); break;
                case "Font": fonts.put(full, new Entry(full, p, 1)); break;
                case "Sound": sounds.put(full, new Entry(full, p, 1)); break;
                default: break;
            }
        }
    }

    private static Map<String, String> attributes(String tag) {
        Map<String, String> out = new LinkedHashMap<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([\\w:]+)=\"([^\"]*)\"").matcher(tag);
        while (m.find()) out.put(m.group(1), m.group(2));
        return out;
    }

    // ---------------------------------------------------------------- images
    public ImageRes image(String name) {
        if (name == null) return null;
        ImageRes cached = imageCache.get(name);
        if (cached != null) return cached;
        ImageRes img;
        Entry e = images.get(name);
        if (e != null) {
            img = new ImageRes(name, e.cols, () -> loadPixels(e.path));
        } else {
            // "!__NAME" images are synthetic buffers the scripts create and draw into
            img = new ImageRes(name, 1, () -> null);
        }
        imageCache.put(name, img);
        return img;
    }

    /** an image by the file path the scripts pass instead of a resource id */
    public ImageRes imageByPath(String path) {
        String p = path.replace('\\', '/').toLowerCase();
        if (p.startsWith("images/")) p = p.substring("images/".length());
        String key = "!" + path;
        ImageRes cached = imageCache.get(key);
        if (cached != null) return cached;
        for (Map.Entry<String, Entry> e : images.entrySet()) {
            if (e.getValue().path.toLowerCase().equals(p)) {
                ImageRes img = image(e.getKey());
                imageCache.put(key, img);
                return img;
            }
        }
        // PAM part images are not in the image manifest: they are plain files in the pak, so the
        // path itself is the resource (images/pam/images/<part>.jpg next to a _.gif mask)
        String full = path.replace('\\', '/').toLowerCase();
        if (!fileExists(p) && fileExists(full)) p = full;
        if (fileExists(p)) {
            final String filePath = p;
            ImageRes img = new ImageRes(path, 1, () -> loadPixels(filePath));
            imageCache.put(key, img);
            return img;
        }
        return null;
    }

    /** keeps a derived copy of an image under its own name (grayscale variants) */
    public ImageRes cacheVariant(String key, ImageRes img) {
        imageCache.put(key, img);
        return img;
    }

    /** decodes path.ext plus its alpha mask path_<any ext>, if present */
    private Decoder.Image loadPixels(String path) {
        String[] exts = {".gif", ".png", ".jpg", ".jpeg", ".jp2"};
        for (String ext : exts) {
            byte[] data = file(path + ext);
            if (data == null) continue;
            Decoder.Image img = decoder.decode(data);
            if (img == null) { decodeFailures++; return null; }
            decodedImages++;
            // the mask does not have to share the colour image's extension: the book art is a .jpg
            // next to a '_.gif' mask (chapter icons, scenery), and that mask is what makes the
            // sprites transparent instead of leaving their rectangle on the map
            byte[] maskData = null;
            for (String mext : exts) {
                maskData = file(path + "_" + mext);
                if (maskData != null) break;
            }
            if (maskData != null) {
                Decoder.Image mask = decoder.decode(maskData);
                if (mask != null && mask.w == img.w && mask.h == img.h) applyMask(img, mask);
            }
            return img;
        }
        if (System.getenv("BW_TRACE") != null && miss.add(path)) System.out.println("[res] no file for '" + path + "'");
        return null;
    }

    private final java.util.Set<String> miss = new java.util.HashSet<>();

    /** turns a font atlas mask (white glyphs on black) into white pixels with coverage alpha */
    private static void toAlphaMask(Decoder.Image img) {
        for (int i = 0; i < img.px.length; i++) {
            int p = img.px[i];
            int lum = (((p >> 16) & 0xFF) * 30 + ((p >> 8) & 0xFF) * 59 + (p & 0xFF) * 11) / 100;
            img.px[i] = (lum << 24) | 0x00FFFFFF;
        }
    }

    private static void applyMask(Decoder.Image img, Decoder.Image mask) {
        for (int i = 0; i < img.px.length; i++) {
            int m = mask.px[i];
            int ma = (m >>> 24) & 0xFF;
            int alpha = ma != 255 && ma != 0 ? ma
                    : (((m >> 16) & 0xFF) * 30 + ((m >> 8) & 0xFF) * 59 + (m & 0xFF) * 11) / 100;
            img.px[i] = (alpha << 24) | (img.px[i] & 0x00FFFFFF);
        }
    }

    /** true when the pak holds an image file (any extension or its mask) at this path */
    private boolean fileExists(String path) {
        for (String ext : new String[]{".gif", ".png", ".jpg", ".jpeg", ".jp2"}) {
            if (file(path + ext) != null) return true;
        }
        return false;
    }

    private byte[] file(String path) {
        byte[] b = files.get(path);
        if (b != null) return b;
        // pak entries are stored with backslashes ("pam\\images\\x.jpg"), manifests use slashes
        String lower = path.replace('\\', '/').toLowerCase();
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            if (e.getKey().replace('\\', '/').toLowerCase().equals(lower)) return e.getValue();
        }
        return null;
    }

    // ---------------------------------------------------------------- fonts
    public FontRes font(String name) {
        if (name == null) return null;
        FontRes cached = fontCache.get(name);
        if (cached != null) return cached;
        Entry e = fonts.get(name);
        FontRes f = null;
        if (e != null) {
            byte[] txt = file(e.path);
            if (txt != null) {
                String base = e.path.endsWith(".txt") ? e.path.substring(0, e.path.length() - 4) : e.path;
                // the Humanst fonts ship only as "_<name>.png" (the glyph atlas with its own alpha);
                // the Cooper fonts ship as name.gif plus name_.gif, which loadPixels merges
                int slash = base.lastIndexOf('/');
                String underscored = base.substring(0, slash + 1) + "_" + base.substring(slash + 1);
                ImageRes img = new ImageRes(name + "_image", 1, () -> {
                    Decoder.Image im = loadPixels(base);
                    if (im != null) return im;
                    // that atlas is a white-on-black mask: the coverage is its luminance, and the
                    // glyph takes the colour the scripts set with SetColor()
                    Decoder.Image mask = loadPixels(underscored);
                    if (mask != null) toAlphaMask(mask);
                    return mask;
                });
                img.ensure();
                f = FontRes.parse(name, new String(txt, java.nio.charset.StandardCharsets.ISO_8859_1), img);
            }
        }
        fontCache.put(name, f);
        return f;
    }

    // ---------------------------------------------------------------- globals
    public void registerGlobals(LuaVM vm) {
        for (Map.Entry<String, Entry> e : images.entrySet()) {
            LuaTable t = new LuaTable();
            t.fallback = image(e.getKey());
            vm.globals.put(e.getKey(), t);
        }
        for (Map.Entry<String, Entry> e : fonts.entrySet()) {
            FontRes f = font(e.getKey());
            if (f == null) continue;
            LuaTable t = new LuaTable();
            t.fallback = f;
            vm.globals.put(e.getKey(), t);
        }
        for (String id : sounds.keySet()) vm.globals.put(id, id);
    }
}
