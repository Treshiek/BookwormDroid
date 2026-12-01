package bw.lua;

/** Anything the VM can call: a Lua closure, or a native registered by the host. */
public interface LuaFunction {
    Object[] call(LuaVM vm, Object[] args);
}
