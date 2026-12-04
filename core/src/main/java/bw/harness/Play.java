package bw.harness;

/**
 * Desktop play launcher. Kept separate from {@link Boot} so the headless boot path (and the
 * Android app that reuses it) stays free of AWT.
 *
 * <pre>java -cp out bw.harness.Play [pak-or-dir]</pre>
 */
public final class Play {
    public static void main(String[] args) throws Exception {
        DesktopApp.main(args);
    }
}
