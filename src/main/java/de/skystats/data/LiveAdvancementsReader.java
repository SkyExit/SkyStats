package de.skystats.data;

import de.skystats.model.AdvancementInfo;
import de.skystats.model.AdvancementProgressData;
import de.skystats.model.PlayerAdvancements;
import de.skystats.platform.TaskBridge;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class LiveAdvancementsReader {
    private final TaskBridge tasks;
    private final AdvancementCatalog catalog;
    private final int batchSize;

    public LiveAdvancementsReader(TaskBridge tasks, AdvancementCatalog catalog, int batchSize) {
        this.tasks = tasks;
        this.catalog = catalog;
        this.batchSize = Math.max(1, batchSize);
    }

    public CompletableFuture<PlayerAdvancements> read(Player player, PlayerAdvancements disk) {
        CompletableFuture<PlayerAdvancements> result = new CompletableFuture<>();
        Map<String, AdvancementProgressData> entries = new HashMap<>(disk == null ? Map.of() : disk.entries());
        List<AdvancementInfo> list = catalog.advancements();
        class Batch implements Runnable {
            private int cursor;

            @Override public void run() {
                if (result.isDone()) return;
                try {
                    int end = Math.min(cursor + batchSize, list.size());
                    while (cursor < end) {
                        AdvancementInfo info = list.get(cursor++);
                        Advancement handle = catalog.handle(info.key());
                        if (handle == null) continue;
                        AdvancementProgress progress = player.getAdvancementProgress(handle);
                        boolean done = progress.isDone();
                        Collection<String> awarded = progress.getAwardedCriteria();
                        if (!done && (awarded == null || awarded.isEmpty())) {
                            entries.remove(info.key());
                            continue;
                        }
                        Map<String, Instant> criteria = new LinkedHashMap<>();
                        if (awarded != null) {
                            for (String criterion : awarded) {
                                Date date = progress.getDateAwarded(criterion);
                                criteria.put(criterion, date == null ? null : date.toInstant());
                            }
                        }
                        entries.put(info.key(), new AdvancementProgressData(done, criteria, null));
                    }
                    if (cursor < list.size()) tasks.entityLater(player, this, this::retired, 1);
                    else result.complete(new PlayerAdvancements(player.getUniqueId(), player.getName(), entries));
                } catch (Throwable error) {
                    result.completeExceptionally(error);
                }
            }

            void retired() {
                result.completeExceptionally(new IllegalStateException("Player disconnected during live advancements read"));
            }
        }
        Batch batch = new Batch();
        tasks.entity(player, batch, batch::retired);
        return result;
    }
}
