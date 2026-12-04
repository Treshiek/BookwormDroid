package bw.engine;

import bw.lua.LuaError;
import bw.lua.LuaFunction;
import bw.lua.LuaTable;
import bw.lua.LuaVM;
import bw.lua.StdLib;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Platform-neutral engine: boots the game's scripts against a pak and drives the book/battle
 * screens through a real frame loop. The desktop harness and the Android view both own one of
 * these; everything below this class is free of AWT and Android.
 */
public final class Engine implements GameLoop.Screen {
    /** resolves a Lua-side chunk name to pak data (the scripts ask for "x.lua" / "scripts\\x.lua") */
    public interface ChunkLoader extends Function<String, byte[]> { }

    public final LuaVM vm;
    public final App app;
    public final Surface surface;
    public final Resources resources;
    public final int width, height;

    private final GameLoop loop;
    private Widget bookWidget;
    private Object bookManager;
    private GameLoop.Screen delegate;
    private MainMenuScreen menu;
    private Runnable exitAction;
    private int mouseX, mouseY;

    private Engine(LuaVM vm, App app, Surface surface, Resources resources, Widget bookWidget,
                   Object bookManager, int width, int height) {
        this.vm = vm;
        this.app = app;
        this.surface = surface;
        this.resources = resources;
        this.bookWidget = bookWidget;
        this.bookManager = bookManager;
        this.width = width;
        this.height = height;
        this.loop = new GameLoop(this);
    }

    /** boots the scripts and lays out the book screen, ready for {@link #tick()} */
    public static Engine open(Map<String, byte[]> files, Decoder decoder, java.io.File profileFile,
                              ChunkLoader chunkLoader, byte[] mainChunk) {
        LuaVM vm = new LuaVM();
        Map<String, Integer> missing = new LinkedHashMap<>();
        vm.missingGlobalHook = n -> missing.merge(n, 1, Integer::sum);
        StdLib.open(vm, chunkLoader);
        HostLib host = new HostLib(new ArrayList<>(files.keySet()), profileFile);
        host.install(vm);

        vm.load(mainChunk).call(vm, new Object[0]);
        Object main = vm.index(vm.globals, "main");
        call(vm, main, "LoadRequiredScripts");

        Resources resources = Resources.load(files, decoder);
        resources.registerGlobals(vm);

        int w = intGlobal(vm, "gAppWidth", 1024), h = intGlobal(vm, "gAppHeight", 768);
        Surface surface = new Surface(w, h);
        App app = new App(resources, surface);
        vm.globals.put("gCApp", app);
        if (Pam.Anims.INSTANCE != null) Pam.Anims.INSTANCE.bind(vm);
        vm.globals.put("gApp", app);
        call(vm, main, "LoadInitialResources");

        Widget bookWidget = BookScreen.create(vm, app);
        vm.globals.put("gBookManagerCObj", bookWidget);
        Object bm = eval(vm, "return BookManager.NewCObject(gBookManagerCObj)");
        if (bm == null) throw new IllegalStateException("BookManager.NewCObject returned nil");
        bookWidget.publishTo((LuaTable) bm);
        vm.globals.put("gBookManager", bm);

        call(vm, bm, "Setup");
        call(vm, bm, "SelectBookNumber", 1, Boolean.TRUE);

        Engine engine = new Engine(vm, app, surface, resources, bookWidget, bm, w, h);

        final BattleScreen[] battle = new BattleScreen[1];
        app.screenHost = () -> {
            app.removeWidget(bookWidget.id);
            battle[0] = new BattleScreen(vm, app);
            engine.delegate = battle[0];
        };

        // BookManager:Update only enters the chapter map from State_MapSlideIn
        call(vm, bookWidget, "SetState", intGlobal(vm, "State_MapSlideIn", 3));
        call(vm, bm, "InitComponentCoords", intGlobal(vm, "State_MapSlideIn", 3));

        // the app starts on the title screen, exactly like the original; the book stays initialised
        // underneath, so Adventure just drops straight into the chapter map
        MainMenuScreen title = new MainMenuScreen(app, engine::enterBook, engine::quit);
        engine.menu = title;
        engine.delegate = title;
        return engine;
    }

    /** current screen the loop is driving (the book map until the app hands over to the battle) */
    public GameLoop.Screen screen() { return delegate != null ? delegate : this; }

    /** leaves the title screen for the chapter map (also the way back from the in-game menu) */
    public void enterBook() { delegate = null; }

    /** shows the title screen again, freezing the book screen underneath */
    public void showMenu() { if (menu != null) delegate = menu; }

    /** what the menu's Quit entry runs (the host decides how to close: activity or window) */
    public void setExitAction(Runnable action) { exitAction = action; }

    private void quit() {
        if (exitAction != null) exitAction.run();
    }

    public long updates() { return loop.updates(); }

    /** one update + one draw without pacing */
    public void tick() { loop.tick(); }

    /** run the loop for roughly the given wall-clock time, paced at the game's update rate */
    public void runFor(long millis) { loop.runFor(millis); }

    @Override
    public void update() {
        if (delegate != null) { delegate.update(); return; }
        call(vm, bookManager, "Update");
    }

    @Override
    public void draw() {
        if (delegate != null) { delegate.draw(); return; }
        Arrays.fill(surface.px, 0xFF000000);
        call(vm, bookManager, "Draw", app.gfx);
        bookWidget.draw(app.gfx);
    }

    public void mouseMove(int x, int y) {
        mouseX = x;
        mouseY = y;
        if (delegate == menu) { menu.mouseMove(x, y); return; }
        if (delegate instanceof BattleScreen) { ((BattleScreen) delegate).mouseMove(x, y); return; }
        bookWidget.mouseMove(x, y);
        call(vm, bookManager, "MouseMove", x, y);
    }

    public void mouseDown(int x, int y) {
        mouseX = x;
        mouseY = y;
        if (delegate == menu) { menu.mouseDown(x, y); return; }
        if (delegate instanceof BattleScreen) { ((BattleScreen) delegate).mouseDown(x, y); return; }
        bookWidget.mouseDown(x, y);
    }

    public void mouseUp(int x, int y) {
        mouseX = x;
        mouseY = y;
        if (delegate == menu) { menu.mouseUp(x, y); return; }
        if (delegate instanceof BattleScreen) { ((BattleScreen) delegate).mouseUp(x, y); return; }
        Widget.Button pressed = bookWidget.mouseUp(x, y);
        if (pressed == null) {
            call(vm, bookManager, "MouseUp", x, y, 0, 1);
        } else if ("ButtonId_Options".equals(pressed.name)) {
            // the original opens the C++ options screen here; until that screen exists the menu is
            // the closest thing, and Adventure brings the chapter map straight back
            showMenu();
        } else {
            // the screen's buttons run their Lua handlers (ContinueButtonPressed, ReturnToBookScreen)
            bookWidget.buttonDepress(vm, pressed);
        }
    }

    public int mouseX() { return mouseX; }
    public int mouseY() { return mouseY; }

    // ------------------------------------------------------------------ helpers

    private static Object[] call(LuaVM vm, Object obj, String method, Object... args) {
        if (obj == null) throw new LuaError("cannot call " + method + " on nil");
        Object f = vm.index(obj, method);
        if (!(f instanceof LuaFunction)) throw new LuaError("no method '" + method + "' on " + obj);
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
        return v instanceof Number ? ((Number) v).intValue() : def;
    }
}
