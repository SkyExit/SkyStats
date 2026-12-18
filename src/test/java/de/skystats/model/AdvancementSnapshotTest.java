package de.skystats.model;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AdvancementSnapshotTest {
    private AdvancementInfo adv(String key, AdvancementFrame frame, List<List<String>> reqs) {
        List<String> criteria = reqs.stream().flatMap(Collection::stream).distinct().toList();
        return new AdvancementInfo(key, "minecraft:story/root", null, key, "desc",
                Material.BOOK, null, frame, false, true, true, false, 0f, 0f,
                criteria, reqs, 0, List.of(), List.of());
    }

    @Test void sortsCompletedEarliestFirstWithCompetitionRanksThenIncompleteByMostProgress() {
        AdvancementInfo biomes = adv("minecraft:adventure/adventuring_time", AdvancementFrame.CHALLENGE,
                List.of(List.of("plains"), List.of("forest"), List.of("desert"), List.of("taiga")));
        UUID firstA = UUID.randomUUID(), firstB = UUID.randomUUID(), third = UUID.randomUUID(),
                noDate = UUID.randomUUID(), highProg = UUID.randomUUID(), lowProg = UUID.randomUUID(), zero = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-01-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-01-02T10:00:00Z");

        Map<UUID, PlayerAdvancements> players = new LinkedHashMap<>();
        players.put(zero, new PlayerAdvancements(zero, "Zero", Map.of()));
        players.put(lowProg, new PlayerAdvancements(lowProg, "Low", Map.of(biomes.key(),
                new AdvancementProgressData(false, Map.of("plains", t1), null))));
        players.put(highProg, new PlayerAdvancements(highProg, "High", Map.of(biomes.key(),
                new AdvancementProgressData(false, Map.of("plains", t1, "forest", t1, "desert", t1), null))));
        players.put(noDate, new PlayerAdvancements(noDate, "NoDate", Map.of(biomes.key(),
                new AdvancementProgressData(true, Map.of(), null))));
        players.put(third, new PlayerAdvancements(third, "Third", Map.of(biomes.key(),
                new AdvancementProgressData(true, Map.of("plains", t2), t2))));
        players.put(firstB, new PlayerAdvancements(firstB, "FirstB", Map.of(biomes.key(),
                new AdvancementProgressData(true, Map.of("plains", t1), t1))));
        players.put(firstA, new PlayerAdvancements(firstA, "FirstA", Map.of(biomes.key(),
                new AdvancementProgressData(true, Map.of("plains", t1), t1))));

        AdvancementSnapshot snapshot = AdvancementSnapshot.aggregate(List.of(biomes), players, List.of());
        List<AdvancementSnapshot.PlayerComparison> list = snapshot.comparison(biomes.key());

        assertEquals(7, list.size());
        assertEquals(List.of("FirstA", "FirstB", "Third", "NoDate", "High", "Low", "Zero"),
                list.stream().map(AdvancementSnapshot.PlayerComparison::name).toList());
        assertEquals(List.of(1, 1, 3, 4, 0, 0, 0),
                list.stream().map(AdvancementSnapshot.PlayerComparison::rank).toList());
        assertEquals("FirstA", snapshot.serverFirst(biomes.key()).name());
        assertEquals(4, snapshot.completedCount(biomes.key()));

        List<AdvancementSnapshot.LeaderboardEntry> board = snapshot.leaderboard();
        assertEquals(7, board.size());
        assertEquals(1, board.get(0).serverFirsts());
        assertEquals(1, board.get(1).serverFirsts());
        assertEquals(0, board.get(2).serverFirsts());
    }

    @Test void countsOrRequirementGroupsOnceAndTracksMissingGroups() {
        AdvancementInfo stone = adv("minecraft:story/mine_stone", AdvancementFrame.TASK,
                List.of(List.of("cobblestone", "cobbled_deepslate"), List.of("furnace")));
        AdvancementProgressData partial = new AdvancementProgressData(false,
                Map.of("cobblestone", Instant.EPOCH, "cobbled_deepslate", Instant.EPOCH), null);

        assertEquals(1, partial.completedRequirements(stone));
        assertEquals(0.5, partial.progressRatio(stone));
        assertEquals(List.of(List.of("furnace")), partial.missingGroups(stone));
        assertEquals(1, partial.missingCriteriaCount(stone));
    }
}
