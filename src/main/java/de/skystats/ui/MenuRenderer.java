package de.skystats.ui;

import de.skystats.data.AdvancementCatalog;
import de.skystats.model.*;
import de.skystats.platform.TaskBridge;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Single unified 54-slot inventory renderer for both /stats and /advancements menus. */
public final class MenuRenderer {
    public interface Actions {
        void navigate(Player viewer, Route route, StatsHolder.Context context);
        void rerender(Player viewer, Route route, StatsHolder.Context context, List<?> rows);
        void toggleScope(Player viewer, StatsHolder holder);
        void toggleDomain(Player viewer, StatsHolder holder);
        void refresh(Player viewer, StatsHolder holder);
        void openStatsPlayer(Player viewer, StatsHolder origin, UUID uuid);
        void openAdvPlayer(Player viewer, StatsHolder origin, UUID uuid, Route destination);
        void openMedalProfile(Player viewer, StatsHolder origin, UUID uuid);
        void goBack(Player viewer, StatsHolder holder);
        boolean current(Player viewer, StatsHolder holder);
    }

    private record FooterAction(ItemStack item, Runnable action) {}
    private record ContentFooter(ItemStack infoCard, FooterAction primary, FooterAction secondary,
                                 boolean showDomainOnPrimary) {
        static ContentFooter of(ItemStack infoCard) {
            return new ContentFooter(infoCard, null, null, false);
        }
        static ContentFooter hub(ItemStack infoCard) {
            return new ContentFooter(infoCard, null, null, true);
        }
        static ContentFooter withActions(ItemStack infoCard, FooterAction primary, FooterAction secondary) {
            return new ContentFooter(infoCard, primary, secondary, false);
        }
    }

    private static final StatKey PLAY_TIME = new StatKey("minecraft:custom", "minecraft:play_time");
    private static final DateTimeFormatter SNAPSHOT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final TaskBridge tasks;
    private final Labels labels;
    private final HeadFactory heads;
    private final AdvancementCatalog advCatalog;
    private final AdvancementMenuRenderer advRenderer;
    private final boolean advancementsAvailable;
    private final Actions actions;

    public MenuRenderer(TaskBridge tasks, Labels labels, HeadFactory heads,
                        AdvancementCatalog advCatalog, AdvancementMenuRenderer advRenderer,
                        boolean advancementsAvailable, Actions actions) {
        this.tasks = tasks;
        this.labels = labels;
        this.heads = heads;
        this.advCatalog = advCatalog;
        this.advRenderer = advRenderer;
        this.advancementsAvailable = advancementsAvailable;
        this.actions = actions;
    }

    public StatsHolder renderLoading(Player viewer, Route route, StatsHolder.Context context) {
        String title = "Loading: " + heading(route);
        StatsHolder holder = createHolder(viewer, route, context, List.of(), title);
        holder.getInventory().setItem(MenuLayout.CENTER, item(Material.CLOCK,
                route.advancementView() ? "§eLoading advancements ..." : "§eLoading statistics ...",
                List.of("§7Reading Vanilla data.")));
        holder.getInventory().setItem(MenuLayout.SLOT_PAGE, item(Material.PAPER, "§ePlease wait", List.of("§7Loading data ...")));
        backButton(viewer, holder);
        return holder;
    }

    public void renderFailure(StatsHolder loading, String message) {
        loading.getInventory().setItem(MenuLayout.CENTER, item(Material.BARRIER,
                loading.route().advancementView() ? "§cUnable to display advancements" : "§cUnable to display statistics",
                List.of("§7" + message)));
        loading.getInventory().setItem(MenuLayout.SLOT_PAGE, item(Material.PAPER, "§cLoading failed",
                List.of("§7Close this menu and try again.")));
    }

    public StatsHolder render(Player viewer, Route route, StatsHolder.Context context, List<?> rows) {
        Page page = Page.of(rows.size(), route.page());
        route = route.page(page.index());
        Route here = route;
        ViewScope scope = resolveScope(viewer, route, context);
        String heading = heading(route);
        String title = formatTitle(heading, scope, route, context);
        StatsHolder holder = createHolder(viewer, route, context, rows, title);

        ContentFooter footer = switch (route.mode()) {
            case MAIN, SERVER -> renderStatsHub(viewer, holder, here, context, scope);
            case STATISTIC -> renderStatsDetail(viewer, holder, here, context);
            case PERSONAL_CATEGORY, SERVER_CATEGORY, CATEGORY_RANKING, RANKING, MEDALS, PROFILE ->
                    renderStatsRows(viewer, holder, here, context, rows, page);
            case ADV_MAIN, ADV_SERVER -> renderAdvHub(viewer, holder, here, context, rows, page);
            case ADV_PERSONAL_CATEGORY -> renderAdvPersonalCategory(viewer, holder, here, context, rows, page);
            case ADV_SERVER_CATEGORY -> renderAdvServerCategory(viewer, holder, here, context, rows, page);
            case ADV_DETAIL -> renderAdvDetail(viewer, holder, here, context, rows, page);
            case ADV_COMPARISON -> renderAdvComparison(viewer, holder, here, context, rows, page);
            case ADV_LEADERBOARD -> renderAdvLeaderboard(viewer, holder, here, context, rows, page);
        };

        applyUnifiedFooter(viewer, holder, here, context, scope, heading, rows, page, footer);
        return holder;
    }

    private StatsHolder createHolder(Player viewer, Route route, StatsHolder.Context context, List<?> rows, String title) {
        StatsHolder holder = new StatsHolder(viewer.getUniqueId(), route, context, rows);
        holder.attach(Bukkit.createInventory(holder, MenuLayout.INVENTORY_SIZE, title));
        for (int i = MenuLayout.FOOTER_START; i < MenuLayout.INVENTORY_SIZE; i++) {
            holder.getInventory().setItem(i, item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of()));
        }
        if (route.serverView() || context != null) {
            ViewScope scope = resolveScope(viewer, route, context);
            String borderLabel = route.advancementView() ? scope.advancementLabel() : scope.label();
            for (int row = 0; row < 5; row++) {
                for (int column : new int[] {0, 8}) {
                    holder.getInventory().setItem(row * 9 + column, item(scope.border(), "§e" + borderLabel, List.of()));
                }
            }
        }
        return holder;
    }

    private ViewScope resolveScope(Player viewer, Route route, StatsHolder.Context context) {
        if (route.serverView()) return ViewScope.SERVER;
        UUID targetUuid = context != null && context.targetUuid() != null ? context.targetUuid() : viewer.getUniqueId();
        return ViewScope.of(route, viewer.getUniqueId(), targetUuid);
    }

    private String formatTitle(String heading, ViewScope scope, Route route, StatsHolder.Context context) {
        if (scope == ViewScope.SERVER) return heading + " | Server";
        String viewedName = viewedName(route, context);
        return heading + " | " + (scope == ViewScope.PERSONAL ? "You: " : "Player: ") + viewedName;
    }

    private String viewedName(Route route, StatsHolder.Context context) {
        if (context == null) return "Unknown";
        if (route.advancementView()) {
            if (route.subject() != null && context.advSnapshot() != null && context.advSnapshot().players().containsKey(route.subject())) {
                return context.advSnapshot().players().get(route.subject()).name();
            }
            return context.advTarget() != null ? context.advTarget().name() : context.targetName();
        }
        if (route.subject() != null && context.snapshot() != null && context.snapshot().players().containsKey(route.subject())) {
            return context.snapshot().players().get(route.subject()).name();
        }
        return context.target() != null ? context.target().name() : context.targetName();
    }

    public String heading(Route route) {
        if (!route.advancementView() || advCatalog == null) return route.title();
        return switch (route.mode()) {
            case ADV_PERSONAL_CATEGORY -> {
                if (Route.MISSING_CATEGORY.equals(route.advCategory())) yield "Missing advancements";
                if (Route.ALL_CATEGORY.equals(route.advCategory())) yield "All advancements";
                AdvancementCategory cat = advCatalog.category(route.advCategory());
                yield cat != null ? cat.title() : route.title();
            }
            case ADV_SERVER_CATEGORY -> {
                if (Route.ALL_CATEGORY.equals(route.advCategory())) yield "All (Server)";
                AdvancementCategory cat = advCatalog.category(route.advCategory());
                yield cat != null ? "Server: " + cat.title() : route.title();
            }
            case ADV_DETAIL -> {
                AdvancementInfo info = advCatalog.info(route.advKey());
                yield info != null ? info.title() : route.title();
            }
            case ADV_COMPARISON -> {
                AdvancementInfo info = advCatalog.info(route.advKey());
                yield info != null ? "Compare: " + info.title() : route.title();
            }
            default -> route.title();
        };
    }

    private void applyUnifiedFooter(Player viewer, StatsHolder holder, Route here, StatsHolder.Context context,
                                    ViewScope scope, String heading, List<?> rows, Page page, ContentFooter footer) {
        // 45: Back / Close
        backButton(viewer, holder);

        // 46: Context / Summary Info Card
        if (footer.infoCard() != null) {
            holder.getInventory().setItem(MenuLayout.SLOT_INFO, footer.infoCard());
        }

        // 47: Universal Scope Switch (Personal/Player <-> Server)
        button(holder, MenuLayout.SLOT_SCOPE, scopeSwitchItem(viewer, here, context),
                () -> actions.toggleScope(viewer, holder));

        // 48: Previous Page
        if (page.hasPrevious()) {
            button(holder, MenuLayout.SLOT_PREV, decorate(heads.arrow(false), "§ePrevious page", List.of()),
                    () -> actions.rerender(viewer, here.page(page.index() - 1), context, rows));
        }

        // 49: Page Indicator & Status
        int entries = here.mode() == Route.Mode.STATISTIC ? 1 : rows.size();
        holder.getInventory().setItem(MenuLayout.SLOT_PAGE,
                statusItem(here, context, scope, heading, entries, page));

        // 50: Next Page
        if (page.hasNext()) {
            button(holder, MenuLayout.SLOT_NEXT, decorate(heads.arrow(true), "§eNext page", List.of()),
                    () -> actions.rerender(viewer, here.page(page.index() + 1), context, rows));
        }

        // 51: Primary Contextual Action (or Domain Switch on hubs)
        if (footer.showDomainOnPrimary()) {
            placeDomainSwitch(viewer, holder, here);
        } else if (footer.primary() != null) {
            if (footer.primary().action() != null) {
                button(holder, MenuLayout.SLOT_PRIMARY_ACTION, footer.primary().item(), footer.primary().action());
            } else {
                holder.getInventory().setItem(MenuLayout.SLOT_PRIMARY_ACTION, footer.primary().item());
            }
        }

        // 52: Secondary Contextual Action
        if (footer.secondary() != null) {
            if (footer.secondary().action() != null) {
                button(holder, MenuLayout.SLOT_SECONDARY_ACTION, footer.secondary().item(), footer.secondary().action());
            } else {
                holder.getInventory().setItem(MenuLayout.SLOT_SECONDARY_ACTION, footer.secondary().item());
            }
        }

        // 53: Refresh
        button(holder, MenuLayout.SLOT_REFRESH, item(Material.SUNFLOWER, "§aRefresh",
                List.of(here.advancementView() ? "§7Reload Vanilla advancements" : "§7Reload Vanilla data",
                        "§7Server views use the configured cache and cooldown.")),
                () -> actions.refresh(viewer, holder));
    }

    private void backButton(Player viewer, StatsHolder holder) {
        Route route = holder.route();
        StatsHolder.Context context = holder.context();
        boolean back = route.parent() != null || context != null && context.returnTo() != null;
        button(holder, MenuLayout.SLOT_BACK,
                decorate(back ? heads.arrow(false) : heads.closeButton(), back ? "§eBack" : "§c✕ Close", List.of()),
                () -> actions.goBack(viewer, holder));
    }

    private ItemStack scopeSwitchItem(Player viewer, Route route, StatsHolder.Context context) {
        if (route.serverView()) {
            UUID targetUuid = context != null ? context.targetUuid() : null;
            boolean other = targetUuid != null && !targetUuid.equals(viewer.getUniqueId());
            if (other) {
                return item(Material.DIAMOND, "§bPlayer view", List.of(
                        "§7Switch back to player view.",
                        "§eClick to switch"));
            }
            return item(Material.EMERALD, "§aYour view", List.of(
                    "§7Switch back to your personal view.",
                    "§eClick to switch"));
        }
        return item(Material.GOLD_INGOT, "§6Server view", List.of(
                "§7Compare with all known players.",
                "§eClick to switch"));
    }

    private void placeDomainSwitch(Player viewer, StatsHolder holder, Route here) {
        if (here.advancementView()) {
            boolean server = here.serverView();
            button(holder, MenuLayout.SLOT_PRIMARY_ACTION, item(Material.BOOK,
                    server ? "§bServer statistics" : "§bStatistics",
                    List.of(server ? "§7View server leaderboards and medals" : "§7View Vanilla statistics",
                            "§eClick to open")),
                    () -> actions.toggleDomain(viewer, holder));
        } else if (advancementsAvailable) {
            boolean server = here.serverView();
            button(holder, MenuLayout.SLOT_PRIMARY_ACTION, item(Material.KNOWLEDGE_BOOK,
                    server ? "§bServer advancements" : "§bAdvancements",
                    List.of(server ? "§7View server-wide advancements" : "§7View advancements and progress",
                            "§eClick to open")),
                    () -> actions.toggleDomain(viewer, holder));
        }
    }

    private ItemStack statusItem(Route route, StatsHolder.Context context, ViewScope scope,
                                 String heading, int entries, Page page) {
        String scopeLabel = route.advancementView() ? scope.advancementLabel() : scope.label();
        List<String> status = new ArrayList<>(List.of(
                "§7" + scopeLabel,
                "§7" + heading,
                "§7Entries: " + ValueFormatter.number(entries)
        ));
        if (route.advancementView()) {
            AdvancementSnapshot snapshot = context.advSnapshot();
            if (scope == ViewScope.SERVER && snapshot != null) {
                status.add("§7Server snapshot: " + SNAPSHOT_TIME.format(snapshot.createdAt()));
                snapshot.warnings().stream().limit(5).forEach(warning -> status.add("§e" + warning));
            } else if (scope != ViewScope.SERVER) {
                status.add("§7Personal progress read when opened or refreshed.");
            }
            if (route.advKey() != null) status.add("§8" + route.advKey());
        } else {
            Snapshot snapshot = context.snapshot();
            boolean showSnapshot = scope == ViewScope.SERVER || route.mode() == Route.Mode.PROFILE
                    || (hasComparison(route) && snapshot != null);
            if (showSnapshot && snapshot != null) {
                status.add("§7Server snapshot: " + SNAPSHOT_TIME.format(snapshot.createdAt()));
                snapshot.warnings().stream().limit(5).forEach(warning -> status.add("§e" + warning));
            }
            if (scope != ViewScope.SERVER && route.mode() != Route.Mode.PROFILE) {
                status.add("§7Personal values read when opened or refreshed.");
            }
            if (route.key() != null) status.add("§8" + route.key().technicalName());
        }
        return item(Material.PAPER, "§bPage " + (page.index() + 1) + " / " + page.count(), status);
    }

    // ---- Statistics views ----

    private ContentFooter renderStatsHub(Player viewer, StatsHolder holder, Route here,
                                         StatsHolder.Context context, ViewScope scope) {
        boolean server = here.mode() == Route.Mode.SERVER;
        fillHubBackground(holder, MenuLayout.STATS_ACCENT_SLOTS);
        for (Category category : Category.values()) {
            Route child = here.child(server ? Route.Mode.SERVER_CATEGORY : Route.Mode.PERSONAL_CATEGORY, category, null, null);
            List<String> description = new ArrayList<>(List.of("§7" + scope.label()));
            if (category == Category.PLACED) description.add("§7Block placements and planting.");
            if (category == Category.USED) description.add("§7Tools, food, buckets and other item uses.");
            if (server) {
                description.add("§7Including offline players");
                if (context.snapshot() != null) {
                    List<Snapshot.RankedPlayer> leaders = context.snapshot().categoryRanking(category);
                    if (!leaders.isEmpty()) {
                        Snapshot.RankedPlayer first = leaders.get(0);
                        long tied = leaders.stream().filter(p -> p.rank() == 1).count();
                        String suffix = tied > 1 ? " (+" + (tied - 1) + " tied)" : "";
                        description.add("§6#1 " + first.name() + suffix + " – " + ValueFormatter.format(category.rankingUnit(), first.value()));
                    }
                }
                description.add("§eClick to browse stats & player ranking");
            } else {
                description.add("§eClick to open");
            }
            button(holder, MenuLayout.slot(category), item(Material.valueOf(category.icon()), "§b" + category.title(), description),
                    () -> actions.navigate(viewer, child, context));
        }
        if (server) {
            button(holder, MenuLayout.CENTER, item(Material.GOLD_BLOCK, "§6Medal ranking",
                    List.of("§7Total medals, then gold / silver / bronze",
                            "§7Ties: 1, 1, 3; zero values earn no medals",
                            "§eClick to open")),
                    () -> actions.navigate(viewer, here.child(Route.Mode.MEDALS, null, null, null), context));
            return ContentFooter.hub(statsServerSummary(context.snapshot()));
        }
        button(holder, MenuLayout.CENTER, item(Material.GOLD_NUGGET, "§6Medal profile",
                List.of("§7Gold, silver and bronze awards",
                        "§eClick to open")),
                () -> actions.navigate(viewer, here.child(Route.Mode.PROFILE, null, null, context.target().uuid()), context));
        return ContentFooter.hub(statsPersonalSummary(context.target(), scope));
    }

    private ContentFooter renderStatsDetail(Player viewer, StatsHolder holder, Route here, StatsHolder.Context context) {
        StatKey key = here.key();
        List<String> detail = new ArrayList<>(List.of(
                "§7Personal value: §f" + ValueFormatter.format(key, context.target().value(key)),
                "§8" + key.technicalName(),
                "§eClick for full leaderboard"));
        deathExplanation(key, detail);
        button(holder, MenuLayout.CENTER,
                decorate(new ItemStack(labels.icon(key)), labels.usesItemName(key) ? null : "§b" + labels.name(key), detail),
                () -> actions.navigate(viewer, here.replace(Route.Mode.RANKING, here.category(), key, null, null, null), context));
        return ContentFooter.of(comparisonCard(holder));
    }

    private ContentFooter renderStatsRows(Player viewer, StatsHolder holder, Route here,
                                          StatsHolder.Context context, List<?> rows, Page page) {
        for (int i = page.from(); i < page.to(); i++) {
            renderStatsRow(viewer, holder, MenuLayout.contentSlot(i - page.from()), rows.get(i));
        }
        if (rows.isEmpty()) {
            holder.getInventory().setItem(MenuLayout.CENTER,
                    item(Material.PAPER, "§eNo statistics available yet", List.of("§7No matching positive Vanilla values.")));
        }
        if (here.mode() == Route.Mode.PROFILE) {
            return ContentFooter.withActions(medalProfileSummary(rows), medalSwitchAction(viewer, holder), null);
        }
        if (here.mode() == Route.Mode.MEDALS) {
            return ContentFooter.of(medalRankingSummary(rows));
        }
        if (here.mode() == Route.Mode.PERSONAL_CATEGORY || here.mode() == Route.Mode.SERVER_CATEGORY) {
            return ContentFooter.withActions(comparisonCard(holder), categoryRankingAction(viewer, holder), null);
        }
        if (here.mode() == Route.Mode.CATEGORY_RANKING) {
            return ContentFooter.withActions(comparisonCard(holder), categoryStatsAction(viewer, holder), null);
        }
        return ContentFooter.of(comparisonCard(holder));
    }

    private void renderStatsRow(Player viewer, StatsHolder holder, int slot, Object row) {
        StatsHolder.Context context = holder.context();
        Route route = holder.route();
        if (row instanceof StatKey key) {
            List<String> lore = new ArrayList<>();
            boolean server = route.mode() == Route.Mode.SERVER_CATEGORY;
            lore.add("§7" + (server ? "Server total - " : "") + route.category().valueLabel() + ": §f"
                    + ValueFormatter.format(key, server ? context.snapshot().total(key) : context.target().value(key)));
            if (server) {
                lore.add("§7Players: all known UUIDs");
                lore.add("");
                List<Snapshot.RankedPlayer> leaders = context.snapshot().ranking(key).stream().limit(3).toList();
                leaders.forEach(player -> lore.add(placement(player, key)));
                Snapshot.RankedPlayer own = context.snapshot().position(key, viewer.getUniqueId());
                if (leaders.stream().noneMatch(player -> player.uuid().equals(viewer.getUniqueId()))) {
                    lore.add("");
                    lore.add(own == null ? "§e–. " + viewer.getName() + " – " + ValueFormatter.format(key, 0)
                            : "§eYour rank: " + placement(own, key));
                }
                lore.add("");
                lore.add("§eClick for full leaderboard");
                holder.action(slot, () -> actions.navigate(viewer, route.child(Route.Mode.RANKING, route.category(), key, null), context));
            } else {
                lore.add("§eClick for server share and hourly rate");
                holder.action(slot, () -> actions.navigate(viewer, route.child(Route.Mode.STATISTIC, route.category(), key, null), context));
            }
            deathExplanation(key, lore);
            lore.add("§8" + key.technicalName());
            ItemStack icon = new ItemStack(labels.icon(key));
            boolean defaultName = labels.usesItemName(key);
            holder.getInventory().setItem(slot, decorate(icon, defaultName ? null : "§b" + labels.name(key), lore));
        } else if (row instanceof Snapshot.RankedPlayer player) {
            if (route.mode() == Route.Mode.CATEGORY_RANKING) {
                Category category = route.category();
                StatKey unit = category.rankingUnit();
                long serverTotal = context.snapshot().categoryTotal(category);
                PlayerStats playerStats = context.snapshot().players().get(player.uuid());
                long playerTicks = playerStats == null ? 0L : playerStats.value(PLAY_TIME);
                List<String> lore = new ArrayList<>();
                lore.add("§7" + category.rankingLabel() + ": §f" + ValueFormatter.format(unit, player.value()));
                lore.add("§7Share of server: §f" + ValueFormatter.share(player.value(), serverTotal));
                if (category != Category.PLAY_TIME) {
                    lore.add("§7Rate: §f" + ValueFormatter.hourly(unit, player.value(), playerTicks));
                }
                lore.add("§eClick for player statistics");
                lore.add("§8" + player.uuid());
                playerHead(viewer, holder, slot, player.uuid(), player.name(),
                        medalColor(player.rank()) + "#" + player.rank() + " " + player.name(), lore);
                holder.action(slot, () -> actions.openStatsPlayer(viewer, holder, player.uuid()));
            } else {
                playerHead(viewer, holder, slot, player.uuid(), player.name(),
                        medalColor(player.rank()) + "#" + player.rank() + " " + player.name(),
                        List.of("§7Value: §f" + ValueFormatter.format(route.key(), player.value()),
                                "§7" + medalName(player.rank()),
                                "§eClick for player statistics",
                                "§8" + player.uuid(),
                                "§8" + route.key().technicalName()));
                holder.action(slot, () -> actions.openStatsPlayer(viewer, holder, player.uuid()));
            }
        } else if (row instanceof Snapshot.Medals medals) {
            playerHead(viewer, holder, slot, medals.uuid(), medals.name(),
                    "§b#" + medals.rank() + " " + medals.name(),
                    List.of("§fTotal: " + ValueFormatter.number(medals.total()),
                            "§6Gold: " + medals.gold(),
                            "§7Silver: " + medals.silver(),
                            "§cBronze: " + medals.bronze(),
                            "§eClick for individual medals",
                            "§8" + medals.uuid()));
            holder.action(slot, () -> actions.openMedalProfile(viewer, holder, medals.uuid()));
        } else if (row instanceof MedalAward award) {
            button(holder, slot, decorate(new ItemStack(labels.icon(award.key())),
                    labels.usesItemName(award.key()) ? null : "§b" + labels.name(award.key()),
                    List.of(medalColor(award.placement().rank()) + medalName(award.placement().rank()),
                            "§7Value: " + ValueFormatter.format(award.key(), award.placement().value()),
                            "§8" + award.key().technicalName(),
                            "§eClick for full leaderboard")),
                    () -> actions.navigate(viewer, route.child(Route.Mode.RANKING, null, award.key(), null), context));
        }
    }

    private ItemStack statsPersonalSummary(PlayerStats target, ViewScope scope) {
        long positive = target.values().values().stream().filter(v -> v != null && v > 0).count();
        long playTicks = target.value(PLAY_TIME);
        return item(Material.CHEST, "§bStatistics summary", List.of(
                "§7" + scope.label(),
                "§7Recorded stats: §f" + ValueFormatter.number(positive),
                "§7Play time: §f" + ValueFormatter.time(playTicks)));
    }

    private ItemStack statsServerSummary(Snapshot snapshot) {
        if (snapshot == null) {
            return item(Material.CHEST, "§bServer summary", List.of("§7Server snapshot unavailable."));
        }
        return item(Material.CHEST, "§bServer summary", List.of(
                "§7Tracked players: §f" + ValueFormatter.number(snapshot.players().size()),
                "§7Tracked statistics: §f" + ValueFormatter.number(snapshot.keys().size()),
                "§7Players with medals: §f" + ValueFormatter.number(snapshot.medals().size())));
    }

    private ItemStack medalRankingSummary(List<?> rows) {
        return item(Material.CHEST, "§bMedal ranking summary", List.of(
                "§7Players with medals: §f" + ValueFormatter.number(rows.size()),
                "§7Sorted by total, then gold / silver / bronze.",
                "§7Ties share ranks (1, 1, 3)."));
    }

    private ItemStack medalProfileSummary(List<?> rows) {
        int gold = 0, silver = 0, bronze = 0;
        for (Object row : rows) {
            if (row instanceof MedalAward award) {
                switch (award.placement().rank()) {
                    case 1 -> gold++;
                    case 2 -> silver++;
                    case 3 -> bronze++;
                    default -> {}
                }
            }
        }
        return item(Material.CHEST, "§bMedal summary", List.of(
                "§fTotal: " + ValueFormatter.number(gold + silver + bronze),
                "§6Gold: " + gold,
                "§7Silver: " + silver,
                "§cBronze: " + bronze));
    }

    public ItemStack comparisonCard(StatsHolder holder) {
        StatComparison comparison = holder.context().comparison();
        if (comparison == null) {
            return item(Material.CHEST, "§bTotals & play-time rates", List.of(
                    "§7Loading server comparison ...",
                    "§7Your statistics are already available."));
        }
        boolean server = holder.route().serverView();
        List<String> lore = new ArrayList<>();
        if (comparison.unit() == null) {
            lore.add("§7These statistics use different units.");
            lore.add("§7Open an individual statistic to compare it.");
        } else {
            if (!server) lore.add("§7Personal total: §f" + ValueFormatter.format(comparison.unit(), comparison.personal()));
            lore.add("§7Server total: §f" + ValueFormatter.format(comparison.unit(), comparison.server()));
            if (!server) lore.add("§7Share of server: §f" + ValueFormatter.share(comparison.personal(), comparison.server()));
            if (holder.route().category() == Category.PLAY_TIME && holder.route().key() == null) {
                lore.add("§7Time played; overlapping timers are not added.");
            }
            if (holder.route().mode() == Route.Mode.CATEGORY_RANKING && holder.route().category() == Category.COMBAT) {
                lore.add("§7Ranked by Damage dealt; combat stats use different units.");
            }
            lore.add("");
            if (!server) lore.add("§7Personal rate: §f" + ValueFormatter.hourly(comparison.unit(), comparison.personal(), comparison.personalTicks()));
            lore.add("§7Server rate: §f" + ValueFormatter.hourly(comparison.unit(), comparison.server(), comparison.serverTicks()));
        }
        lore.add("");
        if (!server) lore.add("§7Personal play time: §f" + ValueFormatter.time(comparison.personalTicks()));
        lore.add("§7Combined server play time: §f" + ValueFormatter.time(comparison.serverTicks()));
        lore.add("§7Server rates use all players' combined play time.");
        return item(Material.CHEST, "§bTotals & play-time rates", lore);
    }

    public ItemStack comparisonUnavailableCard() {
        return item(Material.CHEST, "§eComparison unavailable", List.of(
                "§7Server comparison is unavailable.",
                "§7Refresh to try again; personal values remain available."));
    }

    private FooterAction categoryRankingAction(Player viewer, StatsHolder holder) {
        Category category = holder.route().category();
        StatKey unit = category.rankingUnit();
        Snapshot snapshot = holder.context().snapshot();
        List<String> lore = new ArrayList<>();
        lore.add("§7" + category.rankingDescription());
        if (category == Category.COMBAT) lore.add("§7Combat stats use different units.");
        if (category == Category.PLAY_TIME) lore.add("§7Overlapping timers are not added.");
        if (snapshot != null) {
            List<Snapshot.RankedPlayer> leaders = snapshot.categoryRanking(category).stream().limit(3).toList();
            if (!leaders.isEmpty()) {
                lore.add("");
                leaders.forEach(player -> lore.add(categoryPlacement(player, unit)));
                Snapshot.RankedPlayer own = snapshot.categoryPosition(category, viewer.getUniqueId());
                if (leaders.stream().noneMatch(player -> player.uuid().equals(viewer.getUniqueId()))) {
                    lore.add("");
                    lore.add(own == null ? "§e–. " + viewer.getName() + " – " + ValueFormatter.format(unit, 0)
                            : "§eYour rank: " + categoryPlacement(own, unit));
                }
            }
        }
        lore.add("");
        lore.add("§eClick to open player leaderboard");
        return new FooterAction(item(Material.PLAYER_HEAD, "§6Player ranking", lore),
                () -> actions.navigate(viewer, holder.route().child(Route.Mode.CATEGORY_RANKING, category, null, null), holder.context()));
    }

    private FooterAction categoryStatsAction(Player viewer, StatsHolder holder) {
        Category category = holder.route().category();
        Route parent = holder.route().parent();
        Route destination = parent != null && parent.mode() == Route.Mode.SERVER_CATEGORY && parent.category() == category
                ? parent
                : new Route(Route.Mode.SERVER_CATEGORY, category, null, null, 0, Route.server());
        return new FooterAction(
                item(Material.valueOf(category.icon()), "§bShow statistics",
                        List.of("§7View individual statistics in " + category.title() + ".", "§eClick to switch")),
                () -> actions.navigate(viewer, destination, holder.context()));
    }

    private FooterAction medalSwitchAction(Player viewer, StatsHolder holder) {
        List<String> destinations = new ArrayList<>();
        int next = 0;
        for (int step = 1; step <= 3; step++) {
            int rank = (holder.route().medalTier() + step - 1) % 3 + 1;
            if (MedalAward.firstIndex(holder.rows(), rank) >= 0) {
                next = rank;
                break;
            }
        }
        for (int rank = 1; rank <= 3; rank++) {
            int first = MedalAward.firstIndex(holder.rows(), rank);
            destinations.add(medalColor(rank) + medalName(rank) + (first < 0 ? ": none" : ": page " + (first / Page.CONTENT_SIZE + 1)));
        }
        if (next == 0) {
            return new FooterAction(item(Material.PAPER, "§7No medals to jump to", destinations), null);
        }
        int rank = next;
        int destination = MedalAward.firstIndex(holder.rows(), rank) / Page.CONTENT_SIZE;
        destinations.add("§7Click repeatedly to cycle medal types.");
        Material icon = rank == 1 ? Material.GOLD_INGOT : rank == 2 ? Material.IRON_INGOT : Material.COPPER_INGOT;
        return new FooterAction(
                item(icon, medalColor(rank) + "Jump to first " + medalName(rank), destinations),
                () -> actions.rerender(viewer, holder.route().medalPage(rank, destination), holder.context(), holder.rows()));
    }

    // ---- Advancement views ----

    private ContentFooter renderAdvHub(Player viewer, StatsHolder holder, Route here,
                                       StatsHolder.Context context, List<?> rows, Page page) {
        boolean server = here.mode() == Route.Mode.ADV_SERVER;
        AdvancementSnapshot snapshot = context.advSnapshot();
        PlayerAdvancements target = context.advTarget();
        List<AdvancementCategory> cats = advCatalog.categories();
        if (cats.size() <= MenuLayout.ADVANCEMENT_SLOTS.length) {
            fillHubBackground(holder, MenuLayout.ADV_ACCENT_SLOTS);
            for (int i = 0; i < cats.size(); i++) {
                AdvancementCategory cat = cats.get(i);
                Route child = here.advChild(server ? Route.Mode.ADV_SERVER_CATEGORY : Route.Mode.ADV_PERSONAL_CATEGORY, cat.rootKey(), null, null);
                button(holder, MenuLayout.ADVANCEMENT_SLOTS[i], advRenderer.categoryItem(cat, target, snapshot, server),
                        () -> actions.navigate(viewer, child, context));
            }
            if (server) {
                button(holder, MenuLayout.CENTER, advRenderer.leaderboardButton(snapshot),
                        () -> actions.navigate(viewer, here.advChild(Route.Mode.ADV_LEADERBOARD, null, null, null), context));
            } else {
                button(holder, MenuLayout.CENTER, advRenderer.missingAdvancementsItem(target),
                        () -> actions.navigate(viewer, here.advChild(Route.Mode.ADV_PERSONAL_CATEGORY, Route.MISSING_CATEGORY, null, null), context));
            }
            button(holder, MenuLayout.ADV_ALL_SLOT, advRenderer.allAdvancementsItem(target, snapshot, server),
                    () -> actions.navigate(viewer, here.advChild(server ? Route.Mode.ADV_SERVER_CATEGORY : Route.Mode.ADV_PERSONAL_CATEGORY, Route.ALL_CATEGORY, null, null), context));
        } else {
            for (int i = page.from(); i < page.to(); i++) {
                int slot = MenuLayout.contentSlot(i - page.from());
                Object entry = rows.get(i);
                if (entry instanceof AdvancementMenuRenderer.HubShortcut shortcut) {
                    switch (shortcut) {
                        case MISSING -> button(holder, slot, advRenderer.missingAdvancementsItem(target),
                                () -> actions.navigate(viewer, here.advChild(Route.Mode.ADV_PERSONAL_CATEGORY, Route.MISSING_CATEGORY, null, null), context));
                        case LEADERBOARD -> button(holder, slot, advRenderer.leaderboardButton(snapshot),
                                () -> actions.navigate(viewer, here.advChild(Route.Mode.ADV_LEADERBOARD, null, null, null), context));
                        case ALL -> button(holder, slot, advRenderer.allAdvancementsItem(target, snapshot, server),
                                () -> actions.navigate(viewer, here.advChild(server ? Route.Mode.ADV_SERVER_CATEGORY : Route.Mode.ADV_PERSONAL_CATEGORY, Route.ALL_CATEGORY, null, null), context));
                    }
                } else if (entry instanceof AdvancementCategory cat) {
                    Route child = here.advChild(server ? Route.Mode.ADV_SERVER_CATEGORY : Route.Mode.ADV_PERSONAL_CATEGORY, cat.rootKey(), null, null);
                    button(holder, slot, advRenderer.categoryItem(cat, target, snapshot, server),
                            () -> actions.navigate(viewer, child, context));
                }
            }
        }
        return ContentFooter.hub(advRenderer.summaryItem(here, target, snapshot, server));
    }

    private ContentFooter renderAdvPersonalCategory(Player viewer, StatsHolder holder, Route here,
                                                    StatsHolder.Context context, List<?> rows, Page page) {
        PlayerAdvancements target = context.advTarget();
        for (int i = page.from(); i < page.to(); i++) {
            AdvancementInfo info = (AdvancementInfo) rows.get(i);
            button(holder, MenuLayout.contentSlot(i - page.from()), advRenderer.personalAdvancementItem(info, target),
                    () -> actions.navigate(viewer, here.advChild(Route.Mode.ADV_DETAIL, info.categoryKey(), info.key(), context.targetUuid()), context));
        }
        if (rows.isEmpty()) {
            holder.getInventory().setItem(MenuLayout.CENTER,
                    item(Material.PAPER, "§eNo matching advancements", List.of("§7Try changing the filter.")));
        }
        boolean missingView = Route.MISSING_CATEGORY.equals(here.advCategory());
        int curFilter = missingView && here.filterMode() == 0 ? 1 : Math.floorMod(here.filterMode(), AdvancementMenuRenderer.PERSONAL_FILTERS.length);
        int curSort = missingView && here.sortMode() == 0 ? 1 : Math.floorMod(here.sortMode(), AdvancementMenuRenderer.PERSONAL_SORTS.length);
        FooterAction filter = new FooterAction(
                item(Material.HOPPER, "§bFilter: §f" + AdvancementMenuRenderer.PERSONAL_FILTERS[curFilter], List.of("§eClick to cycle filter")),
                () -> {
                    Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.PERSONAL_FILTERS.length);
                    actions.rerender(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId()));
                });
        FooterAction sort = new FooterAction(
                item(Material.COMPARATOR, "§bSort: §f" + AdvancementMenuRenderer.PERSONAL_SORTS[curSort], List.of("§eClick to cycle sort order")),
                () -> {
                    Route next = here.withSort((curSort + 1) % AdvancementMenuRenderer.PERSONAL_SORTS.length);
                    actions.rerender(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId()));
                });
        return ContentFooter.withActions(advRenderer.summaryItem(here, target, context.advSnapshot(), false), filter, sort);
    }

    private ContentFooter renderAdvServerCategory(Player viewer, StatsHolder holder, Route here,
                                                  StatsHolder.Context context, List<?> rows, Page page) {
        AdvancementSnapshot snapshot = context.advSnapshot();
        for (int i = page.from(); i < page.to(); i++) {
            AdvancementInfo info = (AdvancementInfo) rows.get(i);
            button(holder, MenuLayout.contentSlot(i - page.from()), advRenderer.serverAdvancementItem(info, snapshot, viewer.getUniqueId()),
                    () -> actions.navigate(viewer, here.advChild(Route.Mode.ADV_COMPARISON, info.categoryKey(), info.key(), null), context));
        }
        if (rows.isEmpty()) {
            holder.getInventory().setItem(MenuLayout.CENTER,
                    item(Material.PAPER, "§eNo matching advancements", List.of("§7Try changing the filter.")));
        }
        int curFilter = Math.floorMod(here.filterMode(), AdvancementMenuRenderer.SERVER_FILTERS.length);
        int curSort = Math.floorMod(here.sortMode(), AdvancementMenuRenderer.SERVER_SORTS.length);
        FooterAction filter = new FooterAction(
                item(Material.HOPPER, "§bFilter: §f" + AdvancementMenuRenderer.SERVER_FILTERS[curFilter], List.of("§eClick to cycle filter")),
                () -> {
                    Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.SERVER_FILTERS.length);
                    actions.rerender(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId()));
                });
        FooterAction sort = new FooterAction(
                item(Material.COMPARATOR, "§bSort: §f" + AdvancementMenuRenderer.SERVER_SORTS[curSort], List.of("§eClick to cycle sort order")),
                () -> {
                    Route next = here.withSort((curSort + 1) % AdvancementMenuRenderer.SERVER_SORTS.length);
                    actions.rerender(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId()));
                });
        return ContentFooter.withActions(advRenderer.summaryItem(here, context.advTarget(), snapshot, true), filter, sort);
    }

    private ContentFooter renderAdvDetail(Player viewer, StatsHolder holder, Route here,
                                          StatsHolder.Context context, List<?> rows, Page page) {
        AdvancementInfo info = advCatalog.info(here.advKey());
        for (int i = page.from(); i < page.to(); i++) {
            AdvancementMenuRenderer.CriterionRow crit = (AdvancementMenuRenderer.CriterionRow) rows.get(i);
            holder.getInventory().setItem(MenuLayout.contentSlot(i - page.from()), advRenderer.criterionItem(crit));
        }
        if (rows.isEmpty()) {
            holder.getInventory().setItem(MenuLayout.CENTER,
                    item(Material.PAPER, "§eNo matching criteria", List.of("§7Try changing the filter.")));
        }
        ItemStack infoCard = info != null
                ? advRenderer.detailHeaderCard(info, context.advTarget(), context.advSnapshot())
                : item(Material.CHEST, "§bAdvancement details", List.of("§7Advancement unavailable."));
        int curFilter = Math.floorMod(here.filterMode(), AdvancementMenuRenderer.DETAIL_FILTERS.length);
        FooterAction filter = new FooterAction(
                item(Material.HOPPER, "§bShow: §f" + AdvancementMenuRenderer.DETAIL_FILTERS[curFilter], List.of("§eClick to cycle criteria filter")),
                () -> {
                    Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.DETAIL_FILTERS.length);
                    actions.rerender(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId()));
                });
        FooterAction secondary = null;
        if (info != null) {
            boolean openedFromComparison = (here.parent() != null && here.parent().mode() == Route.Mode.ADV_COMPARISON)
                    || (context.returnTo() != null && context.returnTo().route().mode() == Route.Mode.ADV_COMPARISON);
            if (openedFromComparison) {
                UUID targetUuid = context.targetUuid() != null ? context.targetUuid() : viewer.getUniqueId();
                secondary = new FooterAction(
                        item(Material.SPYGLASS, "§bPlayer's advancements",
                                List.of("§7Browse this player's advancement menu.", "§eClick to open")),
                        () -> actions.openAdvPlayer(viewer, holder, targetUuid, Route.advMain()));
            } else if (info.parentKey() != null && advCatalog.info(info.parentKey()) != null) {
                AdvancementInfo parent = advCatalog.info(info.parentKey());
                secondary = new FooterAction(
                        item(parent.iconMaterial(), "§bParent: §f" + parent.title(),
                                List.of("§7View parent advancement checklist.", "§eClick to open")),
                        () -> actions.navigate(viewer, here.advChild(Route.Mode.ADV_DETAIL, parent.categoryKey(), parent.key(), context.targetUuid()), context));
            }
        }
        return ContentFooter.withActions(infoCard, filter, secondary);
    }

    private ContentFooter renderAdvComparison(Player viewer, StatsHolder holder, Route here,
                                              StatsHolder.Context context, List<?> rows, Page page) {
        AdvancementInfo info = advCatalog.info(here.advKey());
        for (int i = page.from(); i < page.to(); i++) {
            AdvancementSnapshot.PlayerComparison row = (AdvancementSnapshot.PlayerComparison) rows.get(i);
            int slot = MenuLayout.contentSlot(i - page.from());
            playerHead(viewer, holder, slot, row.uuid(), row.name(),
                    advRenderer.comparisonTitle(row), advRenderer.comparisonLore(row, info));
            holder.action(slot, () -> actions.openAdvPlayer(viewer, holder, row.uuid(),
                    new Route(Route.Mode.ADV_DETAIL, null, null, row.uuid(), 0, null, 0,
                            info == null ? null : info.categoryKey(), here.advKey(), 0, 0)));
        }
        if (rows.isEmpty()) {
            holder.getInventory().setItem(MenuLayout.CENTER,
                    item(Material.PAPER, "§eNo matching players", List.of("§7Try changing the filter.")));
        }
        ItemStack infoCard = info != null
                ? advRenderer.detailHeaderCard(info, null, context.advSnapshot())
                : item(Material.CHEST, "§bAdvancement comparison", List.of("§7Advancement unavailable."));
        int curFilter = Math.floorMod(here.filterMode(), AdvancementMenuRenderer.COMPARISON_FILTERS.length);
        FooterAction filter = new FooterAction(
                item(Material.HOPPER, "§bFilter: §f" + AdvancementMenuRenderer.COMPARISON_FILTERS[curFilter], List.of("§eClick to cycle player filter")),
                () -> {
                    Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.COMPARISON_FILTERS.length);
                    actions.rerender(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId()));
                });
        return ContentFooter.withActions(infoCard, filter, null);
    }

    private ContentFooter renderAdvLeaderboard(Player viewer, StatsHolder holder, Route here,
                                               StatsHolder.Context context, List<?> rows, Page page) {
        for (int i = page.from(); i < page.to(); i++) {
            AdvancementSnapshot.LeaderboardEntry entry = (AdvancementSnapshot.LeaderboardEntry) rows.get(i);
            int slot = MenuLayout.contentSlot(i - page.from());
            playerHead(viewer, holder, slot, entry.uuid(), entry.name(),
                    AdvancementMenuRenderer.rankColor(entry.rank()) + "#" + entry.rank() + " " + entry.name(),
                    advRenderer.leaderboardLore(entry));
            holder.action(slot, () -> actions.openAdvPlayer(viewer, holder, entry.uuid(), Route.advMain()));
        }
        if (rows.isEmpty()) {
            holder.getInventory().setItem(MenuLayout.CENTER,
                    item(Material.PAPER, "§eNo players tracked yet", List.of("§7No advancement data available.")));
        }
        return ContentFooter.of(advRenderer.summaryItem(here, null, context.advSnapshot(), true));
    }

    // ---- Shared helpers ----

    private void fillHubBackground(StatsHolder holder, int[] accentSlots) {
        for (int index = 0; index < Page.CONTENT_SIZE; index++) {
            holder.getInventory().setItem(MenuLayout.contentSlot(index), item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of()));
        }
        for (int slot : accentSlots) {
            holder.getInventory().setItem(slot, item(Material.CYAN_STAINED_GLASS_PANE, " ", List.of()));
        }
    }

    private void playerHead(Player viewer, StatsHolder holder, int slot, UUID uuid, String playerName,
                            String title, List<String> lore) {
        holder.getInventory().setItem(slot, item(Material.PLAYER_HEAD, title, lore));
        CompletableFuture<ItemStack> resolved = heads.player(uuid, playerName);
        ItemStack ready = resolved.getNow(null);
        if (ready != null) {
            holder.getInventory().setItem(slot, decorate(ready, title, lore));
            return;
        }
        resolved.thenAccept(head -> tasks.entity(viewer, () -> {
            if (actions.current(viewer, holder)) {
                holder.getInventory().setItem(slot, decorate(head, title, lore));
            }
        }, () -> {}));
    }

    public static boolean hasComparison(Route route) {
        return route.mode() == Route.Mode.PERSONAL_CATEGORY || route.mode() == Route.Mode.SERVER_CATEGORY
                || route.mode() == Route.Mode.CATEGORY_RANKING
                || route.mode() == Route.Mode.STATISTIC || route.mode() == Route.Mode.RANKING;
    }

    private static void deathExplanation(StatKey key, List<String> lore) {
        if (key.equals(PlayerStats.UNKNOWN_DEATHS)) {
            lore.add("§7Total deaths minus deaths attributed to entities.");
            lore.add("§7Includes falls, void and other unrecorded causes.");
            lore.add("§7Vanilla does not store these causes separately.");
        }
    }

    private static String categoryPlacement(Snapshot.RankedPlayer player, StatKey unit) {
        return medalColor(player.rank()) + player.rank() + ". " + player.name() + " – "
                + ValueFormatter.format(unit, player.value());
    }

    private static String placement(Snapshot.RankedPlayer player, StatKey key) {
        return medalColor(player.rank()) + player.rank() + ". " + player.name() + " – "
                + ValueFormatter.format(key, player.value())
                + (player.rank() <= 3 ? " [" + medalName(player.rank()) + "]" : "");
    }

    private static String medalColor(int rank) {
        return rank == 1 ? "§6" : rank == 2 ? "§f" : rank == 3 ? "§c" : "§7";
    }

    private static String medalName(int rank) {
        return rank == 1 ? "Gold" : rank == 2 ? "Silver" : rank == 3 ? "Bronze" : "No medal";
    }

    private static void button(StatsHolder holder, int slot, ItemStack item, Runnable action) {
        holder.getInventory().setItem(slot, item);
        holder.action(slot, action);
    }

    private static ItemStack item(Material material, String name, List<String> lore) {
        return decorate(new ItemStack(material), name, lore);
    }

    private static ItemStack decorate(ItemStack item, String name, List<String> lore) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            if (name != null) meta.setDisplayName(name);
            meta.setLore(lore);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            item.setItemMeta(meta);
        }
        return item;
    }
}
