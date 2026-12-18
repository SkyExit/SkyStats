package de.skystats.ui;

import de.skystats.data.AdvancementCatalog;
import de.skystats.model.*;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import java.time.Instant;
import java.util.*;

/** Builds advancement menu items, lore, filtering and sorting without owning state. */
public final class AdvancementMenuRenderer {
    public record CriterionRow(String id, List<String> alternatives, boolean awarded, Instant awardedAt) {}
    public enum HubShortcut { MISSING, LEADERBOARD, ALL }

    public static final String[] PERSONAL_FILTERS = {"All", "Missing only", "Completed only"};
    public static final String[] PERSONAL_SORTS = {"Default order", "Highest progress", "Missing first", "Newest completed"};
    public static final String[] SERVER_FILTERS = {"All", "Unclaimed", "Claimed", "Missing for you"};
    public static final String[] SERVER_SORTS = {"Default order", "Most completed", "Rarest first"};
    public static final String[] DETAIL_FILTERS = {"All (missing first)", "Missing only", "Awarded only"};
    public static final String[] COMPARISON_FILTERS = {"All players", "Completed only", "Incomplete only"};

    private final AdvancementCatalog catalog;

    public AdvancementMenuRenderer(AdvancementCatalog catalog) {
        this.catalog = catalog;
    }

    public List<?> buildRows(Route route, StatsHolder.Context context, UUID viewerId) {
        return switch (route.mode()) {
            case ADV_MAIN, ADV_SERVER -> {
                List<AdvancementCategory> cats = catalog.categories();
                if (cats.size() <= MenuLayout.ADVANCEMENT_SLOTS.length) yield cats;
                List<Object> rows = new ArrayList<>(cats.size() + 2);
                rows.add(route.mode() == Route.Mode.ADV_SERVER ? HubShortcut.LEADERBOARD : HubShortcut.MISSING);
                rows.add(HubShortcut.ALL);
                rows.addAll(cats);
                yield rows;
            }
            case ADV_PERSONAL_CATEGORY -> personalRows(route, context.advTarget());
            case ADV_SERVER_CATEGORY -> serverRows(route, context.advSnapshot(), viewerId);
            case ADV_DETAIL -> detailRows(route, context.advTarget());
            case ADV_COMPARISON -> comparisonRows(route, context.advSnapshot());
            case ADV_LEADERBOARD -> context.advSnapshot() == null ? List.of() : context.advSnapshot().leaderboard();
            default -> List.of();
        };
    }

    private List<AdvancementInfo> personalRows(Route route, PlayerAdvancements target) {
        boolean missingOnlyView = Route.MISSING_CATEGORY.equals(route.advCategory());
        String lookup = missingOnlyView ? Route.ALL_CATEGORY : route.advCategory();
        List<AdvancementInfo> base = new ArrayList<>(catalog.advancementsIn(lookup));
        int filter = missingOnlyView && route.filterMode() == 0 ? 1 : Math.floorMod(route.filterMode(), PERSONAL_FILTERS.length);
        if (target != null) {
            base.removeIf(info -> {
                boolean done = target.isDone(info.key());
                return (filter == 1 && done) || (filter == 2 && !done);
            });
            int sort = missingOnlyView && route.sortMode() == 0 ? 1 : Math.floorMod(route.sortMode(), PERSONAL_SORTS.length);
            switch (sort) {
                case 1 -> base.sort(Comparator.<AdvancementInfo>comparingDouble(info -> target.progress(info.key()).progressRatio(info)).reversed()
                        .thenComparing((AdvancementInfo info) -> target.isDone(info.key()))
                        .thenComparing(AdvancementInfo::title, String.CASE_INSENSITIVE_ORDER));
                case 2 -> base.sort(Comparator.comparing((AdvancementInfo info) -> target.isDone(info.key()))
                        .thenComparingDouble(info -> -target.progress(info.key()).progressRatio(info))
                        .thenComparing(AdvancementInfo::title, String.CASE_INSENSITIVE_ORDER));
                case 3 -> base.sort(Comparator.comparing((AdvancementInfo info) -> !target.isDone(info.key()))
                        .thenComparing((a, b) -> compareInstantDesc(target.progress(a.key()).completedAt(), target.progress(b.key()).completedAt()))
                        .thenComparing(AdvancementInfo::title, String.CASE_INSENSITIVE_ORDER));
                default -> {}
            }
        }
        return base;
    }

    private List<AdvancementInfo> serverRows(Route route, AdvancementSnapshot snapshot, UUID viewerId) {
        List<AdvancementInfo> base = new ArrayList<>(catalog.advancementsIn(route.advCategory()));
        if (snapshot != null) {
            int filter = Math.floorMod(route.filterMode(), SERVER_FILTERS.length);
            base.removeIf(info -> {
                int count = snapshot.completedCount(info.key());
                AdvancementSnapshot.PlayerComparison own = snapshot.position(info.key(), viewerId);
                return switch (filter) {
                    case 1 -> count > 0;
                    case 2 -> count == 0;
                    case 3 -> own != null && own.done();
                    default -> false;
                };
            });
            int sort = Math.floorMod(route.sortMode(), SERVER_SORTS.length);
            switch (sort) {
                case 1 -> base.sort(Comparator.<AdvancementInfo>comparingInt(info -> snapshot.completedCount(info.key())).reversed()
                        .thenComparing(AdvancementInfo::title, String.CASE_INSENSITIVE_ORDER));
                case 2 -> base.sort(Comparator.<AdvancementInfo>comparingInt(info -> snapshot.completedCount(info.key()))
                        .thenComparing(AdvancementInfo::title, String.CASE_INSENSITIVE_ORDER));
                default -> {}
            }
        }
        return base;
    }

    private List<CriterionRow> detailRows(Route route, PlayerAdvancements target) {
        AdvancementInfo info = catalog.info(route.advKey());
        if (info == null) return List.of();
        AdvancementProgressData progress = target == null ? AdvancementProgressData.EMPTY : target.progress(info.key());
        List<CriterionRow> missing = new ArrayList<>();
        List<CriterionRow> awarded = new ArrayList<>();
        for (List<String> group : info.requirements()) {
            if (group.isEmpty()) continue;
            String matched = null;
            for (String criterion : group) {
                if (progress.awardedCriteria().containsKey(criterion)) {
                    matched = criterion;
                    break;
                }
            }
            if (matched != null) {
                awarded.add(new CriterionRow(matched, group, true, progress.awardedCriteria().get(matched)));
            } else {
                missing.add(new CriterionRow(group.get(0), group, false, null));
            }
        }
        missing.sort(Comparator.comparing(row -> catalog.criterionLabel(row.id()), String.CASE_INSENSITIVE_ORDER));
        awarded.sort((a, b) -> compareInstantDesc(a.awardedAt(), b.awardedAt()));
        int filter = Math.floorMod(route.filterMode(), DETAIL_FILTERS.length);
        return switch (filter) {
            case 1 -> missing;
            case 2 -> awarded;
            default -> {
                List<CriterionRow> combined = new ArrayList<>(missing.size() + awarded.size());
                combined.addAll(missing);
                combined.addAll(awarded);
                yield combined;
            }
        };
    }

    private List<AdvancementSnapshot.PlayerComparison> comparisonRows(Route route, AdvancementSnapshot snapshot) {
        if (snapshot == null) return List.of();
        List<AdvancementSnapshot.PlayerComparison> all = snapshot.comparison(route.advKey());
        int filter = Math.floorMod(route.filterMode(), COMPARISON_FILTERS.length);
        return switch (filter) {
            case 1 -> all.stream().filter(AdvancementSnapshot.PlayerComparison::done).toList();
            case 2 -> all.stream().filter(row -> !row.done()).toList();
            default -> all;
        };
    }

    public ItemStack categoryItem(AdvancementCategory category, PlayerAdvancements target, AdvancementSnapshot snapshot, boolean server) {
        List<AdvancementInfo> list = category.advancements();
        int total = list.size();
        int tasks = countFrame(list, AdvancementFrame.TASK);
        int goals = countFrame(list, AdvancementFrame.GOAL);
        int challenges = countFrame(list, AdvancementFrame.CHALLENGE);
        List<String> lore = new ArrayList<>();
        lore.addAll(ProgressBar.wrap(category.description(), 38, "§7"));
        lore.add("");
        boolean glint;
        if (server && snapshot != null) {
            int unlocked = 0;
            int claimedFirsts = 0;
            for (AdvancementInfo info : list) {
                if (snapshot.completedCount(info.key()) > 0) unlocked++;
                if (snapshot.serverFirst(info.key()) != null) claimedFirsts++;
            }
            glint = total > 0 && unlocked == total;
            lore.add("§7Unlocked on server: " + ProgressBar.serverBar(unlocked, total));
            lore.add("§7Server players: §f" + ValueFormatter.number(snapshot.totalPlayers()));
            lore.add("§7Claimed firsts: §6" + ValueFormatter.number(claimedFirsts) + "§7/" + ValueFormatter.number(total));
        } else {
            int done = target == null ? 0 : target.completedCount(list);
            int doneTasks = target == null ? 0 : target.completedCount(list, AdvancementFrame.TASK);
            int doneGoals = target == null ? 0 : target.completedCount(list, AdvancementFrame.GOAL);
            int doneChallenges = target == null ? 0 : target.completedCount(list, AdvancementFrame.CHALLENGE);
            glint = total > 0 && done == total;
            lore.add("§7Progress: " + ProgressBar.bar(done, total));
            lore.add(AdvancementFrame.TASK.color() + "Tasks: §f" + doneTasks + "/" + tasks
                    + " §8| " + AdvancementFrame.GOAL.color() + "Goals: §f" + doneGoals + "/" + goals
                    + " §8| " + AdvancementFrame.CHALLENGE.color() + "Challenges: §f" + doneChallenges + "/" + challenges);
        }
        if (server) {
            lore.add("§7Types: " + AdvancementFrame.TASK.color() + tasks + " Tasks §8| "
                    + AdvancementFrame.GOAL.color() + goals + " Goals §8| "
                    + AdvancementFrame.CHALLENGE.color() + challenges + " Challenges");
        }
        lore.add("");
        lore.add("§eClick to open");
        return decorate(category.icon(), (glint ? "§a" : "§b") + category.title(), lore, glint);
    }

    public ItemStack allAdvancementsItem(PlayerAdvancements target, AdvancementSnapshot snapshot, boolean server) {
        List<AdvancementInfo> all = catalog.advancements();
        List<String> lore = new ArrayList<>();
        if (server && snapshot != null) {
            int unlocked = 0;
            for (AdvancementInfo info : all) if (snapshot.completedCount(info.key()) > 0) unlocked++;
            lore.add("§7Unlocked on server: " + ProgressBar.serverBar(unlocked, all.size()));
            lore.add("§7Total advancements: §f" + ValueFormatter.number(all.size()));
        } else {
            int done = target == null ? 0 : target.completedCount(all);
            lore.add("§7Progress: " + ProgressBar.bar(done, all.size()));
            lore.add("§7Browse every advancement across all categories.");
        }
        lore.add("");
        lore.add("§eClick to open");
        return decorate(new ItemStack(Material.NETHER_STAR), "§6All Advancements", lore, false);
    }

    public ItemStack missingAdvancementsItem(PlayerAdvancements target) {
        List<AdvancementInfo> all = catalog.advancements();
        int done = target == null ? 0 : target.completedCount(all);
        int missing = Math.max(0, all.size() - done);
        List<String> lore = new ArrayList<>(List.of(
                "§7Remaining: §f" + ValueFormatter.number(missing) + " §7of §f" + ValueFormatter.number(all.size()),
                "§7Sorted by highest progress first.",
                "",
                missing == 0 ? "§aAll advancements completed!" : "§eClick to view what you still need"
        ));
        return decorate(new ItemStack(Material.SPYGLASS), "§eMissing Advancements", lore, missing == 0);
    }

    public ItemStack leaderboardButton(AdvancementSnapshot snapshot) {
        List<String> lore = new ArrayList<>(List.of("§7Ranked by completed advancements,", "§7server firsts, challenges and goals."));
        if (snapshot != null && !snapshot.leaderboard().isEmpty()) {
            lore.add("");
            snapshot.leaderboard().stream().limit(3).forEach(entry ->
                    lore.add(rankColor(entry.rank()) + entry.rank() + ". " + entry.name() + " §7– §f"
                            + entry.completed() + "/" + entry.total() + " §6(★" + entry.serverFirsts() + ")"));
        }
        lore.add("");
        lore.add("§eClick to open");
        return decorate(new ItemStack(Material.TOTEM_OF_UNDYING), "§6Completion Leaderboard", lore, false);
    }

    public ItemStack summaryItem(Route route, PlayerAdvancements target, AdvancementSnapshot snapshot, boolean server) {
        List<AdvancementInfo> scope = route.mode() == Route.Mode.ADV_MAIN || route.mode() == Route.Mode.ADV_SERVER
                || route.advCategory() == null || Route.ALL_CATEGORY.equals(route.advCategory()) || Route.MISSING_CATEGORY.equals(route.advCategory())
                ? catalog.advancements() : catalog.advancementsIn(route.advCategory());
        int total = scope.size();
        List<String> lore = new ArrayList<>();
        if (server && snapshot != null) {
            int unlocked = 0;
            int claimed = 0;
            for (AdvancementInfo info : scope) {
                if (snapshot.completedCount(info.key()) > 0) unlocked++;
                if (snapshot.serverFirst(info.key()) != null) claimed++;
            }
            lore.add("§7Server unlocked: " + ProgressBar.serverBar(unlocked, total));
            lore.add("§7Claimed firsts: §6" + claimed + "§7/" + total);
            lore.add("§7Tracked players: §f" + ValueFormatter.number(snapshot.totalPlayers()));
        } else {
            int done = target == null ? 0 : target.completedCount(scope);
            lore.add("§7Progress: " + ProgressBar.bar(done, total));
            for (AdvancementFrame frame : AdvancementFrame.values()) {
                int fTotal = countFrame(scope, frame);
                int fDone = target == null ? 0 : target.completedCount(scope, frame);
                lore.add(frame.color() + frame.label() + "s: §f" + fDone + "/" + fTotal);
            }
        }
        return decorate(new ItemStack(Material.CHEST), "§bCompletion Summary", lore, false);
    }

    public ItemStack personalAdvancementItem(AdvancementInfo info, PlayerAdvancements target) {
        AdvancementProgressData progress = target == null ? AdvancementProgressData.EMPTY : target.progress(info.key());
        boolean done = progress.done();
        List<String> lore = new ArrayList<>();
        lore.addAll(ProgressBar.wrap(info.description(), 38, "§7"));
        lore.add("");
        if (done) {
            lore.add("§a✔ Completed");
            lore.add("§7Date: §f" + ProgressBar.dateTime(progress.completedAt()));
            if (info.multiCriteria()) {
                lore.add("§7Criteria: §f" + info.totalRequirements() + "/" + info.totalRequirements());
            }
        } else {
            int met = progress.completedRequirements(info);
            int total = info.totalRequirements();
            lore.add(met > 0 ? "§e◐ In progress" : "§c✖ Not completed");
            lore.add("§7Progress: " + ProgressBar.bar(met, total));
            List<List<String>> missing = progress.missingGroups(info);
            if (!missing.isEmpty()) {
                lore.add("§7Still needed:");
                int shown = 0;
                for (List<String> group : missing) {
                    if (shown >= 4) break;
                    lore.add("  §c- " + formatGroup(group));
                    shown++;
                }
                if (missing.size() > shown) {
                    lore.add("  §8+ " + (missing.size() - shown) + " more");
                }
            }
        }
        appendMetadata(info, lore, false);
        lore.add("");
        lore.add("§eClick for full checklist & comparison");
        lore.add("§8" + info.key());
        String prefix = done ? "§a" : info.frame().color();
        return decorate(info.icon(), prefix + info.title(), lore, done);
    }

    public ItemStack serverAdvancementItem(AdvancementInfo info, AdvancementSnapshot snapshot, UUID viewerId) {
        AdvancementSnapshot.PlayerComparison own = snapshot == null ? null : snapshot.position(info.key(), viewerId);
        AdvancementSnapshot.PlayerComparison first = snapshot == null ? null : snapshot.serverFirst(info.key());
        int completed = snapshot == null ? 0 : snapshot.completedCount(info.key());
        int totalPlayers = snapshot == null ? 0 : snapshot.totalPlayers();
        boolean viewerDone = own != null && own.done();
        List<String> lore = new ArrayList<>();
        lore.addAll(ProgressBar.wrap(info.description(), 38, "§7"));
        lore.add("");
        lore.add("§7Completed: " + ProgressBar.serverBar(completed, Math.max(1, totalPlayers)));
        if (first != null) {
            lore.add("§6★ Server First: §f" + first.name() + " §7(" + ProgressBar.shortDate(first.completedAt()) + ")");
        } else {
            lore.add("§6★ Server First: §7Unclaimed");
        }
        if (snapshot != null) {
            List<AdvancementSnapshot.PlayerComparison> top = snapshot.comparison(info.key()).stream().limit(3).toList();
            if (!top.isEmpty()) {
                lore.add("");
                for (AdvancementSnapshot.PlayerComparison row : top) {
                    lore.add(formatComparisonLine(row));
                }
            }
            if (own != null && top.stream().noneMatch(row -> row.uuid().equals(viewerId))) {
                lore.add("");
                lore.add("§eYou: " + formatComparisonLine(own));
            }
        }
        appendMetadata(info, lore, false);
        lore.add("");
        lore.add("§eClick for all players comparison");
        lore.add("§8" + info.key());
        return decorate(info.icon(), (viewerDone ? "§a" : "§6") + info.title(), lore, viewerDone);
    }

    public ItemStack detailHeaderCard(AdvancementInfo info, PlayerAdvancements target, AdvancementSnapshot snapshot) {
        AdvancementProgressData progress = target == null ? AdvancementProgressData.EMPTY : target.progress(info.key());
        List<String> lore = new ArrayList<>();
        lore.addAll(ProgressBar.wrap(info.description(), 38, "§7"));
        lore.add("");
        if (progress.done()) {
            lore.add("§a✔ Completed");
            lore.add("§7Date: §f" + ProgressBar.dateTime(progress.completedAt()));
        } else {
            lore.add("§7Progress: " + ProgressBar.bar(progress.completedRequirements(info), info.totalRequirements()));
            lore.add("§7Missing: §c" + progress.missingCriteriaCount(info));
        }
        if (snapshot != null) {
            AdvancementSnapshot.PlayerComparison first = snapshot.serverFirst(info.key());
            if (first != null) {
                lore.add("§6★ Server First: §f" + first.name() + " §7(" + ProgressBar.shortDate(first.completedAt()) + ")");
            } else {
                lore.add("§6★ Server First: §7Unclaimed");
            }
            lore.add("§7Server completed: §f" + snapshot.completedCount(info.key()) + "/" + snapshot.totalPlayers());
        }
        appendMetadata(info, lore, true);
        lore.add("§8" + info.key());
        return decorate(info.icon(), info.frame().color() + info.title(), lore, progress.done());
    }

    public ItemStack criterionItem(CriterionRow row) {
        String label = row.alternatives().size() > 1 ? formatGroup(row.alternatives()) : catalog.criterionLabel(row.id());
        Material icon = catalog.criterionIcon(row.id(), row.awarded());
        List<String> lore = new ArrayList<>();
        if (row.awarded()) {
            lore.add("§a✔ Completed");
            lore.add("§7Awarded: §f" + ProgressBar.dateTime(row.awardedAt()));
            if (row.alternatives().size() > 1) {
                lore.add("§7Satisfied by: §f" + catalog.criterionLabel(row.id()));
            }
        } else {
            lore.add("§c✖ Still missing");
            if (row.alternatives().size() > 1) {
                lore.add("§7Complete any one of:");
                row.alternatives().stream().limit(6).forEach(alt -> lore.add("  §7- " + catalog.criterionLabel(alt)));
                if (row.alternatives().size() > 6) lore.add("  §8+ " + (row.alternatives().size() - 6) + " more");
            }
        }
        lore.add("§8" + row.id());
        return decorate(new ItemStack(icon), (row.awarded() ? "§a✔ " : "§c✖ ") + label, lore, row.awarded());
    }

    public List<String> comparisonLore(AdvancementSnapshot.PlayerComparison row, AdvancementInfo info) {
        List<String> lore = new ArrayList<>();
        if (row.done()) {
            lore.add(rankColor(row.rank()) + "#" + row.rank() + (row.rank() == 1 ? " §6★ Server First!" : " §a✔ Completed"));
            lore.add("§7Date: §f" + ProgressBar.dateTime(row.completedAt()));
            lore.add("§7Progress: " + ProgressBar.bar(row.totalRequirements(), row.totalRequirements()));
        } else {
            lore.add(row.completedRequirements() > 0 ? "§e◐ In progress" : "§c✖ Not completed");
            lore.add("§7Progress: " + ProgressBar.bar(row.completedRequirements(), row.totalRequirements()));
            lore.add("§7Remaining: §c" + Math.max(0, row.totalRequirements() - row.completedRequirements()));
        }
        lore.add("§eClick to view player's checklist");
        lore.add("§8" + row.uuid());
        if (info != null) lore.add("§8" + info.key());
        return lore;
    }

    public String comparisonTitle(AdvancementSnapshot.PlayerComparison row) {
        if (row.done()) return rankColor(row.rank()) + "#" + row.rank() + " " + row.name();
        return "§7– " + row.name();
    }

    public List<String> leaderboardLore(AdvancementSnapshot.LeaderboardEntry entry) {
        return List.of(
                "§7Progress: " + ProgressBar.bar(entry.completed(), entry.total()),
                "§6Server Firsts: §f" + ValueFormatter.number(entry.serverFirsts()),
                AdvancementFrame.TASK.color() + "Tasks: §f" + entry.tasks()
                        + " §8| " + AdvancementFrame.GOAL.color() + "Goals: §f" + entry.goals()
                        + " §8| " + AdvancementFrame.CHALLENGE.color() + "Challenges: §f" + entry.challenges(),
                "§eClick to view player's advancements",
                "§8" + entry.uuid()
        );
    }

    private void appendMetadata(AdvancementInfo info, List<String> lore, boolean full) {
        lore.add("");
        lore.add("§7Type: " + info.frame().color() + info.frame().label() + (info.hidden() ? " §8(Hidden)" : ""));
        AdvancementCategory category = catalog.category(info.categoryKey());
        if (category != null) lore.add("§7Category: §f" + category.title());
        if (info.parentKey() != null) {
            AdvancementInfo parent = catalog.info(info.parentKey());
            lore.add("§7Parent: §f" + (parent != null ? parent.title() : AdvancementCatalog.humanize(info.parentKey())));
        }
        if (full) {
            lore.add("§7Toast: §f" + (info.showToast() ? "Yes" : "No") + " §8| §7Chat announce: §f" + (info.announceToChat() ? "Yes" : "No"));
            lore.add("§7Criteria count: §f" + info.totalRequirements() + (info.criteria().size() != info.totalRequirements() ? " §7(" + info.criteria().size() + " triggers)" : ""));
        }
        if (info.hasRewards()) {
            List<String> rewards = new ArrayList<>();
            if (info.rewardExperience() > 0) rewards.add("+" + ValueFormatter.number(info.rewardExperience()) + " XP");
            if (!info.rewardRecipes().isEmpty()) rewards.add(info.rewardRecipes().size() + " recipe(s)");
            if (!info.rewardLoot().isEmpty()) rewards.add(info.rewardLoot().size() + " loot table(s)");
            lore.add("§7Rewards: §b" + String.join(", ", rewards));
            if (full && !info.rewardRecipes().isEmpty()) {
                info.rewardRecipes().stream().limit(4).forEach(r -> lore.add("  §8- " + catalog.rewardLabel(r)));
            }
        }
    }

    private String formatGroup(List<String> group) {
        if (group.size() == 1) return catalog.criterionLabel(group.get(0));
        return "Any of: " + String.join(" / ", group.stream().limit(2).map(catalog::criterionLabel).toList())
                + (group.size() > 2 ? " (+" + (group.size() - 2) + ")" : "");
    }

    private String formatComparisonLine(AdvancementSnapshot.PlayerComparison row) {
        if (row.done()) {
            return rankColor(row.rank()) + row.rank() + ". " + row.name() + " §7– " + ProgressBar.shortDate(row.completedAt())
                    + (row.rank() == 1 ? " §6★" : "");
        }
        int pct = (int) Math.round(row.progressRatio() * 100.0);
        return "§7– " + row.name() + " – " + pct + "% (" + row.completedRequirements() + "/" + row.totalRequirements() + ")";
    }

    public static String rankColor(int rank) {
        return rank == 1 ? "§6" : rank == 2 ? "§f" : rank == 3 ? "§c" : "§7";
    }

    private static int countFrame(List<AdvancementInfo> list, AdvancementFrame frame) {
        int count = 0;
        for (AdvancementInfo info : list) if (info.frame() == frame) count++;
        return count;
    }

    private static int compareInstantDesc(Instant a, Instant b) {
        if (a == null && b == null) return 0;
        if (a == null) return 1;
        if (b == null) return -1;
        return b.compareTo(a);
    }

    public static ItemStack decorate(ItemStack item, String name, List<String> lore, boolean glint) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            if (name != null) meta.setDisplayName(name);
            meta.setLore(lore);
            ItemGlint.apply(meta, glint);
            item.setItemMeta(meta);
        }
        return item;
    }
}
