package de.skystats.ui;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public final class ProgressBar {
    private static final int SEGMENTS = 10;
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter SHORT_DATE =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private ProgressBar() {}

    public static String bar(int completed, int total) {
        return render(completed, total, "§a");
    }

    public static String serverBar(int completed, int total) {
        return render(completed, total, "§6");
    }

    private static String render(int completed, int total, String fillColor) {
        int safeTotal = Math.max(1, total);
        int clamped = Math.max(0, Math.min(completed, safeTotal));
        int filled = (int) Math.round((double) clamped * SEGMENTS / safeTotal);
        if (clamped > 0 && filled == 0) filled = 1;
        if (clamped < safeTotal && filled == SEGMENTS) filled = SEGMENTS - 1;
        int percent = (int) Math.round((double) clamped * 100.0 / safeTotal);
        String empty = SEGMENTS - filled > 0 ? "§7" + "█".repeat(SEGMENTS - filled) : "";
        return "§8[" + fillColor + "█".repeat(filled) + empty
                + "§8] §f" + percent + "% §7(" + ValueFormatter.number(clamped) + "/" + ValueFormatter.number(safeTotal) + ")";
    }

    public static String dateTime(Instant instant) {
        return instant == null ? "Unknown date" : DATE_TIME.format(instant);
    }

    public static String shortDate(Instant instant) {
        return instant == null ? "Unknown date" : SHORT_DATE.format(instant);
    }

    public static List<String> wrap(String text, int maxWidth, String color) {
        if (text == null || text.isBlank()) return List.of();
        List<String> lines = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            if (current.isEmpty()) {
                current.append(word);
            } else if (current.length() + 1 + word.length() <= maxWidth) {
                current.append(' ').append(word);
            } else {
                lines.add(color + current);
                current.setLength(0);
                current.append(word);
            }
        }
        if (!current.isEmpty()) lines.add(color + current);
        return lines;
    }
}
