package bw.lua;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
    /** normalized key -> the spelling the key was first stored with */
    private final HashMap<Object, Object> display = new HashMap<>();

    private static Object norm(Object k) {
        if (k instanceof String) return ((String) k).toLowerCase();
        if (k instanceof Character) return ((Character) k).toString().toLowerCase();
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
            map.remove(n);
            display.remove(n);
        } else {
            map.put(n, v);
            display.putIfAbsent(n, k);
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

    /** {@code next(t, k)}: the following key/value pair, or null at the end. */
    public Object[] next(Object k) {
        boolean take = k == null;
        Object n = k == null ? null : norm(k);
        for (Map.Entry<Object, Object> e : map.entrySet()) {
            if (take) return new Object[]{display.get(e.getKey()), e.getValue()};
            if (e.getKey().equals(n)) take = true;
        }
        return null;
    }

    /** raw key list (original spellings), used by the host for diagnostics. */
    public ArrayList<Object> keys() { return new ArrayList<>(display.values()); }

    @Override
    public String toString() { return "table: " + Integer.toHexString(System.identityHashCode(this)); }
}
