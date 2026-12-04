package bw.engine;

import java.util.Arrays;

/**
 * The main menu: the title screen the original app implemented in C++ rather than Lua. It is drawn
 * from the game's own art ({@code images/mainmenu}) over the 800x600 backdrop and offers the entries
 * the port can actually back: Adventure (the book/chapter screen) and Quit.
 *
 * <p>The original lights up a landmark and shows its word on hover; the words are always visible here
 * so the menu also works with touch, where there is no hover.
 */
public final class MainMenuScreen implements GameLoop.Screen {
    /** what an entry does when it is clicked */
    public interface Action {
        void run();
    }

    private static final class Entry {
        final String label, highlight;
        final int hitX, hitY, hitW, hitH;
        final int labelX, labelY;
        final Action action;

        Entry(String label, String highlight, int hitX, int hitY, int hitW, int hitH,
              int labelX, int labelY, Action action) {
            this.label = label;
            this.highlight = highlight;
            this.hitX = hitX;
            this.hitY = hitY;
            this.hitW = hitW;
            this.hitH = hitH;
            this.labelX = labelX;
            this.labelY = labelY;
            this.action = action;
        }

        boolean contains(int x, int y) {
            return x >= hitX && y >= hitY && x < hitX + hitW && y < hitY + hitH;
        }
    }

    private final Resources resources;
    private final Surface surface;
    private final Entry[] entries;
    private int hover = -1;
    private int pressed = -1;

    public MainMenuScreen(App app, Action adventure, Action quit) {
        this.resources = app.resources;
        this.surface = app.screen;
        // the landmark rects are where the highlight art sits on the 800x600 backdrop
        this.entries = new Entry[]{
                new Entry("IMAGE_MM_ADVENTURE", "IMAGE_MM_ADVENTURE_OVER",
                        132, 228, 192, 160, 145, 292, adventure),
                new Entry("IMAGE_MM_QUITGAME", "IMAGE_MM_QUIT_OVER",
                        628, 476, 166, 121, 632, 500, quit),
        };
    }

    @Override
    public void update() {
    }

    @Override
    public void draw() {
        Arrays.fill(surface.px, 0xFF000000);
        blit("IMAGE_MM_BG", 0, 0);
        if (hover >= 0) {
            Entry e = entries[hover];
            blit(e.highlight, e.hitX, e.hitY);
        }
        blit("IMAGE_MM_LOGO", 88, 2);
        for (Entry e : entries) blit(e.label, e.labelX, e.labelY);
    }

    public void mouseMove(int x, int y) {
        hover = hit(x, y);
    }

    public void mouseDown(int x, int y) {
        pressed = hit(x, y);
        hover = pressed;
    }

    public void mouseUp(int x, int y) {
        int hit = hit(x, y);
        if (hit >= 0 && hit == pressed) entries[hit].action.run();
        pressed = -1;
    }

    /** an image from the pak, drawn at its native size; a missing resource just leaves the backdrop */
    private void blit(String name, int x, int y) {
        ImageRes img = resources.image(name);
        if (img == null) return;
        img.ensure();
        if (img.w == 0) return;
        surface.blit(img.px, img.w, img.h, 0, 0, img.w, img.h, x, y,
                Surface.MODE_NORMAL, false, 255, 255, 255, 255);
    }

    private int hit(int x, int y) {
        for (int i = 0; i < entries.length; i++) if (entries[i].contains(x, y)) return i;
        return -1;
    }
}
