package bw.lua;

/**
 * A host (engine) object exposed to Lua. Scripts reach engine objects by indexing a Lua table whose
 * {@code fallback} is one of these: missing members are looked up on the host side.
 */
public interface LuaObject {
    /** member access (method call or property read) */
    Object index(Object key);

    /** fallback lookup used when a table has no such key (alias of {@link #index} for readability) */
    default Object lookup(Object key) { return index(key); }
}
