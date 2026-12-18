package de.skystats.model;

import java.time.Instant;
import java.util.*;

public record AdvancementProgressData(boolean done, Map<String, Instant> awardedCriteria, Instant completedAt) {
    public static final AdvancementProgressData EMPTY = new AdvancementProgressData(false, Map.of(), null);

    public AdvancementProgressData {
        Map<String, Instant> copy = new LinkedHashMap<>();
        if (awardedCriteria != null) copy.putAll(awardedCriteria);
        awardedCriteria = Collections.unmodifiableMap(copy);
        if (done && completedAt == null) {
            Instant latest = null;
            for (Instant instant : copy.values()) {
                if (instant != null && (latest == null || instant.isAfter(latest))) latest = instant;
            }
            completedAt = latest;
        }
    }

    public int completedRequirements(AdvancementInfo info) {
        if (done) return info.totalRequirements();
        if (info.requirements().isEmpty()) return 0;
        int met = 0;
        for (List<String> group : info.requirements()) {
            for (String criterion : group) {
                if (awardedCriteria.containsKey(criterion)) { met++; break; }
            }
        }
        return met;
    }

    public double progressRatio(AdvancementInfo info) {
        if (done) return 1.0;
        return Math.min(1.0, (double) completedRequirements(info) / info.totalRequirements());
    }

    public List<List<String>> missingGroups(AdvancementInfo info) {
        if (done) return List.of();
        List<List<String>> missing = new ArrayList<>();
        for (List<String> group : info.requirements()) {
            boolean satisfied = false;
            for (String criterion : group) {
                if (awardedCriteria.containsKey(criterion)) { satisfied = true; break; }
            }
            if (!satisfied) missing.add(group);
        }
        return List.copyOf(missing);
    }

    public int missingCriteriaCount(AdvancementInfo info) {
        if (done) return 0;
        return Math.max(0, info.totalRequirements() - completedRequirements(info));
    }

    public boolean hasAnyProgress() {
        return done || !awardedCriteria.isEmpty();
    }
}
