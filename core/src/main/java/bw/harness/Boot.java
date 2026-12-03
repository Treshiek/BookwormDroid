package bw.harness;

import bw.lua.LuaError;
import bw.lua.LuaFunction;
import bw.lua.LuaTable;
import bw.lua.LuaVM;
import bw.lua.StdLib;
import bw.lua.Undump;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Headless driver: opens the user's own main.pak, undumps every script, then executes main.luc and
 * main.LoadRequiredScripts() on the recovered VM.
 *
 * <pre>java -cp out bw.harness.Boot "path/to/main.pak"</pre>
 */
public final class Boot {
    private static final boolean DEBUG = System.getenv("BW_DEBUG") != null;
    private static final boolean TRACE = System.getenv("BW_TRACE") != null;

    public static final String VERSION = "0.1.0";

    private static void usage() {
        System.out.println("BookwormDroid " + VERSION);
        System.out.println("Native (no emulation, no Wine, no DirectDraw) engine for Bookworm Adventures Deluxe.");
        System.out.println();
        System.out.println("Usage:");
        System.out.println("  java -jar bookwormdroid.jar [options] [path]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  -h, --help       show this help and exit");
        System.out.println("  -V, --version    print version and exit");
        System.out.println("  --pak, --dir PATH  path to main.pak or a game directory (default: main.pak)");
        System.out.println();
        System.out.println("The path may be a main.pak file or a directory containing main.pak plus loose assets.");
        System.out.println("No game assets are shipped; point at your own copy.");
    }

    public static void main(String[] args) throws Exception {
        String pakArg = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.equals("-h") || a.equals("--help")) { usage(); return; }
            if (a.equals("-V") || a.equals("--version")) { System.out.println(VERSION); return; }
            if (a.equals("--pak") || a.equals("--dir")) {
                if (i + 1 >= args.length) { System.err.println("missing value for " + a); usage(); return; }
                pakArg = args[++i];
                continue;
            }
            if (a.startsWith("--")) { System.err.println("unknown option: " + a); usage(); return; }
            if (pakArg == null) { pakArg = a; }
            else { System.err.println("unexpected extra argument: " + a); usage(); return; }
        }
        if (pakArg == null) pakArg = "main.pak";
        Path pak = Paths.get(pakArg);
        if (!java.nio.file.Files.exists(pak)) {
            System.err.println("error: path does not exist: " + pak);
            usage();
            return;
        }
        Map<String, byte[]> files = Pak.load(pak);
        System.out.println("pak: " + pak + "  entries=" + files.size());

        // ---- 1. every script must undump
        int scripts = 0, functions = 0, instructions = 0, failed = 0;
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            if (!e.getKey().startsWith("scripts/") || !e.getKey().endsWith(".luc")) continue;
            scripts++;
            try {
                functions += count(Undump.load(e.getValue()), new int[1], new int[1]);
                instructions += lastInstr;
            } catch (RuntimeException ex) {
                failed++;
                if (failed <= 5) System.out.println("  FAIL " + e.getKey() + ": " + ex.getMessage());
            }
        }
        System.out.println("scripts: " + scripts + "  undumped=" + (scripts - failed) + "  functions=" + functions
                + "  instructions=" + instructions);

        // ---- 2. run main.luc
        LuaVM vm = new LuaVM();
        Map<String, Integer> missing = new LinkedHashMap<>();
        vm.missingGlobalHook = name -> missing.merge(name, 1, Integer::sum);
        StdLib.open(vm, name -> resolve(files, name));
        new bw.engine.HostLib(new ArrayList<>(files.keySet())).install(vm);

        byte[] mainChunk = find(files, "scripts/main.luc");
        if (mainChunk == null) {
            System.out.println("scripts/main.luc not found in pak");
            return;
        }
        try {
            vm.load(mainChunk).call(vm, new Object[0]);
            System.out.println("main.luc: executed");
        } catch (LuaError ex) {
            System.out.println("main.luc: stopped -> " + ex.getMessage());
            return;
        }

        // ---- 3. run main.LoadRequiredScripts()
        Object mainTable = vm.index(vm.globals, "main");
        Object load = mainTable == null ? null : vm.index(mainTable, "LoadRequiredScripts");
        System.out.println("globals defined: " + vm.globals.size() + "  LoadRequiredScripts=" + (load == null ? "missing" : "present"));
        if (load instanceof LuaFunction) {
            try {
                ((LuaFunction) load).call(vm, new Object[0]);
                System.out.println("LoadRequiredScripts: completed  globals=" + vm.globals.size());
            } catch (LuaError ex) {
                System.out.println("LoadRequiredScripts: stopped -> " + ex.getMessage());
            } catch (StackOverflowError ex) {
                System.out.println("LoadRequiredScripts: stopped -> stack overflow");
            }
        }

        // ---- 4. what the host still has to provide
        Set<String> names = new TreeSet<>(missing.keySet());
        List<String> engine = new ArrayList<>();
        List<String> resources = new ArrayList<>();
        for (String n : names) {
            if (n.startsWith("IMAGE_") || n.startsWith("SOUND_") || n.startsWith("FONT_")) resources.add(n);
            else engine.add(n);
        }
        System.out.println("host calls not implemented: " + bw.engine.HostLib.unimplemented.size());
        for (Map.Entry<String, Integer> e : bw.engine.HostLib.unimplemented.entrySet()) {
            System.out.println("  ~ " + e.getKey() + " x" + e.getValue());
        }
        System.out.println("unresolved resources: " + resources.size() + "   unresolved engine globals: " + engine.size());
        if (!engine.isEmpty()) {
            int n = 0;
            for (String s : engine) {
                System.out.println("  ? " + s);
                if (++n >= 40) break;
            }
        }
    }

    private static int lastInstr;

    /** counts functions and instructions in a prototype tree */
    private static int count(bw.lua.Proto p, int[] f, int[] i) {
        f[0]++;
        i[0] += p.code.length;
        lastInstr = i[0];
        for (bw.lua.Proto c : p.protos) count(c, f, i);
        return f[0];
    }

    public static byte[] find(Map<String, byte[]> files, String name) {
        byte[] b = files.get(name);
        if (b != null) return b;
        String lower = name.toLowerCase();
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            if (e.getKey().toLowerCase().equals(lower)) return e.getValue();
        }
        return null;
    }

    /** resolves a Lua-side chunk name ("common.lua", "scripts\\x.lua") to pak data */
    public static byte[] resolve(Map<String, byte[]> files, String name) {
        String n = name.replace('\\', '/').toLowerCase();
        // require "x.lua" means the bytecode file x.luc; scripts look up from the scripts/ root
        String base = n.endsWith(".lua") || n.endsWith(".luc") ? n.substring(0, n.length() - 4) : n;
        String[] candidates = {
                n, base + ".luc",
                "scripts/" + n, "scripts/" + base + ".luc",
                "scripts/" + base, base,
        };
        for (String c : candidates) {
            byte[] b = find(files, c);
            if (b != null) {
                if (TRACE) System.out.println("[chunk] " + c);
                return b;
            }
        }
        // Windows-era lookups are relative to the requiring script, so fall back to a search by file name
        String suffix = "/" + base + ".luc";
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            String k = e.getKey().toLowerCase();
            if (k.endsWith(suffix) || k.equals(base + ".luc")) return e.getValue();
        }
        if (DEBUG) System.err.println("[resolve miss] " + name);
        return null;
    }
}
