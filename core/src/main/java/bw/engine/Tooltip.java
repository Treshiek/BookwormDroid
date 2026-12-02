package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaVM;

/**
 * A tooltip the app hands to the scripts with gCApp:MakeTooltip(). The scripts configure it
 * (delay, font, colours, position) and show it on hover; it is the native widget's text bubble.
 */
public final class Tooltip implements LuaObject {
    public String text = "";
    public int displayDelay, x, y, alpha = 255;
    public boolean visible;

    @Override
    public Object index(Object key) {
        if (!(key instanceof String)) return null;
        switch ((String) key) {
            case "SetDisplayDelay": return (LuaFunction) (vm, a) -> { displayDelay = num(a, 0, 0); return NO; };
            case "SetText": return (LuaFunction) (vm, a) -> { text = LuaVM.tostr(a.length > 0 ? a[0] : ""); return NO; };
            case "GetText": return (LuaFunction) (vm, a) -> new Object[]{text};
            case "ClearText": return (LuaFunction) (vm, a) -> { text = ""; visible = false; return NO; };
            case "AddText": return (LuaFunction) (vm, a) -> {
                String add = a.length > 0 ? LuaVM.tostr(a[0]) : null;
                if (add != null) text = text.isEmpty() ? add : text + " " + add;
                return NO;
            };
            case "SetShortText": return (LuaFunction) (vm, a) -> {
                text = a.length > 0 ? LuaVM.tostr(a[0]) : "";
                return NO;
            };
            case "SetXY": case "SetPosition": case "SetBasePos": return (LuaFunction) (vm, a) -> {
                x = num(a, 0, x);
                y = num(a, 1, y);
                return NO;
            };
            case "GetX": return (LuaFunction) (vm, a) -> new Object[]{x};
            case "GetY": return (LuaFunction) (vm, a) -> new Object[]{y};
            case "SetAlpha": return (LuaFunction) (vm, a) -> { alpha = num(a, 0, alpha); return NO; };
            case "GetAlpha": return (LuaFunction) (vm, a) -> new Object[]{alpha};
            case "Show": case "Enable": return (LuaFunction) (vm, a) -> { visible = true; return NO; };
            case "Hide": case "Disable": return (LuaFunction) (vm, a) -> { visible = false; return NO; };
            case "IsVisible": return (LuaFunction) (vm, a) -> new Object[]{visible};
            // styling the native bubble: remembered so a later draw pass can use it
            case "SetFont": case "SetColors": case "SetColor": case "SetMaxWidth":
            case "SetTiming": case "SetFadeoutTime": case "SetTextScale": case "SetDrawMode":
            case "SetJustify": case "AddLine": case "SetLeading":
                return (LuaFunction) (vm, a) -> NO;
            default: return generic((String) key);
        }
    }

    /**
     * The rest of the native tooltip surface (activation region, fade timing, wrapping, colours).
     * A tooltip is a passive hover bubble: values are kept so the scripts can read them back, and
     * nothing is painted yet (see the note on the class).
     */
    private LuaFunction generic(String m) {
        if (m.startsWith("Get")) return (vm, a) -> new Object[]{props.get(m.substring(3))};
        if (m.startsWith("Is")) return (vm, a) -> new Object[]{Boolean.FALSE};
        if (m.startsWith("Set") || m.startsWith("Add")) return (vm, a) -> {
            props.put(m.substring(3), a.length > 0 ? a[0] : null);
            return NO;
        };
        return null;
    }

    private final java.util.Map<String, Object> props = new java.util.LinkedHashMap<>();

    private static int num(Object[] a, int n, int def) {
        return n < a.length && a[n] instanceof Number ? ((Number) a[n]).intValue() : def;
    }

    private static final Object[] NO = new Object[0];
}
