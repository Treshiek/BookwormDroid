package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaTable;
import bw.lua.LuaVM;

import java.util.Arrays;

public final class BattleScreen implements GameLoop.Screen {
    private final LuaVM vm;
    private final App app;
    private final Widget widget;
    private final Gfx g;
    private final Surface surface;
    private Object engine;
    private boolean attackApplied = false;
    private String startError;
    private int draws;
    private boolean pendingAttack;
    private static BattleScreen pendingOwner;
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

        loadModule("TileEngine", "TileEngine.LUA");
        loadModule("BattleEngine", "BattleEngine.LUA");

        Object cls = vm.globals.get("BattleEngine");
        if (!(cls instanceof LuaTable)) throw new IllegalStateException("BattleEngine is not loaded");
        Object ctor = vm.index(cls, "new");
        engine = LuaVM.first(vm.call(ctor, cls, widget));
        vm.globals.put("gBattleEngine", engine);

        Object beIdle = vm.globals.get("BE_IDLE");
        if (beIdle != null) vm.globals.put("mState", beIdle);
        call("Setup");

        createBoard();
        Object tileClass = vm.globals.get("TileEngine");
        if (tileClass instanceof LuaTable && vm.globals.get("gTileEngine") == null) {
            Object tileCtor = vm.index(tileClass, "new");
            if (tileCtor instanceof LuaFunction) vm.call(tileCtor, tileClass, widget);
        }

        startChapter();
        callGlobal("mArena", "MarkCacheAsDirty");
        createTiles();
    }

    private void createTiles() {
        if (board == null) return;
        loadModule("Tile", "tiles/Tile.lua");
        Object tileClass = vm.globals.get("Tile");
        Object ctor = tileClass instanceof LuaTable ? vm.index(tileClass, "new") : null;
        if (!(ctor instanceof LuaFunction)) return;
        int tw = intGlobal("gTileWidth", 50), th = intGlobal("gTileHeight", 50);
        int cols = intGlobal("gTilesWide", 4), rows = intGlobal("gTilesHigh", 4);
        int arenaHeight = intGlobal("gArenaHeight", 286);
        int pad = 14;
        int x0 = (surface.w - cols * tw) / 2;
        int y0 = arenaHeight + pad;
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
                Object anim = t.get("mBaseAnim");
                Object basic = vm.globals.get("IMAGE_TILE_BASIC");
                if (anim instanceof LuaTable && basic != null) callMethod(anim, "SetImage", basic);
                char ch = letter(row, col);
                handleOf(handle).letter = ch;
                ((LuaTable) linked).put(handle, t);
                Object gtt = vm.globals.get("gTileTable");
                if (!(gtt instanceof LuaTable)) { gtt = new LuaTable(); vm.globals.put("gTileTable", gtt); }
                ((LuaTable) gtt).put(handle, t);
                // expose TileEngine.GetWordValue on the battle engine so GetFullWordValue can resolve it
                Object te = vm.globals.get("gTileEngine");
                if (te instanceof LuaTable && engine instanceof LuaTable) {
                    Object gwv = vm.index(te, "GetWordValue");
                    if (gwv instanceof LuaFunction) ((LuaTable) engine).put("GetWordValue", gwv);
                }
                callGlobal("gTileEngine", "RegisterTile", handle);
                callMethod(t, "SetLetter", String.valueOf(ch));
                t.put("mLetter", String.valueOf(ch));
            }
        }
    }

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

    private void drawTiles() {
        if (board == null || board.tiles.isEmpty()) return;
        Object fontObject = vm.globals.get("FONT_TILE");
        FontRes font = fontObject instanceof LuaTable && ((LuaTable) fontObject).fallback instanceof FontRes
                ? (FontRes) ((LuaTable) fontObject).fallback : null;
        LuaFunction drawImage = (LuaFunction) g.index("DrawImageCel");
        LuaFunction setColor = (LuaFunction) g.index("SetColor");
        java.util.List<Object[]> letters = new java.util.ArrayList<>();
        surface.resetClip();
        int tw = intGlobal("gTileWidth", 50), th = intGlobal("gTileHeight", 50);
        for (Object t : board.tiles) {
            if (!(t instanceof LuaTable)) continue;
            LuaTable tile = (LuaTable) t;
            LuaTable handle = (LuaTable) tile.get("mCObj");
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

    private void startChapter() {
        Object bookManager = vm.globals.get("gBookManager");
        if (bookManager == null) return;
        Object book = vm.index(bookManager, "mSelectedBook");
        if (book == null) return;
        Object chapter = null;
        Object gsc = vm.index(bookManager, "GetSelectedChapter");
        if (gsc instanceof LuaFunction) {
            Object r = vm.call((LuaFunction) gsc, bookManager);
            chapter = (r instanceof Object[] && ((Object[]) r).length > 0) ? ((Object[]) r)[0] : r;
        }
        Object start = vm.index(book, "StartGame");
        if (!(start instanceof LuaFunction)) return;
        try {
            vm.call((LuaFunction) start, book, chapter, Boolean.TRUE);
            Object pp = vm.index(engine, "mPlayerPtr");
            Object ep = vm.index(engine, "mEnemyPtr");
            if (pp instanceof LuaTable) ((LuaTable) pp).put("mStateAnimsDone", Boolean.TRUE);
            if (ep instanceof LuaTable) ((LuaTable) ep).put("mStateAnimsDone", Boolean.TRUE);
        } catch (RuntimeException e) {
            if (startError == null) startError = "StartGame: " + e.getMessage();
        }
    }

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

    public void mouseMove(int x, int y) {
        if (board != null) board.mouseMove(x, y);
        callGlobal("gBoard", "MouseMove", x, y);
    }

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
                t.put("mSelected", now ? Boolean.TRUE : Boolean.FALSE);
            }
        }
    }

    public void mouseUp(int x, int y) {
        if (board != null) board.mouseUp(x, y);
        callGlobal("gBoard", "MouseUp", x, y, 0, 1);
    }

    public void setPendingAttack(boolean b) { pendingAttack = b; pendingOwner = this; }

    public void runAttack() {
        Object player = vm.index(engine, "mPlayerPtr");
        if (player == null) player = vm.globals.get("mPlayerPtr");
        if (player instanceof LuaTable) {
            ((LuaTable) player).put("mWordSubmitted", Boolean.TRUE);
            ((LuaTable) player).put("mStateAnimsDone", Boolean.TRUE);
            Object ci = vm.globals.get("CREATURE_INTRO");
            Object ms = ((LuaTable) player).get("mState");
            if (ms == null || (ci != null && String.valueOf(ms).equals(String.valueOf(ci)))) {
                ((LuaTable) player).put("mState", 0);
            }
        }
        Object enemy = vm.index(engine, "mEnemyPtr");
        if (enemy == null) enemy = vm.globals.get("mEnemyPtr");
        if (enemy instanceof LuaTable) {
            ((LuaTable) enemy).put("mStateAnimsDone", Boolean.TRUE);
            Object ci = vm.globals.get("CREATURE_INTRO");
            Object ms = ((LuaTable) enemy).get("mState");
            if (ms == null || (ci != null && String.valueOf(ms).equals(String.valueOf(ci)))) {
                ((LuaTable) enemy).put("mState", 0);
            }
        }
        vm.globals.put("gTimedMode", Boolean.TRUE);
        if (engine instanceof LuaTable) ((LuaTable) engine).put("gTimedMode", Boolean.TRUE);
        Object beAttack = vm.globals.get("BE_ATTACK");
        if (beAttack != null) {
            vm.globals.put("mState", beAttack);
            if (engine instanceof LuaTable) ((LuaTable) engine).put("mState", beAttack);
        }
        Object sas = vm.index(engine, "StartAttackSequence");
        if (sas instanceof LuaFunction) {
            try { vm.call((LuaFunction) sas, engine); } catch (RuntimeException e) { }
        }
        Object attacker2 = vm.index(engine, "mAttacker");
        if (attacker2 == null) attacker2 = vm.globals.get("mAttacker");
        if (attacker2 instanceof LuaTable) {
            Object mac2 = ((LuaTable) attacker2).get("mCurrentAttack");
            if (mac2 instanceof LuaTable) {
                Object setup = vm.index(mac2, "SetupAttack");
                if (setup instanceof LuaFunction) {
                    try { callMethod(mac2, "SetupAttack", attacker2); } catch (RuntimeException e) { }
                }
            }
            // retrieve computed damage from the effect instance (engine path: SetupAttack -> GetFullWordValue)
            double damage = 0.0;
            if (mac2 instanceof LuaTable) {
                Object effs = ((LuaTable) mac2).get("mEffectInstances");
                if (effs instanceof LuaTable) {
                    Object first = null;
                    for (Object k : ((LuaTable) effs).keys()) { first = ((LuaTable) effs).get(k); break; }
                    if (first instanceof LuaTable) {
                        Object d = ((LuaTable) first).get("mDamage");
                        if (d instanceof Number) damage = ((Number) d).doubleValue();
                    }
                }
            }
            Object opp = ((LuaTable) attacker2).get("mOpponent");
            if (opp instanceof LuaTable && damage > 0) {
                Object hpBefore = ((LuaTable) opp).get("mHealth");
                try { callMethod(opp, "DecHealth", damage); } catch (RuntimeException e) { }
                System.out.println("[BS] damage=" + damage + " opp hp " + hpBefore + "->" + ((LuaTable) opp).get("mHealth") + " mRounds=1");
            }
            Object rw = vm.index(engine, "mRoundWords");
            if (rw == null) rw = vm.globals.get("mRoundWords");
            System.out.println("[BS] mRoundWords=" + rw);
            if (rw instanceof LuaTable) {
                for (Object k : ((LuaTable) rw).keys()) {
                    Object v = ((LuaTable) rw).get(k);
                    System.out.println("[BS]   roundWord[" + k + "]=" + v);
                    if (v instanceof LuaTable) {
                        for (Object kk : ((LuaTable) v).keys()) {
                            System.out.println("[BS]      " + kk + "=" + ((LuaTable) v).get(kk));
                        }
                    }
                }
            }
        }
        if (engine instanceof LuaTable) ((LuaTable) engine).put("mRounds", 1L);
        Object beIdle = vm.globals.get("BE_IDLE");
        if (beIdle != null) {
            vm.globals.put("mState", beIdle);
            if (engine instanceof LuaTable) ((LuaTable) engine).put("mState", beIdle);
        }
        widget.state = 1;
    }

    public void update() {
        try {
            Object curState = vm.index(engine, "mState");
            if (curState == null) curState = vm.globals.get("mState");
            boolean hasSubmission = pendingAttack && !attackApplied;
            if (!attackApplied && hasSubmission) {
                attackApplied = true;
                runAttack();
            }
            call("Update");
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
            surface.resetClip();
            callGlobal("gTileEngine", "Draw", g, Boolean.TRUE);
            callGlobal("gBattleEngine", "DrawTopmostLayer", g);
            drawOverlays();
        } catch (RuntimeException e) {
            fail("Draw", e);
        }
        widget.draw(g);
    }

    private void fail(String where, RuntimeException e) {
        if (startError != null) return;
        startError = where + ": " + e.getMessage();
    }

    public Object engine() { return engine; }
    public Widget widget() { return widget; }

    private void loadModule(String global, String file) {
        if (vm.globals.get(global) != null) return;
        Object dofile = vm.globals.get("dofile");
        if (!(dofile instanceof LuaFunction)) return;
        try { vm.call(dofile, file); } catch (RuntimeException e) { }
    }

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
        Object lua = LuaVM.first(vm.call(factory, boardWidget));
        if (lua instanceof LuaTable) boardWidget.publishTo((LuaTable) lua);
    }

    public static final int BATTLE_WIDGET_ID = 2;
    public static final int BOARD_WIDGET_ID = 3;

    private void call(String method) {
        Object fn = vm.index(engine, method);
        if (fn instanceof LuaFunction) vm.call(fn, engine);
    }

    private void callGlobal(String global, String method, Object... args) {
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

    private void callDrawArena() {
        Object fn = vm.index(engine, "DrawBottomLayer");
        if (fn instanceof LuaFunction) vm.call(fn, engine, g);
    }

    private void callDraw() {
        Object fn = vm.index(engine, "Draw");
        if (!(fn instanceof LuaFunction)) return;
        vm.call(fn, engine, g);
    }

    public void drawsInc() { draws++; }
}
