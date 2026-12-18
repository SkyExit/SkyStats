package de.skystats.model;

import java.util.Locale;

public enum AdvancementFrame {
    TASK("Task", "§a"),
    GOAL("Goal", "§b"),
    CHALLENGE("Challenge", "§d");

    private final String label;
    private final String color;

    AdvancementFrame(String label, String color) {
        this.label = label;
        this.color = color;
    }

    public String label() { return label; }
    public String color() { return color; }

    public static AdvancementFrame parse(String raw) {
        if (raw == null) return TASK;
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "GOAL" -> GOAL;
            case "CHALLENGE" -> CHALLENGE;
            default -> TASK;
        };
    }
}
