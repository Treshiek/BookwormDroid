package bw.harness;

import bw.engine.App;
import bw.engine.BookScreen;
import bw.engine.Gfx;
import bw.engine.Resources;
import bw.engine.Surface;
import bw.engine.Widget;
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
        // The C++ side builds the screen widget with its buttons and hands it to the linked
        // constructor; BookManager.NewCObject(cobj) runs BookManager:Init(cobj) against it.
        Widget cobj = BookScreen.create(vm, app);
        vm.globals.put("gBookManagerCObj", cobj);
        Object bookManager = null;
        try {
            bookManager = eval(vm, "return BookManager.NewCObject(gBookManagerCObj)");
        } catch (LuaError e) {
            System.out.println("BookManager construction failed -> " + e.getMessage());
        }
        if (bookManager != null) {
            final Object bm = bookManager;
            // the native widget publishes its child handles on the Lua object it is linked to; the
            // scripts read them as self["ButtonId_Continue"] and key their layout table by them
            if (bm instanceof LuaTable) cobj.publishTo((LuaTable) bm);
            vm.globals.put("gBookManager", bm);
            // Setup is the real entry point: it loads the book scripts and builds the component
            // coordinate table the book screen is laid out from.
            step("Setup", () -> call(vm, bm, "Setup"));
            // SelectBookNumber(bookNum, bLoadResources): the second argument is what makes the book load
            // its chapter-select screen resources (Book:LoadChapterSelScreenResources).
            step("SelectBookNumber(1, true)", () -> call(vm, bm, "SelectBookNumber", 1, Boolean.TRUE));

            // BookManager:Update drives the screen through State_MapSlideIn to State_Normal; the resting
            // layout is the one LoadBookScripts built, so put the widget in its resting state and draw.
            call(vm, cobj, "SetState", intGlobal(vm, "State_Normal", 0));
            // the chapter-select screen is drawn by the selected book through BookManager:Draw
            step("Draw", () -> call(vm, bm, "Draw", g));
            // the native widget paints its child buttons after the Lua draw hook returns
            cobj.draw(g);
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
}
