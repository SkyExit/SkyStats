package de.skystats.model;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotTest {
    private static final StatKey STONE = new StatKey("minecraft:mined", "minecraft:stone");
    private static final StatKey JUMP = new StatKey("minecraft:custom", "minecraft:jump");
    private static final StatKey WALK = new StatKey("minecraft:custom", "minecraft:walk_one_cm");
    private static PlayerStats player(String name, Map<StatKey, Long> values) { return new PlayerStats(UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)), name, values); }
    private static Snapshot snapshot(PlayerStats... players) {
        Map<UUID, PlayerStats> data = new HashMap<>(); for (PlayerStats player : players) data.put(player.uuid(), player);
        return Snapshot.aggregate(data, List.of());
    }

    @Test void awardsCompetitionRanksAndNoZeroMedals() {
        PlayerStats a = player("Anna", Map.of(STONE, 100L));
        PlayerStats b = player("Ben", Map.of(STONE, 100L));
        PlayerStats c = player("Chris", Map.of(STONE, 50L));
        PlayerStats d = player("Dana", Map.of(STONE, 0L));
        Snapshot result = snapshot(c, d, b, a);
        assertEquals(List.of(1, 1, 3), result.ranking(STONE).stream().map(Snapshot.RankedPlayer::rank).toList());
        assertEquals(List.of("Anna", "Ben", "Chris"), result.ranking(STONE).stream().map(Snapshot.RankedPlayer::name).toList());
        assertEquals(250, result.total(STONE));
        assertEquals(1, result.medals().stream().filter(m -> m.uuid().equals(a.uuid())).findFirst().orElseThrow().gold());
        assertEquals(1, result.medals().stream().filter(m -> m.uuid().equals(c.uuid())).findFirst().orElseThrow().bronze());
        assertNull(result.position(STONE, d.uuid()));
        assertTrue(result.medals().stream().noneMatch(m -> m.uuid().equals(d.uuid())));
    }
    @Test void totalMedalsTakePrecedenceOverGold() {
        PlayerStats a = player("Anna", Map.of(STONE, 10L, JUMP, 10L));
        PlayerStats b = player("Ben", Map.of(STONE, 1L, JUMP, 1L, WALK, 1L));
        Snapshot result = snapshot(a, b);
        assertEquals("Ben", result.medals().get(0).name());
        assertEquals(3, result.medals().get(0).total());
        assertEquals(1, result.medals().get(0).gold());
        assertEquals(2, result.medals().get(0).silver());
    }
    @Test void identicalMedalCountsShareRankAndUseNamesOnlyForDisplayOrder() {
        Snapshot result = snapshot(player("Zoe", Map.of(STONE, 3L)), player("Anna", Map.of(JUMP, 3L)));
        assertEquals(List.of("Anna", "Zoe"), result.medals().stream().map(Snapshot.Medals::name).toList());
        assertEquals(List.of(1, 1), result.medals().stream().map(Snapshot.Medals::rank).toList());
    }
    @Test void groupingDoesNotDuplicateCompetitions() {
        Snapshot result = snapshot(player("Anna", Map.of(WALK, 100L)));
        assertEquals(1, Arrays.stream(Category.values()).filter(category -> category.contains(WALK)).count());
        assertTrue(Category.MOVEMENT.contains(WALK));
        assertEquals(1, result.medals().get(0).total());
    }
    @Test void playerKillsAreCanonicalizedAndPlayerDeathsHaveServerRankings() {
        StatKey killed = new StatKey("minecraft:killed", "minecraft:player");
        StatKey killedBy = new StatKey("minecraft:killed_by", "minecraft:player");
        StatKey playerKills = new StatKey("minecraft:custom", "minecraft:player_kills");
        Snapshot result = snapshot(player("Anna", Map.of(killed, 5L, killedBy, 10L, playerKills, 5L)));
        assertEquals(Set.of(playerKills, killedBy), result.keys());
        assertTrue(result.ranking(killed).isEmpty());
        assertEquals(5, result.total(playerKills));
        assertEquals(10, result.total(killedBy));
        assertEquals(2, result.medals().get(0).total());
    }
    @Test void usesLongTotalsAndSaturatesInsteadOfOverflowing() {
        assertEquals(4_000_000_000L, snapshot(player("A", Map.of(STONE, 2_000_000_000L)), player("B", Map.of(STONE, 2_000_000_000L))).total(STONE));
        assertEquals(Long.MAX_VALUE, snapshot(player("A", Map.of(STONE, Long.MAX_VALUE)), player("B", Map.of(STONE, 1L))).total(STONE));
    }
    @Test void aggregatesLargeSparseDatasetOffTick() {
        assertTimeout(Duration.ofSeconds(15), () -> {
            Map<UUID, PlayerStats> players = new HashMap<>();
            for (int i = 0; i < 2000; i++) {
                Map<StatKey, Long> values = new HashMap<>();
                for (int j = 0; j < 80; j++) values.put(new StatKey("minecraft:mined", "minecraft:test_" + j), (long) i + 1);
                PlayerStats player = player("Player" + i, values); players.put(player.uuid(), player);
            }
            Snapshot result = Snapshot.aggregate(players, List.of());
            assertEquals(80, result.keys().size()); assertEquals(2000, result.players().size());
            assertEquals(2_001_000L, result.total(new StatKey("minecraft:mined", "minecraft:test_0")));
            assertEquals(3, result.medals().size());
        });
    }

    @Test void categoryRankingsSumValuesApplyCompetitionRanksAndDoNotAwardExtraMedals() {
        StatKey dirt = new StatKey("minecraft:mined", "minecraft:dirt");
        PlayerStats anna = player("Anna", Map.of(STONE, 10L, dirt, 20L));
        PlayerStats ben = player("Ben", Map.of(STONE, 25L, dirt, 5L));
        PlayerStats chris = player("Chris", Map.of(STONE, 15L));
        PlayerStats dana = player("Dana", Map.of(STONE, 0L, dirt, 0L));
        Snapshot result = snapshot(chris, dana, ben, anna);

        assertEquals(75L, result.categoryTotal(Category.MINED));
        List<Snapshot.RankedPlayer> ranking = result.categoryRanking(Category.MINED);
        assertEquals(List.of("Anna", "Ben", "Chris"), ranking.stream().map(Snapshot.RankedPlayer::name).toList());
        assertEquals(List.of(30L, 30L, 15L), ranking.stream().map(Snapshot.RankedPlayer::value).toList());
        assertEquals(List.of(1, 1, 3), ranking.stream().map(Snapshot.RankedPlayer::rank).toList());
        assertEquals(1, result.categoryPosition(Category.MINED, anna.uuid()).rank());
        assertNull(result.categoryPosition(Category.MINED, dana.uuid()));

        // Medals must still only come from individual statistics (STONE and dirt).
        long totalMedals = result.medals().stream().mapToLong(Snapshot.Medals::total).sum();
        assertEquals(5L, totalMedals);

        Snapshot saturated = snapshot(
                player("MaxA", Map.of(STONE, Long.MAX_VALUE, dirt, 10L)),
                player("MaxB", Map.of(STONE, 5L)));
        assertEquals(Long.MAX_VALUE, saturated.categoryPosition(Category.MINED,
                UUID.nameUUIDFromBytes("MaxA".getBytes(java.nio.charset.StandardCharsets.UTF_8))).value());
        assertEquals(Long.MAX_VALUE, saturated.categoryTotal(Category.MINED));
    }

    @Test void categoryRankingsHandleKilledDeathsMovementPlayTimeAndCombatRules() {
        StatKey zombieKill = new StatKey("minecraft:killed", "minecraft:zombie");
        StatKey playerKillTyped = new StatKey("minecraft:killed", "minecraft:player");
        StatKey playerKillCustom = new StatKey("minecraft:custom", "minecraft:player_kills");
        StatKey deathsTotal = new StatKey("minecraft:custom", "minecraft:deaths");
        StatKey zombieDeath = new StatKey("minecraft:killed_by", "minecraft:zombie");
        StatKey sprint = new StatKey("minecraft:custom", "minecraft:sprint_one_cm");
        StatKey playTime = new StatKey("minecraft:custom", "minecraft:play_time");
        StatKey restTime = new StatKey("minecraft:custom", "minecraft:time_since_rest");
        StatKey damageDealt = new StatKey("minecraft:custom", "minecraft:damage_dealt");
        StatKey damageTaken = new StatKey("minecraft:custom", "minecraft:damage_taken");

        Map<StatKey, Long> values = new HashMap<>();
        values.put(zombieKill, 10L);
        values.put(playerKillTyped, 4L);
        values.put(playerKillCustom, 4L);
        values.put(deathsTotal, 12L);
        values.put(zombieDeath, 5L);
        values.put(WALK, 300L);
        values.put(sprint, 700L);
        values.put(playTime, 72000L);
        values.put(restTime, 90000L);
        values.put(damageDealt, 150L);
        values.put(damageTaken, 500L);
        PlayerStats a = player("Alice", values);
        Snapshot result = snapshot(a);

        // Player kills are canonicalized once (10 + 4 = 14).
        assertEquals(14L, result.categoryTotal(Category.KILLED));
        // Deaths = zombie (5) + unknown residual (12 - 5 = 7) = 12.
        assertEquals(12L, result.categoryTotal(Category.KILLED_BY));
        // Movement sums all distance stats (300 + 700 = 1000).
        assertEquals(1000L, result.categoryTotal(Category.MOVEMENT));
        // Play time uses play_time only, not overlapping timers.
        assertEquals(72000L, result.categoryTotal(Category.PLAY_TIME));
        // Combat ranks by damage_dealt only.
        assertEquals(150L, result.categoryTotal(Category.COMBAT));
        assertEquals(150L, Category.COMBAT.playerValue(a));
        assertEquals(72000L, Category.PLAY_TIME.playerValue(a));
        assertEquals(14L, Category.KILLED.playerValue(a));
        assertEquals(12L, Category.KILLED_BY.playerValue(a));
        assertEquals(1000L, Category.MOVEMENT.playerValue(a));
    }
}
