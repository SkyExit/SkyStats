package de.skystats.model;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record PlayerAdvancements(UUID uuid, String name, Map<String, AdvancementProgressData> entries) {
    public PlayerAdvancements {
        Objects.requireNonNull(uuid, "uuid");
        name = name == null || name.isBlank() ? uuid.toString() : name;
        entries = Map.copyOf(entries);
    }

    public AdvancementProgressData progress(String key) {
        return entries.getOrDefault(key, AdvancementProgressData.EMPTY);
    }

    public boolean isDone(String key) {
        return progress(key).done();
    }

    public int completedCount(Collection<AdvancementInfo> list) {
        int count = 0;
        for (AdvancementInfo info : list) {
            if (isDone(info.key())) count++;
        }
        return count;
    }

    public int completedCount(Collection<AdvancementInfo> list, AdvancementFrame frame) {
        int count = 0;
        for (AdvancementInfo info : list) {
            if (info.frame() == frame && isDone(info.key())) count++;
        }
        return count;
    }
}
