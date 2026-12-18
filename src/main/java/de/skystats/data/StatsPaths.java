package de.skystats.data;

import java.nio.file.Path;
import java.nio.file.Files;

public final class StatsPaths {
    private StatsPaths() {}

    private record StorageRoot(Path path, boolean modernPlayers) {}

    private static StorageRoot resolveStorage(Path worldFolder) {
        Path storage = worldFolder.toAbsolutePath().normalize();
        boolean dimensionLayout = false;
        // Recent Minecraft versions expose dimension folders through World#getWorldFolder.
        // Player statistics and advancements belong to shared storage, never to an individual dimension.
        for (Path ancestor = storage; ancestor != null; ancestor = ancestor.getParent()) {
            if (ancestor.getFileName() != null && ancestor.getFileName().toString().equals("dimensions")) {
                storage = ancestor.getParent(); dimensionLayout = true; break;
            }
        }
        // Since 26.1 all player storage moved below "players". Prefer that layout
        // even if an obsolete stats/advancements folder was left behind during migration.
        return new StorageRoot(storage, dimensionLayout || Files.isDirectory(storage.resolve("players")));
    }

    public static Path primaryStatistics(Path worldFolder) {
        StorageRoot root = resolveStorage(worldFolder);
        return root.modernPlayers() ? root.path().resolve("players/stats") : root.path().resolve("stats");
    }

    public static Path primaryAdvancements(Path worldFolder) {
        StorageRoot root = resolveStorage(worldFolder);
        return root.modernPlayers() ? root.path().resolve("players/advancements") : root.path().resolve("advancements");
    }
}
