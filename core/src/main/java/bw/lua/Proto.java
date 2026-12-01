package bw.lua;

/** One function of an undumped .luc chunk. */
public final class Proto {
    public String source;
    public int lineDefined, lastLineDefined;
    public int nups, nparams, isVararg, maxStack;
    public int[] lineInfo = new int[0];
    public Object[] k = new Object[0];
    /** per-constant flag: the name is "m" + uppercase, i.e. a member of the method's self (slot 41/42 quirk) */
    public boolean[] kMember = new boolean[0];
    public Proto[] protos = new Proto[0];
    public int[] code = new int[0];
    /** true when the first local is "self" (drives the no-self CALL variants 44/45) */
    public boolean isMethod;
}
