package bw.lua;

/** A Lua error: an arbitrary value plus, once positioned, the script-level call trace. */
public final class LuaError extends RuntimeException {
    public final Object value;
    public boolean positioned;
    public final StringBuilder trace = new StringBuilder();

    public LuaError(Object value) { this(value, false); }

    public LuaError(Object value, boolean positioned) {
        super(LuaVM.tostr(value), null, false, false);
        this.value = value;
        this.positioned = positioned;
    }

    public LuaError(String message) { this(message, false); }

    @Override
    public String getMessage() {
        return LuaVM.tostr(value) + trace;
    }
}
