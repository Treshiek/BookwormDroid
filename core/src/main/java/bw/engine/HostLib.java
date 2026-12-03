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
    public static final int CURSOR_ARROW = 0, CURSOR_HAND = 1;

    /** names the scripts called that the host does not provide yet, with call counts */
    public static final Map<String, Integer> unimplemented = new LinkedHashMap<>();

    private final List<String> pakNames;
    private final Map<String, Object> profile = new LinkedHashMap<>();
    /** where the profile is read from and written to, or null to keep it in memory only */
    private final java.io.File profileFile;
    /** the mouse cursor the screen asked for (hand over clickable chapters, arrow elsewhere) */
    private int cursor = CURSOR_ARROW;

    public HostLib(List<String> pakNames) {
        this(pakNames, null);
    }

    public HostLib(List<String> pakNames, java.io.File profileFile) {
        this.pakNames = pakNames;
        this.profileFile = profileFile;
        loadProfile();
    }

    public java.io.File profileFile() {
        return profileFile;
    }

    /** the cursor the scripts last asked for with sexy.DoHandCursor/DoPointerCursor */
    public int cursor() {
        return cursor;
    }

    private static void reg(LuaTable t, String name, LuaFunction fn) {
        t.put(name, fn);
    }

    /**
     * Registers a method the scripts call with ':' ({@code sexy:PlayPopAnim(id, frame)}), dropping the
     * table itself from the argument list again.
     */
    private static void regSelf(LuaTable t, String name, LuaFunction fn) {
        t.put(name, (LuaFunction) (vm, a) -> fn.call(vm, a.length > 0 && a[0] == t
                ? java.util.Arrays.copyOfRange(a, 1, a.length) : a));
    }

    private static void stub(LuaTable t, String name, String kind) {
        t.put(name, (LuaFunction) (vm, a) -> {
            unimplemented.merge(kind + "." + name, 1, Integer::sum);
            return new Object[0];
        });
    }

    /**
     * sexy.*PopAnim: the native animator the scripts address by id. The Lua PAMAnimator hands out
     * the ids; every call here is the animation slot with that id.
     */
    private static void installPopAnim(LuaTable sexy) {

        regSelf(sexy, "LoadPAMFile", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            if (anims != null) anims.loadFile(LuaVM.tostr(a.length > 0 ? a[0] : null),
                    LuaVM.tostr(a.length > 1 ? a[1] : null), arg(a, 2, -1));
            return new Object[0];
        });
        regSelf(sexy, "ClonePAM", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            if (anims != null) anims.clone_(arg(a, 0, -1), arg(a, 1, -1), LuaVM.tostr(a.length > 2 ? a[2] : null));
            return new Object[0];
        });
        regSelf(sexy, "ResetPopAnim", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            if (anims != null) { Pam.Inst i = anims.get(arg(a, 0, -1)); if (i != null) i.reset(); }
            return new Object[0];
        });
        regSelf(sexy, "PlayPopAnim", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            // PlayPopAnim(frame, animId): the animation label comes first
            if (anims != null) anims.play(arg(a, 1, -1), LuaVM.tostr(a.length > 0 ? a[0] : null));
            return new Object[0];
        });
        regSelf(sexy, "UpdatePopAnim", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            if (anims != null) anims.update(arg(a, 0, -1));
            return new Object[0];
        });
        regSelf(sexy, "DrawPopAnim", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            if (anims != null)
                // DrawPopAnim(g, animId, x, y)
                anims.draw(a.length > 0 ? a[0] : null, arg(a, 1, -1), arg(a, 2, 0), arg(a, 3, 0));
            return new Object[0];
        });
        regSelf(sexy, "SetPopAnimColor", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            Pam.Inst i = anims == null ? null : anims.get(arg(a, 0, -1));
            if (i != null && a.length > 1) {
                Object c = a[1];
                if (c instanceof LuaTable) {
                    LuaTable t = (LuaTable) c;
                    i.color = new int[]{field(t, "r", 255), field(t, "g", 255), field(t, "b", 255), field(t, "a", 255)};
                }
            }
            return new Object[0];
        });
        regSelf(sexy, "DeletePopAnim", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            if (anims != null) anims.delete(arg(a, 0, -1));
            return new Object[0];
        });
        regSelf(sexy, "ChangePopAnimCallback", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            Pam.Inst i = anims == null ? null : anims.get(arg(a, 0, -1));
            if (i != null) i.callback = LuaVM.tostr(a.length > 1 ? a[1] : null);
            return new Object[0];
        });
        regSelf(sexy, "GetPopAnimFile", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            Pam.Inst i = anims == null ? null : anims.get(arg(a, 0, -1));
            return new Object[]{i == null ? null : i.file};
        });
        regSelf(sexy, "GetPopAnimLabelFrame", (vm, a) -> {
            Pam.Anims anims = Pam.Anims.INSTANCE;
            Pam.Inst i = anims == null ? null : anims.get(arg(a, 0, -1));
            return new Object[]{i == null ? -1 : i.labelFrame(LuaVM.tostr(a.length > 1 ? a[1] : null))};
        });
    }

    /**
     * The native half of a PAM-based creature class.
     *
     * <p>A creature's script half reads {@code self.mPAM} during its own {@code Init} (the PAM the
     * creature animates with, its attack wrappers and its lore panel all use it), but never creates
     * it: in the original the C++ {@code PAMBasedEnemy} base owns the animator and builds it from the
     * class' own data. The class declares that data with {@code GetInitialChapterResources}, whose
     * {@code .pam} entry is the animation, so every class that brings such a resource gets its
     * animator the moment its script is loaded.
     */
    private static void prepareCreatureClasses(LuaVM vm) {
        Pam.Anims anims = Pam.Anims.INSTANCE;
        if (anims == null) return;
        Object animatorClass = vm.globals.get("PAMAnimator");
        if (!(animatorClass instanceof LuaTable)) return;
        for (Object key : vm.globals.keys()) {
            if (!(key instanceof String)) continue;
            Object value = vm.globals.get(key);
            if (!(value instanceof LuaTable)) continue;
            LuaTable cls = (LuaTable) value;
            if (cls.get("mPAM") != null) continue;
            Object declared = cls.get("GetInitialChapterResources");
            if (!(declared instanceof LuaFunction)) continue;
            Object[] returned;
            try {
                returned = vm.call(declared, cls);
            } catch (RuntimeException e) {
                continue;
            }
            Object list = returned.length > 0 ? returned[0] : null;
            int n = list instanceof LuaTable ? ((LuaTable) list).length() : 0;
            for (int i = 0; i < n; i++) {
                Object r = ((LuaTable) list).get(i);
                if (!(r instanceof String)) continue;
                String file = (String) r;
                if (!file.toLowerCase().endsWith(".pam")) continue;
                Object ctor = vm.index(animatorClass, "new");
                if (!(ctor instanceof LuaFunction)) continue;
                Object animator = LuaVM.first(vm.call(ctor, animatorClass, file));
                if (animator != null) {
                    cls.put("mPAM", animator);
                    if (System.getenv("BW_DEBUG") != null)
                        System.out.println("[native] " + key + ".mPAM <- " + file);
                    break;
                }
            }
        }
    }

    private static int arg(Object[] a, int i, int def) {
        if (i < a.length && a[i] instanceof Number) return ((Number) a[i]).intValue();
        return def;
    }

    private static int field(LuaTable t, String key, int def) {
        Object v = t.get(key);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }

    public void install(LuaVM vm) {
        LuaTable g = vm.globals;
        // the C++ base classes create their animator when the class is registered, before the game
        // ever constructs an instance; do the same for every creature class a script brings in
        bw.lua.StdLib.dofileHook = HostLib::prepareCreatureClasses;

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
        regSelf(sexy, "GetFilesInDirectory", (v, a) -> getFilesInDirectory(LuaVM.tostr(a.length > 0 ? a[0] : "*")));
        regSelf(sexy, "StrLess", (v, a) -> new Object[]{LuaVM.tostr(a[0]).compareToIgnoreCase(LuaVM.tostr(a[1])) < 0});
        // the original binding is an integer RNG: scripts do `pool[NextRand() % #pool]`, which needs an
        // integer key. Float results index nothing and quietly yield nil.
        regSelf(sexy, "NextRand", (v, a) -> new Object[]{java.util.concurrent.ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE)});
        // {xOff, yOff, width, height} of the opaque part of an image (chapter hit areas, map checks)
        regSelf(sexy, "GetOffsetRectFromImage", (v, a) -> {
            ImageRes im = ImageRes.of(a.length > 0 ? a[0] : null);
            if (im == null) return new Object[]{0, 0, 0, 0};
            int[] r = im.offsetRect();
            return new Object[]{r[0], r[1], r[2], r[3]};
        });
        regSelf(sexy, "NumToCommaStr", (v, a) -> new Object[]{String.format("%,d", (long) ((Number) LuaVM.toNumber(a[0])).doubleValue())});
        regSelf(sexy, "PrintWarning", (v, a) -> new Object[0]);
        regSelf(sexy, "DoHandCursor", (v, a) -> { cursor = CURSOR_HAND; return new Object[0]; });
        regSelf(sexy, "DoPointerCursor", (v, a) -> { cursor = CURSOR_ARROW; return new Object[0]; });
        for (String s : new String[]{"DebugMsgBox", "SetMouseVisible",
                "DoCurtainTransition", "DoZoom", "PlaySample", "StopSample", "PlaySong", "FadeOutSample"}) {
            stub(sexy, s, "sexy");
        }
        installPopAnim(sexy);
        g.put("sexy", sexy);

        // ---- profile.* (save data; in-memory for now, later users/*.bwa on disk)
        LuaTable prof = new LuaTable();
        reg(prof, "Get", (v, a) -> new Object[]{profile.get(LuaVM.tostr(a[0]))});
        reg(prof, "Set", (v, a) -> { profile.put(LuaVM.tostr(a[0]), a.length > 1 ? a[1] : null); return new Object[0]; });
        reg(prof, "KeyExists", (v, a) -> new Object[]{profile.containsKey(LuaVM.tostr(a[0]))});
        reg(prof, "TableSize", (v, a) -> new Object[]{profile.size()});
        // profile tables: the scripts store chapter lists and ask how many entries they hold
        reg(prof, "GetTableSize", (v, a) -> {
            Object t = a.length > 0 ? profile.get(LuaVM.tostr(a[0])) : null;
            return new Object[]{t instanceof LuaTable ? ((LuaTable) t).keys().size() : 0};
        });
        reg(prof, "GetTable", (v, a) -> {
            Object t = a.length > 0 ? profile.get(LuaVM.tostr(a[0])) : null;
            if (t == null && a.length > 0) {
                t = new LuaTable();
                profile.put(LuaVM.tostr(a[0]), t);
            }
            return new Object[]{t};
        });
        reg(prof, "Delete", (v, a) -> { profile.remove(LuaVM.tostr(a[0])); return new Object[0]; });
        reg(prof, "Save", (v, a) -> { saveProfile(); return new Object[0]; });
        prof.put("get", prof.get("Get"));
        prof.put("set", prof.get("Set"));
        prof.put("save", prof.get("Save"));
        g.put("profile", prof);

        // ---- convpanel: the C++ conversation-panel singleton. The book's Update asks it every frame
        // whether a dialog is up; with nothing on screen nothing is blocked. The dialog pages
        // themselves are the tutorial system, which only runs once a chapter starts.
        LuaTable conv = new LuaTable();
        reg(conv, "Active", (v, a) -> new Object[]{false});
        for (String name : new String[]{"New", "AddNewPanel", "Activate", "SetGenericComp",
                "SetGenericCompletionCallback", "SetInactiveCallback", "SetUpdateCallback", "SetDrawCallback",
                "SetFinishedCallback", "AddTextPage", "SetDefaults", "SetContinueTextColor", "SetInnerColor",
                "SetAnim", "AlignAnim", "SlidePortrait", "SetTextRect", "OffsetPanelY", "SetPulseValues"}) {
            stub(conv, name, "convpanel");
        }
        g.put("convpanel", conv);

        // the scripts strip this suffix from the names returned by sexy.GetFilesInDirectory
        g.put("EXTENSION", ".lua");

        // setprot(class, instance[, level]) gives the instance the class as its prototype, which is how
        // the scripts build objects (BookManager:Init does exactly this). One-argument calls just mark a
        // table as protected, so they are a no-op here.
        g.put("setprot", (LuaFunction) (v, a) -> {
            if (a.length >= 2 && a[0] instanceof LuaTable && a[1] instanceof LuaTable)
                LuaVM.setProt(v, (LuaTable) a[0], (LuaTable) a[1]);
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

        // BattleEngine state machine values (the BE_* enum lives in the C++, never defined by the
        // scripts). Define them here so the battle state machine can compare against them.
        String[] beStates = {"INITIALIZED", "IDLE", "PRE_ATTACK", "ATTACK", "SWAP", "DYING",
                "RESTART_BATTLE", "END_CHAPTER", "MISC"};
        for (int i = 0; i < beStates.length; i++) g.put("BE_" + beStates[i], i);

        g.put("Rand", (LuaFunction) (v, a) -> new Object[]{java.util.concurrent.ThreadLocalRandom.current().nextInt()});
        g.put("IntUpdateLexWB", (LuaFunction) (v, a) -> new Object[0]);
    }

    // ---- profile storage
    //
    // The scripts keep their save data in `profile` (CompletedChapters, CurrentBook, EnabledMiniGames,
    // ...). The original writes a binary user file; the port writes the same values as a small text
    // file so saves survive a restart and can be inspected. Values are numbers, booleans, strings and
    // tables of those.

    /** reads the profile file if it exists; a missing file just means a new player */
    public void loadProfile() {
        profile.clear();
        if (profileFile == null || !profileFile.isFile()) return;
        try {
            java.util.List<String> lines = java.nio.file.Files.readAllLines(profileFile.toPath());
            for (String line : lines) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                int eq = t.indexOf('=');
                if (eq < 0) continue;
                String key = t.substring(0, eq).trim();
                Object v = parseValue(t.substring(eq + 1).trim());
                profile.put(key, v);
            }
        } catch (java.io.IOException e) {
            System.out.println("[warn] could not read profile " + profileFile + ": " + e.getMessage());
        }
    }

    /** writes the profile file, the way profile:Save() does when the game records progress */
    public void saveProfile() {
        if (profileFile == null) return;
        StringBuilder sb = new StringBuilder("# BookwormDroid profile\n");
        for (Map.Entry<String, Object> e : profile.entrySet())
            sb.append(e.getKey()).append(" = ").append(writeValue(e.getValue())).append('\n');
        try {
            java.io.File parent = profileFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            java.nio.file.Files.write(profileFile.toPath(), sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            System.out.println("[warn] could not write profile " + profileFile + ": " + e.getMessage());
        }
    }

    private static String writeValue(Object v) {
        if (v == null) return "nil";
        if (v instanceof String) return '"' + ((String) v).replace("\\", "\\\\").replace("\"", "\\\"") + '"';
        if (v instanceof LuaTable) {
            LuaTable t = (LuaTable) v;
            // 0-based dense tables are the game's arrays (chapter lists); everything else is a map
            boolean array = t.get(0) != null;
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Object k : t.keys()) {
                if (!first) sb.append("; ");
                first = false;
                if (array && k instanceof Integer) sb.append(writeValue(t.get(k)));
                else sb.append('[').append(writeValue(k)).append("]=").append(writeValue(t.get(k)));
            }
            return sb.append('}').toString();
        }
        return String.valueOf(v);
    }

    private static Object parseValue(String src) {
        Parser p = new Parser(src);
        Object v = p.value();
        return v;
    }

    /** minimal reader for the profile format above */
    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) { this.s = s; }

        Object value() {
            skip();
            if (i >= s.length()) return null;
            char c = s.charAt(i);
            if (c == '{') {
                i++;
                LuaTable t = new LuaTable();
                // the game's Lua keeps 0-based arrays (#t counts from 0), so bare values start at 0
                int index = 0;
                for (;;) {
                    skip();
                    if (i >= s.length()) break;
                    if (s.charAt(i) == '}') { i++; break; }
                    Object v;
                    boolean explicit = s.charAt(i) == '[';
                    if (explicit) {
                        i++;
                        v = value();
                        skip();
                        if (i < s.length() && s.charAt(i) == ']') i++;
                    } else {
                        v = value();
                    }
                    skip();
                    if (i < s.length() && s.charAt(i) == '=') {
                        i++;
                        Object val = value();
                        // numeric keys stay numeric: the save stores per-book lists (CompletedChapters[bookNum])
                        t.put(v instanceof Integer || v instanceof Double ? v : String.valueOf(v), val);
                    } else {
                        t.put(index++, v);
                    }
                    skip();
                    if (i < s.length() && (s.charAt(i) == ';' || s.charAt(i) == ',')) i++;
                }
                return t;
            }
            if (c == '"') {
                i++;
                StringBuilder sb = new StringBuilder();
                while (i < s.length() && s.charAt(i) != '"') {
                    char ch = s.charAt(i++);
                    if (ch == '\\' && i < s.length()) ch = s.charAt(i++);
                    sb.append(ch);
                }
                if (i < s.length()) i++;
                return sb.toString();
            }
            int start = i;
            while (i < s.length() && ";,}=]".indexOf(s.charAt(i)) < 0) i++;
            String tok = s.substring(start, i).trim();
            if (tok.equals("true")) return true;
            if (tok.equals("false")) return false;
            if (tok.equals("nil") || tok.isEmpty()) return null;
            try { return Integer.valueOf(tok); } catch (NumberFormatException ignored) { }
            try { return Double.valueOf(tok); } catch (NumberFormatException ignored) { }
            return tok;
        }

        void skip() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }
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
