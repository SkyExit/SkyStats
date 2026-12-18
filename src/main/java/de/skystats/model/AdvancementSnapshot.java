package de.skystats.model;

import java.time.Instant;
import java.util.*;

public final class AdvancementSnapshot {
    public record PlayerComparison(UUID uuid, String name, boolean done, Instant completedAt,
                                   int completedRequirements, int totalRequirements,
                                   int awardedCriteria, int rank) {
        public double progressRatio() {
            return done ? 1.0 : Math.min(1.0, (double) completedRequirements / Math.max(1, totalRequirements));
        }
    }

    public record LeaderboardEntry(UUID uuid, String name, int completed, int total,
                                   int serverFirsts, int tasks, int goals, int challenges, int rank) {}

    private static final Comparator<PlayerComparison> COMPARISON_ORDER = (a, b) -> {
        if (a.done() != b.done()) return a.done() ? -1 : 1;
        if (a.done()) {
            if (a.completedAt() != null && b.completedAt() != null) {
                int time = a.completedAt().compareTo(b.completedAt());
                if (time != 0) return time;
            } else if (a.completedAt() != null) {
                return -1;
            } else if (b.completedAt() != null) {
                return 1;
            }
        } else {
            int req = Integer.compare(b.completedRequirements(), a.completedRequirements());
            if (req != 0) return req;
            int crit = Integer.compare(b.awardedCriteria(), a.awardedCriteria());
            if (crit != 0) return crit;
        }
        int name = String.CASE_INSENSITIVE_ORDER.compare(a.name(), b.name());
        return name != 0 ? name : a.uuid().compareTo(b.uuid());
    };

    private static final Comparator<LeaderboardEntry> LEADERBOARD_ORDER = (a, b) -> {
        int completed = Integer.compare(b.completed(), a.completed());
        if (completed != 0) return completed;
        int firsts = Integer.compare(b.serverFirsts(), a.serverFirsts());
        if (firsts != 0) return firsts;
        int challenges = Integer.compare(b.challenges(), a.challenges());
        if (challenges != 0) return challenges;
        int goals = Integer.compare(b.goals(), a.goals());
        if (goals != 0) return goals;
        int name = String.CASE_INSENSITIVE_ORDER.compare(a.name(), b.name());
        return name != 0 ? name : a.uuid().compareTo(b.uuid());
    };

    private final Instant createdAt;
    private final Map<UUID, PlayerAdvancements> players;
    private final Map<String, List<PlayerComparison>> comparisons;
    private final Map<String, Map<UUID, PlayerComparison>> byPlayer;
    private final List<LeaderboardEntry> leaderboard;
    private final Map<String, PlayerComparison> serverFirsts;
    private final Map<String, Integer> completedCounts;
    private final List<String> warnings;

    private AdvancementSnapshot(Instant createdAt, Map<UUID, PlayerAdvancements> players,
                                Map<String, List<PlayerComparison>> comparisons,
                                Map<String, Map<UUID, PlayerComparison>> byPlayer,
                                List<LeaderboardEntry> leaderboard,
                                Map<String, PlayerComparison> serverFirsts,
                                Map<String, Integer> completedCounts,
                                List<String> warnings) {
        this.createdAt = createdAt;
        this.players = players;
        this.comparisons = comparisons;
        this.byPlayer = byPlayer;
        this.leaderboard = leaderboard;
        this.serverFirsts = serverFirsts;
        this.completedCounts = completedCounts;
        this.warnings = warnings;
    }

    public static AdvancementSnapshot aggregate(Collection<AdvancementInfo> catalog,
                                                Map<UUID, PlayerAdvancements> inputPlayers,
                                                List<String> warnings) {
        Map<UUID, PlayerAdvancements> players = Map.copyOf(inputPlayers);
        Map<String, List<PlayerComparison>> comparisons = new HashMap<>();
        Map<String, Map<UUID, PlayerComparison>> byPlayer = new HashMap<>();
        Map<String, PlayerComparison> serverFirsts = new HashMap<>();
        Map<String, Integer> completedCounts = new HashMap<>();
        Map<UUID, Integer> firstCountByPlayer = new HashMap<>();

        for (AdvancementInfo info : catalog) {
            List<PlayerComparison> list = new ArrayList<>(players.size());
            int totalReq = info.totalRequirements();
            for (PlayerAdvancements player : players.values()) {
                AdvancementProgressData progress = player.progress(info.key());
                list.add(new PlayerComparison(
                        player.uuid(),
                        player.name(),
                        progress.done(),
                        progress.completedAt(),
                        progress.completedRequirements(info),
                        totalReq,
                        progress.awardedCriteria().size(),
                        0
                ));
            }
            list.sort(COMPARISON_ORDER);
            List<PlayerComparison> ranked = new ArrayList<>(list.size());
            Map<UUID, PlayerComparison> lookup = new HashMap<>(list.size());
            int doneCount = 0;
            int rank = 0;
            boolean hasPrev = false;
            Instant prevTime = null;
            for (int i = 0; i < list.size(); i++) {
                PlayerComparison row = list.get(i);
                int assignedRank = 0;
                if (row.done()) {
                    doneCount++;
                    if (!hasPrev || !Objects.equals(prevTime, row.completedAt())) {
                        rank = i + 1;
                    }
                    hasPrev = true;
                    prevTime = row.completedAt();
                    assignedRank = rank;
                    if (rank == 1) {
                        firstCountByPlayer.merge(row.uuid(), 1, Integer::sum);
                    }
                }
                PlayerComparison entry = new PlayerComparison(
                        row.uuid(), row.name(), row.done(), row.completedAt(),
                        row.completedRequirements(), row.totalRequirements(),
                        row.awardedCriteria(), assignedRank
                );
                ranked.add(entry);
                lookup.put(entry.uuid(), entry);
            }
            comparisons.put(info.key(), List.copyOf(ranked));
            byPlayer.put(info.key(), Map.copyOf(lookup));
            completedCounts.put(info.key(), doneCount);
            if (!ranked.isEmpty() && ranked.get(0).done()) {
                serverFirsts.put(info.key(), ranked.get(0));
            }
        }

        int totalAdv = catalog.size();
        List<LeaderboardEntry> board = new ArrayList<>(players.size());
        for (PlayerAdvancements player : players.values()) {
            int completed = 0, tasks = 0, goals = 0, challenges = 0;
            for (AdvancementInfo info : catalog) {
                if (player.isDone(info.key())) {
                    completed++;
                    switch (info.frame()) {
                        case TASK -> tasks++;
                        case GOAL -> goals++;
                        case CHALLENGE -> challenges++;
                    }
                }
            }
            int firsts = firstCountByPlayer.getOrDefault(player.uuid(), 0);
            board.add(new LeaderboardEntry(player.uuid(), player.name(), completed, totalAdv, firsts, tasks, goals, challenges, 0));
        }
        board.sort(LEADERBOARD_ORDER);
        List<LeaderboardEntry> rankedBoard = new ArrayList<>(board.size());
        int rank = 0;
        LeaderboardEntry prev = null;
        for (int i = 0; i < board.size(); i++) {
            LeaderboardEntry cur = board.get(i);
            if (prev == null || prev.completed() != cur.completed() || prev.serverFirsts() != cur.serverFirsts()
                    || prev.challenges() != cur.challenges() || prev.goals() != cur.goals()) {
                rank = i + 1;
            }
            rankedBoard.add(new LeaderboardEntry(cur.uuid(), cur.name(), cur.completed(), cur.total(),
                    cur.serverFirsts(), cur.tasks(), cur.goals(), cur.challenges(), rank));
            prev = cur;
        }

        return new AdvancementSnapshot(
                Instant.now(),
                players,
                Map.copyOf(comparisons),
                Map.copyOf(byPlayer),
                List.copyOf(rankedBoard),
                Map.copyOf(serverFirsts),
                Map.copyOf(completedCounts),
                List.copyOf(warnings)
        );
    }

    public Instant createdAt() { return createdAt; }
    public Map<UUID, PlayerAdvancements> players() { return players; }
    public List<PlayerComparison> comparison(String key) { return comparisons.getOrDefault(key, List.of()); }
    public PlayerComparison position(String key, UUID uuid) {
        Map<UUID, PlayerComparison> map = byPlayer.get(key);
        return map == null ? null : map.get(uuid);
    }
    public PlayerComparison serverFirst(String key) { return serverFirsts.get(key); }
    public int completedCount(String key) { return completedCounts.getOrDefault(key, 0); }
    public int totalPlayers() { return players.size(); }
    public List<LeaderboardEntry> leaderboard() { return leaderboard; }
    public LeaderboardEntry leaderboardPosition(UUID uuid) {
        for (LeaderboardEntry entry : leaderboard) {
            if (entry.uuid().equals(uuid)) return entry;
        }
        return null;
    }
    public List<String> warnings() { return warnings; }
}
