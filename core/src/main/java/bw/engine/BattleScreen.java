package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaTable;
import bw.lua.LuaVM;

import java.util.Arrays;

/**
 * The battle screen the chapter screen hands over to: the game's own {@code BattleEngine} running
 * against a native widget, exactly the pair the C++ app sets up on DoCSToGameTransition.
 *
 * <p>The script side owns everything the player sees — arena, board, creatures, HUD — and drives its
 * own state machine from {@code Update}. This class is the host: it creates the widget the engine
 * addresses as {@code mCObj}, constructs the engine through its script constructor, and pumps
 * Update/Draw from the same frame loop the chapter screen used.
 */
public final class BattleScreen implements GameLoop.Screen {
    private final LuaVM vm;
    private final App app;
    private final Widget widget;
    private final Gfx g;
    private final Surface surface;
    private Object engine;
    private String startError;

    public BattleScreen(LuaVM vm, App app) {
        this.vm = vm;
        this.app = app;
        this.g = app.gfx;
        this.surface = app.screen;
        this.widget = app.widget(BATTLE_WIDGET_ID);
        this.widget.setResources(app.resources);
        this.widget.w = surface.w;
        this.widget.h = surface.h;

        // the battle classes are not part of the boot set: the app brings them in when the chapter
        // screen hands over, so load what the engine needs that is not already defined
        loadModule("TileEngine", "TileEngine.LUA");
        loadModule("BattleEngine", "BattleEngine.LUA");

        // the engine's constructor takes the widget it draws its UI into and sets gBattleEngine
        Object cls = vm.globals.get("BattleEngine");
        if (!(cls instanceof LuaTable)) throw new IllegalStateException("BattleEngine is not loaded");
        Object ctor = vm.index(cls, "new");
        engine = LuaVM.first(vm.call(ctor, cls, widget));
        vm.globals.put("gBattleEngine", engine);
        call("Setup");

        // SetupChapter ends by asking the app to switch screens; the chapter itself is started by
        // the book the player picked, exactly as the scripts do it (loads the chapter's classes and
        // resources, builds the combatants for the first stage and calls the engine's chapter start)
        startChapter();
    }

    /**
     * Hands the chosen chapter to the book the player picked. {@code Book:StartGame} is the
     * script-side entry the app calls once the battle widget exists: it dofile()s the chapter's
     * classes and resources, sets the stage number, builds the combatants for the first stage
     * through the engine and calls the engine's chapter start.
     */
    private void startChapter() {
        Object bookManager = vm.globals.get("gBookManager");
        if (bookManager == null) return;
        Object book = vm.index(bookManager, "mSelectedBook");
        if (book == null) return;
        Object chapter = LuaVM.first(vm.call(vm.index(bookManager, "GetSelectedChapter"), bookManager));
        Object start = vm.index(book, "StartGame");
        if (!(start instanceof LuaFunction)) {
            System.out.println("[battle] book has no StartGame");
            return;
        }
        try {
            vm.call(start, book, chapter, Boolean.TRUE);
        } catch (RuntimeException e) {
            // the transition itself is done; a failure in the chapter start is reported and the
            // screen keeps running so the frame loop can still draw what the engine did build
            System.out.println("[battle] StartGame stopped at: " + e.getMessage());
            this.startError = e.getMessage();
        }
    }

    /** the chapter start's error, or null when the battle came up cleanly */
    public String startError() {
        return startError;
    }

    /** the widget id the battle screen's native object has in the app's widget table */
    public static final int BATTLE_WIDGET_ID = 2;

    public Object engine() {
        return engine;
    }

    public Widget widget() {
        return widget;
    }

    @Override
    public void update() {
        try {
            call("Update");
        } catch (RuntimeException e) {
            fail("Update", e);
        }
    }

    @Override
    public void draw() {
        Arrays.fill(surface.px, 0xFF000000);
        try {
            callDraw();
        } catch (RuntimeException e) {
            fail("Draw", e);
        }
        widget.draw(g);
    }

    /** a half-built battle must not take the frame loop down with it */
    private void fail(String where, RuntimeException e) {
        if (startError != null) return;
        startError = where + ": " + e.getMessage();
        System.out.println("[battle] " + startError);
    }

    /** dofile()s a script the battle needs if its class global is not defined yet */
    private void loadModule(String global, String file) {
        if (vm.globals.get(global) != null) return;
        Object dofile = vm.globals.get("dofile");
        if (!(dofile instanceof LuaFunction)) return;
        try {
            vm.call(dofile, file);
        } catch (RuntimeException e) {
            System.out.println("[battle] loading " + file + " failed: " + e.getMessage());
        }
    }

    private void call(String method) {
        Object fn = vm.index(engine, method);
        if (fn instanceof LuaFunction) vm.call(fn, engine);
    }

    private void callDraw() {
        Object fn = vm.index(engine, "Draw");
        if (fn instanceof LuaFunction) vm.call(fn, engine, g);
    }
}
