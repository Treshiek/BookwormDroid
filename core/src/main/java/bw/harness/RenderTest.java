package bw.harness;

import bw.engine.App;
import bw.engine.BattleScreen;
import bw.engine.BookScreen;
import bw.engine.GameLoop;
import bw.engine.Gfx;
import bw.engine.HostLib;
import bw.engine.Resources;
import bw.engine.Surface;
import bw.engine.Widget;
import bw.lua.LuaError;
import bw.lua.LuaTable;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs Book 1's chapter-select screen the way the app does: a real frame loop at the game's update
 * rate, mouse input routed to the book scripts, and a PNG per capture point.
 *
 * <pre>java -cp out bw.harness.RenderTest main.pak [outDir]</pre>
 */
public final class RenderTest {
    public static void main(String[] args) throws Exception {
        Path pak = Paths.get(args.length > 0 ? args[0] : "main.pak");
        File outDir = new File(args.length > 1 ? args[1] : "artifacts");
        File profileFile = new File(args.length > 2 ? args[2] : new File(outDir, "profile.txt").getPath());
        String tag = args.length > 3 ? args[3] : "";
        if (!outDir.exists() && !outDir.mkdirs()) throw new IllegalStateException("cannot create " + outDir);
        Map<String, byte[]> files = Pak.load(pak);
        System.out.println("pak entries: " + files.size());

        LuaVM vm = new LuaVM();
        Map<String, Integer> missing = new LinkedHashMap<>();
        vm.missingGlobalHook = n -> missing.merge(n, 1, Integer::sum);
        StdLib.open(vm, n -> {
            if (System.getenv("BW_LOADLOG") != null) System.out.println("[load] " + n);
            return Boot.resolve(files, n);
        });
        HostLib host = new HostLib(new ArrayList<>(files.keySet()), profileFile);
        host.install(vm);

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
        Surface surface = new Surface(w, h);
        App app = new App(resources, surface);
        Gfx g = app.gfx;
        vm.globals.put("gCApp", app);
        if (bw.engine.Pam.Anims.INSTANCE != null) bw.engine.Pam.Anims.INSTANCE.bind(vm);
        vm.globals.put("gApp", app);

        step("LoadInitialResources", () -> call(vm, main, "LoadInitialResources"));

        // ---- the BookManager screen: native widget + the Lua half the scripts construct
        Widget cobj = BookScreen.create(vm, app);
        vm.globals.put("gBookManagerCObj", cobj);
        Object bm = eval(vm, "return BookManager.NewCObject(gBookManagerCObj)");
        if (bm == null) throw new IllegalStateException("BookManager.NewCObject returned nil");
        cobj.publishTo((LuaTable) bm);
        vm.globals.put("gBookManager", bm);

        step("Setup", () -> call(vm, bm, "Setup"));
        step("SelectBookNumber(1, true)", () -> call(vm, bm, "SelectBookNumber", 1, Boolean.TRUE));

        LuaTable book = selectedBook(vm, bm);
        LiveScreen live = new LiveScreen(vm, bm, cobj, g, surface);

        // the app's hand-off from the chapter screen to the battle: the map's widget goes away and
        // the frame loop drives the battle engine the scripts build
        BattleScreen[] battle = new BattleScreen[1];
        app.screenHost = () -> {
            app.removeWidget(cobj.id);
            battle[0] = new BattleScreen(vm, app);
            live.delegate = battle[0];
            System.out.println("DoCSToGameTransition -> battle screen, engine=" + battle[0].engine());
        };

        // BookManager:Update only ever enters the chapter map from State_MapSlideIn: that branch slides
        // the components in, fades the screen from 0 to 255 and then settles on State_Normal. It is the
        // entry the app performs when the screen appears, so set it and its starting layout here.
        call(vm, cobj, "SetState", intGlobal(vm, "State_MapSlideIn", 3));
        step("InitComponentCoords(State_MapSlideIn)", () -> call(vm, bm, "InitComponentCoords",
                intGlobal(vm, "State_MapSlideIn", 3)));
        GameLoop loop = new GameLoop(live);

        // the map screen slides in and the fade runs from 0 to 255; catch it mid-transition first
        loop.runFor(250);
        capture(surface, new File(outDir, tag + "map-slidein.png"));
        System.out.println("slide-in (" + loop.updates() + " updates): " + describe(vm, bm, book, cobj, host));

        // let the map finish sliding in and the book's own SelectChapter/FillInPath run
        loop.runFor(1400);
        capture(surface, new File(outDir, tag + "map-a.png"));
        System.out.println("frame A (" + loop.updates() + " updates): " + describe(vm, bm, book, cobj, host));

        // the same state a second later: the icon animation and the mascot must have advanced
        loop.runFor(600);
        capture(surface, new File(outDir, tag + "map-b.png"));
        System.out.println("frame B (" + loop.updates() + " updates): " + describe(vm, bm, book, cobj, host));

        // ---- hover and click the chapter the save leaves playable, through the same handlers the
        // widget forwards to (BookManager:MouseMove / MouseUp -> Book:MouseMove / MouseUp)
        int target = firstPlayableChapter(vm, book);
        int[] rect = chapterRect(vm, book, target);
        int cx = rect[0] + rect[2] / 2, cy = rect[1] + rect[3] / 2;
        System.out.println("clicking chapter " + target + " at " + Arrays.toString(rect)
                + " center " + cx + "," + cy);
        live.mouseMove(cx, cy);
        loop.runFor(200);
        capture(surface, new File(outDir, tag + "map-hover.png"));
        System.out.println("hover (" + loop.updates() + " updates): " + describe(vm, bm, book, cobj, host));

        live.mouseDown(cx, cy);
        loop.runFor(100);
        live.mouseUp(cx, cy);
        loop.runFor(800);
        capture(surface, new File(outDir, tag + "map-click.png"));
        System.out.println("click (" + loop.updates() + " updates): " + describe(vm, bm, book, cobj, host));

        // ---- the Enter! button: the widget runs BookManager:ContinueButtonPressed, the Lex warp
        // plays, the book starts the chapter and the app hands over to the battle screen
        Widget.Button enter = cobj.buttons.values().stream()
                .filter(b -> "ButtonId_Continue".equals(b.name)).findFirst().orElse(null);
        if (enter != null) {
            int ex = enter.x + enter.w / 2, ey = enter.y + enter.h / 2;
            System.out.println("clicking Enter! at " + ex + "," + ey);
            live.mouseMove(ex, ey);
            loop.runFor(100);
            live.mouseDown(ex, ey);
            loop.runFor(100);
            live.mouseUp(ex, ey);
        }
        bw.engine.Gfx.traceBudget = 0;
        bw.engine.Pam.Anims.traceBudget = 0;

        // wait for the chapter->battle transition so gBattleEngine is the battle's engine
        int _w = 0;
        while (battle[0] == null && _w < 2000) { loop.tick(); _w++; }

        if (System.getenv("BW_DEBUG") != null) {
            Object bmx = vm.globals.get("gBookManager");
            Object bookx = bmx == null ? null : vm.index(bmx, "mSelectedBook");
            if (bookx instanceof LuaTable) {
                LuaTable b = (LuaTable) bookx;
                StringBuilder sb = new StringBuilder("[book] ");
                for (Object key : b.keys()) {
                    Object v = b.get(key);
                    if (v instanceof LuaTable) continue;
                    sb.append(key).append('=').append(v).append(' ');
                }
                System.out.println(sb);
            }
        }
        // --- valid word: select tiles spelling "WHAT" (W H A T) and submit
        int[][] validTiles = {{0,2},{0,3},{1,2},{1,1}}; // row,col
        for (int[] rc : validTiles) {
            int ax = 300 + rc[1]*50 + 25;
            int ay = 300 + rc[0]*50 + 25;
            live.mouseMove(ax, ay);
            loop.runFor(30);
            live.mouseDown(ax, ay);
            loop.runFor(30);
            live.mouseUp(ax, ay);
            loop.runFor(30);
        }
        // build the word from selected tiles
        StringBuilder word = new StringBuilder();
        for (int[] rc : validTiles) {
            // tile letter at (row,col): recompute from grid? use BattleScreen's grid not exposed; instead read via vm not available.
        }
        // Derive letters from the known grid capture: A I W H / Z T A E / X P U T / E A N D
        String[] gridLetters = {"AIWH","ZTAE","XPUT","EAND"};
        StringBuilder wv = new StringBuilder();
        for (int[] rc : validTiles) wv.append(gridLetters[rc[0]].charAt(rc[1]));
        String validWord = wv.toString();
        Object gb = vm.globals.get("gBoard");
        System.out.println("gBoard class: " + (gb==null?"null":gb.getClass().getName()));
        System.out.println("selected valid word: " + validWord);
        for (Object t : ((Widget)gb).tiles) {
            if (t instanceof LuaTable) {
                LuaTable tt=(LuaTable)t;
                System.out.println("  tile mLetter=" + tt.get("mLetter") + " mSelected=" + tt.get("mSelected"));
            }
        }
        System.out.println("gb tiles=" + (((Widget)gb).tiles.size()));
        for (Object t : ((Widget)gb).tiles) {
            if (t instanceof LuaTable) System.out.println("   tile mSelected=" + ((LuaTable)t).get("mSelected") + " mCObj=" + (((LuaTable)t).get("mCObj")!=null));
        }
        Object _vw = call(vm, gb, "ValidateWord", validWord);
        Object vw = (_vw instanceof Object[]) ? ((Object[])_vw)[0] : _vw;
        System.out.println("ValidateWord(" + validWord + ") = " + vw);
        // submit through the existing BattleEngine path. Populate mSubmittedTilePtrs with the
        // native handles of the currently selected tiles so SubmitTiles -> foreachi -> gTileTable
        // resolves them into mSubmittedTileTables (mirrors what the board does on submit).
        // ensure the battle screen (and its engine) is the current engine before submitting
        int _w2 = 0;
        while ((battle[0] == null || vm.globals.get("gBattleEngine") != battle[0].engine()) && _w2 < 5000) {
            loop.tick(); _w2++;
        }
        LuaTable be = (LuaTable) vm.globals.get("gBattleEngine");
        LuaTable ptrs = new LuaTable();
        int selCount=0;
        if (gb instanceof Widget) {
            for (Object t : ((Widget) gb).tiles) {
                if (!(t instanceof LuaTable)) continue;
                LuaTable tile = (LuaTable) t;
                if (!Boolean.TRUE.equals(tile.get("mSelected"))) continue;
                selCount++;
                LuaTable handle = (tile.get("mCObj") instanceof LuaTable) ? (LuaTable) tile.get("mCObj") : null;
                if (handle != null) {
                                            Object common = vm.globals.get("common");

                    if (common instanceof LuaTable) {
                        Object f = vm.index(common, "Append");
                        Object r = (f instanceof LuaFunction) ? vm.call((LuaFunction) f, ptrs, handle) : null;
                    }
                }
            }
        }
        System.out.println("selCount=" + selCount);
        System.out.println("ptrs collected=" + ptrs.length());
        be.put("mSubmittedTilePtrs", ptrs);
        be.put("mSubmittedTileTables", new LuaTable());
        if (Boolean.TRUE.equals(vw)) {
            call(vm, be, "SubmitTiles", 0, validWord);
            System.out.println("submitted valid word: " + validWord);
            if (battle[0] != null) { battle[0].runAttack(); }
            Object pp = be.get("mPlayerPtr");
            LuaTable tables = (be.get("mSubmittedTileTables") instanceof LuaTable) ? (LuaTable) be.get("mSubmittedTileTables") : null;
            System.out.println("after submit: mLastWord=" + be.get("mLastWord") + " player.mWordSubmitted=" + (pp instanceof LuaTable ? ((LuaTable)pp).get("mWordSubmitted") : pp) + " submittedTiles=" + (tables==null?0:tables.length()));
        }
        loop.runFor(400);
        capture(surface, new File(outDir, tag + "battle-a.png"));
        System.out.println("battle frame A (" + loop.updates() + " updates): " + battleState(vm, battle));
        // deselect all for the next attempt
        call(vm, (LuaTable) vm.globals.get("gTileEngine"), "DeselectedAllTiles");
        // --- invalid word: select tiles spelling "WZXP" (not a word) and attempt submit
        int[][] invalidTiles = {{0,2},{1,0},{2,0},{2,1}};
        for (int[] rc : invalidTiles) {
            int ax = 300 + rc[1]*50 + 25;
            int ay = 300 + rc[0]*50 + 25;
            live.mouseMove(ax, ay);
            loop.runFor(30);
            live.mouseDown(ax, ay);
            loop.runFor(30);
            live.mouseUp(ax, ay);
            loop.runFor(30);
        }
        StringBuilder wiv = new StringBuilder();
        for (int[] rc : invalidTiles) wiv.append(gridLetters[rc[0]].charAt(rc[1]));
        String invalidWord = wiv.toString();
        System.out.println("selected invalid word: " + invalidWord);
        Object _iv = call(vm, gb, "ValidateWord", invalidWord);
        Object iv = (_iv instanceof Object[]) ? ((Object[])_iv)[0] : _iv;
        System.out.println("ValidateWord(" + invalidWord + ") = " + iv);
        if (Boolean.TRUE.equals(iv)) {
            call(vm, (LuaTable) vm.globals.get("gBattleEngine"), "SubmitTiles", 0, invalidWord);
            System.out.println("ERROR: invalid word was accepted");
        } else {
            System.out.println("rejected invalid word: " + invalidWord);
        }
        loop.runFor(400);
        System.out.println("battle frame B (" + loop.updates() + " updates): " + battleState(vm, battle));

        System.out.println("blits: " + Surface.blitCalls);
        System.out.println("images decoded: " + resources.decodedImages + "  failed: " + resources.decodeFailures);
        if (!App.unimplemented.isEmpty()) System.out.println("gCApp calls not implemented: " + App.unimplemented);
        if (!missing.isEmpty()) System.out.println("globals that stayed nil: " + missing.size());
    }

    // ------------------------------------------------------------------ the screen the loop drives

    /** Update and Draw go through BookManager, exactly what the native widget calls per frame */
    private static final class LiveScreen implements GameLoop.Screen {
        private final LuaVM vm;
        private final Object bm;
        private final Widget cobj;
        private final Gfx g;
        private final Surface surface;
        private int mouseX, mouseY;
        /** once the app hands over to the battle this is the screen the loop drives */
        GameLoop.Screen delegate;

        LiveScreen(LuaVM vm, Object bm, Widget cobj, Gfx g, Surface surface) {
            this.vm = vm;
            this.bm = bm;
            this.cobj = cobj;
            this.g = g;
            this.surface = surface;
        }

        @Override
        public void update() {
            if (delegate != null) { delegate.update(); return; }
            call(vm, bm, "Update");
        }

        @Override
        public void draw() {
            if (delegate != null) { delegate.draw(); return; }
            Arrays.fill(surface.px, 0xFF000000);
            call(vm, bm, "Draw", g);
            // the native widget paints its children after the Lua draw hook returns
            cobj.draw(g);
        }

        void mouseMove(int x, int y) {
            mouseX = x;
            mouseY = y;
            if (delegate instanceof BattleScreen) {
                ((BattleScreen) delegate).mouseMove(x, y);
                return;
            }
            cobj.mouseMove(x, y);
            call(vm, bm, "MouseMove", x, y);
        }

        void mouseDown(int x, int y) {
            mouseX = x;
            mouseY = y;
            if (delegate instanceof BattleScreen) {
                ((BattleScreen) delegate).mouseDown(x, y);
                return;
            }
            cobj.mouseDown(x, y);
        }

        void mouseUp(int x, int y) {
            mouseX = x;
            mouseY = y;
            if (delegate instanceof BattleScreen) {
                ((BattleScreen) delegate).mouseUp(x, y);
                return;
            }
            Widget.Button pressed = cobj.mouseUp(x, y);
            // the widget forwards (button, clickCount); the Lua handler ignores a click count below 1
            if (pressed == null) call(vm, bm, "MouseUp", x, y, 0, 1);
        }

        int mouseX() { return mouseX; }
        int mouseY() { return mouseY; }
    }

    // ------------------------------------------------------------------ introspection of the live state

    private static LuaTable selectedBook(LuaVM vm, Object bm) {
        Object book = vm.index(bm, "mSelectedBook");
        return book instanceof LuaTable ? (LuaTable) book : null;
    }

    /**
     * The rect a chapter takes the mouse in: Book:Draw draws the icons at the coordinates it is given
     * plus the chapter's own mX/mY, and Chapter:MouseOver tests mX+mXOff .. +mWidth in the same space.
     */
    private static int[] chapterRect(LuaVM vm, LuaTable book, int chapterNumber) {
        int mapX = 0, mapY = 0;
        Object chapters = vm.index(book, "mChapters");
        if (chapters instanceof LuaTable) {
            for (Object k : ((LuaTable) chapters).keys()) {
                Object v = ((LuaTable) chapters).get(k);
                if (!(v instanceof LuaTable)) continue;
                LuaTable c = (LuaTable) v;
                if (num(vm.index(c, "mChapterNumber")) != chapterNumber) continue;
                return new int[]{mapX + num(vm.index(c, "mX")) + num(vm.index(c, "mXOff")),
                        mapY + num(vm.index(c, "mY")) + num(vm.index(c, "mYOff")),
                        num(vm.index(c, "mWidth")), num(vm.index(c, "mHeight"))};
            }
        }
        throw new IllegalStateException("no chapter " + chapterNumber);
    }

    /** the first real chapter that is not finished, i.e. the one the player can pick next */
    private static int firstPlayableChapter(LuaVM vm, LuaTable book) {
        Object chapters = vm.index(book, "mChapters");
        int best = 1;
        boolean found = false;
        if (chapters instanceof LuaTable) {
            for (Object k : ((LuaTable) chapters).keys()) {
                Object v = ((LuaTable) chapters).get(k);
                if (!(v instanceof LuaTable)) continue;
                LuaTable c = (LuaTable) v;
                if (LuaVM.truthy(vm.index(c, "mIsMiniGame"))) continue;
                if (LuaVM.truthy(vm.index(c, "mCompleted"))) continue;
                int n = num(vm.index(c, "mChapterNumber"));
                if (!found || n < best) { best = n; found = true; }
            }
        }
        return best;
    }

    /** what the battle engine is doing: its widget state and whether it got a stage/board up */
    /** what the battle engine is doing: its state machine, stage, combatants and cutscene flags */
    private static String battleState(LuaVM vm, BattleScreen[] battle) {
        if (battle[0] == null) return "no battle screen (transition never ran)";
        Object e = battle[0].engine();
        StringBuilder sb = new StringBuilder();
        sb.append("widgetState=").append(battle[0].widget().state);
        for (String f : new String[]{"mState", "mStageNum", "mRounds", "mRoundWords", "mPlayingCutScene", "mCurrentCutScene",
                "mPlayerPtr", "mArena", "mEnemies", "mBoard", "mAttacker", "mDefender", "mWordSubmitted"}) {
            Object v = vm.index(e, f);
            if (v == null) v = vm.globals.get(f);
            if (v instanceof LuaTable) sb.append(' ').append(f).append("=table");
            else sb.append(' ').append(f).append('=').append(v);
        }
        Object arena = vm.index(e, "mArena");
        if (arena instanceof LuaTable) {
            LuaTable a = (LuaTable) arena;
            Object ep = vm.globals.get("mEnemyPtr"); if (ep==null) { Object e2=vm.index(battle[0].engine(),"mEnemyPtr"); if (e2 instanceof LuaTable) ep=e2; }
        if (ep instanceof LuaTable) sb.append(" enemyHp=").append(((LuaTable)ep).get("mHealth")).append("/").append(((LuaTable)ep).get("mMaxHealth"));
        sb.append(" [arena name=").append(a.get("mName"))
              .append(" FGPAM=").append(a.get("mFGPAM") == null ? "nil" : a.get("mFGPAM").getClass().getSimpleName())
              .append(" MGPAM=").append(a.get("mMGPAM") == null ? "nil" : a.get("mMGPAM").getClass().getSimpleName())
              .append(" scrolled=").append(a.get("mScrolledAmount"))
              .append(" scrolling=").append(a.get("mIsScrolling"))
              .append(" dirty=").append(a.get("mCacheDirty")).append(" delay=").append(a.get("mCacheDelay"))
              .append(" anims=").append(a.get("mNumAnims"));
            if (System.getenv("BW_DEBUG") != null) {
                StringBuilder gg = new StringBuilder("[grid] ");
                for (String n : new String[]{"gTileWidth","gTileHeight","gTilesWide","gTilesHigh","gBoardX","gBoardY",
                        "gArenaHeight","gAppWidth","gAppHeight","gTileSpacing","gBoardTop","gBoardLeft"})
                    gg.append(n).append('=').append(vm.globals.get(n)).append(' ');
                System.out.println(gg);
                StringBuilder k = new StringBuilder();
                for (Object key : a.keys()) {
                    Object v = a.get(key);
                    String vs = v instanceof String ? "'" + v + "'" : (v instanceof LuaTable ? "table" : String.valueOf(v));
                    k.append(key).append('=').append(vs).append(' ');
                }
                System.out.println("[arena] " + k);
            }
            Object fg = a.get("mFGPAM");
            if (fg instanceof LuaTable) {
                LuaTable f = (LuaTable) fg;
                sb.append(" FG[id=").append(f.get("mAnimId")).append(" file=").append(f.get("mFilename"))
                  .append(" isPam=").append(f.get("IS_PAM_ANIM")).append(" done=").append(f.get("mDone")).append(']');
            }
            sb.append(']');
        }
        sb.append(" [cacheDirty=").append(vm.globals.get("mCacheDirty"))
          .append(" cacheDelay=").append(vm.globals.get("mCacheDelay"))
          .append(" pamDraws=").append(bw.engine.Pam.Anims.INSTANCE == null ? -1 : bw.engine.Pam.Anims.INSTANCE.drawCalls).append(']');
        Object en = vm.index(e, "mEnemies");
        if (en instanceof LuaTable) sb.append(" enemies#=").append(((LuaTable) en).length());
        Object p = vm.index(e, "mPlayerPtr");
        if (p instanceof LuaTable) sb.append(" player=").append(vm.index(p, "mName"))
                .append(" hp=").append(vm.index(p, "mHealth"));
        return sb.toString();
    }

    private static String describe(LuaVM vm, Object bm, LuaTable book, Widget cobj, HostLib host) {
        StringBuilder sb = new StringBuilder();
        Object state = vm.index(cobj, "GetState");
        sb.append("state=").append(callValue(vm, state, cobj));
        sb.append(" gUpdateCnt=").append(num(vm.globals.get("gUpdateCnt")));
        sb.append(" fade=").append(num(vm.globals.get("mFadeVal")));
        sb.append(" cursor=").append(host.cursor() == HostLib.CURSOR_HAND ? "hand" : "arrow");
        for (Widget.Button btn : cobj.buttons.values())
            sb.append(' ').append(btn.name).append('[').append(btn.x).append(',').append(btn.y)
                    .append(' ').append(btn.w).append('x').append(btn.h)
                    .append(btn.enabled ? "" : " disabled").append(btn.visible ? "" : " hidden").append(']');
        if (book != null) {
            Object sel = vm.index(book, "mSelectedChapter");
            sb.append(" selected=").append(sel instanceof LuaTable
                    ? num(vm.index(sel, "mChapterNumber")) : "none");
            Object text = vm.globals.get("mCurrentText");
            if (text instanceof LuaTable) sb.append(" text=").append(vm.index(text, "mHeader"));
            sb.append(" points=").append(tableSize(vm.index(book, "mPoints")));
            sb.append(" visiblePoints=").append(countVisible(vm, vm.index(book, "mPoints")));
            sb.append(" chapters=[");
            Object chapters = vm.index(book, "mChapters");
            if (chapters instanceof LuaTable) {
                for (Object k : ((LuaTable) chapters).keys()) {
                    Object v = ((LuaTable) chapters).get(k);
                    if (!(v instanceof LuaTable)) continue;
                    LuaTable c = (LuaTable) v;
                    Object anim = vm.index(c, "mDefaultAnim");
                    Object cel = anim instanceof LuaTable ? vm.index(anim, "mCel") : null;
                    sb.append('#').append(num(vm.index(c, "mChapterNumber")))
                            .append(cel == null ? "" : ":" + cel)
                            .append(LuaVM.truthy(vm.index(c, "mSelected")) ? "*" : "")
                            .append(LuaVM.truthy(vm.index(c, "mCompleted")) ? "v" : "")
                            .append(' ');
                }
            }
            sb.append(']');
        }
        return sb.toString();
    }

    private static int countVisible(LuaVM vm, Object points) {
        if (!(points instanceof LuaTable)) return 0;
        int n = 0;
        for (Object k : ((LuaTable) points).keys()) {
            Object v = ((LuaTable) points).get(k);
            if (v instanceof LuaTable && LuaVM.truthy(vm.index(v, "mVisible"))) n++;
        }
        return n;
    }

    private static int tableSize(Object t) {
        return t instanceof LuaTable ? ((LuaTable) t).keys().size() : 0;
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
        // Lua methods take their object as the first argument; host objects do not
        if (obj instanceof LuaTable) {
            Object[] full = new Object[args.length + 1];
            full[0] = obj;
            System.arraycopy(args, 0, full, 1, args.length);
            return vm.call(f, full);
        }
        return vm.call(f, args);
    }

    private static Object callValue(LuaVM vm, Object f, Object self) {
        if (!(f instanceof LuaFunction)) return null;
        Object[] r = vm.call(f, self);
        return r.length > 0 ? r[0] : null;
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

    private static int num(Object o) {
        Number n = LuaVM.toNumber(o);
        return n == null ? 0 : (int) Math.round(n.doubleValue());
    }

    private static void capture(Surface s, File out) throws Exception {
        BufferedImage bi = new BufferedImage(s.w, s.h, BufferedImage.TYPE_INT_ARGB);
        bi.setRGB(0, 0, s.w, s.h, s.px, 0, s.w);
        ImageIO.write(bi, "png", out);
        System.out.println("wrote " + out.getPath());
    }
}
