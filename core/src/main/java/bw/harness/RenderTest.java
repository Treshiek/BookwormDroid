package bw.harness;

import bw.engine.App;
import bw.engine.Gfx;
import bw.engine.Resources;
import bw.engine.Surface;
import bw.lua.LuaError;
import bw.lua.LuaFunction;
import bw.lua.LuaTable;
import bw.lua.LuaVM;
import bw.lua.StdLib;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Boots the real scripts, runs the initial resource load, then asks BookManager for Book 1's
 * chapter-select screen and writes the frame to a PNG.
 *
 * <pre>java -cp out bw.harness.RenderTest main.pak out.png</pre>
 */
public final class RenderTest {
    private static final boolean TRACE = System.getenv("BW_TRACE") != null;

    public static void main(String[] args) throws Exception {
        Path pak = Paths.get(args.length > 0 ? args[0] : "main.pak");
        File out = new File(args.length > 1 ? args[1] : "chapter_select.png");
        Map<String, byte[]> files = Pak.load(pak);
        System.out.println("pak entries: " + files.size());

        LuaVM vm = new LuaVM();
        Map<String, Integer> missing = new LinkedHashMap<>();
        vm.missingGlobalHook = n -> missing.merge(n, 1, Integer::sum);
        StdLib.open(vm, n -> Boot.resolve(files, n));
        new bw.engine.HostLib(new ArrayList<>(files.keySet())).install(vm);

        byte[] mainChunk = Boot.find(files, "scripts/main.luc");
        vm.load(mainChunk).call(vm, new Object[0]);
        Object main = vm.index(vm.globals, "main");
        step("LoadRequiredScripts", () -> call(vm, main, "LoadRequiredScripts"));

        Resources resources = Resources.load(files, new AwtDecoder());
        resources.registerGlobals(vm);
        System.out.println("resources: " + resources.images.size() + " images, "
                + resources.fonts.size() + " fonts, " + resources.sounds.size() + " sounds");

        int w = intGlobal(vm, "gAppWidth", 1024), h = intGlobal(vm, "gAppHeight", 768);
        System.out.println("app size: " + w + "x" + h);
        Surface screen = new Surface(w, h);
        screen.fillRect(0, 0, w, h, 0xFF000000);
        App app = new App(resources, screen);
        Gfx g = app.gfx;
        vm.globals.put("gCApp", app);
        vm.globals.put("gApp", app);

        step("LoadInitialResources", () -> call(vm, main, "LoadInitialResources"));

        // ---- Book 1 chapter select
        // The C++ side builds linked screens as ctor(cobj) with the class metatable, which is what
        // RegisterLinkedConstructor() registers for BookManager.
        if (System.getenv("BW_SELFTEST") != null) {
            System.out.println("selftest: " + eval(vm, "local i = 0 while i < 3 do i = i + 1 end return i"));
            System.out.println("selftest2: " + eval(vm, "local t = {} t[0] = 'a' t[1] = 'b' local s = '' for k,v in t do s = s .. k .. v end return s .. ' n=' .. #t"));
            System.out.println("selftest3: " + eval(vm, "local t = {'x','y'} local n = 0 for i = 0, 1 do n = n + 1 end return n .. ' ' .. table.concat(t, ',', 0, 1)"));
            System.out.println("selftest4: " + eval(vm, "local a = nil if a == nil then return 'nil-eq-ok' end return 'nil-eq-broken'"));
        }
        // the book screen's built-in buttons: the C++ screen published them as globals (and as members
        // of the manager); BookManager:Setup/C:InitComponentCoords key the component table by them.
        Map<String, bw.engine.Widget> buttons = new LinkedHashMap<>();
        int bi = 0;
        for (String id : new String[]{"ButtonId_Continue", "ButtonId_Options", "ButtonId_Back"}) {
            bw.engine.Widget button = new bw.engine.Widget(id.hashCode(), 560 + bi * 80, 540, 70, 50);
            buttons.put(id, button);
            vm.globals.put(id, button);
            bi++;
        }
        Object bookManager = null;
        try {
            // BookManager:Init builds the instance (LuaWidget:new + setprot) and returns it
            bookManager = eval(vm, "return BookManager:Init(gCApp)");
        } catch (LuaError e) {
            System.out.println("BookManager construction failed -> " + e.getMessage());
        }
        if (bookManager instanceof LuaTable)
            for (Map.Entry<String, bw.engine.Widget> e : buttons.entrySet())
                ((LuaTable) bookManager).put(e.getKey(), e.getValue());
        if (bookManager != null) {
            try {

            } catch (LuaError e) { System.out.println("probe failed -> " + e.getMessage()); }
            if (bookManager instanceof LuaTable) {
                LuaTable bt = (LuaTable) bookManager;
                // BookManager:Init builds a fresh object with LuaWidget:new and links it to the class; make sure
                // the instance really inherits BookManager so the whole manager API is reachable.
                if (bt.meta == null) bt.meta = new LuaTable();
                bt.meta.put("__index", eval(vm, "return BookManager"));
                if (System.getenv("BW_DEBUG") != null)
                    System.out.println("BookManager instance keys: " + bt.keys());
            }
        }
        if (bookManager != null) {
            final Object bm = bookManager;
            vm.globals.put("gBookManager", bm);
            // Setup is the real entry point: it loads the book scripts and builds the component
            // coordinate table the book screen is laid out from.
            step("Setup", () -> call(vm, bm, "Setup"));
            // SelectBookNumber(bookNum, bLoadResources): the second argument is what makes the book load
            // its chapter-select screen resources (Book:LoadChapterSelScreenResources).
            step("SelectBookNumber(1, true)", () -> call(vm, bm, "SelectBookNumber", 1, Boolean.TRUE));
            step("InitComponentCoords", () -> call(vm, bm, "InitComponentCoords"));
            if (System.getenv("BW_DEBUG") != null) {
                Object cc = vm.index(bm, "mComponentCoords");
                System.out.println("self.mComponentCoords = " + cc
                        + (cc instanceof LuaTable ? " size=" + ((LuaTable) cc).size() + " keys=" + ((LuaTable) cc).keys() : ""));
                System.out.println("global mComponentCoords = " + vm.globals.get("mComponentCoords"));
                System.out.println("self.mSelectedBook = " + vm.index(bm, "mSelectedBook"));
                System.out.println("global mSelectedBook = " + vm.globals.get("mSelectedBook"));
            }
            // the chapter-select screen is drawn by the selected book through BookManager:Draw
            step("Draw", () -> call(vm, bm, "Draw", g));
        }

        write(out, screen);
        System.out.println("blits: " + Surface.blitCalls);
        System.out.println("images decoded: " + resources.decodedImages + "  failed: " + resources.decodeFailures);
        if (!App.unimplemented.isEmpty()) System.out.println("gCApp calls not implemented: " + App.unimplemented);
        if (!missing.isEmpty()) System.out.println("globals that stayed nil: " + missing.size());
        System.out.println("wrote " + out.getAbsolutePath());
    }

    // ------------------------------------------------------------------ helpers
    interface Step { Object[] run(); }

    private static void step(String name, Step s) {
        try {
            s.run();
            System.out.println("[ok]   " + name);
        } catch (LuaError e) {
            System.out.println("[fail] " + name + " -> " + e.getMessage());
        } catch (RuntimeException e) {
            System.out.println("[fail] " + name + " -> " + e);
        }
    }

    private static Object[] call(LuaVM vm, Object obj, String method, Object... args) {
        if (obj == null) throw new LuaError("cannot call " + method + " on nil");
        Object f = vm.index(obj, method);
        if (!(f instanceof LuaFunction)) throw new LuaError("no method '" + method + "' on " + obj);
        // Lua methods take their object as the first argument; host objects (widgets, images) do not
        if (obj instanceof LuaTable) {
            Object[] full = new Object[args.length + 1];
            full[0] = obj;
            System.arraycopy(args, 0, full, 1, args.length);
            return vm.call(f, full);
        }
        return vm.call(f, args);
    }

    private static Object eval(LuaVM vm, String src) {
        Object ls = vm.index(vm.globals, "loadstring");
        Object[] fn = vm.call(ls, src);
        if (fn.length == 0 || !(fn[0] instanceof LuaFunction)) throw new LuaError("loadstring failed: " + src);
        Object[] r = vm.call(fn[0]);
        return r.length > 0 ? r[0] : null;
    }

    private static int intGlobal(LuaVM vm, String name, int def) {
        Object v = vm.globals.get(name);
        if (v instanceof Number) return ((Number) v).intValue();
        return def;
    }

    private static void write(File out, Surface s) throws Exception {
        BufferedImage bi = new BufferedImage(s.w, s.h, BufferedImage.TYPE_INT_ARGB);
        bi.setRGB(0, 0, s.w, s.h, s.px, 0, s.w);
        ImageIO.write(bi, "png", out);
    }

    static { /* keep unused-import warnings away on older javac */ }
}
