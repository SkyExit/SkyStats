package de.skystats.ui;

import de.skystats.model.Category;

/** A symmetric frame around the central leaderboard/medals button. */
public final class MenuLayout {
    public static final int CENTER = 22;
    public static final int[] ADVANCEMENT_SLOTS = {11, 13, 15, 20, 24};
    public static final int ADV_ALL_SLOT = 30;
    public static final int ADV_QUICK_SLOT = 32;
    private MenuLayout() {}

    public static int slot(Category category) {
        return switch (category) {
            case MINED -> 10;
            case CRAFTED -> 12;
            case USED -> 14;
            case BROKEN -> 16;
            case PICKED_UP -> 19;
            case DROPPED -> 25;
            case KILLED -> 28;
            case KILLED_BY -> 30;
            case MOVEMENT -> 32;
            case PLAY_TIME -> 34;
            case PLACED -> 3;
            case COMBAT -> 5;
            case INTERACTIONS -> 39;
            case ACTIVITIES -> 41;
        };
    }

    public static int contentSlot(int index) {
        if (index < 0 || index >= Page.CONTENT_SIZE) throw new IndexOutOfBoundsException(index);
        return index / 7 * 9 + index % 7 + 1;
    }
}
