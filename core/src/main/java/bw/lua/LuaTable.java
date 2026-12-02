package bw.lua;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A Lua table with the two quirks of the Bookworm Adventures VM:
 * <ul>
 *   <li>arrays are 0-based ({@code for i = 0, #t} is the idiom), so {@link #length()} counts from index 0;</li>
 *   <li>string keys are case-insensitive for lookup but keep their original spelling for iteration
 *       (scripts call {@code AddCutScene} and read {@code AddCutscene}).</li>
 * </ul>
 */
public final class LuaTable {
    /** setmetatable() target. */
    public LuaTable meta;
    /** host object consulted for keys the table does not have. */
    public LuaObject fallback;

    /** normalized key -> value, in insertion order so iteration is stable */
    private final LinkedHashMap<Object, Object> map = new LinkedHashMap<>();
    /** iteration order, rebuilt whenever the key set changes */
    private List<Object> order;

    /** normalized key -> the spelling the key was first stored with */
    private final HashMap<Object, Object> display = new HashMap<>();

    private static Object norm(Object k) {
        if (k instanceof String) return ((String) k).toLowerCase();
        if (k instanceof Character) return ((Character) k).toString().toLowerCase();
        // Lua has one number type: t[3] and t[3.0] are the same slot, and #t has to see both
        if (k instanceof Double || k instanceof Float) {
            double d = ((Number) k).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 2.1e9) return (int) d;
        }
        return k;
    }

    public Object get(Object k) {
        if (k == null) return null;
        return map.get(norm(k));
    }

    public void put(Object k, Object v) {
        if (k == null) throw new LuaError("table index is nil");
        Object n = norm(k);
        if (v == null) {
            if (map.remove(n) == null) return;
            display.remove(n);
            order = null;
        } else {
            boolean isNew = map.put(n, v) == null;
            display.putIfAbsent(n, k);
            if (isNew) order = null;
        }
    }

    /** element count from index 0 (the VM's 0-based {@code #}). */
    public int length() {
        int n = 0;
        while (map.containsKey(n)) n++;
        if (n == 0 && map.size() == 1 && map.containsKey(0)) n = 1;
        return n;
    }

    public int size() { return map.size(); }

    /**
     * {@code next(t, k)}: the following key/value pair, or null at the end. Integer keys come first
     * in ascending order, then the rest in insertion order - the layout the game's own tables
     * assume ({@code common.FirstAvailableIndex} walks {@code pairs} and expects 0,1,2,... up front).
     */
    public Object[] next(Object k) {
        List<Object> order = orderedKeys();
        Object n = k == null ? null : norm(k);
        int i = 0;
        if (n != null) {
            i = order.indexOf(n) + 1;
            if (i == 0) return null;
        }
        if (i >= order.size()) return null;
        Object key = order.get(i);
        return new Object[]{display.containsKey(key) ? display.get(key) : key, map.get(key)};
    }

    /** map keys with the integer part sorted ahead of the string part; cached until it changes */
    private List<Object> orderedKeys() {
        if (order == null) {
            order = new ArrayList<>(map.keySet());
            order.sort((a, b) -> {
                boolean ai = a instanceof Integer, bi = b instanceof Integer;
                if (ai && bi) return Integer.compare((Integer) a, (Integer) b);
                return ai ? -1 : bi ? 1 : 0;
            });
        }
        return order;
    }

    /** raw key list (original spellings), used by the host for diagnostics. */
    public ArrayList<Object> keys() { return new ArrayList<>(display.values()); }

    @Override
    public String toString() { return "table: " + Integer.toHexString(System.identityHashCode(this)); }
}
