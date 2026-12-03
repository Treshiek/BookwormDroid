package bw.engine;

import bw.engine.Dictionary;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaVM;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The C++ side of a widget: position, size, visibility, its state machine and the button services
 * the scripts use. Lua widgets link to one of these with SetLinkedObject() and then call through to
 * it.
 *
 * <p>Buttons are child widgets of the screen. The scripts lay them out (PositionButton), enable and
 * show them (SetButtonState) and query their resting position (GetButtonX/Y), but they never draw
 * them: the host draws its children after the Lua draw hook returns, exactly like the original
 * widget.
 */
public final class Widget implements LuaObject {
    public final int id;
    public int x, y, w, h;
    public boolean visible = true, disabled, down, over, checked;
    public Object luaObject;

    /** the Widget::State value the screen's scripts read with GetState() and drive with SetState() */
    public int state;

    /** overlay callbacks the widget draws over itself (AddOverlayCallback), as "Global:Method" */
    public final java.util.List<String> overlays = new java.util.ArrayList<>();

    /** child buttons, keyed by the enum handle the scripts pass (ButtonId_*) */
    public final Map<Object, Button> buttons = new LinkedHashMap<>();

    /** the letter grid the battle is played on: the native tiles, by row and column */
    public Object[][] grid;
    public final java.util.List<Object> tiles = new java.util.ArrayList<>();
    /** the board's own switches the engine reads (DoingZoomEffect, the scramble button, pause) */
    public boolean paused, zooming, scrambleVisible = true, scrambleDisabled;

    /** the mini-game arrows the screen adds around the map's chapters (RemoveMGButtons drops them) */
    private final java.util.List<Button> mgButtons = new java.util.ArrayList<>();
    private Resources resources;

    private final Map<String, Object> props = new LinkedHashMap<>();

    /** a child button: its art, its layout and its enabled/visible/hover/down state */
    public static final class Button {
        public final Object id;
        /** the field name the screen exposes the handle under (self["ButtonId_Continue"]) */
        public final String name;
        public final String image;
        public int x, y, w, h;
        public boolean enabled = true, visible = true, down, over;

        Button(Object id, String name, String image, int x, int y, int w, int h) {
            this.id = id;
            this.name = name;
            this.image = image;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    public Widget(int id) {
        this.id = id;
    }

    public Widget(int id, int x, int y, int w, int h) {
        this.id = id;
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
    }

    /** the art the child buttons are painted from (set by the screen that creates them) */
    public void setResources(Resources resources) {
        this.resources = resources;
    }

    public Button addButton(Object id, String name, String image, int x, int y, int w, int h) {
        Button b = new Button(id, name, image, x, y, w, h);
        buttons.put(id, b);
        return b;
    }

    /** the child button under a screen point, or null; disabled buttons do not take the mouse */
    public Button hitTest(int px, int py) {
        for (Button b : buttons.values()) {
            if (!b.visible || !b.enabled) continue;
            if (px >= b.x && py >= b.y && px < b.x + b.w && py < b.y + b.h) return b;
        }
        return null;
    }

    /** hover tracking for the child buttons (the Lua draw hook does not see these) */
    public void mouseMove(int px, int py) {
        Button hit = hitTest(px, py);
        for (Button b : buttons.values()) b.over = b == hit;
    }

    /** presses the button under the point and returns it, so the caller can run its action */
    public Button mouseDown(int px, int py) {
        Button b = hitTest(px, py);
        if (b != null) b.down = true;
        return b;
    }

    /** releases the mouse: returns the button if it was pressed here, and clears the press state */
    public Button mouseUp(int px, int py) {
        Button b = hitTest(px, py);
        Button pressed = b != null && b.down ? b : null;
        for (Button other : buttons.values()) other.down = false;
        return pressed;
    }

    /** adds a mini-game arrow button; the book screen removes them all when it leaves the map */
    public Button addMGButton(Object id, String name, String image, int x, int y, int w, int h) {
        Button b = addButton(id, name, image, x, y, w, h);
        mgButtons.add(b);
        return b;
    }

    /** Widget::RemoveMGButtons: the child buttons that belong to the mini-game arrows go away */
    public void removeMGButtons() {
        for (Button b : mgButtons) buttons.remove(b.id);
        mgButtons.clear();
    }

    public void disableMGButtons() {
        for (Button b : mgButtons) b.enabled = false;
    }

    /** Widget::ButtonDepress: runs the action the screen wired to that button */
    public void buttonDepress(LuaVM vm, Button b) {
        String action = null;
        if ("ButtonId_Continue".equals(b.name)) action = "ContinueButtonPressed";
        else if ("ButtonId_Back".equals(b.name)) action = "ReturnToBookScreen";
        else if ("ButtonId_Options".equals(b.name)) action = "OptionsButtonPressed";
        if (action == null || !(luaObject instanceof bw.lua.LuaTable)) return;
        Object fn = vm.index(luaObject, action);
        if (fn instanceof LuaFunction) vm.call(fn, luaObject);
    }

    /** the C++ screen greys out its Enter button while a chapter transition is running */
    public void disableContinueButton() {
        for (Button b : buttons.values())
            if ("ButtonId_Continue".equals(b.name)) b.enabled = false;
    }

    /** exposes the child button handles on a linked Lua widget object (self["ButtonId_Continue"]) */
    public void publishTo(bw.lua.LuaTable lua) {
        for (Button b : buttons.values()) lua.put(b.name, b.id);
    }

    /**
     * Draws the child buttons. The Lua draw hook has already painted the screen, so this runs after
     * it, at full alpha, the way the native widget draws its children.
     */
    public void draw(Gfx g) {
        Surface s = g.target();
        for (Button b : buttons.values()) {
            if (!b.visible) continue;
            if (resources == null) continue;
            ImageRes im = resources.image(b.image);
            if (im == null) continue;
            im.ensure();
            if (im.w == 0) continue;
            int cel = b.down ? 2 : b.over ? 1 : 0;
            if (!b.enabled) cel = im.numCels() > 3 ? 3 : 0;
            int[] r = im.celRect(cel);
            s.blit(im.px, im.w, im.h, r[0], r[1], r[2], r[3], b.x, b.y,
                    Surface.MODE_NORMAL, false, 255, 255, 255, 255);
        }
    }

    /** the button for an enum handle, tolerating a Lua number in any representation */
    private Button button(Object[] a) {
        if (a.length == 0) return null;
        Button b = buttons.get(a[0]);
        if (b != null) return b;
        Number n = LuaVM.toNumber(a[0]);
        return n == null ? null : buttons.get(n.intValue());
    }

    @Override
    public Object index(Object key) {
        if (!(key instanceof String)) return null;
        // "mFoo" is a data member of the native object, not a method: a miss has to read as nil so
        // the scripts' "== nil" tests work, instead of handing back a stub that never runs
        String name = (String) key;
        if (name.length() > 1 && name.charAt(0) == 'm' && Character.isUpperCase(name.charAt(1))) return null;
        LuaFunction fn = method(name);
        // the scripts call host methods with ':' like their own, so the object arrives first
        return (LuaFunction) (vm, a) -> fn.call(vm, a.length > 0 && a[0] == this
                ? java.util.Arrays.copyOfRange(a, 1, a.length) : a);
    }

    private LuaFunction method(String m) {
        switch (m) {
            case "RegisterObject": return (LuaFunction) (vm, a) -> {
                if (a.length > 0) luaObject = a[0];
                if (luaObject instanceof bw.lua.LuaTable) publishTo((bw.lua.LuaTable) luaObject);
                return NO;
            };
            case "GetId": case "GetID": return (LuaFunction) (vm, a) -> new Object[]{id};
            // a Lua widget asks its native object for the widget it wraps (DProps.WidgetCreated)
            case "GetWidget": return (LuaFunction) (vm, a) -> new Object[]{this};
            case "AddOverlayCallback": return (LuaFunction) (vm, a) -> {
                if (a.length > 0) overlays.add(LuaVM.tostr(a[0]));
                return NO;
            };
            case "RemoveOverlayCallback": return (LuaFunction) (vm, a) -> {
                if (a.length > 0) overlays.remove(LuaVM.tostr(a[0]));
                return NO;
            };
            case "DisableContinueButton": return (LuaFunction) (vm, a) -> { disableContinueButton(); return NO; };
            case "ButtonDepress": return (LuaFunction) (vm, a) -> {
                Button b = button(a);
                if (b != null) buttonDepress(vm, b);
                return NO;
            };
            case "RemoveMGButtons": return (LuaFunction) (vm, a) -> { removeMGButtons(); return NO; };
            case "DisableMGButtons": return (LuaFunction) (vm, a) -> { disableMGButtons(); return NO; };
            case "EnableContinueButton": return (LuaFunction) (vm, a) -> {
                for (Button b : buttons.values()) if ("ButtonId_Continue".equals(b.name)) b.enabled = true;
                return NO;
            };
            case "GetButtonX": case "GetX": case "GetAbsPos": return (LuaFunction) (vm, a) -> {
                Button b = button(a);
                return new Object[]{b == null ? x : b.x};
            };
            case "GetButtonY": case "GetY": return (LuaFunction) (vm, a) -> {
                Button b = button(a);
                return new Object[]{b == null ? y : b.y};
            };
            case "GetButtonH": case "GetHeight": return (LuaFunction) (vm, a) -> {
                Button b = button(a);
                return new Object[]{b == null ? h : b.h};
            };
            case "GetButtonW": case "GetWidth": return (LuaFunction) (vm, a) -> {
                Button b = button(a);
                return new Object[]{b == null ? w : b.w};
            };
            case "PositionButton": return (LuaFunction) (vm, a) -> {
                Button b = button(a);
                if (b != null) {
                    Number nx = a.length > 1 ? LuaVM.toNumber(a[1]) : null;
                    Number ny = a.length > 2 ? LuaVM.toNumber(a[2]) : null;
                    if (nx != null) b.x = (int) Math.round(nx.doubleValue());
                    if (ny != null) b.y = (int) Math.round(ny.doubleValue());
                }
                return NO;
            };
            case "SetButtonState": return (LuaFunction) (vm, a) -> {
                Button b = button(a);
                if (b != null) {
                    b.enabled = a.length > 1 && LuaVM.truthy(a[1]);
                    b.visible = a.length > 2 && LuaVM.truthy(a[2]);
                }
                return NO;
            };
            case "SetXY": return (LuaFunction) (vm, a) -> { x = n(a, 0, x); y = n(a, 1, y); return NO; };
            case "SetX": return (LuaFunction) (vm, a) -> { x = n(a, 0, x); return NO; };
            case "SetY": return (LuaFunction) (vm, a) -> { y = n(a, 0, y); return NO; };
            case "SetSize": return (LuaFunction) (vm, a) -> { w = n(a, 0, w); h = n(a, 1, h); return NO; };
            case "SetVisible": return (LuaFunction) (vm, a) -> { visible = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "SetDisabled": return (LuaFunction) (vm, a) -> { disabled = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "IsVisible": return (LuaFunction) (vm, a) -> new Object[]{visible};
            case "IsDisabled": return (LuaFunction) (vm, a) -> new Object[]{disabled};
            case "GetIsDown": return (LuaFunction) (vm, a) -> new Object[]{down};
            case "GetIsOver": return (LuaFunction) (vm, a) -> new Object[]{over};
            case "SetChecked": return (LuaFunction) (vm, a) -> { checked = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "GetChecked": return (LuaFunction) (vm, a) -> new Object[]{checked};
            case "GetParent": return (LuaFunction) (vm, a) -> new Object[0];
            // ---- the letter grid: the native board owned these, the scripts address it as gBoard
            case "GridGetTile": return (LuaFunction) (vm, a) -> {
                int col = n(a, 0, -1), row = n(a, 1, -1);
                if (grid == null || row < 0 || col < 0 || row >= grid.length || col >= grid[row].length)
                    return new Object[]{null};
                return new Object[]{grid[row][col]};
            };
            case "GetRandomizedTiles": return (LuaFunction) (vm, a) -> new Object[]{tileList(vm)};
            case "GetRandomizedAdjacentTiles": return (LuaFunction) (vm, a) -> new Object[]{tileList(vm)};
            case "DeselectAllTiles": return (LuaFunction) (vm, a) -> {
                for (Object t : tiles) if (t instanceof bw.lua.LuaTable) ((bw.lua.LuaTable) t).put("mDisabled", Boolean.FALSE);
                return NO;
            };
            case "IsPaused": return (LuaFunction) (vm, a) -> new Object[]{paused};
            case "DoingZoomEffect": return (LuaFunction) (vm, a) -> new Object[]{zooming};
            case "GetZoomValue": return (LuaFunction) (vm, a) -> new Object[]{1.0};
            case "SetZoomCoords": case "DoZoom": return (LuaFunction) (vm, a) -> {
                zooming = m.equals("DoZoom");
                return NO;
            };
            case "SetScrambleVisible": return (LuaFunction) (vm, a) -> { scrambleVisible = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "SetScrambleDisabled": return (LuaFunction) (vm, a) -> { scrambleDisabled = LuaVM.truthy(a.length > 0 ? a[0] : null); return NO; };
            case "Scramble": case "ScrambleUseNormalForDisabled": case "RehupMouse": case "AllowTooltips":
            case "EnableTooltips": case "SetTMEnemyAttacking": case "SetAttackDisabled":
            case "ChangeAttackBtnImage": case "SetAttackBtnPos": case "EnableAttackBtnPAM":
            case "DisableAttackPAM": case "DoLevelUp": case "DisableAndHide": case "DrawArrowHintsAboveOverlay":
                return (LuaFunction) (vm, a) -> NO;
            case "CursorIsOverGrid": return (LuaFunction) (vm, a) -> new Object[]{false};
            case "HasOverlays": return (LuaFunction) (vm, a) -> new Object[]{!overlays.isEmpty()};
            case "GetWordTileSize": return (LuaFunction) (vm, a) -> {
                int n = 0;
                for (Object t : tiles) {
                    if (t instanceof bw.lua.LuaTable) {
                        bw.lua.LuaTable tt = (bw.lua.LuaTable) t;
                        bw.engine.TileObj c = tt.get("mCObj") instanceof bw.lua.LuaTable
                                ? (bw.engine.TileObj) ((bw.lua.LuaTable) tt.get("mCObj")).fallback : null;
                        if (c != null && c.selected) n++;
                    }
                }
                int tw = 50, th = 50;
                bw.lua.LuaTable g = (bw.lua.LuaTable) vm.globals.get("gTileWidth");
                // read globals via vm
                Object gw = vm.globals.get("gTileWidth");
                if (gw instanceof Number) tw = ((Number) gw).intValue();
                Object gh = vm.globals.get("gTileHeight");
                if (gh instanceof Number) th = ((Number) gh).intValue();
                return new Object[]{n * tw, th};
            };
            case "ValidateWord": case "CheckIfWordStillValid": return (LuaFunction) (vm, a) -> {
                String w = a.length > 0 && a[0] != null ? String.valueOf(a[0]).trim().toLowerCase() : "";
                return new Object[]{Dictionary.isValid(w)};
            };
            case "GetState": return (LuaFunction) (vm, a) -> new Object[]{state};
            case "SetState": return (LuaFunction) (vm, a) -> { state = n(a, 0, state); return NO; };
            case "Draw": return (LuaFunction) (vm, a) -> {
                Object g = a.length > 0 ? a[0] : null;
                if (g instanceof Gfx) draw((Gfx) g);
                else if (g instanceof bw.lua.LuaTable && ((bw.lua.LuaTable) g).fallback instanceof Gfx)
                    draw((Gfx) ((bw.lua.LuaTable) g).fallback);
                return NO;
            };
            case "DrawOverlay": return (LuaFunction) (vm, a) -> NO;
            case "SetText": case "SetLabel": case "SetShortText": case "EditWidgetText":
            case "SetDisabled2": case "SetCallback": case "SetLayoutFile":
            case "MarkDirty": case "Resize": case "AddWidget": case "RemoveWidget": case "SafeDeleteWidget":
            case "SetFocus": case "WantsFocus": case "BlockMouseEvents": case "SetDrawPriority":
            case "SetPriority": case "SetHotSpot": case "SetVisible2": case "Enable": case "Disable":
                return (LuaFunction) (vm, a) -> NO;
            default: {
                App.unimplemented.merge("Widget." + m, 1, Integer::sum);
                return (LuaFunction) (vm, a) -> NO;
            }
        }
    }

    /** the grid as the scripts iterate it: a plain array of the native tile handles */
    private Object tileList(LuaVM vm) {
        bw.lua.LuaTable t = new bw.lua.LuaTable();
        for (int i = 0; i < tiles.size(); i++) t.put(Long.valueOf(i + 1), tiles.get(i));
        t.put("n", Long.valueOf(tiles.size()));
        return t;
    }

    private static int n(Object[] a, int i, int def) {
        if (i >= a.length) return def;
        Number v = LuaVM.toNumber(a[i]);
        return v == null ? def : (int) v.doubleValue();
    }

    private static final Object[] NO = new Object[0];

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (Button b : buttons.values())
            sb.append(' ').append(b.image).append('@').append(b.x).append(',').append(b.y);
        return "widget#" + id + " state=" + state + sb;
    }
}
