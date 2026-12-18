package de.skystats.ui;

import de.skystats.model.Category;

/** Unified 54-slot menu layout constants for statistics and advancement views. */
public final class MenuLayout {
    public static final int INVENTORY_SIZE = 54;
    public static final int FOOTER_START = 45;

    // Unified footer bar (identical on every screen)
    public static final int SLOT_BACK = 45;
    public static final int SLOT_INFO = 46;
    public static final int SLOT_SCOPE = 47;
    public static final int SLOT_PREV = 48;
    public static final int SLOT_PAGE = 49;
    public static final int SLOT_NEXT = 50;
    public static final int SLOT_PRIMARY_ACTION = 51;
    public static final int SLOT_SECONDARY_ACTION = 52;
    public static final int SLOT_REFRESH = 53;

    // Symmetric hub layout geometry
    public static final int CENTER = 22;
    public static final int[] STATS_ACCENT_SLOTS = {13, 21, 23, 31};
    public static final int[] ADVANCEMENT_SLOTS = {11, 13, 15, 20, 24};
    public static final int[] ADV_ACCENT_SLOTS = {21, 23};
    public static final int ADV_ALL_SLOT = 31;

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
