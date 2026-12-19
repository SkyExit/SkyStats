package de.skystats.ui;

import de.skystats.model.*;
import java.util.UUID;

public record Route(Mode mode, Category category, StatKey key, UUID subject, int page, Route parent,
                    int medalTier, String advCategory, String advKey, int filterMode, int sortMode) {
    public static final String ALL_CATEGORY = "__ALL__";
    public static final String MISSING_CATEGORY = "__MISSING__";

    public enum Mode {
        MAIN, SERVER, PERSONAL_CATEGORY, SERVER_CATEGORY, CATEGORY_RANKING, STATISTIC, RANKING, MEDALS, PROFILE,
        ADV_MAIN, ADV_SERVER, ADV_PERSONAL_CATEGORY, ADV_SERVER_CATEGORY, ADV_DETAIL, ADV_COMPARISON, ADV_LEADERBOARD
    }

    public Route(Mode mode, Category category, StatKey key, UUID subject, int page, Route parent) {
        this(mode, category, key, subject, page, parent, 0, null, null, 0, 0);
    }
    public Route(Mode mode, Category category, StatKey key, UUID subject, int page, Route parent, int medalTier) {
        this(mode, category, key, subject, page, parent, medalTier, null, null, 0, 0);
    }

    public static Route main() { return new Route(Mode.MAIN, null, null, null, 0, null); }
    public static Route server() { return new Route(Mode.SERVER, null, null, null, 0, null); }
    public static Route advMain() { return new Route(Mode.ADV_MAIN, null, null, null, 0, null); }
    public static Route advServer() { return new Route(Mode.ADV_SERVER, null, null, null, 0, null); }
    public static Route advServer(Route parent) { return new Route(Mode.ADV_SERVER, null, null, null, 0, parent); }

    public Route child(Mode mode, Category category, StatKey key, UUID subject) {
        return new Route(mode, category, key, subject, 0, this, 0, null, null, 0, 0);
    }
    public Route advChild(Mode mode, String advCategory, String advKey, UUID subject) {
        return new Route(mode, null, null, subject, 0, this, 0, advCategory, advKey, 0, 0);
    }
    public Route replace(Mode mode, Category category, StatKey key, UUID subject, String advCategory, String advKey) {
        return new Route(mode, category, key, subject, 0, parent, 0, advCategory, advKey, 0, 0);
    }
    public Route page(int page) {
        return new Route(mode, category, key, subject, page, parent, medalTier, advCategory, advKey, filterMode, sortMode);
    }
    public Route medalPage(int rank, int page) {
        return new Route(mode, category, key, subject, page, parent, rank, advCategory, advKey, filterMode, sortMode);
    }
    public Route withFilter(int filterMode) {
        return new Route(mode, category, key, subject, 0, parent, medalTier, advCategory, advKey, filterMode, sortMode);
    }
    public Route withSort(int sortMode) {
        return new Route(mode, category, key, subject, 0, parent, medalTier, advCategory, advKey, filterMode, sortMode);
    }

    public boolean isHub() {
        return mode == Mode.MAIN || mode == Mode.SERVER || mode == Mode.ADV_MAIN || mode == Mode.ADV_SERVER;
    }

    public boolean advancementView() {
        return mode == Mode.ADV_MAIN || mode == Mode.ADV_SERVER || mode == Mode.ADV_PERSONAL_CATEGORY
                || mode == Mode.ADV_SERVER_CATEGORY || mode == Mode.ADV_DETAIL
                || mode == Mode.ADV_COMPARISON || mode == Mode.ADV_LEADERBOARD;
    }

    public boolean serverView() {
        return mode == Mode.SERVER || mode == Mode.SERVER_CATEGORY || mode == Mode.CATEGORY_RANKING
                || mode == Mode.RANKING || mode == Mode.MEDALS
                || mode == Mode.ADV_SERVER || mode == Mode.ADV_SERVER_CATEGORY
                || mode == Mode.ADV_COMPARISON || mode == Mode.ADV_LEADERBOARD;
    }

    public String title() {
        return switch (mode) {
            case MAIN -> "Statistics";
            case SERVER -> "Server leaderboards";
            case PERSONAL_CATEGORY -> category.shortName();
            case SERVER_CATEGORY -> "Server: " + category.shortName();
            case CATEGORY_RANKING -> "Players: " + category.shortName();
            case STATISTIC -> "Statistic details";
            case RANKING -> "Leaderboard";
            case MEDALS -> "Medal ranking";
            case PROFILE -> "Medal profile";
            case ADV_MAIN -> "Advancements";
            case ADV_SERVER -> "Server advancements";
            case ADV_PERSONAL_CATEGORY -> MISSING_CATEGORY.equals(advCategory) ? "Missing" : ALL_CATEGORY.equals(advCategory) ? "All advancements" : "Advancements";
            case ADV_SERVER_CATEGORY -> ALL_CATEGORY.equals(advCategory) ? "All (Server)" : "Server adv.";
            case ADV_DETAIL -> "Advancement details";
            case ADV_COMPARISON -> "Comparison";
            case ADV_LEADERBOARD -> "Adv. leaderboard";
        };
    }
}
