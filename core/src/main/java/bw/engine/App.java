package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaTable;
import bw.lua.LuaVM;

import java.util.LinkedHashMap;
import java.util.Map;

/** The SexyAppFramework app object the scripts know as {@code gCApp}. */
public final class App implements LuaObject {
    /** host methods the scripts called that are not implemented yet */
    public static final Map<String, Integer> unimplemented = new LinkedHashMap<>();

    public final Resources resources;
    public final Surface screen;
    public final Gfx gfx;
    private final Map<Integer, int[]> buttons = new LinkedHashMap<>();
    private final Map<Integer, Widget> widgets = new LinkedHashMap<>();
    private Object state;

    /**
     * The screen the app switches to when the chapter screen hands over to the game. The C++ app
     * builds the battle screen here; the host installs the one it can drive (headless harness,
     * desktop window, Android view).
     */
    public interface ScreenHost {
        void enterBattle();
    }

    public ScreenHost screenHost;

    public App(Resources resources, Surface screen) {
        this.resources = resources;
        this.screen = screen;
        this.gfx = new Gfx(screen);
        // the scripts' sexy.*PopAnim calls address these slots by animation id
        Pam.Anims.INSTANCE = new Pam.Anims(resources, this.gfx, screen);
    }

    @Override
    public Object index(Object key) {
        Object raw = rawIndex(key);
        if (!(raw instanceof LuaFunction)) return raw;
        LuaFunction fn = (LuaFunction) raw;
        // the scripts call host methods with ':', so the app object arrives as the first argument
        return (LuaFunction) (vm, a) -> fn.call(vm, a.length > 0 && a[0] == this
                ? java.util.Arrays.copyOfRange(a, 1, a.length) : a);
    }

    private Object rawIndex(Object key) {
        if (!(key instanceof String)) return null;
        final String m = (String) key;
        switch (m) {
            case "GetImage": return (LuaFunction) (vm, a) -> {
                String path = a.length > 0 ? LuaVM.tostr(a[0]) : null;
                String variant = a.length > 1 ? LuaVM.tostr(a[1]) : null;
                return new Object[]{image(path, variant)};
            };
            // grayscale copies (the status-icon strip spends most of its time greyed out)
            case "MakeGrayscale": return (LuaFunction) (vm, a) -> new Object[]{grayscale(a.length > 0 ? a[0] : null)};
            case "MakeTooltip": return (LuaFunction) (vm, a) -> new Object[]{new Tooltip()};
            case "GetFont": return (LuaFunction) (vm, a) -> new Object[]{font(a.length > 0 ? LuaVM.tostr(a[0]) : null)};
            case "GetGraphics": return (LuaFunction) (vm, a) -> new Object[]{gfx};
            case "GetWidget": return (LuaFunction) (vm, a) -> new Object[]{widget(num(a, 0))};
            case "AddWidget": case "RemoveWidget": case "SafeDeleteWidget": case "AddDialog":
                return (LuaFunction) (vm, a) -> new Object[0];
            case "GetWidth": case "GetScreenWidth": case "GetAppWidth":
                return (LuaFunction) (vm, a) -> new Object[]{screen.w};
            case "GetHeight": case "GetScreenHeight": case "GetAppHeight":
                return (LuaFunction) (vm, a) -> new Object[]{screen.h};
            case "Is3DAccelerated": return (LuaFunction) (vm, a) -> new Object[]{false};
            // the screens gate their per-frame work on these: no cutscene is running and no
            // hydra lockout is queued while the chapter screen is up
            case "DoingCurtainTransition": case "QueuedHydraLockout": case "DoingGameTransition":
                return (LuaFunction) (vm, a) -> new Object[]{false};
            // the chapter screen is done: tear its widgets down and let the battle screen take over
            case "DoCSToGameTransition": return (LuaFunction) (vm, a) -> {
                if (screenHost != null) screenHost.enterBattle();
                return new Object[0];
            };
            case "GetButtonX": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 0)};
            case "GetButtonY": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 1)};
            case "GetButtonH": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 3)};
            case "GetButtonW": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 2)};
            case "IsKeyDown": return (LuaFunction) (vm, a) -> new Object[]{false};
            case "RegisterObject": case "UnregisterObject": return (LuaFunction) (vm, a) -> new Object[0];
            // the port decodes chapter art synchronously, so the load is already done when the book
            // asks: answering true lets it go straight on to the stage instead of waiting for a
            // callback the original app fired when its loader finished
            case "StartLoadChapterResources": return (LuaFunction) (vm, a) -> {
                loadChapterResources(vm, a);
                return new Object[]{Boolean.TRUE};
            };
            // dismisses the chapter's opening cut scene and hands control to the battle engine
            case "CloseCutScene": return (LuaFunction) (vm, a) -> {
                Object eng = vm.globals.get("gBattleEngine");
                if (eng instanceof LuaTable) {
                    ((LuaTable) eng).put("mPlayingCutScene", false);
                    ((LuaTable) eng).put("mCurrentCutScene", null);
                }
                return new Object[0];
            };
            case "CanShowTilePips": return (LuaFunction) (vm, a) -> new Object[]{Boolean.TRUE};
            case "GetState": return (LuaFunction) (vm, a) -> new Object[]{state};
            case "SetState": return (LuaFunction) (vm, a) -> { state = a.length > 0 ? a[0] : null; return new Object[0]; };
            case "Draw": return (LuaFunction) (vm, a) -> new Object[0];
            case "Update": return (LuaFunction) (vm, a) -> new Object[0];
            case "GetLastMousePos": case "GetMousePos":
                return (LuaFunction) (vm, a) -> new Object[]{0, 0};
            case "GetUpdateCount": return (LuaFunction) (vm, a) -> new Object[]{0};
            case "SetFocus": case "ClearUpdateBacklog": case "MarkDirty": case "SetCursor":
            case "DoPointerCursor": case "DoHandCursor": case "PreventRightClick": case "SetMouseVisible":
            case "AddOverlayCallback": case "RemoveOverlayCallback": case "EnableTooltips":
            case "AllowTooltips": case "PlaySample": case "StopSample": case "PlaySong":
            case "PlaySampleMinTime": case "PlayPitchShiftedSample": case "PlayChainedSample":
            case "PlayDelayedSample": case "PlayMusic": case "FadeOutSample": case "ReleaseCachedSample":
            case "PlayCachedSample": case "SetSampleVolume":
                return (LuaFunction) (vm, a) -> new Object[0];
            default: {
                unimplemented.merge("gCApp." + m, 1, Integer::sum);
                return (LuaFunction) (vm, a) -> new Object[0];
            }
        }
    }

    /**
     * Starts the loads a chapter's resource list asks for. Entries are {mType, mString,
     * mStrParameter, mIntParameter}: type 2 is a PAM bound to an animation slot, whose callback
     * string is the animator's listener. The port decodes synchronously, so by the time this returns
     * every animation the chapter needs is playable.
     */
    private void loadChapterResources(LuaVM vm, Object[] a) {
        // the book passes a flag first and its resource list second
        LuaTable entries = null;
        for (Object arg : a) if (arg instanceof LuaTable) { entries = (LuaTable) arg; break; }
        if (entries == null) return;
        if (System.getenv("BW_DEBUG") != null)
            System.out.println("[app] StartLoadChapterResources n=" + entries.get("n"));
        Pam.Anims anims = Pam.Anims.INSTANCE;
        for (int i = 1; ; i++) {
            Object e = entries.get(Long.valueOf(i));
            if (e == null) e = entries.get(i);
            if (!(e instanceof LuaTable)) break;
            LuaTable entry = (LuaTable) e;
            int type = intOf(entry.get("mType"), -1);
            if (type != 2) continue;
            String file = LuaVM.tostr(entry.get("mString"));
            String cb = LuaVM.tostr(entry.get("mStrParameter"));
            int id = intOf(entry.get("mIntParameter"), -1);
            if (id < 0) id = anims.claimSlot(vm, cb);
            if (System.getenv("BW_DEBUG") != null)
                System.out.println("[app] chapter pam " + file + " cb=" + cb + " id=" + id);
            if (anims != null && id >= 0) anims.loadFile(file, cb, id);
        }
    }

    private static int intOf(Object o, int def) {
        Number n = LuaVM.toNumber(o);
        return n == null ? def : (int) n.doubleValue();
    }

    /** a resource by id, or by the path the scripts pass with an optional variant name */
    private ImageRes image(String name, String variant) {
        if (name == null) return null;
        ImageRes direct = resources.image(name);
        if (direct != null && variant == null) return direct;
        // "images/characters/status_icons", "grayscale": the app caches a second copy of that image
        ImageRes src = direct;
        if (src == null || src.w == 0) src = resources.imageByPath(name);
        if (src == null) return null;
        if (variant == null) return src;
        return resources.cacheVariant(name + ":" + variant, src);
    }

    /** MakeGrayscale: a copy of the image with its colour turned into luminance */
    private ImageRes grayscale(Object o) {
        ImageRes src = ImageRes.of(o);
        if (src == null) return null;
        src.ensure();
        int[] px = new int[src.px.length];
        for (int i = 0; i < px.length; i++) {
            int p = src.px[i];
            int lum = (((p >> 16) & 0xFF) * 30 + ((p >> 8) & 0xFF) * 59 + (p & 0xFF) * 11) / 100;
            px[i] = (p & 0xFF000000) | (lum << 16) | (lum << 8) | lum;
        }
        return new ImageRes(src.name + "_gray", src.w, src.h, px, src.cols);
    }

    private int button(int id, int field) {
        int[] b = buttons.get(id);
        if (b != null) return b[field];
        Widget wgt = widgets.get(id);
        if (wgt != null) return field == 0 ? wgt.x : field == 1 ? wgt.y : field == 2 ? wgt.w : wgt.h;
        return 0;
    }

    /** the app tears a screen down: its widget and child buttons stop taking input and drawing */
    public void removeWidget(int id) {
        Widget w = widgets.remove(id);
        if (w != null) {
            w.buttons.clear();
            w.luaObject = null;
            w.visible = false;
        }
    }

    /** stable host widget per id, so the Lua widget layer can link and look it up */
    public Widget widget(int id) {
        return widgets.computeIfAbsent(id, Widget::new);
    }

    /** layout data comes from the XML layout files; until those are wired the buttons sit at 0,0 */
    public void setButton(int id, int x, int y, int w, int h) {
        buttons.put(id, new int[]{x, y, w, h});
    }

    private Object image(String name) {
        if (name == null) return null;
        ImageRes img = resources.image(name);
        LuaTable t = new LuaTable();
        t.fallback = img;
        return t;
    }

    private Object font(String name) {
        FontRes f = resources.font(name);
        if (f == null) return null;
        LuaTable t = new LuaTable();
        t.fallback = f;
        return t;
    }

    private static int num(Object[] a, int n) {
        if (n >= a.length) return 0;
        Number v = LuaVM.toNumber(a[n]);
        return v == null ? 0 : (int) v.doubleValue();
    }
}
