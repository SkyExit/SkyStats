package de.skystats.ui;

import de.skystats.data.*;
import de.skystats.model.*;
import de.skystats.platform.TaskBridge;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.*;
import org.mockito.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuControllerTest {
    private static final StatKey STONE = new StatKey("minecraft:mined", "minecraft:stone");
    private final StatsService service = mock(StatsService.class);
    private final TaskBridge tasks = mock(TaskBridge.class);
    private final Map<UUID, PlayerStats> profiles = new HashMap<>();
    private MockedStatic<Bukkit> bukkit;
    private MockedConstruction<HeadFactory> headFactory;
    private MenuController menus;

    @BeforeEach void setup() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getItemFactory).thenReturn(mock(ItemFactory.class));
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), eq(54), anyString())).thenAnswer(call -> {
            Inventory inventory = mock(Inventory.class);
            when(inventory.getHolder()).thenReturn(call.getArgument(0));
            return inventory;
        });
        headFactory = mockConstruction(HeadFactory.class, (head, context) -> {
            when(head.arrow(anyBoolean())).thenAnswer(call -> new ItemStack(Material.PLAYER_HEAD));
            when(head.closeButton()).thenAnswer(call -> new ItemStack(Material.PLAYER_HEAD));
            when(head.player(any(), any())).thenAnswer(call -> CompletableFuture.completedFuture(new ItemStack(Material.PLAYER_HEAD)));
        });
        doAnswer(call -> { ((Runnable) call.getArgument(1)).run(); return null; }).when(tasks).entity(any(), any(), any());
        when(service.compute(any())).thenAnswer(call -> CompletableFuture.completedFuture(((Supplier<?>) call.getArgument(0)).get()));
        when(service.personal(any())).thenAnswer(call -> CompletableFuture.completedFuture(profiles.get(call.getArgument(0))));
        for (int i = 0; i < 45; i++) {
            UUID id = UUID.randomUUID(); profiles.put(id, new PlayerStats(id, "P" + i, Map.of(STONE, 100L - i)));
        }
        useSnapshot(Snapshot.aggregate(profiles, List.of()));
        Plugin plugin = mock(Plugin.class); when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        menus = new MenuController(plugin, tasks, service, new StatCatalog(), true, 1);
    }
    @AfterEach void close() { headFactory.close(); bukkit.close(); }

    private void useSnapshot(Snapshot snapshot) { when(service.snapshot(anyBoolean())).thenReturn(CompletableFuture.completedFuture(snapshot)); }
    private Player viewer() {
        Player player = mock(Player.class); UUID id = UUID.randomUUID();
        profiles.put(id, new PlayerStats(id, "Viewer", Map.of(STONE, 5L)));
        when(player.getUniqueId()).thenReturn(id); when(player.getName()).thenReturn("Viewer");
        when(player.isOnline()).thenReturn(true); when(player.hasPermission("stats.others")).thenReturn(true);
        AtomicReference<Inventory> current = new AtomicReference<>(mock(Inventory.class));
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenAnswer(call -> current.get());
        when(player.getOpenInventory()).thenReturn(view);
        doAnswer(call -> { current.set(call.getArgument(0)); return view; }).when(player).openInventory(any(Inventory.class));
        doAnswer(call -> { current.set(mock(Inventory.class)); return null; }).when(player).closeInventory();
        return player;
    }
    private StatsHolder holder(Player player) { return (StatsHolder) player.getOpenInventory().getTopInventory().getHolder(); }
    private void click(Player player, int slot) { menus.click(player, holder(player), slot); }
    private void assertUnifiedFooter(Player player) {
        StatsHolder h = holder(player);
        assertNotNull(h.action(MenuLayout.SLOT_BACK), "Back/Close action missing on " + h.route().mode());
        assertNotNull(h.action(MenuLayout.SLOT_SCOPE), "Scope action missing on " + h.route().mode());
        assertNotNull(h.action(MenuLayout.SLOT_REFRESH), "Refresh action missing on " + h.route().mode());
        verify(h.getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_INFO), argThat(item -> item != null && item.getType() != Material.GRAY_STAINED_GLASS_PANE));
        verify(h.getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_PAGE), argThat(item -> item != null && item.getType() == Material.PAPER));
    }
    private void ranking(Player player) {
        menus.command(player, null); click(player, MenuLayout.SLOT_SCOPE);
        click(player, MenuLayout.slot(Category.MINED)); click(player, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.RANKING, holder(player).route().mode());
    }

    @Test void twoViewersReturnToTheirOwnLeaderboardAndPageAfterProfileNavigationAndRefresh() {
        Player first = viewer(), second = viewer(); ranking(first); ranking(second);
        click(first, MenuLayout.SLOT_NEXT);
        Route firstOrigin = holder(first).route(), secondOrigin = holder(second).route();
        UUID firstTarget = ((Snapshot.RankedPlayer) holder(first).rows().get(35)).uuid();
        UUID secondTarget = ((Snapshot.RankedPlayer) holder(second).rows().get(0)).uuid();
        click(first, MenuLayout.contentSlot(0)); click(second, MenuLayout.contentSlot(0));
        assertEquals(firstTarget, holder(first).context().target().uuid());
        assertEquals(secondTarget, holder(second).context().target().uuid());
        assertEquals(Route.Mode.MAIN, holder(first).route().mode());
        click(first, MenuLayout.slot(Category.MINED)); click(first, MenuLayout.SLOT_BACK); click(first, MenuLayout.SLOT_REFRESH);
        assertEquals(firstTarget, holder(first).context().target().uuid());
        click(first, MenuLayout.SLOT_BACK); click(second, MenuLayout.SLOT_BACK);
        assertEquals(firstOrigin, holder(first).route());
        assertEquals(secondOrigin, holder(second).route());
        assertEquals(1, holder(first).route().page()); assertEquals(0, holder(second).route().page());
    }

    @Test void profileClicksRespectOtherPlayerPermissionAndLateLoadsDoNotReopenClosedMenus() {
        Player player = viewer(); ranking(player);
        StatsHolder ranking = holder(player);
        when(player.hasPermission("stats.others")).thenReturn(false);
        click(player, MenuLayout.contentSlot(0)); assertSame(ranking, holder(player));
        verify(player).sendMessage("§cYou do not have permission to view other players' statistics.");
        when(player.hasPermission("stats.others")).thenReturn(true);
        Snapshot.RankedPlayer row = (Snapshot.RankedPlayer) ranking.rows().get(0);
        CompletableFuture<PlayerStats> pending = new CompletableFuture<>(); when(service.personal(row.uuid())).thenReturn(pending);
        click(player, MenuLayout.contentSlot(0));
        StatsHolder loading = holder(player); menus.closed(player, loading); player.closeInventory();
        pending.complete(profiles.get(row.uuid()));
        assertNull(holder(player));
    }

    @Test void categoryAndItemComparisonsAreLazyAndRetainTheirBackRoute() {
        Player player = viewer(); menus.command(player, null);
        verify(service, never()).snapshot(anyBoolean());
        assertNull(holder(player).context().comparison());
        assertUnifiedFooter(player);
        click(player, MenuLayout.slot(Category.MINED));
        assertEquals(5, holder(player).context().comparison().personal());
        assertEquals(3515, holder(player).context().comparison().server());
        assertUnifiedFooter(player);
        Route category = holder(player).route();
        click(player, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.STATISTIC, holder(player).route().mode());
        assertEquals(STONE, holder(player).context().comparison().unit());
        assertUnifiedFooter(player);
        click(player, MenuLayout.SLOT_BACK); assertEquals(category, holder(player).route());
    }

    @Test void medalSwitchCyclesAllTiersEvenWhenTheirFirstAwardsShareOnePage() {
        Player player = viewer(); UUID target = player.getUniqueId(), b = UUID.randomUUID(), c = UUID.randomUUID();
        StatKey gold = new StatKey("minecraft:mined", "minecraft:gold_ore"), silver = new StatKey("minecraft:mined", "minecraft:iron_ore"), bronze = new StatKey("minecraft:mined", "minecraft:copper_ore");
        profiles.put(target, new PlayerStats(target, "Viewer", Map.of(gold, 10L, silver, 5L, bronze, 1L)));
        useSnapshot(Snapshot.aggregate(Map.of(target, profiles.get(target), b, new PlayerStats(b, "B", Map.of(silver, 6L, bronze, 3L)),
                c, new PlayerStats(c, "C", Map.of(bronze, 2L))), List.of()));
        menus.command(player, null); click(player, MenuLayout.CENTER);
        assertEquals(Route.Mode.PROFILE, holder(player).route().mode());
        assertUnifiedFooter(player);
        for (int rank : new int[] {1, 2, 3, 1}) {
            click(player, MenuLayout.SLOT_PRIMARY_ACTION); assertEquals(rank, holder(player).route().medalTier());
            assertEquals(0, holder(player).route().page());
        }
    }

    @Test void medalLeaderboardOpensIndividualAwardsAndReturnsToTheSamePage() {
        StatKey diamond = new StatKey("minecraft:mined", "minecraft:diamond_ore");
        profiles.replaceAll((uuid, stats) -> new PlayerStats(uuid, stats.name(), Map.of(STONE, stats.value(STONE), diamond, 10L)));
        useSnapshot(Snapshot.aggregate(profiles, List.of()));
        Player player = viewer(); menus.command(player, null); click(player, MenuLayout.SLOT_SCOPE); click(player, MenuLayout.CENTER);
        click(player, MenuLayout.SLOT_NEXT);
        StatsHolder ranking = holder(player);
        assertEquals(1, ranking.route().page());
        assertUnifiedFooter(player);
        Snapshot.Medals row = (Snapshot.Medals) ranking.rows().get(Page.CONTENT_SIZE);
        int firstSlot = MenuLayout.contentSlot(0);

        when(player.hasPermission("stats.others")).thenReturn(false);
        click(player, firstSlot);
        assertSame(ranking, holder(player));
        when(player.hasPermission("stats.others")).thenReturn(true);

        click(player, firstSlot);
        StatsHolder profile = holder(player);
        assertEquals(Route.Mode.PROFILE, profile.route().mode());
        assertEquals(row.uuid(), profile.route().subject());
        assertEquals(List.of(new MedalAward(diamond, new Snapshot.RankedPlayer(row.uuid(), row.name(), 10L, 1))), profile.rows());
        verify(service, never()).personal(row.uuid());

        // Scope switch on PROFILE opened from MEDALS returns to the exact MEDALS page.
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(ranking.route(), holder(player).route());

        // Re-open PROFILE and verify Back also returns to the exact MEDALS page.
        click(player, firstSlot);
        click(player, MenuLayout.SLOT_BACK);
        assertEquals(ranking.route(), holder(player).route());
    }

    @Test void personalCategoriesStayUsableWhileServerComparisonIsPendingOrFails() {
        Player player = viewer(); CompletableFuture<Snapshot> pending = new CompletableFuture<>();
        when(service.snapshot(anyBoolean())).thenReturn(pending);
        menus.command(player, null); click(player, MenuLayout.slot(Category.MINED));
        assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());
        assertEquals(List.of(STONE), holder(player).rows());
        assertNull(holder(player).context().comparison());
        click(player, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.STATISTIC, holder(player).route().mode());
        StatsHolder details = holder(player);
        pending.completeExceptionally(new IllegalStateException("Server unavailable"));
        assertSame(details, holder(player));
        click(player, MenuLayout.SLOT_BACK); assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());
    }

    @Test void scopeToggleInCategoryAndDetailAvoidsBackPingPong() {
        Player player = viewer();
        menus.command(player, null);
        click(player, MenuLayout.slot(Category.MINED));
        assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());

        // Toggle category scope multiple times: PERSONAL <-> SERVER
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.SERVER_CATEGORY, holder(player).route().mode());
        assertEquals(Category.MINED, holder(player).route().category());
        assertUnifiedFooter(player);
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.SERVER_CATEGORY, holder(player).route().mode());

        // Back from SERVER_CATEGORY goes to SERVER hub, not ping-ponging to PERSONAL_CATEGORY.
        click(player, MenuLayout.SLOT_BACK);
        assertEquals(Route.Mode.SERVER, holder(player).route().mode());
        assertUnifiedFooter(player);

        // From SERVER hub, toggle scope goes to MAIN hub.
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.MAIN, holder(player).route().mode());

        // Statistic <-> Ranking scope toggle preserves parent category.
        click(player, MenuLayout.slot(Category.MINED));
        click(player, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.STATISTIC, holder(player).route().mode());
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.RANKING, holder(player).route().mode());
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.STATISTIC, holder(player).route().mode());
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.RANKING, holder(player).route().mode());
        click(player, MenuLayout.SLOT_BACK);
        assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());
        assertEquals(Category.MINED, holder(player).route().category());
    }

    @Test void categoryPlayerLeaderboardRanksByCategoryTotalPaginatesAndNavigatesCleanly() {
        StatKey dirt = new StatKey("minecraft:mined", "minecraft:dirt");
        StatKey damageDealt = new StatKey("minecraft:custom", "minecraft:damage_dealt");
        StatKey damageTaken = new StatKey("minecraft:custom", "minecraft:damage_taken");
        Map<UUID, PlayerStats> updated = new HashMap<>();
        for (int i = 0; i < 45; i++) {
            UUID id = UUID.randomUUID();
            long stoneVal = i == 0 ? 100L : 50L - i;
            long dirtVal = i == 1 ? 200L : 1L;
            updated.put(id, new PlayerStats(id, "C" + i, Map.of(
                    STONE, stoneVal,
                    dirt, dirtVal,
                    damageDealt, 10L + i,
                    damageTaken, 500L)));
        }
        profiles.clear();
        profiles.putAll(updated);
        useSnapshot(Snapshot.aggregate(profiles, List.of()));

        Player player = viewer();
        menus.command(player, null);
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.SERVER, holder(player).route().mode());

        // Enter SERVER_CATEGORY for MINED and verify Player ranking button at slot 51.
        click(player, MenuLayout.slot(Category.MINED));
        assertEquals(Route.Mode.SERVER_CATEGORY, holder(player).route().mode());
        verify(holder(player).getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_PRIMARY_ACTION),
                argThat(item -> item != null && item.getType() == Material.PLAYER_HEAD));

        // Open CATEGORY_RANKING: C1 (49 + 200 = 249) must beat C0 (100 + 1 = 101).
        click(player, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.CATEGORY_RANKING, holder(player).route().mode());
        assertEquals(Category.MINED, holder(player).route().category());
        assertUnifiedFooter(player);
        Snapshot.RankedPlayer first = (Snapshot.RankedPlayer) holder(player).rows().get(0);
        assertEquals("C1", first.name());
        assertEquals(249L, first.value());
        assertEquals(1, first.rank());
        verify(holder(player).getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_PRIMARY_ACTION),
                argThat(item -> item != null && item.getType() == Material.valueOf(Category.MINED.icon())));

        // Paginate to page 1, click player respecting stats.others, return to exact page.
        click(player, MenuLayout.SLOT_NEXT);
        assertEquals(1, holder(player).route().page());
        Route page1 = holder(player).route();
        Snapshot.RankedPlayer targetRow = (Snapshot.RankedPlayer) holder(player).rows().get(Page.CONTENT_SIZE);
        when(player.hasPermission("stats.others")).thenReturn(false);
        click(player, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.CATEGORY_RANKING, holder(player).route().mode());
        when(player.hasPermission("stats.others")).thenReturn(true);

        click(player, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.MAIN, holder(player).route().mode());
        assertEquals(targetRow.uuid(), holder(player).context().target().uuid());
        click(player, MenuLayout.SLOT_BACK);
        assertEquals(page1, holder(player).route());

        // Refresh keeps player on CATEGORY_RANKING.
        click(player, MenuLayout.SLOT_REFRESH);
        assertEquals(Route.Mode.CATEGORY_RANKING, holder(player).route().mode());
        assertEquals(Category.MINED, holder(player).route().category());

        // Toggle back to SERVER_CATEGORY via slot 51; Back must go directly to SERVER (no ping-pong).
        click(player, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.SERVER_CATEGORY, holder(player).route().mode());
        click(player, MenuLayout.SLOT_BACK);
        assertEquals(Route.Mode.SERVER, holder(player).route().mode());

        // Scope switch on CATEGORY_RANKING switches cleanly to PERSONAL_CATEGORY.
        click(player, MenuLayout.slot(Category.MINED));
        click(player, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.CATEGORY_RANKING, holder(player).route().mode());
        click(player, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());
        assertEquals(Category.MINED, holder(player).route().category());

        // COMBAT keeps unit() == null on SERVER_CATEGORY, uses DAMAGE_DEALT_UNIT on CATEGORY_RANKING.
        click(player, MenuLayout.SLOT_BACK);
        click(player, MenuLayout.SLOT_SCOPE);
        click(player, MenuLayout.slot(Category.COMBAT));
        assertEquals(Route.Mode.SERVER_CATEGORY, holder(player).route().mode());
        assertNull(holder(player).context().comparison().unit());
        click(player, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.CATEGORY_RANKING, holder(player).route().mode());
        assertEquals(Category.DAMAGE_DEALT_UNIT, holder(player).context().comparison().unit());
    }

    @Test void personalCategoryAlwaysShowsPlayerRankingButtonAndNavigatesCleanly() {
        Player player = viewer();
        CompletableFuture<Snapshot> pending = new CompletableFuture<>();
        when(service.snapshot(anyBoolean())).thenReturn(pending);

        menus.command(player, null);
        click(player, MenuLayout.slot(Category.MINED));
        assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());
        assertNotNull(holder(player).action(MenuLayout.SLOT_PRIMARY_ACTION));
        verify(holder(player).getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_PRIMARY_ACTION),
                argThat(item -> item != null && item.getType() == Material.PLAYER_HEAD));

        // Once the lazy snapshot resolves, the button stays present and clickable with updated data.
        Snapshot snapshot = Snapshot.aggregate(profiles, List.of());
        pending.complete(snapshot);
        assertEquals(Route.Mode.PERSONAL_CATEGORY, holder(player).route().mode());
        assertNotNull(holder(player).action(MenuLayout.SLOT_PRIMARY_ACTION));
        verify(holder(player).getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_PRIMARY_ACTION),
                argThat(item -> item != null && item.getType() == Material.PLAYER_HEAD));

        Route personalRoute = holder(player).route();
        click(player, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.CATEGORY_RANKING, holder(player).route().mode());
        assertEquals(Category.MINED, holder(player).route().category());

        // Back from CATEGORY_RANKING returns directly to the originating PERSONAL_CATEGORY route.
        click(player, MenuLayout.SLOT_BACK);
        assertEquals(personalRoute, holder(player).route());

        // Re-open CATEGORY_RANKING and switch to SERVER_CATEGORY via slot 51; Back returns to SERVER (no ping-pong).
        click(player, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.CATEGORY_RANKING, holder(player).route().mode());
        click(player, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.SERVER_CATEGORY, holder(player).route().mode());
        click(player, MenuLayout.SLOT_BACK);
        assertEquals(Route.Mode.SERVER, holder(player).route().mode());
    }
}
