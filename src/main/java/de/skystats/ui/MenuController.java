package de.skystats.ui;

import de.skystats.data.*;
import de.skystats.model.*;
import de.skystats.platform.TaskBridge;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;

public final class MenuController {
    private record Prepared(StatsHolder.Context context, List<?> rows) {}
    private final Plugin plugin;
    private final TaskBridge tasks;
    private final StatsService service;
    private final AdvancementService advService;
    private final AdvancementMenuRenderer advRenderer;
    private final StatCatalog catalog;
    private final Labels labels;
    private final HeadFactory heads;
    private final boolean hideZeros;
    private final long refreshCooldownNanos;
    private final Map<UUID, StatsHolder> active = new ConcurrentHashMap<>();
    private final Map<UUID, Long> refreshTimes = new ConcurrentHashMap<>();

    public MenuController(Plugin plugin, TaskBridge tasks, StatsService service, StatCatalog catalog, boolean hideZeros, int cooldown) {
        this(plugin, tasks, service, null, catalog, hideZeros, cooldown);
    }

    public MenuController(Plugin plugin, TaskBridge tasks, StatsService service, AdvancementService advService,
                          StatCatalog catalog, boolean hideZeros, int cooldown) {
        this.plugin = plugin; this.tasks = tasks; this.service = service; this.advService = advService;
        this.advRenderer = advService == null ? null : new AdvancementMenuRenderer(advService.catalog());
        this.catalog = catalog; this.hideZeros = hideZeros; this.labels = new Labels();
        this.heads = new HeadFactory(plugin.getLogger());
        this.refreshCooldownNanos = TimeUnit.SECONDS.toNanos(cooldown);
    }

    public void command(Player viewer, String targetName) {
        tasks.entity(viewer, () -> {
            heads.remember(viewer);
            StatsHolder loading = loading(viewer, Route.main(), null);
            CompletableFuture<UUID> target = targetName == null ? CompletableFuture.completedFuture(viewer.getUniqueId())
                    : resolveTarget(targetName);
            target.thenCompose(service::personal).thenApply(stats -> {
                    if (stats == null) throw new CompletionException(new IllegalArgumentException("No statistics available yet."));
                    return new StatsHolder.Context(null, stats);
            }).whenComplete((context, error) -> tasks.entity(viewer, () -> {
                if (!current(viewer, loading)) return;
                if (error != null) failure(viewer, loading, error);
                else render(viewer, Route.main(), context, List.of());
            }, () -> {}));
        }, () -> {});
    }

    public void advancementsCommand(Player viewer, String targetName) {
        if (advService == null || advRenderer == null) {
            viewer.sendMessage("§cAdvancements are currently unavailable.");
            return;
        }
        tasks.entity(viewer, () -> {
            heads.remember(viewer);
            StatsHolder loading = loading(viewer, Route.advMain(), null);
            CompletableFuture<UUID> target = targetName == null ? CompletableFuture.completedFuture(viewer.getUniqueId())
                    : resolveTarget(targetName);
            target.thenCompose(advService::personal).thenApply(data -> {
                if (data == null) throw new CompletionException(new IllegalArgumentException("No advancements available yet."));
                return new StatsHolder.Context(null, null, null, null, null, data);
            }).whenComplete((context, error) -> tasks.entity(viewer, () -> {
                if (!current(viewer, loading)) return;
                if (error != null) failure(viewer, loading, error);
                else render(viewer, Route.advMain(), context, advService.catalog().categories());
            }, () -> {}));
        }, () -> {});
    }

    private CompletableFuture<UUID> resolveTarget(String name) {
        List<UUID> known = service.names().find(name);
        // Only an unknown name during the initial name-index load needs the server scan.
        CompletableFuture<List<UUID>> lookup = known.isEmpty()
                ? service.snapshot(false).thenCompose(ignored -> advService == null ? CompletableFuture.completedFuture(service.names().find(name))
                        : service.names().find(name).isEmpty() ? advService.snapshot(false).thenApply(s -> service.names().find(name))
                        : CompletableFuture.completedFuture(service.names().find(name)))
                : CompletableFuture.completedFuture(known);
        return lookup.thenApply(found -> {
            if (found.isEmpty()) throw new IllegalArgumentException("Unknown player or no saved data available yet.");
            if (found.size() > 1) throw new IllegalArgumentException("This name belongs to multiple UUIDs. Please use /stats <UUID> or /advancements <UUID>.");
            return found.get(0);
        });
    }

    public boolean current(Player player, StatsHolder holder) {
        return player.isOnline() && holder.viewer().equals(player.getUniqueId()) && active.get(player.getUniqueId()) == holder
                && player.getOpenInventory().getTopInventory().getHolder() == holder;
    }
    public void closed(Player player, StatsHolder holder) { active.remove(player.getUniqueId(), holder); }
    public void quit(Player player) { active.remove(player.getUniqueId()); refreshTimes.remove(player.getUniqueId()); }
    public void joined(Player player) { tasks.entity(player, () -> heads.remember(player), () -> {}); }
    public void click(Player player, StatsHolder holder, int slot) {
        if (!current(player, holder)) return;
        Runnable action = holder.action(slot);
        if (action != null) tasks.entity(player, () -> { if (current(player, holder)) action.run(); }, () -> {});
    }

    private StatsHolder inventory(Player viewer, Route route, StatsHolder.Context context, List<?> rows, String title) {
        StatsHolder holder = new StatsHolder(viewer.getUniqueId(), route, context, rows);
        holder.attach(Bukkit.createInventory(holder, 54, title));
        for (int i = 45; i < 54; i++) holder.getInventory().setItem(i, item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of()));
        if (context != null && (route.serverView() || context.targetUuid() != null)) {
            ViewScope scope = route.serverView() ? ViewScope.SERVER : ViewScope.of(route, viewer.getUniqueId(), context.targetUuid());
            String borderLabel = route.advancementView() ? scope.advancementLabel() : scope.label();
            for (int row = 0; row < 5; row++) for (int column : new int[] {0, 8}) {
                holder.getInventory().setItem(row * 9 + column, item(scope.border(), "§e" + borderLabel, List.of()));
            }
        }
        return holder;
    }
    private void show(Player viewer, StatsHolder holder) {
        viewer.openInventory(holder.getInventory());
        active.put(viewer.getUniqueId(), holder);
    }
    private StatsHolder loading(Player viewer, Route route, StatsHolder.Context context) {
        StatsHolder holder = inventory(viewer, route, context, List.of(), "Loading: " + route.title());
        holder.getInventory().setItem(22, item(Material.CLOCK, route.advancementView() ? "§eLoading advancements ..." : "§eLoading statistics ...", List.of("§7Reading Vanilla data.")));
        holder.getInventory().setItem(49, item(Material.PAPER, "§ePlease wait", List.of("§7Loading data ...")));
        backButton(viewer, holder);
        show(viewer, holder);
        return holder;
    }
    private void failure(Player viewer, StatsHolder loading, Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        String message = cause instanceof IllegalArgumentException ? cause.getMessage() : "Could not load data. Please try again.";
        if (!(cause instanceof IllegalArgumentException)) plugin.getLogger().warning("Menu request failed: " + cause);
        loading.getInventory().setItem(22, item(Material.BARRIER, loading.route().advancementView() ? "§cUnable to display advancements" : "§cUnable to display statistics", List.of("§7" + message)));
        loading.getInventory().setItem(49, item(Material.PAPER, "§cLoading failed", List.of("§7Close this menu and try again.")));
        viewer.sendMessage("§c" + message);
    }

    private void navigate(Player viewer, Route route, StatsHolder.Context context) {
        if (route.advancementView()) {
            navigateAdvancements(viewer, route, context);
            return;
        }
        if (route.mode() == Route.Mode.MAIN) {
            if (context.target() == null && context.targetUuid() != null) {
                StatsHolder loading = loading(viewer, route, context);
                service.personal(context.targetUuid()).whenComplete((stats, error) -> tasks.entity(viewer, () -> {
                    if (!current(viewer, loading)) return;
                    if (error != null) failure(viewer, loading, error);
                    else if (stats == null) failure(viewer, loading, new IllegalArgumentException("No statistics available yet."));
                    else render(viewer, route, context.withTarget(stats), List.of());
                }, () -> {}));
                return;
            }
            render(viewer, route, context, List.of());
            return;
        }
        StatsHolder loading = loading(viewer, route, context);
        boolean personal = route.mode() == Route.Mode.PERSONAL_CATEGORY || route.mode() == Route.Mode.STATISTIC;
        CompletableFuture<Snapshot> snapshot = !personal && (route.mode() == Route.Mode.SERVER || context.snapshot() == null)
                ? service.snapshot(false) : CompletableFuture.completedFuture(context.snapshot());
        snapshot.thenCompose(data -> service.compute(() -> {
            StatsHolder.Context ready = context.withSnapshot(data);
            if (hasComparison(route) && data != null) ready = ready.withComparison(StatComparison.of(data, ready.target(), route.category(), route.key(), route.serverView()));
            return new Prepared(ready, rows(route, ready));
        })).whenComplete((prepared, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error); else render(viewer, route, prepared.context(), prepared.rows());
        }, () -> {}));
    }

    private void navigateAdvancements(Player viewer, Route route, StatsHolder.Context context) {
        if (advService == null || advRenderer == null) {
            viewer.sendMessage("§cAdvancements are currently unavailable.");
            return;
        }
        boolean needsServer = route.serverView();
        boolean needsTarget = !needsServer && context.advTarget() == null && context.targetUuid() != null;
        if (!needsTarget && (!needsServer || context.advSnapshot() != null)) {
            List<?> rows = advRenderer.buildRows(route, context, viewer.getUniqueId());
            render(viewer, route, context, rows);
            return;
        }
        StatsHolder loading = loading(viewer, route, context);
        CompletableFuture<StatsHolder.Context> future;
        if (needsTarget) {
            future = advService.personal(context.targetUuid()).thenApply(context::withAdvTarget);
        } else {
            future = advService.snapshot(false).thenApply(context::withAdvSnapshot);
        }
        future.thenCompose(ready -> advService.compute(() -> new Prepared(ready, advRenderer.buildRows(route, ready, viewer.getUniqueId()))))
                .whenComplete((prepared, error) -> tasks.entity(viewer, () -> {
                    if (!current(viewer, loading)) return;
                    if (error != null) failure(viewer, loading, error);
                    else render(viewer, route, prepared.context(), prepared.rows());
                }, () -> {}));
    }
    private static boolean hasComparison(Route route) {
        return route.mode() == Route.Mode.PERSONAL_CATEGORY || route.mode() == Route.Mode.SERVER_CATEGORY
                || route.mode() == Route.Mode.STATISTIC || route.mode() == Route.Mode.RANKING;
    }

    private boolean canViewPlayer(Player viewer, UUID uuid) {
        if (uuid.equals(viewer.getUniqueId()) || viewer.hasPermission("stats.others")) return true;
        viewer.sendMessage("§cYou do not have permission to view other players' statistics.");
        return false;
    }

    private void openPlayerAdvancements(Player viewer, StatsHolder origin, UUID uuid, Route destination) {
        if (!canViewPlayer(viewer, uuid)) return;
        StatsHolder.ReturnPoint returnTo = new StatsHolder.ReturnPoint(origin.route(), origin.context());
        StatsHolder.Context pending = origin.context().withReturnTo(returnTo);
        if (pending.target() != null && !pending.target().uuid().equals(uuid)) pending = pending.withTarget(null);
        StatsHolder loading = loading(viewer, destination, pending);
        StatsHolder.Context readyBase = pending;
        advService.personal(uuid).whenComplete((target, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (target == null) failure(viewer, loading, new IllegalArgumentException("No advancements available yet."));
            else {
                StatsHolder.Context next = readyBase.withAdvTarget(target);
                render(viewer, destination, next, advRenderer.buildRows(destination, next, viewer.getUniqueId()));
            }
        }, () -> {}));
    }
    private void openStatisticsFromAdvancements(Player viewer, StatsHolder origin, boolean server) {
        if (server) {
            navigate(viewer, origin.route().child(Route.Mode.SERVER, null, null, null), origin.context());
            return;
        }
        UUID uuid = origin.context().advTarget() != null ? origin.context().advTarget().uuid() : origin.context().targetUuid();
        if (uuid == null) uuid = viewer.getUniqueId();
        if (!canViewPlayer(viewer, uuid)) return;
        StatsHolder.ReturnPoint returnTo = new StatsHolder.ReturnPoint(origin.route(), origin.context());
        Route destination = Route.main();
        StatsHolder.Context pending = origin.context().withReturnTo(returnTo);
        if (origin.context().target() != null && origin.context().target().uuid().equals(uuid)) {
            render(viewer, destination, pending, List.of());
            return;
        }
        StatsHolder loading = loading(viewer, destination, pending);
        service.personal(uuid).whenComplete((stats, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (stats == null) failure(viewer, loading, new IllegalArgumentException("No statistics available yet."));
            else render(viewer, destination, pending.withTarget(stats), List.of());
        }, () -> {}));
    }
    private void openAdvancementsFromStatistics(Player viewer, StatsHolder origin, boolean server) {
        if (advService == null || advRenderer == null) {
            viewer.sendMessage("§cAdvancements are currently unavailable.");
            return;
        }
        if (server) {
            navigate(viewer, Route.advServer(origin.route()), origin.context());
            return;
        }
        UUID uuid = origin.context().target() != null ? origin.context().target().uuid() : origin.context().targetUuid();
        if (uuid == null) uuid = viewer.getUniqueId();
        openPlayerAdvancements(viewer, origin, uuid, Route.advMain());
    }
    private void openPlayer(Player viewer, StatsHolder origin, UUID uuid) {
        if (!canViewPlayer(viewer, uuid)) return;
        StatsHolder.ReturnPoint returnTo = new StatsHolder.ReturnPoint(origin.route(), origin.context());
        StatsHolder.Context pending = new StatsHolder.Context(null, origin.context().target(), returnTo, null);
        StatsHolder loading = loading(viewer, Route.main(), pending);
        service.personal(uuid).whenComplete((target, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (target == null) failure(viewer, loading, new IllegalArgumentException("No statistics available yet."));
            else render(viewer, Route.main(), new StatsHolder.Context(null, target, returnTo, null), List.of());
        }, () -> {}));
    }
    private List<?> rows(Route route, StatsHolder.Context context) {
        Snapshot snapshot = context.snapshot();
        return switch (route.mode()) {
            case PERSONAL_CATEGORY, SERVER_CATEGORY -> {
                boolean server = route.mode() == Route.Mode.SERVER_CATEGORY;
                Set<StatKey> keys = new HashSet<>(server ? snapshot.keys() : context.target().values().keySet());
                if (!hideZeros) keys.addAll(catalog.keys());
                if (route.category() == Category.PLAY_TIME) catalog.keys().stream().filter(StatKey::isTime).forEach(keys::add);
                yield keys.stream().filter(route.category()::contains)
                        .filter(key -> !hideZeros || route.category() == Category.PLAY_TIME || (server ? snapshot.total(key) : context.target().value(key)) > 0)
                        .sorted(Comparator.<StatKey>comparingLong(key -> server ? snapshot.total(key) : context.target().value(key)).reversed().thenComparing(Comparator.naturalOrder())).toList();
            }
            case RANKING -> snapshot.ranking(route.key());
            case MEDALS -> snapshot.medals();
            case PROFILE -> MedalAward.forPlayer(snapshot, route.subject());
            default -> List.of();
        };
    }
    private void refresh(Player viewer, StatsHolder holder) {
        long now = System.nanoTime();
        Long previous = refreshTimes.get(viewer.getUniqueId());
        if (previous != null && now - previous < refreshCooldownNanos) { viewer.sendMessage("§ePlease wait before refreshing again."); return; }
        refreshTimes.put(viewer.getUniqueId(), now);
        Route route = holder.route();
        StatsHolder loading = loading(viewer, route, holder.context());
        StatsHolder.Context previousContext = holder.context();
        if (route.advancementView()) {
            if (advService == null) { failure(viewer, loading, new IllegalArgumentException("Advancements are unavailable.")); return; }
            CompletableFuture<StatsHolder.Context> refreshed = route.serverView()
                    ? advService.snapshot(true).thenApply(previousContext::withAdvSnapshot)
                    : advService.personal(previousContext.targetUuid()).thenApply(target -> {
                        if (target == null) throw new IllegalArgumentException("No advancements available yet.");
                        return previousContext.withAdvTarget(target);
                    });
            refreshed.whenComplete((context, error) -> tasks.entity(viewer, () -> {
                if (!current(viewer, loading)) return;
                if (error != null) failure(viewer, loading, error); else navigate(viewer, route, context);
            }, () -> {}));
            return;
        }
        CompletableFuture<StatsHolder.Context> refreshed = route.serverView() || route.mode() == Route.Mode.PROFILE
                ? service.snapshot(true).thenApply(previousContext::withSnapshot)
                : service.personal(previousContext.target().uuid()).thenApply(target -> {
                    if (target == null) throw new IllegalArgumentException("No statistics available yet.");
                    return previousContext.withTarget(target).withSnapshot(null);
                });
        if (hasComparison(route) && !route.serverView()) service.snapshot(true).exceptionally(error -> null);
        refreshed
                .whenComplete((context, error) -> tasks.entity(viewer, () -> {
                    if (!current(viewer, loading)) return;
                    if (error != null) failure(viewer, loading, error); else navigate(viewer, route, context);
                }, () -> {}));
    }

    private void render(Player viewer, Route route, StatsHolder.Context context, List<?> rows) {
        if (route.advancementView()) {
            renderAdvancements(viewer, route, context, rows);
            return;
        }
        Page page = Page.of(rows.size(), route.page());
        route = route.page(page.index());
        Route here = route;
        String viewedName = context.target().name();
        if (route.subject() != null && context.snapshot() != null && context.snapshot().players().containsKey(route.subject())) viewedName = context.snapshot().players().get(route.subject()).name();
        ViewScope scope = ViewScope.of(route, viewer.getUniqueId(), context.target().uuid());
        String title = scope == ViewScope.SERVER ? route.title() + " | Server"
                : route.title() + " | " + (scope == ViewScope.PERSONAL ? "You: " : "Player: ") + viewedName;
        StatsHolder holder = inventory(viewer, route, context, rows, title);
        if (route.mode() == Route.Mode.MAIN || route.mode() == Route.Mode.SERVER) {
            boolean server = route.mode() == Route.Mode.SERVER;
            for (int index = 0; index < Page.CONTENT_SIZE; index++) holder.getInventory().setItem(MenuLayout.contentSlot(index), item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of()));
            for (int slot : new int[] {13, 21, 23, 31}) holder.getInventory().setItem(slot, item(Material.CYAN_STAINED_GLASS_PANE, " ", List.of()));
            for (Category category : Category.values()) {
                Route child = here.child(server ? Route.Mode.SERVER_CATEGORY : Route.Mode.PERSONAL_CATEGORY, category, null, null);
                List<String> description = new ArrayList<>(List.of("§7" + scope.label()));
                if (category == Category.PLACED) description.add("§7Block placements and planting.");
                if (category == Category.USED) description.add("§7Tools, food, buckets and other item uses.");
                if (server) description.add("§7Including offline players");
                description.add("§eClick to open");
                button(holder, MenuLayout.slot(category), item(Material.valueOf(category.icon()), "§b" + category.title(), description), () -> navigate(viewer, child, context));
            }
            if (server) button(holder, MenuLayout.CENTER, item(Material.GOLD_INGOT, "§6Medal ranking", List.of("§7Total medals, then gold / silver / bronze", "§7Ties: 1, 1, 3; zero values earn no medals")), () -> navigate(viewer, here.child(Route.Mode.MEDALS, null, null, null), context));
            else button(holder, MenuLayout.CENTER, item(Material.GOLD_BLOCK, "§6Server leaderboards", List.of("§7All known players, including offline players", "§eClick for leaderboards and medals")), () -> navigate(viewer, here.child(Route.Mode.SERVER, null, null, null), context));
        } else if (route.mode() == Route.Mode.STATISTIC) {
            StatKey key = route.key();
            List<String> detail = new ArrayList<>(List.of("§7Personal value: §f" + ValueFormatter.format(key, context.target().value(key)),
                    "§8" + key.technicalName(), "§eClick for full leaderboard"));
            deathExplanation(key, detail);
            button(holder, 22, decorate(new ItemStack(labels.icon(key)), labels.usesItemName(key) ? null : "§b" + labels.name(key), detail),
                    () -> navigate(viewer, here.child(Route.Mode.RANKING, here.category(), key, null), context));
        } else {
            for (int i = page.from(); i < page.to(); i++) renderRow(viewer, holder, MenuLayout.contentSlot(i - page.from()), rows.get(i));
            if (rows.isEmpty()) holder.getInventory().setItem(22, item(Material.PAPER, "§eNo statistics available yet", List.of("§7No matching positive Vanilla values.")));
        }
        if (page.hasPrevious()) button(holder, hasComparison(route) ? 47 : 45, decorate(heads.arrow(false), "§ePrevious page", List.of()), () -> render(viewer, here.page(page.index() - 1), context, rows));
        if (page.hasNext()) button(holder, 53, decorate(heads.arrow(true), "§eNext page", List.of()), () -> render(viewer, here.page(page.index() + 1), context, rows));
        backButton(viewer, holder);
        if (hasComparison(route)) comparisonItems(holder);
        if (route.mode() == Route.Mode.MAIN) button(holder, 52, item(Material.GOLD_NUGGET, "§6Medal profile", List.of("§7Gold, silver and bronze awards", "§eClick to open")),
                () -> navigate(viewer, here.child(Route.Mode.PROFILE, null, null, context.target().uuid()), context));
        if ((route.mode() == Route.Mode.MAIN || route.mode() == Route.Mode.SERVER) && advService != null) {
            boolean server = route.mode() == Route.Mode.SERVER;
            button(holder, 46, item(Material.KNOWLEDGE_BOOK, server ? "§bServer advancements" : "§bAdvancements",
                    List.of(server ? "§7View server-wide advancements" : "§7View advancements and progress", "§eClick to open")),
                    () -> openAdvancementsFromStatistics(viewer, holder, server));
        }
        if (route.mode() == Route.Mode.PROFILE) medalSwitch(viewer, holder);
        List<String> status = new ArrayList<>(List.of("§7" + scope.label(), "§7" + route.title(),
                "§7Entries: " + ValueFormatter.number(route.mode() == Route.Mode.STATISTIC ? 1 : rows.size())));
        if (scope == ViewScope.SERVER || route.mode() == Route.Mode.PROFILE || hasComparison(route) && context.snapshot() != null) {
            status.add("§7Server snapshot: " + DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(context.snapshot().createdAt()));
            context.snapshot().warnings().stream().limit(5).forEach(warning -> status.add("§e" + warning));
        }
        if (scope != ViewScope.SERVER && route.mode() != Route.Mode.PROFILE) status.add("§7Personal values read when opened or refreshed.");
        if (route.key() != null) status.add("§8" + route.key().technicalName());
        holder.getInventory().setItem(49, item(Material.PAPER, "§bPage " + (page.index() + 1) + " / " + page.count(), status));
        button(holder, 50, item(Material.SUNFLOWER, "§aRefresh", List.of("§7Reload Vanilla data", "§7Server rankings use the configured cache and cooldown.")), () -> refresh(viewer, holder));
        show(viewer, holder);
        if (hasComparison(route) && context.snapshot() == null) loadComparison(viewer, holder);
    }

    private void renderAdvancements(Player viewer, Route route, StatsHolder.Context context, List<?> rows) {
        Page page = Page.of(rows.size(), route.page());
        route = route.page(page.index());
        Route here = route;
        ViewScope scope = route.serverView() ? ViewScope.SERVER
                : ViewScope.of(route, viewer.getUniqueId(), context.targetUuid() == null ? viewer.getUniqueId() : context.targetUuid());
        String viewedName = context.advTarget() != null ? context.advTarget().name() : context.targetName();
        if (route.subject() != null && context.advSnapshot() != null && context.advSnapshot().players().containsKey(route.subject())) {
            viewedName = context.advSnapshot().players().get(route.subject()).name();
        }
        String heading = advancementHeading(route);
        String title = scope == ViewScope.SERVER ? heading + " | Server"
                : heading + " | " + (scope == ViewScope.PERSONAL ? "You: " : "Player: ") + viewedName;
        StatsHolder holder = inventory(viewer, route, context, rows, title);
        AdvancementCatalog advCat = advService.catalog();
        AdvancementSnapshot snapshot = context.advSnapshot();
        PlayerAdvancements target = context.advTarget();

        if (route.mode() == Route.Mode.ADV_MAIN || route.mode() == Route.Mode.ADV_SERVER) {
            boolean server = route.mode() == Route.Mode.ADV_SERVER;
            List<AdvancementCategory> cats = advCat.categories();
            if (cats.size() <= MenuLayout.ADVANCEMENT_SLOTS.length) {
                for (int index = 0; index < Page.CONTENT_SIZE; index++) {
                    holder.getInventory().setItem(MenuLayout.contentSlot(index), item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of()));
                }
                for (int i = 0; i < cats.size(); i++) {
                    AdvancementCategory cat = cats.get(i);
                    Route child = here.advChild(server ? Route.Mode.ADV_SERVER_CATEGORY : Route.Mode.ADV_PERSONAL_CATEGORY, cat.rootKey(), null, null);
                    button(holder, MenuLayout.ADVANCEMENT_SLOTS[i], advRenderer.categoryItem(cat, target, snapshot, server),
                            () -> navigate(viewer, child, context));
                }
                button(holder, MenuLayout.ADV_ALL_SLOT, advRenderer.allAdvancementsItem(target, snapshot, server),
                        () -> navigate(viewer, here.advChild(server ? Route.Mode.ADV_SERVER_CATEGORY : Route.Mode.ADV_PERSONAL_CATEGORY, Route.ALL_CATEGORY, null, null), context));
                if (server) {
                    button(holder, MenuLayout.ADV_QUICK_SLOT, advRenderer.leaderboardButton(snapshot),
                            () -> navigate(viewer, here.advChild(Route.Mode.ADV_LEADERBOARD, null, null, null), context));
                    button(holder, MenuLayout.CENTER, item(Material.EMERALD_BLOCK, "§aSwitch to local view",
                            List.of("§7View individual progress and", "§7missing advancements.", "§eClick to switch")),
                            () -> switchAdvancementScope(viewer, holder, false));
                } else {
                    button(holder, MenuLayout.ADV_QUICK_SLOT, advRenderer.missingAdvancementsItem(target),
                            () -> navigate(viewer, here.advChild(Route.Mode.ADV_PERSONAL_CATEGORY, Route.MISSING_CATEGORY, null, null), context));
                    button(holder, MenuLayout.CENTER, item(Material.GOLD_BLOCK, "§6Server advancements",
                            List.of("§7Compare all players, server firsts", "§7and completion leaderboard.", "§eClick to switch")),
                            () -> switchAdvancementScope(viewer, holder, true));
                }
            } else {
                for (int i = page.from(); i < page.to(); i++) {
                    AdvancementCategory cat = (AdvancementCategory) rows.get(i);
                    Route child = here.advChild(server ? Route.Mode.ADV_SERVER_CATEGORY : Route.Mode.ADV_PERSONAL_CATEGORY, cat.rootKey(), null, null);
                    button(holder, MenuLayout.contentSlot(i - page.from()), advRenderer.categoryItem(cat, target, snapshot, server),
                            () -> navigate(viewer, child, context));
                }
            }
            holder.getInventory().setItem(45, advRenderer.summaryItem(here, target, snapshot, server));
            button(holder, 46, item(Material.BOOK, server ? "§bServer statistics" : "§bStatistics",
                    List.of(server ? "§7View server leaderboards and medals" : "§7View Vanilla statistics", "§eClick to open")),
                    () -> openStatisticsFromAdvancements(viewer, holder, server));
            button(holder, 51, item(server ? Material.EMERALD : Material.GOLD_INGOT, server ? "§aLocal view" : "§6Server view",
                    List.of("§7Toggle between local and server view.", "§eClick to switch")),
                    () -> switchAdvancementScope(viewer, holder, !server));
            button(holder, 52, advRenderer.leaderboardButton(snapshot),
                    () -> navigate(viewer, here.advChild(Route.Mode.ADV_LEADERBOARD, null, null, null), context));
        } else if (route.mode() == Route.Mode.ADV_PERSONAL_CATEGORY) {
            for (int i = page.from(); i < page.to(); i++) {
                AdvancementInfo info = (AdvancementInfo) rows.get(i);
                button(holder, MenuLayout.contentSlot(i - page.from()), advRenderer.personalAdvancementItem(info, target),
                        () -> navigate(viewer, here.advChild(Route.Mode.ADV_DETAIL, info.categoryKey(), info.key(), context.targetUuid()), context));
            }
            if (rows.isEmpty()) holder.getInventory().setItem(22, item(Material.PAPER, "§eNo matching advancements", List.of("§7Try changing the filter.")));
            holder.getInventory().setItem(45, advRenderer.summaryItem(here, target, snapshot, false));
            boolean missingView = Route.MISSING_CATEGORY.equals(here.advCategory());
            int curFilter = missingView && here.filterMode() == 0 ? 1 : Math.floorMod(here.filterMode(), AdvancementMenuRenderer.PERSONAL_FILTERS.length);
            int curSort = missingView && here.sortMode() == 0 ? 1 : Math.floorMod(here.sortMode(), AdvancementMenuRenderer.PERSONAL_SORTS.length);
            button(holder, 46, item(Material.HOPPER, "§bFilter: §f" + AdvancementMenuRenderer.PERSONAL_FILTERS[curFilter],
                    List.of("§eClick to cycle filter")),
                    () -> { Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.PERSONAL_FILTERS.length); render(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId())); });
            String serverCat = missingView ? Route.ALL_CATEGORY : here.advCategory();
            button(holder, 51, item(Material.GOLD_INGOT, "§6Server view",
                    List.of("§7Compare all players in this category.", "§eClick to switch")),
                    () -> navigate(viewer, here.advChild(Route.Mode.ADV_SERVER_CATEGORY, serverCat, null, null), context));
            button(holder, 52, item(Material.COMPARATOR, "§bSort: §f" + AdvancementMenuRenderer.PERSONAL_SORTS[curSort],
                    List.of("§eClick to cycle sort order")),
                    () -> { Route next = here.withSort((curSort + 1) % AdvancementMenuRenderer.PERSONAL_SORTS.length); render(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId())); });
        } else if (route.mode() == Route.Mode.ADV_SERVER_CATEGORY) {
            for (int i = page.from(); i < page.to(); i++) {
                AdvancementInfo info = (AdvancementInfo) rows.get(i);
                button(holder, MenuLayout.contentSlot(i - page.from()), advRenderer.serverAdvancementItem(info, snapshot, viewer.getUniqueId()),
                        () -> navigate(viewer, here.advChild(Route.Mode.ADV_COMPARISON, info.categoryKey(), info.key(), null), context));
            }
            if (rows.isEmpty()) holder.getInventory().setItem(22, item(Material.PAPER, "§eNo matching advancements", List.of("§7Try changing the filter.")));
            holder.getInventory().setItem(45, advRenderer.summaryItem(here, target, snapshot, true));
            int curFilter = Math.floorMod(here.filterMode(), AdvancementMenuRenderer.SERVER_FILTERS.length);
            int curSort = Math.floorMod(here.sortMode(), AdvancementMenuRenderer.SERVER_SORTS.length);
            button(holder, 46, item(Material.HOPPER, "§bFilter: §f" + AdvancementMenuRenderer.SERVER_FILTERS[curFilter],
                    List.of("§eClick to cycle filter")),
                    () -> { Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.SERVER_FILTERS.length); render(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId())); });
            button(holder, 51, item(Material.EMERALD, "§aLocal view",
                    List.of("§7Switch to local progress view.", "§eClick to switch")),
                    () -> {
                        if (context.advTarget() != null) navigate(viewer, here.advChild(Route.Mode.ADV_PERSONAL_CATEGORY, here.advCategory(), null, context.advTarget().uuid()), context);
                        else openPlayerAdvancements(viewer, holder, viewer.getUniqueId(), here.advChild(Route.Mode.ADV_PERSONAL_CATEGORY, here.advCategory(), null, viewer.getUniqueId()));
                    });
            button(holder, 52, item(Material.COMPARATOR, "§bSort: §f" + AdvancementMenuRenderer.SERVER_SORTS[curSort],
                    List.of("§eClick to cycle sort order")),
                    () -> { Route next = here.withSort((curSort + 1) % AdvancementMenuRenderer.SERVER_SORTS.length); render(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId())); });
        } else if (route.mode() == Route.Mode.ADV_DETAIL) {
            AdvancementInfo info = advCat.info(route.advKey());
            for (int i = page.from(); i < page.to(); i++) {
                AdvancementMenuRenderer.CriterionRow crit = (AdvancementMenuRenderer.CriterionRow) rows.get(i);
                holder.getInventory().setItem(MenuLayout.contentSlot(i - page.from()), advRenderer.criterionItem(crit));
            }
            if (rows.isEmpty()) holder.getInventory().setItem(22, item(Material.PAPER, "§eNo matching criteria", List.of("§7Try changing the filter.")));
            if (info != null) {
                holder.getInventory().setItem(45, advRenderer.detailHeaderCard(info, target, snapshot));
                button(holder, 46, item(Material.GOLD_BLOCK, "§6Server comparison",
                        List.of("§7See all players ranked by first", "§7completion and progress.", "§eClick to open")),
                        () -> navigate(viewer, here.advChild(Route.Mode.ADV_COMPARISON, info.categoryKey(), info.key(), null), context));
                if (here.parent() != null && here.parent().mode() == Route.Mode.ADV_COMPARISON) {
                    button(holder, 51, item(Material.SPYGLASS, "§bAll advancements",
                            List.of("§7Browse this player's advancement menu.", "§eClick to open")),
                            () -> openPlayerAdvancements(viewer, holder, context.targetUuid(), Route.advMain()));
                } else if (info.parentKey() != null && advCat.info(info.parentKey()) != null) {
                    AdvancementInfo parent = advCat.info(info.parentKey());
                    button(holder, 51, item(parent.iconMaterial(), "§bParent: §f" + parent.title(),
                            List.of("§7View parent advancement checklist.", "§eClick to open")),
                            () -> navigate(viewer, here.advChild(Route.Mode.ADV_DETAIL, parent.categoryKey(), parent.key(), context.targetUuid()), context));
                }
            }
            int curFilter = Math.floorMod(here.filterMode(), AdvancementMenuRenderer.DETAIL_FILTERS.length);
            button(holder, 52, item(Material.HOPPER, "§bShow: §f" + AdvancementMenuRenderer.DETAIL_FILTERS[curFilter],
                    List.of("§eClick to cycle criteria filter")),
                    () -> { Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.DETAIL_FILTERS.length); render(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId())); });
        } else if (route.mode() == Route.Mode.ADV_COMPARISON) {
            AdvancementInfo info = advCat.info(route.advKey());
            for (int i = page.from(); i < page.to(); i++) {
                AdvancementSnapshot.PlayerComparison row = (AdvancementSnapshot.PlayerComparison) rows.get(i);
                int slot = MenuLayout.contentSlot(i - page.from());
                playerHead(viewer, holder, slot, row.uuid(), row.name(), advRenderer.comparisonTitle(row), advRenderer.comparisonLore(row, info));
                holder.action(slot, () -> openPlayerAdvancements(viewer, holder, row.uuid(),
                        here.advChild(Route.Mode.ADV_DETAIL, info == null ? null : info.categoryKey(), here.advKey(), row.uuid())));
            }
            if (rows.isEmpty()) holder.getInventory().setItem(22, item(Material.PAPER, "§eNo matching players", List.of("§7Try changing the filter.")));
            if (info != null) {
                holder.getInventory().setItem(45, advRenderer.detailHeaderCard(info, null, snapshot));
                button(holder, 51, item(Material.EMERALD, "§aYour details",
                        List.of("§7View your checklist for this advancement.", "§eClick to open")),
                        () -> openPlayerAdvancements(viewer, holder, viewer.getUniqueId(),
                                here.advChild(Route.Mode.ADV_DETAIL, info.categoryKey(), info.key(), viewer.getUniqueId())));
            }
            int curFilter = Math.floorMod(here.filterMode(), AdvancementMenuRenderer.COMPARISON_FILTERS.length);
            button(holder, 46, item(Material.HOPPER, "§bFilter: §f" + AdvancementMenuRenderer.COMPARISON_FILTERS[curFilter],
                    List.of("§eClick to cycle player filter")),
                    () -> { Route next = here.withFilter((curFilter + 1) % AdvancementMenuRenderer.COMPARISON_FILTERS.length); render(viewer, next, context, advRenderer.buildRows(next, context, viewer.getUniqueId())); });
        } else if (route.mode() == Route.Mode.ADV_LEADERBOARD) {
            for (int i = page.from(); i < page.to(); i++) {
                AdvancementSnapshot.LeaderboardEntry entry = (AdvancementSnapshot.LeaderboardEntry) rows.get(i);
                int slot = MenuLayout.contentSlot(i - page.from());
                playerHead(viewer, holder, slot, entry.uuid(), entry.name(),
                        AdvancementMenuRenderer.rankColor(entry.rank()) + "#" + entry.rank() + " " + entry.name(),
                        advRenderer.leaderboardLore(entry));
                holder.action(slot, () -> openPlayerAdvancements(viewer, holder, entry.uuid(), Route.advMain()));
            }
            if (rows.isEmpty()) holder.getInventory().setItem(22, item(Material.PAPER, "§eNo players tracked yet", List.of("§7No advancement data available.")));
            holder.getInventory().setItem(45, advRenderer.summaryItem(here, null, snapshot, true));
            button(holder, 51, item(Material.EMERALD, "§aYour advancements",
                    List.of("§7Open your personal advancements.", "§eClick to open")),
                    () -> openPlayerAdvancements(viewer, holder, viewer.getUniqueId(), Route.advMain()));
        }

        if (page.hasPrevious()) button(holder, 47, decorate(heads.arrow(false), "§ePrevious page", List.of()),
                () -> render(viewer, here.page(page.index() - 1), context, rows));
        if (page.hasNext()) button(holder, 53, decorate(heads.arrow(true), "§eNext page", List.of()),
                () -> render(viewer, here.page(page.index() + 1), context, rows));
        backButton(viewer, holder);

        List<String> status = new ArrayList<>(List.of("§7" + scope.advancementLabel(), "§7" + heading,
                "§7Entries: " + ValueFormatter.number(rows.size())));
        if (scope == ViewScope.SERVER && snapshot != null) {
            status.add("§7Server snapshot: " + DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(snapshot.createdAt()));
            snapshot.warnings().stream().limit(5).forEach(warning -> status.add("§e" + warning));
        } else if (scope != ViewScope.SERVER) {
            status.add("§7Personal progress read when opened or refreshed.");
        }
        if (route.advKey() != null) status.add("§8" + route.advKey());
        holder.getInventory().setItem(49, item(Material.PAPER, "§bPage " + (page.index() + 1) + " / " + page.count(), status));
        button(holder, 50, item(Material.SUNFLOWER, "§aRefresh", List.of("§7Reload Vanilla advancements", "§7Server views use the configured cache and cooldown.")),
                () -> refresh(viewer, holder));
        show(viewer, holder);
    }

    private void switchAdvancementScope(Player viewer, StatsHolder holder, boolean toServer) {
        Route targetRoute = toServer ? Route.advServer(holder.route()) : Route.advMain();
        if (!toServer && holder.context().advTarget() == null) {
            openPlayerAdvancements(viewer, holder, viewer.getUniqueId(), targetRoute);
            return;
        }
        navigate(viewer, targetRoute, holder.context());
    }

    private String advancementHeading(Route route) {
        AdvancementCatalog advCat = advService.catalog();
        return switch (route.mode()) {
            case ADV_PERSONAL_CATEGORY -> {
                if (Route.MISSING_CATEGORY.equals(route.advCategory())) yield "Missing advancements";
                if (Route.ALL_CATEGORY.equals(route.advCategory())) yield "All advancements";
                AdvancementCategory cat = advCat.category(route.advCategory());
                yield cat != null ? cat.title() : route.title();
            }
            case ADV_SERVER_CATEGORY -> {
                if (Route.ALL_CATEGORY.equals(route.advCategory())) yield "All (Server)";
                AdvancementCategory cat = advCat.category(route.advCategory());
                yield cat != null ? "Server: " + cat.title() : route.title();
            }
            case ADV_DETAIL -> {
                AdvancementInfo info = advCat.info(route.advKey());
                yield info != null ? info.title() : route.title();
            }
            case ADV_COMPARISON -> {
                AdvancementInfo info = advCat.info(route.advKey());
                yield info != null ? "Compare: " + info.title() : route.title();
            }
            default -> route.title();
        };
    }

    private void renderRow(Player viewer, StatsHolder holder, int slot, Object row) {
        StatsHolder.Context context = holder.context();
        Route route = holder.route();
        if (row instanceof StatKey key) {
            List<String> lore = new ArrayList<>();
            boolean server = route.mode() == Route.Mode.SERVER_CATEGORY;
            lore.add("§7" + (server ? "Server total - " : "") + route.category().valueLabel() + ": §f" + ValueFormatter.format(key, server ? context.snapshot().total(key) : context.target().value(key)));
            if (server) {
                lore.add("§7Players: all known UUIDs");
                lore.add("");
                List<Snapshot.RankedPlayer> leaders = context.snapshot().ranking(key).stream().limit(3).toList();
                leaders.forEach(player -> lore.add(placement(player, key)));
                Snapshot.RankedPlayer own = context.snapshot().position(key, viewer.getUniqueId());
                if (leaders.stream().noneMatch(player -> player.uuid().equals(viewer.getUniqueId()))) {
                    lore.add("");
                    lore.add(own == null ? "§e–. " + viewer.getName() + " – " + ValueFormatter.format(key, 0) : "§eYour rank: " + placement(own, key));
                }
                lore.add(""); lore.add("§eClick for full leaderboard");
                holder.action(slot, () -> navigate(viewer, route.child(Route.Mode.RANKING, route.category(), key, null), context));
            } else {
                lore.add("§eClick for server share and hourly rate");
                holder.action(slot, () -> navigate(viewer, route.child(Route.Mode.STATISTIC, route.category(), key, null), context));
            }
            deathExplanation(key, lore);
            lore.add("§8" + key.technicalName());
            ItemStack icon = new ItemStack(labels.icon(key));
            boolean defaultName = labels.usesItemName(key);
            holder.getInventory().setItem(slot, decorate(icon, defaultName ? null : "§b" + labels.name(key), lore));
        } else if (row instanceof Snapshot.RankedPlayer player) {
            playerHead(viewer, holder, slot, player.uuid(), player.name(), medalColor(player.rank()) + "#" + player.rank() + " " + player.name(),
                    List.of("§7Value: §f" + ValueFormatter.format(route.key(), player.value()), "§7" + medalName(player.rank()), "§eClick for player statistics", "§8" + player.uuid(), "§8" + route.key().technicalName()));
            holder.action(slot, () -> openPlayer(viewer, holder, player.uuid()));
        } else if (row instanceof Snapshot.Medals medals) {
            playerHead(viewer, holder, slot, medals.uuid(), medals.name(), "§b#" + medals.rank() + " " + medals.name(),
                    List.of("§fTotal: " + ValueFormatter.number(medals.total()), "§6Gold: " + medals.gold(), "§7Silver: " + medals.silver(), "§cBronze: " + medals.bronze(), "§eClick for individual medals", "§8" + medals.uuid()));
            holder.action(slot, () -> {
                if (canViewPlayer(viewer, medals.uuid())) {
                    navigate(viewer, route.child(Route.Mode.PROFILE, null, null, medals.uuid()), context);
                }
            });
        } else if (row instanceof MedalAward award) {
            button(holder, slot, decorate(new ItemStack(labels.icon(award.key())), labels.usesItemName(award.key()) ? null : "§b" + labels.name(award.key()),
                    List.of(medalColor(award.placement().rank()) + medalName(award.placement().rank()), "§7Value: " + ValueFormatter.format(award.key(), award.placement().value()), "§8" + award.key().technicalName(), "§eClick for full leaderboard")),
                    () -> navigate(viewer, route.child(Route.Mode.RANKING, null, award.key(), null), context));
        }
    }

    private void playerHead(Player viewer, StatsHolder holder, int slot, UUID uuid, String playerName, String title, List<String> lore) {
        holder.getInventory().setItem(slot, item(Material.PLAYER_HEAD, title, lore));
        CompletableFuture<ItemStack> resolved = heads.player(uuid, playerName);
        ItemStack ready = resolved.getNow(null);
        if (ready != null) { holder.getInventory().setItem(slot, decorate(ready, title, lore)); return; }
        resolved.thenAccept(head -> tasks.entity(viewer, () -> {
            if (current(viewer, holder)) holder.getInventory().setItem(slot, decorate(head, title, lore));
        }, () -> {}));
    }

    private void backButton(Player viewer, StatsHolder holder) {
        Route route = holder.route();
        StatsHolder.Context context = holder.context();
        boolean back = route.parent() != null || context != null && context.returnTo() != null;
        button(holder, 48, decorate(back ? heads.arrow(false) : heads.closeButton(), back ? "§eBack" : "§c✕ Close", List.of()), () -> {
            if (route.parent() != null) navigate(viewer, route.parent(), context);
            else if (context != null && context.returnTo() != null) {
                StatsHolder.ReturnPoint previous = context.returnTo();
                navigate(viewer, previous.route(), previous.context());
            } else viewer.closeInventory();
        });
    }

    private void comparisonItems(StatsHolder holder) {
        StatComparison comparison = holder.context().comparison();
        if (comparison == null) {
            holder.getInventory().setItem(45, item(Material.CHEST, "§bTotals and server share", List.of("§7Loading server comparison ...")));
            holder.getInventory().setItem(46, item(Material.CLOCK, "§bRelative to play time", List.of("§7Loading server comparison ...", "§7Your statistics are already available.")));
            return;
        }
        boolean server = holder.route().serverView();
        List<String> totals = new ArrayList<>(), rates = new ArrayList<>();
        if (comparison.unit() == null) {
            totals.add("§7These statistics use different units.");
            totals.add("§7Open an individual statistic to compare it.");
            rates.add("§7Open an individual statistic for its rate.");
        } else {
            if (!server) totals.add("§7Personal total: §f" + ValueFormatter.format(comparison.unit(), comparison.personal()));
            totals.add("§7Server total: §f" + ValueFormatter.format(comparison.unit(), comparison.server()));
            if (!server) totals.add("§7Share of server: §f" + ValueFormatter.share(comparison.personal(), comparison.server()));
            if (holder.route().category() == Category.PLAY_TIME && holder.route().key() == null)
                totals.add("§7Time played; overlapping timers are not added.");
            if (!server) rates.add("§7Personal: §f" + ValueFormatter.hourly(comparison.unit(), comparison.personal(), comparison.personalTicks()));
            rates.add("§7Server: §f" + ValueFormatter.hourly(comparison.unit(), comparison.server(), comparison.serverTicks()));
        }
        if (!server) rates.add("§7Personal play time: " + ValueFormatter.time(comparison.personalTicks()));
        rates.add("§7Combined server play time: " + ValueFormatter.time(comparison.serverTicks()));
        rates.add("§7Server rates use all players' combined play time.");
        holder.getInventory().setItem(45, item(Material.CHEST, "§bTotals and server share", totals));
        holder.getInventory().setItem(46, item(Material.CLOCK, "§bRelative to play time", rates));
    }

    private void loadComparison(Player viewer, StatsHolder holder) {
        Route route = holder.route();
        service.snapshot(false).thenCompose(snapshot -> service.compute(() -> holder.context().withSnapshot(snapshot)
                .withComparison(StatComparison.of(snapshot, holder.context().target(), route.category(), route.key(), false))))
                .whenComplete((context, error) -> tasks.entity(viewer, () -> {
                    if (!current(viewer, holder)) return;
                    if (error == null) render(viewer, route, context, holder.rows());
                    else {
                        List<String> message = List.of("§7Server comparison is unavailable.", "§7Refresh to try again; personal values remain available.");
                        holder.getInventory().setItem(45, item(Material.CHEST, "§eComparison unavailable", message));
                        holder.getInventory().setItem(46, item(Material.CLOCK, "§eComparison unavailable", message));
                    }
                }, () -> {}));
    }

    private void medalSwitch(Player viewer, StatsHolder holder) {
        List<String> destinations = new ArrayList<>();
        int next = 0;
        for (int step = 1; step <= 3; step++) {
            int rank = (holder.route().medalTier() + step - 1) % 3 + 1;
            if (MedalAward.firstIndex(holder.rows(), rank) >= 0) { next = rank; break; }
        }
        for (int rank = 1; rank <= 3; rank++) {
            int first = MedalAward.firstIndex(holder.rows(), rank);
            destinations.add(medalColor(rank) + medalName(rank) + (first < 0 ? ": none" : ": page " + (first / Page.CONTENT_SIZE + 1)));
        }
        if (next == 0) {
            holder.getInventory().setItem(52, item(Material.PAPER, "§7No medals to jump to", destinations));
            return;
        }
        int rank = next;
        int destination = MedalAward.firstIndex(holder.rows(), rank) / Page.CONTENT_SIZE;
        destinations.add("§7Click repeatedly to cycle medal types.");
        Material icon = rank == 1 ? Material.GOLD_INGOT : rank == 2 ? Material.IRON_INGOT : Material.COPPER_INGOT;
        button(holder, 52, item(icon, medalColor(rank) + "Jump to first " + medalName(rank), destinations),
                () -> render(viewer, holder.route().medalPage(rank, destination), holder.context(), holder.rows()));
    }

    private static void deathExplanation(StatKey key, List<String> lore) {
        if (key.equals(PlayerStats.UNKNOWN_DEATHS)) {
            lore.add("§7Total deaths minus deaths attributed to entities.");
            lore.add("§7Includes falls, void and other unrecorded causes.");
            lore.add("§7Vanilla does not store these causes separately.");
        }
    }

    private static String placement(Snapshot.RankedPlayer player, StatKey key) { return medalColor(player.rank()) + player.rank() + ". " + player.name() + " – " + ValueFormatter.format(key, player.value()) + (player.rank() <= 3 ? " [" + medalName(player.rank()) + "]" : ""); }
    private static String medalColor(int rank) { return rank == 1 ? "§6" : rank == 2 ? "§f" : rank == 3 ? "§c" : "§7"; }
    private static String medalName(int rank) { return rank == 1 ? "Gold" : rank == 2 ? "Silver" : rank == 3 ? "Bronze" : "No medal"; }
    private static void button(StatsHolder holder, int slot, ItemStack item, Runnable action) { holder.getInventory().setItem(slot, item); holder.action(slot, action); }
    private static ItemStack item(Material material, String name, List<String> lore) { return decorate(new ItemStack(material), name, lore); }
    private static ItemStack decorate(ItemStack item, String name, List<String> lore) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) { if (name != null) meta.setDisplayName(name); meta.setLore(lore); meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS); item.setItemMeta(meta); }
        return item;
    }

    public void close() {
        if (!TaskBridge.isFolia()) Bukkit.getOnlinePlayers().forEach(player -> {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof StatsHolder) player.closeInventory();
        });
        active.clear(); refreshTimes.clear(); heads.close();
    }
}
