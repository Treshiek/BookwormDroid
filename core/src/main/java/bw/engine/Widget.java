package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaVM;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The C++ side of a widget: position, size, visibility and the button services the scripts use.
 * Lua widgets link to one of these with SetLinkedObject() and then call through to it.
 */
public final class Widget implements LuaObject {
    public final int id;
    public int x, y, w, h;
    public boolean visible = true, disabled, down, over, checked;
    public Object luaObject;

    private final Map<String, Object> props = new LinkedHashMap<>();

    public Widget(int id) {
        this.id = id;
    }

    public Widget(int id, int x, int y, int w, int h) {
        this.id = id;
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
    }

    @Override
    public Object index(Object key) {
        if (!(key instanceof String)) return null;
        final String m = (String) key;
        switch (m) {
            case "RegisterObject": return (LuaFunction) (vm, a) -> {
                if (a.length > 0) luaObject = a[0];
                return NO;
            };
            case "GetId": case "GetID": return (LuaFunction) (vm, a) -> new Object[]{id};
            case "GetButtonX": case "GetX": case "GetAbsPos": return (LuaFunction) (vm, a) -> new Object[]{x};
            case "GetButtonY": case "GetY": return (LuaFunction) (vm, a) -> new Object[]{y};
            case "GetButtonH": case "GetHeight": return (LuaFunction) (vm, a) -> new Object[]{h};
            case "GetButtonW": case "GetWidth": return (LuaFunction) (vm, a) -> new Object[]{w};
            case "SetXY": return (LuaFunction) (vm, a) -> { x = n(a, 0, x); y = n(a, 1, y); return NO; };
            case "SetX": return (LuaFunction) (vm, a) -> { x = n(a, 0, x); return NO; };
            case "SetY": return (LuaFunction) (vm, a) -> { y = n(a, 0, y); return NO; };
            case "SetSize": return (LuaFunction) (vm, a) -> { w = n(a, 0, w); h = n(a, 1, h); return NO; };
            case "SetVisible": return (LuaFunction) (vm, a) -> { visible = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "SetDisabled": return (LuaFunction) (vm, a) -> { disabled = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "IsVisible": return (LuaFunction) (vm, a) -> new Object[]{visible};
            case "IsDisabled": return (LuaFunction) (vm, a) -> new Object[]{disabled};
            case "GetIsDown": return (LuaFunction) (vm, a) -> new Object[]{down};
            case "GetIsOver": return (LuaFunction) (vm, a) -> new Object[]{over};
            case "SetButtonState": return (LuaFunction) (vm, a) -> { down = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "SetChecked": return (LuaFunction) (vm, a) -> { checked = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "GetChecked": return (LuaFunction) (vm, a) -> new Object[]{checked};
            case "GetParent": return (LuaFunction) (vm, a) -> new Object[0];
            case "GetState": return (LuaFunction) (vm, a) -> new Object[]{props.get("state")};
            case "SetState": return (LuaFunction) (vm, a) -> { props.put("state", a.length > 0 ? a[0] : null); return NO; };
            case "SetText": case "SetLabel": case "SetShortText": case "EditWidgetText":
            case "SetDisabled2": case "SetCallback": case "SetLayoutFile": case "PositionButton":
            case "MarkDirty": case "Resize": case "AddWidget": case "RemoveWidget": case "SafeDeleteWidget":
            case "SetFocus": case "WantsFocus": case "BlockMouseEvents": case "SetDrawPriority":
            case "SetPriority": case "SetHotSpot": case "SetVisible2": case "Enable": case "Disable":
                return (LuaFunction) (vm, a) -> NO;
            default: {
                App.unimplemented.merge("Widget." + m, 1, Integer::sum);
                return (LuaFunction) (vm, a) -> NO;
            }
        }
    }

    private static int n(Object[] a, int i, int def) {
        if (i >= a.length) return def;
        Number v = LuaVM.toNumber(a[i]);
        return v == null ? def : (int) v.doubleValue();
    }

    private static final Object[] NO = new Object[0];

    @Override
    public String toString() { return "widget#" + id; }
}
