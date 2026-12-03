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
        // the grid the chapter is played on: the C++ board used to build these, so the host does
        createTiles();
    }

    /**
     * Builds the letter grid. The original app's board created one native tile per cell, wrapped each
     * in the script's own {@code Tile} class and registered it with the tile engine; the host does
     * the same here, taking the geometry and the art from the data the scripts already published
     * ({@code gTileWidth}/{@code gTileHeight}/{@code gTilesWide}/{@code gTilesHigh} and the tile
     * image), so nothing here knows about a particular chapter.
     */
    private void createTiles() {
        if (board == null) return;
        loadModule("Tile", "tiles/Tile.lua");
        Object tileClass = vm.globals.get("Tile");
        Object ctor = tileClass instanceof LuaTable ? vm.index(tileClass, "new") : null;
        if (!(ctor instanceof LuaFunction)) {
            System.out.println("[battle] no Tile class: the grid cannot be built");
            return;
        }
        int tw = intGlobal("gTileWidth", 50), th = intGlobal("gTileHeight", 50);
        int cols = intGlobal("gTilesWide", 4), rows = intGlobal("gTilesHigh", 4);
        int arenaHeight = intGlobal("gArenaHeight", 286);
        int pad = 14;
        int x0 = (surface.w - cols * tw) / 2;
        int y0 = arenaHeight + pad;
        // RegisterTile looks the script tile up from the native handle through the link table the
        // app keeps, so the handle has to be linked before it is registered
        Object linked = vm.globals.get("gLinkedObjectTable");
        if (!(linked instanceof LuaTable)) {
            linked = new LuaTable();
            vm.globals.put("gLinkedObjectTable", linked);
        }
        board.grid = new Object[rows][cols];
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int x = x0 + col * tw, y = y0 + row * th;
                LuaTable handle = new LuaTable();
                handle.fallback = new TileObj(row, col, x, y);
                Object tile = LuaVM.first(vm.call(ctor, tileClass, handle));
                if (!(tile instanceof LuaTable)) continue;
                LuaTable t = (LuaTable) tile;
                t.put("mX", (long) x);
                t.put("mY", (long) y);
                board.grid[row][col] = handle;
                board.tiles.add(t);
                // the tile starts out showing the board's tile art, before any letter is picked
                Object anim = t.get("mBaseAnim");
                Object basic = vm.globals.get("IMAGE_TILE_BASIC");
                if (anim instanceof LuaTable && basic != null) callMethod(anim, "SetImage", basic);
                char ch = letter(row, col);
                handleOf(handle).letter = ch;
                ((LuaTable) linked).put(handle, t);
                callGlobal("gTileEngine", "RegisterTile", handle);
                callMethod(t, "SetLetter", String.valueOf(ch));
                t.put("mLetter", String.valueOf(ch));
            }
        }
        if (System.getenv("BW_DEBUG") != null)
            System.out.println("[battle] grid " + cols + "x" + rows + " at " + x0 + "," + y0
                    + " tile=" + tw + "x" + th + " registered=" + board.tiles.size());
    }

    /**
     * The tile's letter. The original board's letter bag was native; the port deals from the same
     * alphabet the game's tiles use, with enough vowels on the grid for words to form.
     */
    // English letter frequencies (Scrabble-style weighting) used in place of the original
    // native letter bag, which is not present in the pak scripts.
    private static final String LETTER_BAG =
            "AAAAAAAAAABBCCDDDDEEEEEEEEEEEEFFGGGHHIIIIIIJKLLLLMMNNNNNNOOOOOPPQRRRRRRSSSSTTTTTUUUVVWWXYYZ";
    private char letter(int row, int col) {
        return LETTER_BAG.charAt(random.nextInt(LETTER_BAG.length()));
    }

    private final java.util.Random random = new java.util.Random(1);

    private int intGlobal(String name, int def) {
        Number n = LuaVM.toNumber(vm.globals.get(name));
        return n == null ? def : (int) n.doubleValue();
    }

    private Object callMethod(Object target, String name, Object... args) {
        Object fn = vm.index(target, name);
        if (!(fn instanceof LuaFunction)) return null;
        Object[] all = new Object[args.length + 1];
        all[0] = target;
        System.arraycopy(args, 0, all, 1, args.length);
        return LuaVM.first(vm.call(fn, all));
    }

    private static TileObj handleOf(Object handle) {
        return handle instanceof LuaTable ? (TileObj) ((LuaTable) handle).fallback : null;
    }

    /**
     * Draws the letter grid. The native board painted each tile into the surface it was handed at the
     * tile's own coordinates, so the host does the same: the tile art then its letter, both from the
     * data the tile object carries.
     */
    private void drawTiles() {
        if (board == null || board.tiles.isEmpty()) return;
        Object fontObject = vm.globals.get("FONT_TILE");
        FontRes font = fontObject instanceof LuaTable && ((LuaTable) fontObject).fallback instanceof FontRes
                ? (FontRes) ((LuaTable) fontObject).fallback : null;
        LuaFunction drawImage = (LuaFunction) g.index("DrawImageCel");
        LuaFunction setColor = (LuaFunction) g.index("SetColor");
        java.util.List<Object[]> letters = new java.util.ArrayList<>();
        // the grid is outside the arena's clip rectangle, which stays set after the arena draws
        surface.resetClip();
        int tw = intGlobal("gTileWidth", 50), th = intGlobal("gTileHeight", 50);
        for (Object t : board.tiles) {
            if (!(t instanceof LuaTable)) continue;
            LuaTable tile = (LuaTable) t;
            LuaTable handle = (LuaTable) tile.get("mCObj");
            // the grid position is the native side's: the script tile keeps its own copy, which the
            // board's update pass rewrites, so the cell is read from the tile object
            TileObj cell = handle == null ? null : (TileObj) handle.fallback;
            Number tx = LuaVM.toNumber(tile.get("mX")), ty = LuaVM.toNumber(tile.get("mY"));
            int x = cell != null ? cell.x : tx == null ? 0 : tx.intValue();
            int y = cell != null ? cell.y : ty == null ? 0 : ty.intValue();
            Object anim = tile.get("mBaseAnim");
            ImageRes img = ImageRes.of(anim instanceof LuaTable ? ((LuaTable) anim).get("mImage") : null);
            if (img != null) {
                img.ensure();
                if (img.w > 0) {
                    drawImage.call(vm, new Object[]{img, (double) x, (double) y, 0.0});
                }
            }
            Object letter = tile.get("mLetter");
            if (cell != null && cell.letter != 0) letter = String.valueOf(cell.letter);
            if (font != null && letter != null) {
                int w = font.width(vm, letter);
                letters.add(new Object[]{letter, x + (tw - w) / 2, y + (th - font.ascent) / 2 - 6});
            }
        }
        finishLetters(letters, setColor, font);
    }

    private void finishLetters(java.util.List<Object[]> letters, LuaFunction setColor, FontRes font) {
        if (font == null) return;
        setColor.call(vm, new Object[]{0.0, 0.0, 0.0, 255.0});
        for (Object[] l : letters) font.draw(g, vm, l[0], (Integer) l[1], (Integer) l[2]);
        setColor.call(vm, new Object[]{255.0, 255.0, 255.0, 255.0});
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
    private boolean dumped;
    private void dumpTile() {
        if (dumped || board == null || board.tiles.isEmpty()) return;
        dumped = true;
        LuaTable t = (LuaTable) board.tiles.get(0);
        System.out.println("[tile] letter=" + t.get("mLetter") + " lw=" + t.get("mLetterWidth")
                + " la=" + t.get("mLetterAscent") + " img=" + t.get("mImage")
                + " animImg=" + (t.get("mBaseAnim") instanceof LuaTable
                        ? ((LuaTable) t.get("mBaseAnim")).get("mImage") : null)
                + " ascentType=" + (t.get("mLetterAscent") == null ? "nil" : t.get("mLetterAscent").getClass().getSimpleName()));
    }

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

    /** the board widget the grid and its tiles live on */
    public Widget board() {
        return board;
    }

    /** the tile (native handle's Lua table) under (x,y), or null */
    private Object tileAt(int x, int y) {
        if (board == null || board.grid == null) return null;
        int tw = intGlobal("gTileWidth", 50), th = intGlobal("gTileHeight", 50);
        for (Object t : board.tiles) {
            if (!(t instanceof LuaTable)) continue;
            LuaTable tile = (LuaTable) t;
            LuaTable handle = (LuaTable) tile.get("mCObj");
            TileObj cell = handle == null ? null : (TileObj) handle.fallback;
            if (cell == null) continue;
            if (x >= cell.x && y >= cell.y && x < cell.x + tw && y < cell.y + th) return tile;
        }
        return null;
    }

    /** routes a mouse move into the board and tile-engine paths the scripts own */
    public void mouseMove(int x, int y) {
        if (board != null) board.mouseMove(x, y);
        callGlobal("gBoard", "MouseMove", x, y);
    }

    /** selects or deselects the tile under (x,y) into the current word */
    public void mouseDown(int x, int y) {
        if (board != null) board.mouseDown(x, y);
        callGlobal("gBoard", "MouseDown", x, y, 0, 1);
        Object tile = tileAt(x, y);
        if (tile instanceof LuaTable) {
            LuaTable t = (LuaTable) tile;
            LuaTable handle = (LuaTable) t.get("mCObj");
            TileObj cell = handle == null ? null : (TileObj) handle.fallback;
            Object canSelect = callMethod(t, "CanSelect", x, y);
            boolean ok = canSelect == null || LuaVM.truthy(canSelect);
            if (cell != null && ok) {
                boolean now = !cell.selected;
                cell.selected = now;
                callMethod(t, "Select", now ? Boolean.TRUE : Boolean.FALSE);
                // keep the script side in sync with the native selection flag
                t.put("mSelected", now ? Boolean.TRUE : Boolean.FALSE);
            }
        }
    }

    /** releases the mouse into the board and tile-engine paths */
    public void mouseUp(int x, int y) {
        if (board != null) board.mouseUp(x, y);
        callGlobal("gBoard", "MouseUp", x, y, 0, 1);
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
            callGlobal("gBattleEngine", "DrawCreaturesTopLayer", g);
            callDraw();
            // tiles are painted by the script side (TileEngine:Draw -> Tile:Draw); reset the arena's
            // leftover clip rect first and draw after the HUD's opaque panel so they stay visible
            surface.resetClip();
            callGlobal("gTileEngine", "Draw", g, Boolean.TRUE);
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
        dumpTile();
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
        if (System.getenv("BW_DEBUG") != null && draws < 6 && engine != null) {
            Object arena = vm.index(engine, "mArena");
            if (arena instanceof LuaTable)
                System.out.println("[arena-cache] frame " + draws + " dirty=" + ((LuaTable) arena).get("mCacheDirty")
                        + " delay=" + ((LuaTable) arena).get("mCacheDelay"));
        }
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
