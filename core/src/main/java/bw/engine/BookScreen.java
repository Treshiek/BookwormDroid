package bw.engine;

import bw.lua.LuaVM;

/**
 * The C++ BookManager widget: the screen the book scripts drive. It owns the three buttons that sit
 * in the bottom bar (back on the left, menu/options on the right, the Enter! button in the middle)
 * and publishes the handles the scripts address them with.
 *
 * <p>The button slots are the ones painted into {@code sharedui_bot} (the bar's baked-in "back" and
 * "menu" plaques sit at exactly (36,40) and (662,40) inside the 800x151 strip), so the live buttons
 * cover them one to one.
 */
public final class BookScreen {
    public static final int BUTTON_BACK = 1;
    public static final int BUTTON_OPTIONS = 2;
    public static final int BUTTON_CONTINUE = 3;

    private BookScreen() { }

    /** creates the screen widget and the globals the scripts key their layout tables by */
    public static Widget create(LuaVM vm, App app) {
        Widget w = new Widget(1, 0, 0, app.screen.w, app.screen.h);
        w.setResources(app.resources);

        int barY = app.screen.h - app.resources.image("IMAGE_UI_BOTTOM").celH();   // 449 at 800x600
        int buttonY = barY + 40;                                                  // 489
        w.addButton(BUTTON_BACK, "ButtonId_Back", "IMAGE_UI_BOOK_BACK_BUTTON", 36, buttonY, 100, 32);
        w.addButton(BUTTON_OPTIONS, "ButtonId_Options", "IMAGE_UI_BOOK_OPTIONS_BUTTON", 662, buttonY, 100, 32);
        // the Enter! plaque sits below the description box, at the bottom edge of the bar
        // (BookManager:InitComponentCoords targets it at IMAGE_UI_BOTTOM.target + 106)
        w.addButton(BUTTON_CONTINUE, "ButtonId_Continue", "IMAGE_UI_BOOK_ENTER_BUTTON",
                (app.screen.w - 226) / 2, barY + 106, 226, 40);

        vm.globals.put("ButtonId_Back", BUTTON_BACK);
        vm.globals.put("ButtonId_Options", BUTTON_OPTIONS);
        vm.globals.put("ButtonId_Continue", BUTTON_CONTINUE);
        return w;
    }
}
