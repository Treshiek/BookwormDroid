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

    public App(Resources resources, Surface screen) {
        this.resources = resources;
        this.screen = screen;
        this.gfx = new Gfx(screen);
    }

    @Override
    public Object index(Object key) {
        if (!(key instanceof String)) return null;
        final String m = (String) key;
        switch (m) {
            case "GetImage": return (LuaFunction) (vm, a) -> new Object[]{image(a.length > 0 ? LuaVM.tostr(a[0]) : null)};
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
            case "GetButtonX": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 0)};
            case "GetButtonY": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 1)};
            case "GetButtonH": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 3)};
            case "GetButtonW": return (LuaFunction) (vm, a) -> new Object[]{button(num(a, 0), 2)};
            case "IsKeyDown": return (LuaFunction) (vm, a) -> new Object[]{false};
            case "RegisterObject": case "UnregisterObject": return (LuaFunction) (vm, a) -> new Object[0];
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

    private int button(int id, int field) {
        int[] b = buttons.get(id);
        if (b != null) return b[field];
        Widget wgt = widgets.get(id);
        if (wgt != null) return field == 0 ? wgt.x : field == 1 ? wgt.y : field == 2 ? wgt.w : wgt.h;
        return 0;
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
