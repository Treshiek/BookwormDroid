package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaTable;
import bw.lua.LuaVM;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * The first slice of the C++ side: the globals the scripts call while loading.
 *
 * <p>Everything here is data-driven from the pak, so it runs unchanged on desktop and Android.
 * Unimplemented calls are recorded in {@link #unimplemented} instead of failing, which turns a boot
 * attempt into a work list.
 */
public final class HostLib {
    /** names the scripts called that the host does not provide yet, with call counts */
    public static final Map<String, Integer> unimplemented = new LinkedHashMap<>();

    private final List<String> pakNames;
    private final Map<String, Object> profile = new LinkedHashMap<>();

    public HostLib(List<String> pakNames) {
        this.pakNames = pakNames;
    }

    private static void reg(LuaTable t, String name, LuaFunction fn) {
        t.put(name, fn);
    }

    private static void stub(LuaTable t, String name, String kind) {
        t.put(name, (LuaFunction) (vm, a) -> {
            unimplemented.merge(kind + "." + name, 1, Integer::sum);
            return new Object[0];
        });
    }

    public void install(LuaVM vm) {
        LuaTable g = vm.globals;

        // ---- constants the scripts read
        LuaTable keyCode = new LuaTable();
        keyCode.put("CONTROL", 17);
        keyCode.put("DOWN", 40);
        keyCode.put("LEFT", 37);
        keyCode.put("RIGHT", 39);
        keyCode.put("SHIFT", 16);
        keyCode.put("UP", 38);
        g.put("KeyCode", keyCode);

        LuaTable d3d = new LuaTable();
        d3d.put("UseA8R8G8B8", 1);
        g.put("D3DImageFlags", d3d);

        // ---- sexy.*
        LuaTable sexy = new LuaTable();
        reg(sexy, "GetFilesInDirectory", (v, a) -> getFilesInDirectory(LuaVM.tostr(a.length > 0 ? a[0] : "*")));
        reg(sexy, "StrLess", (v, a) -> new Object[]{LuaVM.tostr(a[0]).compareToIgnoreCase(LuaVM.tostr(a[1])) < 0});
        // the original binding is an integer RNG: scripts do `pool[NextRand() % #pool]`, which needs an
        // integer key. Float results index nothing and quietly yield nil.
        reg(sexy, "NextRand", (v, a) -> new Object[]{java.util.concurrent.ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE)});
        // {xOff, yOff, width, height} of the opaque part of an image (chapter hit areas, map checks)
        reg(sexy, "GetOffsetRectFromImage", (v, a) -> {
            ImageRes im = ImageRes.of(a.length > 0 ? a[0] : null);
            if (im == null) return new Object[]{0, 0, 0, 0};
            int[] r = im.offsetRect();
            return new Object[]{r[0], r[1], r[2], r[3]};
        });
        reg(sexy, "NumToCommaStr", (v, a) -> new Object[]{String.format("%,d", (long) ((Number) LuaVM.toNumber(a[0])).doubleValue())});
        reg(sexy, "PrintWarning", (v, a) -> new Object[0]);
        for (String s : new String[]{"DebugMsgBox", "DoHandCursor", "DoPointerCursor", "SetMouseVisible",
                "DoCurtainTransition", "DoZoom", "PlaySample", "StopSample", "PlaySong", "FadeOutSample",
                "LoadPAMFile", "PlayPopAnim", "UpdatePopAnim", "DeletePopAnim", "SetPopAnimColor",
                "ChangePopAnimCallback", "GetPopAnimFile", "GetPopAnimLabelFrame", "ResetPopAnim"}) {
            stub(sexy, s, "sexy");
        }
        g.put("sexy", sexy);

        // ---- profile.* (save data; in-memory for now, later users/*.bwa on disk)
        LuaTable prof = new LuaTable();
        reg(prof, "Get", (v, a) -> new Object[]{profile.get(LuaVM.tostr(a[0]))});
        reg(prof, "Set", (v, a) -> { profile.put(LuaVM.tostr(a[0]), a.length > 1 ? a[1] : null); return new Object[0]; });
        reg(prof, "KeyExists", (v, a) -> new Object[]{profile.containsKey(LuaVM.tostr(a[0]))});
        reg(prof, "TableSize", (v, a) -> new Object[]{profile.size()});
        reg(prof, "Delete", (v, a) -> { profile.remove(LuaVM.tostr(a[0])); return new Object[0]; });
        reg(prof, "Save", (v, a) -> new Object[0]);
        prof.put("get", prof.get("Get"));
        prof.put("set", prof.get("Set"));
        prof.put("save", prof.get("Save"));
        g.put("profile", prof);

        // the scripts strip this suffix from the names returned by sexy.GetFilesInDirectory
        g.put("EXTENSION", ".lua");

        // setprot(class, instance[, level]) gives the instance the class as its prototype, which is how
        // the scripts build objects (BookManager:Init does exactly this). One-argument calls just mark a
        // table as protected, so they are a no-op here.
        g.put("setprot", (LuaFunction) (v, a) -> {
            if (a.length >= 2 && a[0] instanceof LuaTable && a[1] instanceof LuaTable) {
                LuaTable cls = (LuaTable) a[0];
                LuaTable inst = (LuaTable) a[1];
                if (inst.meta == null) inst.meta = new LuaTable();
                inst.meta.put("__index", cls);
            }
            return new Object[0];
        });

        // Links a Lua widget object to the host widget it wraps. The scripts call this as
        // SetLinkedObject(theCObj, self) (see LuaWidget:Init), so take whichever argument is the Lua table.
        g.put("SetLinkedObject", (LuaFunction) (v, a) -> {
            if (a.length >= 2) {
                LuaTable lua = a[0] instanceof LuaTable ? (LuaTable) a[0]
                        : a[1] instanceof LuaTable ? (LuaTable) a[1] : null;
                Object obj = lua == a[0] ? a[1] : a[0];
                if (lua != null) {
                    lua.put("mCObj", obj);
                    // linking a screen widget also exposes its child buttons on the Lua object, which
                    // is how the scripts read them (self["ButtonId_Continue"])
                    if (obj instanceof Widget) ((Widget) obj).publishTo(lua);
                }
            }
            return new Object[0];
        });

        // the widget state machine values (BookManager/Book/TreasureScreen compare GetState() against
        // these and drive transitions with them). The enum lives in the C++, not in the scripts.
        String[] states = {"Normal", "BookSlideIn", "BookSlideOut", "MapSlideIn", "MapSlideOut"};
        for (int i = 0; i < states.length; i++) g.put("State_" + states[i], i);

        g.put("Rand", (LuaFunction) (v, a) -> new Object[]{java.util.concurrent.ThreadLocalRandom.current().nextInt()});
        g.put("IntUpdateLexWB", (LuaFunction) (v, a) -> new Object[0]);
    }

    /** Returns the bare file names matching a Windows glob; {@code *.lua} matches the bytecode {@code .luc}. */
    private Object[] getFilesInDirectory(String glob) {
        String g = glob.replace('\\', '/').toLowerCase();
        if (g.endsWith(".lua")) g = g.substring(0, g.length() - 4) + ".luc";
        String dir = g.contains("/") ? g.substring(0, g.lastIndexOf('/') + 1) : "";
        String pat = g.substring(dir.length());
        boolean asLua = glob.toLowerCase().endsWith(".lua");
        TreeSet<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : pakNames) {
            String k = name.toLowerCase();
            if (!k.startsWith(dir)) continue;
            String rest = k.substring(dir.length());
            if (rest.contains("/")) continue;               // directory listing is not recursive
            if (!globMatch(pat, rest)) continue;
            String bare = name.substring(dir.length());
            // scripts see the Lua-side name: *.lua is stored as *.luc in the pak
            if (asLua && bare.toLowerCase().endsWith(".luc")) bare = bare.substring(0, bare.length() - 4) + ".lua";
            out.add(bare);
        }
        return new ArrayList<>(out).toArray();
    }

    private static boolean globMatch(String pat, String s) {
        int pi = 0, si = 0, star = -1, mark = 0;
        while (si < s.length()) {
            if (pi < pat.length() && (pat.charAt(pi) == '?' || pat.charAt(pi) == s.charAt(si))) {
                pi++; si++;
            } else if (pi < pat.length() && pat.charAt(pi) == '*') {
                star = pi++; mark = si;
            } else if (star >= 0) {
                pi = star + 1; si = ++mark;
            } else return false;
        }
        while (pi < pat.length() && pat.charAt(pi) == '*') pi++;
        return pi == pat.length();
    }
}
