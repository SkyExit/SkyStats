package de.skystats.ui;

import de.skystats.data.*;
import de.skystats.model.*;
import de.skystats.platform.TaskBridge;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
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
    private final HeadFactory heads;
    private final MenuRenderer renderer;
    private final boolean hideZeros;
    private final long refreshCooldownNanos;
    private final Map<UUID, StatsHolder> active = new ConcurrentHashMap<>();
    private final Map<UUID, Long> refreshTimes = new ConcurrentHashMap<>();

    public MenuController(Plugin plugin, TaskBridge tasks, StatsService service, StatCatalog catalog, boolean hideZeros, int cooldown) {
        this(plugin, tasks, service, null, catalog, hideZeros, cooldown);
    }

    public MenuController(Plugin plugin, TaskBridge tasks, StatsService service, AdvancementService advService,
                          StatCatalog catalog, boolean hideZeros, int cooldown) {
        this.plugin = plugin;
        this.tasks = tasks;
        this.service = service;
        this.advService = advService;
        this.advRenderer = advService == null ? null : new AdvancementMenuRenderer(advService.catalog());
        this.catalog = catalog;
        this.hideZeros = hideZeros;
        this.heads = new HeadFactory(plugin.getLogger());
        this.refreshCooldownNanos = TimeUnit.SECONDS.toNanos(cooldown);
        this.renderer = new MenuRenderer(
                tasks,
                new Labels(),
                this.heads,
                advService == null ? null : advService.catalog(),
                this.advRenderer,
                advService != null,
                new MenuRenderer.Actions() {
                    @Override public void navigate(Player viewer, Route route, StatsHolder.Context context) {
                        MenuController.this.navigate(viewer, route, context);
                    }
                    @Override public void rerender(Player viewer, Route route, StatsHolder.Context context, List<?> rows) {
                        MenuController.this.showRendered(viewer, route, context, rows);
                    }
                    @Override public void toggleScope(Player viewer, StatsHolder holder) {
                        MenuController.this.toggleScope(viewer, holder);
                    }
                    @Override public void toggleDomain(Player viewer, StatsHolder holder) {
                        MenuController.this.toggleDomain(viewer, holder);
                    }
                    @Override public void refresh(Player viewer, StatsHolder holder) {
                        MenuController.this.refresh(viewer, holder);
                    }
                    @Override public void openStatsPlayer(Player viewer, StatsHolder origin, UUID uuid) {
                        MenuController.this.openPlayer(viewer, origin, uuid);
                    }
                    @Override public void openAdvPlayer(Player viewer, StatsHolder origin, UUID uuid, Route destination) {
                        MenuController.this.openPlayerAdvancements(viewer, origin, uuid, destination);
                    }
                    @Override public void openMedalProfile(Player viewer, StatsHolder origin, UUID uuid) {
                        MenuController.this.openMedalProfile(viewer, origin, uuid);
                    }
                    @Override public void goBack(Player viewer, StatsHolder holder) {
                        MenuController.this.goBack(viewer, holder);
                    }
                    @Override public boolean current(Player viewer, StatsHolder holder) {
                        return MenuController.this.current(viewer, holder);
                    }
                }
        );
    }

    public void command(Player viewer, String targetName) {
        tasks.entity(viewer, () -> {
            heads.remember(viewer);
            StatsHolder loading = showLoading(viewer, Route.main(), null);
            CompletableFuture<UUID> target = targetName == null ? CompletableFuture.completedFuture(viewer.getUniqueId())
                    : resolveTarget(targetName);
            target.thenCompose(service::personal).thenApply(stats -> {
                if (stats == null) throw new CompletionException(new IllegalArgumentException("No statistics available yet."));
                return new StatsHolder.Context(null, stats);
            }).whenComplete((context, error) -> tasks.entity(viewer, () -> {
                if (!current(viewer, loading)) return;
                if (error != null) failure(viewer, loading, error);
                else showRendered(viewer, Route.main(), context, List.of());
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
            StatsHolder loading = showLoading(viewer, Route.advMain(), null);
            CompletableFuture<UUID> target = targetName == null ? CompletableFuture.completedFuture(viewer.getUniqueId())
                    : resolveTarget(targetName);
            target.thenCompose(advService::personal).thenApply(data -> {
                if (data == null) throw new CompletionException(new IllegalArgumentException("No advancements available yet."));
                return new StatsHolder.Context(null, null, null, null, null, data);
            }).whenComplete((context, error) -> tasks.entity(viewer, () -> {
                if (!current(viewer, loading)) return;
                if (error != null) failure(viewer, loading, error);
                else showRendered(viewer, Route.advMain(), context, advRenderer.buildRows(Route.advMain(), context, viewer.getUniqueId()));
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

    private void show(Player viewer, StatsHolder holder) {
        viewer.openInventory(holder.getInventory());
        active.put(viewer.getUniqueId(), holder);
    }

    private StatsHolder showLoading(Player viewer, Route route, StatsHolder.Context context) {
        StatsHolder holder = renderer.renderLoading(viewer, route, context);
        show(viewer, holder);
        return holder;
    }

    private void showRendered(Player viewer, Route route, StatsHolder.Context context, List<?> rows) {
        StatsHolder holder = renderer.render(viewer, route, context, rows);
        show(viewer, holder);
        if (!route.advancementView() && MenuRenderer.hasComparison(holder.route()) && holder.context().snapshot() == null) {
            loadComparison(viewer, holder);
        }
    }

    private void failure(Player viewer, StatsHolder loading, Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        String message = cause instanceof IllegalArgumentException ? cause.getMessage() : "Could not load data. Please try again.";
        if (!(cause instanceof IllegalArgumentException)) plugin.getLogger().warning("Menu request failed: " + cause);
        renderer.renderFailure(loading, message);
        viewer.sendMessage("§c" + message);
    }

    private void navigate(Player viewer, Route route, StatsHolder.Context context) {
        if (route.advancementView()) {
            navigateAdvancements(viewer, route, context);
            return;
        }
        boolean personal = route.mode() == Route.Mode.PERSONAL_CATEGORY || route.mode() == Route.Mode.STATISTIC;
        if (route.mode() == Route.Mode.MAIN) {
            if (context.target() == null) {
                loadPersonalStatsAndRender(viewer, route, context, personalUuid(viewer, context));
                return;
            }
            showRendered(viewer, route, context, List.of());
            return;
        }
        if (personal && context.target() == null) {
            loadPersonalStatsAndNavigate(viewer, route, context, personalUuid(viewer, context));
            return;
        }
        StatsHolder loading = showLoading(viewer, route, context);
        CompletableFuture<Snapshot> snapshot = !personal && (route.mode() == Route.Mode.SERVER || context.snapshot() == null)
                ? service.snapshot(false) : CompletableFuture.completedFuture(context.snapshot());
        snapshot.thenCompose(data -> service.compute(() -> {
            StatsHolder.Context ready = context.withSnapshot(data);
            if (MenuRenderer.hasComparison(route) && data != null) {
                StatKey comparisonKey = route.mode() == Route.Mode.CATEGORY_RANKING && route.category() == Category.COMBAT
                        ? Category.DAMAGE_DEALT_UNIT : route.key();
                ready = ready.withComparison(StatComparison.of(data, ready.target(), route.category(), comparisonKey, route.serverView()));
            }
            return new Prepared(ready, rows(route, ready));
        })).whenComplete((prepared, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else showRendered(viewer, route, prepared.context(), prepared.rows());
        }, () -> {}));
    }

    private void navigateAdvancements(Player viewer, Route route, StatsHolder.Context context) {
        if (advService == null || advRenderer == null) {
            viewer.sendMessage("§cAdvancements are currently unavailable.");
            return;
        }
        boolean needsServer = route.serverView();
        boolean needsTarget = !needsServer && context.advTarget() == null;
        if (!needsTarget && (!needsServer || context.advSnapshot() != null)) {
            List<?> rows = advRenderer.buildRows(route, context, viewer.getUniqueId());
            showRendered(viewer, route, context, rows);
            return;
        }
        StatsHolder loading = showLoading(viewer, route, context);
        CompletableFuture<StatsHolder.Context> future;
        if (needsTarget) {
            UUID targetUuid = personalUuid(viewer, context);
            future = advService.personal(targetUuid).thenApply(data -> {
                if (data == null) throw new IllegalArgumentException("No advancements available yet.");
                return context.withAdvTarget(data);
            });
        } else {
            future = advService.snapshot(false).thenApply(context::withAdvSnapshot);
        }
        future.thenCompose(ready -> advService.compute(() -> new Prepared(ready, advRenderer.buildRows(route, ready, viewer.getUniqueId()))))
                .whenComplete((prepared, error) -> tasks.entity(viewer, () -> {
                    if (!current(viewer, loading)) return;
                    if (error != null) failure(viewer, loading, error);
                    else showRendered(viewer, route, prepared.context(), prepared.rows());
                }, () -> {}));
    }

    private void toggleScope(Player viewer, StatsHolder holder) {
        Route route = holder.route();
        StatsHolder.Context context = holder.context();
        UUID personalUuid = personalUuid(viewer, context);

        switch (route.mode()) {
            case MAIN -> navigate(viewer, Route.server(), context);
            case SERVER -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                navigate(viewer, Route.main(), context);
            }
            case ADV_MAIN -> navigate(viewer, Route.advServer(), context);
            case ADV_SERVER -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                navigate(viewer, Route.advMain(), context);
            }
            case PERSONAL_CATEGORY -> navigate(viewer,
                    new Route(Route.Mode.SERVER_CATEGORY, route.category(), null, null, 0, Route.server()),
                    context);
            case SERVER_CATEGORY, CATEGORY_RANKING -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                navigate(viewer,
                        new Route(Route.Mode.PERSONAL_CATEGORY, route.category(), null, null, 0, Route.main()),
                        context);
            }
            case ADV_PERSONAL_CATEGORY -> {
                String serverCat = Route.MISSING_CATEGORY.equals(route.advCategory()) ? Route.ALL_CATEGORY : route.advCategory();
                navigate(viewer,
                        new Route(Route.Mode.ADV_SERVER_CATEGORY, null, null, null, 0, Route.advServer(), 0, serverCat, null, 0, 0),
                        context);
            }
            case ADV_SERVER_CATEGORY -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                navigate(viewer,
                        new Route(Route.Mode.ADV_PERSONAL_CATEGORY, null, null, personalUuid, 0, Route.advMain(), 0, route.advCategory(), null, 0, 0),
                        context);
            }
            case PROFILE -> {
                if (route.parent() != null && route.parent().mode() == Route.Mode.MEDALS) {
                    navigate(viewer, route.parent(), context);
                } else {
                    navigate(viewer, Route.server().child(Route.Mode.MEDALS, null, null, null), context);
                }
            }
            case MEDALS -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                navigate(viewer, Route.main().child(Route.Mode.PROFILE, null, null, personalUuid), context);
            }
            case ADV_LEADERBOARD -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                navigate(viewer, Route.advMain(), context);
            }
            case STATISTIC -> navigate(viewer,
                    route.replace(Route.Mode.RANKING, route.category(), route.key(), null, null, null),
                    context);
            case RANKING -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                Category category = route.category() != null ? route.category() : findCategory(route.key());
                navigate(viewer,
                        route.replace(Route.Mode.STATISTIC, category, route.key(), null, null, null),
                        context);
            }
            case ADV_DETAIL -> {
                StatsHolder.ReturnPoint back = context.returnTo();
                if (back != null && back.route().mode() == Route.Mode.ADV_COMPARISON
                        && Objects.equals(back.route().advKey(), route.advKey())) {
                    navigate(viewer, back.route(), back.context());
                } else {
                    navigate(viewer,
                            route.replace(Route.Mode.ADV_COMPARISON, null, null, null, route.advCategory(), route.advKey()),
                            context);
                }
            }
            case ADV_COMPARISON -> {
                if (!canViewPlayer(viewer, personalUuid)) return;
                navigate(viewer,
                        route.replace(Route.Mode.ADV_DETAIL, null, null, personalUuid, route.advCategory(), route.advKey()),
                        context);
            }
        }
    }

    private void toggleDomain(Player viewer, StatsHolder holder) {
        Route route = holder.route();
        StatsHolder.Context context = holder.context();
        if (route.advancementView()) {
            if (route.serverView()) {
                navigate(viewer, Route.server(), context);
                return;
            }
            UUID uuid = personalUuid(viewer, context);
            if (!canViewPlayer(viewer, uuid)) return;
            if (context.target() != null && context.target().uuid().equals(uuid)) {
                showRendered(viewer, Route.main(), context, List.of());
                return;
            }
            loadPersonalStatsAndRender(viewer, Route.main(), context, uuid);
            return;
        }
        if (advService == null || advRenderer == null) {
            viewer.sendMessage("§cAdvancements are currently unavailable.");
            return;
        }
        if (route.serverView()) {
            navigate(viewer, Route.advServer(), context);
            return;
        }
        UUID uuid = personalUuid(viewer, context);
        if (!canViewPlayer(viewer, uuid)) return;
        if (context.advTarget() != null && context.advTarget().uuid().equals(uuid)) {
            showRendered(viewer, Route.advMain(), context, advRenderer.buildRows(Route.advMain(), context, viewer.getUniqueId()));
            return;
        }
        StatsHolder loading = showLoading(viewer, Route.advMain(), context);
        advService.personal(uuid).whenComplete((target, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (target == null) failure(viewer, loading, new IllegalArgumentException("No advancements available yet."));
            else {
                StatsHolder.Context next = context.withAdvTarget(target);
                showRendered(viewer, Route.advMain(), next, advRenderer.buildRows(Route.advMain(), next, viewer.getUniqueId()));
            }
        }, () -> {}));
    }

    private void goBack(Player viewer, StatsHolder holder) {
        Route route = holder.route();
        StatsHolder.Context context = holder.context();
        if (route.parent() != null) navigate(viewer, route.parent(), context);
        else if (context != null && context.returnTo() != null) {
            StatsHolder.ReturnPoint previous = context.returnTo();
            navigate(viewer, previous.route(), previous.context());
        } else {
            viewer.closeInventory();
        }
    }

    private void loadPersonalStatsAndRender(Player viewer, Route route, StatsHolder.Context context, UUID uuid) {
        StatsHolder loading = showLoading(viewer, route, context);
        service.personal(uuid).whenComplete((stats, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (stats == null) failure(viewer, loading, new IllegalArgumentException("No statistics available yet."));
            else showRendered(viewer, route, context.withTarget(stats), List.of());
        }, () -> {}));
    }

    private void loadPersonalStatsAndNavigate(Player viewer, Route route, StatsHolder.Context context, UUID uuid) {
        StatsHolder loading = showLoading(viewer, route, context);
        service.personal(uuid).whenComplete((stats, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (stats == null) failure(viewer, loading, new IllegalArgumentException("No statistics available yet."));
            else navigate(viewer, route, context.withTarget(stats));
        }, () -> {}));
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
        StatsHolder loading = showLoading(viewer, destination, pending);
        StatsHolder.Context readyBase = pending;
        advService.personal(uuid).whenComplete((target, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (target == null) failure(viewer, loading, new IllegalArgumentException("No advancements available yet."));
            else {
                StatsHolder.Context next = readyBase.withAdvTarget(target);
                showRendered(viewer, destination, next, advRenderer.buildRows(destination, next, viewer.getUniqueId()));
            }
        }, () -> {}));
    }

    private void openPlayer(Player viewer, StatsHolder origin, UUID uuid) {
        if (!canViewPlayer(viewer, uuid)) return;
        StatsHolder.ReturnPoint returnTo = new StatsHolder.ReturnPoint(origin.route(), origin.context());
        StatsHolder.Context pending = new StatsHolder.Context(null, origin.context().target(), returnTo, null,
                origin.context().advSnapshot(), null);
        StatsHolder loading = showLoading(viewer, Route.main(), pending);
        service.personal(uuid).whenComplete((target, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else if (target == null) failure(viewer, loading, new IllegalArgumentException("No statistics available yet."));
            else showRendered(viewer, Route.main(),
                    new StatsHolder.Context(null, target, returnTo, null, origin.context().advSnapshot(), null), List.of());
        }, () -> {}));
    }

    private void openMedalProfile(Player viewer, StatsHolder origin, UUID uuid) {
        if (!canViewPlayer(viewer, uuid)) return;
        navigate(viewer, origin.route().child(Route.Mode.PROFILE, null, null, uuid), origin.context());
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
            case CATEGORY_RANKING -> snapshot.categoryRanking(route.category());
            case RANKING -> snapshot.ranking(route.key());
            case MEDALS -> snapshot.medals();
            case PROFILE -> MedalAward.forPlayer(snapshot, route.subject());
            default -> List.of();
        };
    }

    private void refresh(Player viewer, StatsHolder holder) {
        long now = System.nanoTime();
        Long previous = refreshTimes.get(viewer.getUniqueId());
        if (previous != null && now - previous < refreshCooldownNanos) {
            viewer.sendMessage("§ePlease wait before refreshing again.");
            return;
        }
        refreshTimes.put(viewer.getUniqueId(), now);
        Route route = holder.route();
        StatsHolder.Context previousContext = holder.context();
        StatsHolder loading = showLoading(viewer, route, previousContext);
        if (route.advancementView()) {
            if (advService == null) {
                failure(viewer, loading, new IllegalArgumentException("Advancements are unavailable."));
                return;
            }
            CompletableFuture<StatsHolder.Context> refreshed = route.serverView()
                    ? advService.snapshot(true).thenApply(previousContext::withAdvSnapshot)
                    : advService.personal(personalUuid(viewer, previousContext)).thenApply(target -> {
                        if (target == null) throw new IllegalArgumentException("No advancements available yet.");
                        return previousContext.withAdvTarget(target);
                    });
            refreshed.whenComplete((context, error) -> tasks.entity(viewer, () -> {
                if (!current(viewer, loading)) return;
                if (error != null) failure(viewer, loading, error);
                else navigate(viewer, route, context);
            }, () -> {}));
            return;
        }
        CompletableFuture<StatsHolder.Context> refreshed = route.serverView() || route.mode() == Route.Mode.PROFILE
                ? service.snapshot(true).thenApply(previousContext::withSnapshot)
                : service.personal(personalUuid(viewer, previousContext)).thenApply(target -> {
                    if (target == null) throw new IllegalArgumentException("No statistics available yet.");
                    return previousContext.withTarget(target).withSnapshot(null);
                });
        if (MenuRenderer.hasComparison(route) && !route.serverView()) {
            service.snapshot(true).exceptionally(error -> null);
        }
        refreshed.whenComplete((context, error) -> tasks.entity(viewer, () -> {
            if (!current(viewer, loading)) return;
            if (error != null) failure(viewer, loading, error);
            else navigate(viewer, route, context);
        }, () -> {}));
    }

    private void loadComparison(Player viewer, StatsHolder holder) {
        Route route = holder.route();
        service.snapshot(false).thenCompose(snapshot -> service.compute(() -> holder.context().withSnapshot(snapshot)
                .withComparison(StatComparison.of(snapshot, holder.context().target(), route.category(), route.key(), false))))
                .whenComplete((context, error) -> tasks.entity(viewer, () -> {
                    if (!current(viewer, holder)) return;
                    if (error == null) showRendered(viewer, route, context, holder.rows());
                    else holder.getInventory().setItem(MenuLayout.SLOT_INFO, renderer.comparisonUnavailableCard());
                }, () -> {}));
    }

    private UUID personalUuid(Player viewer, StatsHolder.Context context) {
        return context != null && context.targetUuid() != null ? context.targetUuid() : viewer.getUniqueId();
    }

    private static Category findCategory(StatKey key) {
        if (key == null) return null;
        for (Category category : Category.values()) {
            if (category.contains(key)) return category;
        }
        return null;
    }

    public void close() {
        if (!TaskBridge.isFolia()) Bukkit.getOnlinePlayers().forEach(player -> {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof StatsHolder) player.closeInventory();
        });
        active.clear();
        refreshTimes.clear();
        heads.close();
    }
}
