package bw.engine;

import bw.lua.LuaFunction;
import bw.lua.LuaObject;
import bw.lua.LuaVM;

/**
 * The native half of a letter tile: the object the scripts keep as {@code Tile.mCObj} and use as the
 * key of {@code gTileTable}. The C++ board owned this side - it knew where the tile sat on the grid
 * and whether the mouse was over it - while every bit of the tile's behaviour, art and state machine
 * lives in the script class {@code Tile}.
 *
 * <p>Scripts address it as a table (so it can be a table key) whose missing members resolve here.
 */
public final class TileObj implements LuaObject {
    public final int row, col;
    public int x, y;
    public boolean selected, hilited;
    /** the letter the tile was dealt, kept here so the host can paint it */
    public char letter;
    public float scale = 1f;

    public TileObj(int row, int col, int x, int y) {
        this.row = row;
        this.col = col;
        this.x = x;
        this.y = y;
    }

    public Object index(Object key) {
        if (!(key instanceof String)) return null;
        final String m = (String) key;
        switch (m) {
            case "GetRow": return (LuaFunction) (vm, a) -> new Object[]{row};
            case "GetCol": return (LuaFunction) (vm, a) -> new Object[]{col};
            case "GetX": return (LuaFunction) (vm, a) -> new Object[]{x};
            case "GetY": return (LuaFunction) (vm, a) -> new Object[]{y};
            case "SetX": return (LuaFunction) (vm, a) -> { x = num(a, 0, x); return new Object[0]; };
            case "SetY": return (LuaFunction) (vm, a) -> { y = num(a, 0, y); return new Object[0]; };
            case "IsHilited": return (LuaFunction) (vm, a) -> new Object[]{hilited};
            case "SetHilited": return (LuaFunction) (vm, a) -> { hilited = truthy(a, 0); return new Object[0]; };
            case "IsSelected": return (LuaFunction) (vm, a) -> new Object[]{selected};
            case "Select": return (LuaFunction) (vm, a) -> { selected = truthy(a, 0); return new Object[0]; };
            case "Deselect": return (LuaFunction) (vm, a) -> { selected = false; return new Object[0]; };
            case "LuaSetScale": case "SetScale": return (LuaFunction) (vm, a) -> {
                Number v = a.length > 0 ? LuaVM.toNumber(a[0]) : null;
                if (v != null) scale = v.floatValue();
                return new Object[0];
            };
            case "GetScale": return (LuaFunction) (vm, a) -> new Object[]{scale};
            // the tooltip sits above the tile; the tile class keeps its own copy of the position
            case "UpdateTooltipLocation": return (LuaFunction) (vm, a) -> new Object[0];
            default: return null;
        }
    }

    private static int num(Object[] a, int i, int def) {
        if (i >= a.length) return def;
        Number v = LuaVM.toNumber(a[i]);
        return v == null ? def : (int) v.doubleValue();
    }

    private static boolean truthy(Object[] a, int i) {
        return i < a.length && LuaVM.truthy(a[i]);
    }

    @Override
    public String toString() {
        return "tile(" + col + "," + row + ")@(" + x + "," + y + ")";
    }
}
