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
    private int draws;
    /** the board widget, whose overlays the battle registers and the host draws */
    private Widget board;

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

        // the app builds the tile engine next to the battle engine: the chapter start asks it for
        // the pip cels as soon as the grid exists, and its Init publishes gTileEngine
        createBoard();
        Object tileClass = vm.globals.get("TileEngine");
        if (tileClass instanceof LuaTable && vm.globals.get("gTileEngine") == null) {
            Object tileCtor = vm.index(tileClass, "new");
            if (tileCtor instanceof LuaFunction) vm.call(tileCtor, tileClass, widget);
        }

        // SetupChapter ends by asking the app to switch screens; the chapter itself is started by
        // the book the player picked, exactly as the scripts do it (loads the chapter's classes and
        // resources, builds the combatants for the first stage and calls the engine's chapter start)
        startChapter();
        // the arena's backdrop is cached into an offscreen image; the host marks it stale whenever
        // the stage the engine just built differs from what is cached
        callGlobal("mArena", "MarkCacheAsDirty");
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
            if (System.getenv("BW_DEBUG") != null)
                System.out.println("[battle] StartGame returned; stage=" + vm.globals.get("mStageNum")
                        + " playingCutScene=" + vm.index(engine, "mPlayingCutScene")
                        + " state=" + vm.index(engine, "mState")
                        + " enemies=" + vm.globals.get("mEnemies"));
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
            // the native board pumps the tile engine and its own Lua half once per frame
            callGlobal("gTileEngine", "Update", vm.globals.get("gBoard"));
            callGlobal("gBoard", "Update");
        } catch (RuntimeException e) {
            fail("Update", e);
        }
    }

    @Override
    public void draw() {
        Arrays.fill(surface.px, 0xFF000000);
        try {
            callDrawArena();
            callGlobal("gBattleEngine", "DrawCreaturesMainLayer", g);
            // the board widget paints the letter grid between the creature layers
            callGlobal("gTileEngine", "Draw", g, Boolean.TRUE);
            callGlobal("gBattleEngine", "DrawCreaturesTopLayer", g);
            callDraw();
            callGlobal("gBattleEngine", "DrawTopmostLayer", g);
            drawOverlays();
        } catch (RuntimeException e) {
            fail("Draw", e);
        }
        widget.draw(g);
    }

    /** a half-built battle must not take the frame loop down with it */
    private void fail(String where, RuntimeException e) {
        if (startError != null) return;
        if (System.getenv("BW_DEBUG") != null) {
            Object eng = vm.globals.get("gBattleEngine");
            Object player = eng == null ? null : vm.index(eng, "mPlayerPtr");
            Object hb = player == null ? null : vm.index(player, "mHealthBar");
            if (hb instanceof LuaTable) {
                LuaTable t = (LuaTable) hb;
                Object rows = t.get("mHeartRows");
                System.out.println("[battle] healthbar max=" + t.get("mMaxHealth") + " cur=" + t.get("mHealth"));
                if (rows instanceof LuaTable) {
                    LuaTable r = (LuaTable) rows;
                    System.out.println("[battle] rows n=" + r.get("n") + " len=" + r.length() + " keys=" + r.keys());
                } else System.out.println("[battle] rows=" + rows);
            }
        }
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

    /**
     * The app also owns the letter board the battle is played on. The scripts build it from their own
     * widget half (Board.NewCObject) and publish gBoard, which the engine and the tile grid address.
     */
    private void createBoard() {
        if (vm.globals.get("gBoard") != null) return;
        loadModule("Board", "Board.LUA");
        Object boardClass = vm.globals.get("Board");
        if (!(boardClass instanceof LuaTable)) return;
        Object factory = vm.index(boardClass, "NewCObject");
        if (!(factory instanceof LuaFunction)) return;
        Widget boardWidget = app.widget(BOARD_WIDGET_ID);
        boardWidget.setResources(app.resources);
        boardWidget.w = surface.w;
        boardWidget.h = surface.h;
        board = boardWidget;
        // NewCObject is a plain function: the native widget is its only argument
        Object lua = LuaVM.first(vm.call(factory, boardWidget));
        if (lua instanceof LuaTable) boardWidget.publishTo((LuaTable) lua);
    }

    /** the board widget's id in the app's widget table */
    public static final int BOARD_WIDGET_ID = 3;

    private void call(String method) {
        Object fn = vm.index(engine, method);
        if (fn instanceof LuaFunction) vm.call(fn, engine);
    }

    /** calls a method on a Lua global, if the global is a table with that method */
    private void callGlobal(String global, String method, Object... args) {
        // the battle's "globals" are really members of the engine: GETGLOBAL in this bytecode reads
        // through self, so the engine table is the first place to look
        Object target = engine == null ? null : vm.index(engine, global);
        if (target == null) target = vm.globals.get(global);
        if (!(target instanceof LuaTable)) return;
        Object fn = vm.index(target, method);
        if (!(fn instanceof LuaFunction)) return;
        Object[] all = new Object[args.length + 1];
        all[0] = target;
        System.arraycopy(args, 0, all, 1, args.length);
        vm.call(fn, all);
    }

    private void drawOverlays() {
        if (board == null) return;
        for (String name : board.overlays) {
            int colon = name.indexOf(':');
            if (colon < 0) continue;
            callGlobal(name.substring(0, colon), name.substring(colon + 1), g);
        }
    }

    /**
     * The app draws the battle in three steps: the bottom layer (arena backdrop, corpses, creatures
     * below the grid), the board itself, then the engine's HUD draw and the board's overlays.
     */
    private void callDrawArena() {
        if (System.getenv("BW_DEBUG") != null && draws == 0)
            System.out.println("[battle] layers: bottom=" + (vm.index(engine, "DrawBottomLayer") != null)
                    + " creaturesMain=" + (vm.index(engine, "DrawCreaturesMainLayer") != null)
                    + " topmost=" + (vm.index(engine, "DrawTopmostLayer") != null));
        Object fn = vm.index(engine, "DrawBottomLayer");
        if (fn instanceof LuaFunction) vm.call(fn, engine, g);
    }

    private void callDraw() {
        Object fn = vm.index(engine, "Draw");
        if (!(fn instanceof LuaFunction)) return;
        int before = Surface.blitCalls;
        vm.call(fn, engine, g);
        if (System.getenv("BW_DEBUG") != null && draws++ < 3)
            System.out.println("[battle] draw " + draws + ": blits=" + (Surface.blitCalls - before));
    }
}
