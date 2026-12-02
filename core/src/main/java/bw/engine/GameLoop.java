package bw.engine;

/**
 * The frame loop. SexyAppFramework runs the app at a fixed update rate and every speed constant in
 * the scripts (fade speeds, per-update cel delays, the Lex bounce increments) is tuned to it, so the
 * loop paces itself at {@link #UPDATES_PER_SECOND} instead of running as fast as the machine allows.
 *
 * <p>The loop is platform neutral: the desktop and headless harness call {@link #runFor(long)}, the
 * Android activity drives {@link #tick()} from its own render thread.
 */
public final class GameLoop {
    /** the app's update rate; the scripts step their animations once per update */
    public static final int UPDATES_PER_SECOND = 100;

    /** what the loop drives: the screen's Update and its Draw, i.e. the widget's paint pass */
    public interface Screen {
        void update();
        void draw();
    }

    private final Screen screen;
    private final long tickNanos;
    private long updates;

    public GameLoop(Screen screen) {
        this.screen = screen;
        this.tickNanos = 1_000_000_000L / UPDATES_PER_SECOND;
    }

    /** number of updates run so far (the app's gUpdateCnt counts the same ticks) */
    public long updates() {
        return updates;
    }

    /** one update and one draw, without pacing; tests use it to step deterministically */
    public void tick() {
        screen.update();
        screen.draw();
        updates++;
    }

    /**
     * Runs the loop for about the given wall-clock time, pacing updates at the game rate. A machine
     * that falls behind drops the missed ticks instead of bursting through them, like the original.
     */
    public void runFor(long millis) {
        long end = System.nanoTime() + millis * 1_000_000L;
        long next = System.nanoTime();
        while (true) {
            long now = System.nanoTime();
            if (now >= end) return;
            if (now < next) {
                sleepNanos(next - now);
                continue;
            }
            tick();
            next += tickNanos;
            if (next < now) next = now + tickNanos;
        }
    }

    private static void sleepNanos(long nanos) {
        try {
            Thread.sleep(nanos / 1_000_000L, (int) (nanos % 1_000_000L));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
