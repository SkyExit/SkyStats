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
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdvancementMenuTest {
    private static final StatKey STONE = new StatKey("minecraft:mined", "minecraft:stone");
    private final StatsService statsService = mock(StatsService.class);
    private final AdvancementService advService = mock(AdvancementService.class);
    private final TaskBridge tasks = mock(TaskBridge.class);
    private final Map<UUID, PlayerStats> statsProfiles = new HashMap<>();
    private final Map<UUID, PlayerAdvancements> advProfiles = new HashMap<>();
    private MockedStatic<Bukkit> bukkit;
    private MockedConstruction<HeadFactory> headFactory;
    private MenuController menus;
    private AdvancementCatalog advCatalog;
    private AdvancementInfo rootAdv, stoneAdv, biomesAdv;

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

        rootAdv = new AdvancementInfo("minecraft:story/root", "minecraft:story/root", null,
                "Minecraft", "The heart and story of the game", Material.GRASS_BLOCK, null, AdvancementFrame.TASK,
                false, false, false, true, 0f, 0f, List.of("tick"), List.of(List.of("tick")), 0, List.of(), List.of());
        stoneAdv = new AdvancementInfo("minecraft:story/mine_stone", "minecraft:story/root", "minecraft:story/root",
                "Stone Age", "Mine stone with your new pickaxe", Material.WOODEN_PICKAXE, null, AdvancementFrame.TASK,
                false, true, true, false, 1f, 0f, List.of("get_stone"), List.of(List.of("get_stone")), 0, List.of(), List.of());
        biomesAdv = new AdvancementInfo("minecraft:story/biomes", "minecraft:story/root", "minecraft:story/root",
                "Explorer", "Visit biomes", Material.DIAMOND_BOOTS, null, AdvancementFrame.CHALLENGE,
                false, true, true, false, 2f, 0f, List.of("plains", "forest", "desert"),
                List.of(List.of("plains"), List.of("forest"), List.of("desert")), 500, List.of(), List.of());
        advCatalog = new AdvancementCatalog(List.of(rootAdv, stoneAdv, biomesAdv), Map.of("biome.minecraft.plains", "Plains"));

        when(statsService.compute(any())).thenAnswer(call -> CompletableFuture.completedFuture(((Supplier<?>) call.getArgument(0)).get()));
        when(statsService.personal(any())).thenAnswer(call -> CompletableFuture.completedFuture(statsProfiles.get(call.getArgument(0))));
        when(advService.compute(any())).thenAnswer(call -> CompletableFuture.completedFuture(((Supplier<?>) call.getArgument(0)).get()));
        when(advService.personal(any())).thenAnswer(call -> CompletableFuture.completedFuture(advProfiles.get(call.getArgument(0))));
        when(advService.catalog()).thenReturn(advCatalog);

        Plugin plugin = mock(Plugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        menus = new MenuController(plugin, tasks, statsService, advService, new StatCatalog(), true, 1);
    }

    @AfterEach void close() { headFactory.close(); bukkit.close(); }

    private Player viewer(String name) {
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        statsProfiles.put(id, new PlayerStats(id, name, Map.of(STONE, 10L)));
        advProfiles.put(id, new PlayerAdvancements(id, name, Map.of(
                stoneAdv.key(), new AdvancementProgressData(true, Map.of("get_stone", Instant.parse("2026-01-01T10:00:00Z")), null),
                biomesAdv.key(), new AdvancementProgressData(false, Map.of("plains", Instant.parse("2026-01-02T10:00:00Z")), null)
        )));
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission("stats.others")).thenReturn(true);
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
        assertNotNull(h.action(MenuLayout.SLOT_BACK), "Back/Close missing on " + h.route().mode());
        assertNotNull(h.action(MenuLayout.SLOT_SCOPE), "Scope missing on " + h.route().mode());
        assertNotNull(h.action(MenuLayout.SLOT_REFRESH), "Refresh missing on " + h.route().mode());
        verify(h.getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_INFO), argThat(item -> item != null && item.getType() != Material.GRAY_STAINED_GLASS_PANE));
        verify(h.getInventory(), atLeastOnce()).setItem(eq(MenuLayout.SLOT_PAGE), argThat(item -> item != null && item.getType() == Material.PAPER));
    }

    @Test void switchesBetweenStatsAndAdvancementsForSelfAndOtherPlayers() {
        Player me = viewer("Viewer");
        UUID otherId = UUID.randomUUID();
        statsProfiles.put(otherId, new PlayerStats(otherId, "Other", Map.of(STONE, 50L)));
        advProfiles.put(otherId, new PlayerAdvancements(otherId, "Other", Map.of()));
        PlayerDirectory dir = mock(PlayerDirectory.class);
        when(statsService.names()).thenReturn(dir);
        when(dir.find("Other")).thenReturn(List.of(otherId));

        // Own /stats -> Advancements -> Statistics via SLOT_PRIMARY_ACTION (51)
        menus.command(me, null);
        assertEquals(Route.Mode.MAIN, holder(me).route().mode());
        assertUnifiedFooter(me);
        click(me, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.ADV_MAIN, holder(me).route().mode());
        assertEquals(me.getUniqueId(), holder(me).context().advTarget().uuid());
        assertUnifiedFooter(me);
        click(me, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.MAIN, holder(me).route().mode());
        assertEquals(me.getUniqueId(), holder(me).context().target().uuid());

        // /stats Other -> Other's Advancements -> Other's Statistics
        menus.command(me, "Other");
        assertEquals(otherId, holder(me).context().target().uuid());
        click(me, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.ADV_MAIN, holder(me).route().mode());
        assertEquals(otherId, holder(me).context().advTarget().uuid());
        click(me, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.MAIN, holder(me).route().mode());
        assertEquals(otherId, holder(me).context().target().uuid());
    }

    @Test void navigatesCategoriesMissingFirstDetailComparisonAndLeaderboard() {
        Player me = viewer("Viewer");
        UUID earlyId = UUID.randomUUID();
        advProfiles.put(earlyId, new PlayerAdvancements(earlyId, "Early", Map.of(
                stoneAdv.key(), new AdvancementProgressData(true, Map.of("get_stone", Instant.parse("2025-12-01T10:00:00Z")), null),
                biomesAdv.key(), new AdvancementProgressData(false, Map.of("plains", Instant.EPOCH, "forest", Instant.EPOCH), null)
        )));
        AdvancementSnapshot snapshot = AdvancementSnapshot.aggregate(advCatalog.advancements(), advProfiles, List.of());
        when(advService.snapshot(anyBoolean())).thenReturn(CompletableFuture.completedFuture(snapshot));

        menus.advancementsCommand(me, null);
        assertEquals(Route.Mode.ADV_MAIN, holder(me).route().mode());
        assertUnifiedFooter(me);
        verify(advService, never()).snapshot(anyBoolean());

        // Open Minecraft category -> open Explorer detail (missing criteria listed first)
        click(me, MenuLayout.ADVANCEMENT_SLOTS[0]);
        assertEquals(Route.Mode.ADV_PERSONAL_CATEGORY, holder(me).route().mode());
        assertEquals(3, holder(me).rows().size());
        assertUnifiedFooter(me);
        click(me, MenuLayout.contentSlot(2));
        assertEquals(Route.Mode.ADV_DETAIL, holder(me).route().mode());
        assertUnifiedFooter(me);
        List<AdvancementMenuRenderer.CriterionRow> crits = (List<AdvancementMenuRenderer.CriterionRow>) holder(me).rows();
        assertFalse(crits.get(0).awarded());
        assertFalse(crits.get(1).awarded());
        assertTrue(crits.get(2).awarded());

        // Open server comparison from detail via universal Scope switch (47)
        click(me, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.ADV_COMPARISON, holder(me).route().mode());
        assertUnifiedFooter(me);
        List<AdvancementSnapshot.PlayerComparison> cmp = (List<AdvancementSnapshot.PlayerComparison>) holder(me).rows();
        assertEquals(List.of("Early", "Viewer"), cmp.stream().map(AdvancementSnapshot.PlayerComparison::name).toList());

        // Click Early -> opens Early's detail -> Back returns to comparison
        Route cmpRoute = holder(me).route();
        click(me, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.ADV_DETAIL, holder(me).route().mode());
        assertEquals(earlyId, holder(me).context().advTarget().uuid());
        click(me, MenuLayout.SLOT_BACK);
        assertEquals(cmpRoute, holder(me).route());

        // Also verify Scope switch from player detail opened from comparison restores comparison cleanly
        click(me, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.ADV_DETAIL, holder(me).route().mode());
        click(me, MenuLayout.SLOT_SCOPE);
        assertEquals(cmpRoute, holder(me).route());

        // Switch to server main via Scope (47) -> open leaderboard via CENTER (22) -> click player -> Back
        menus.advancementsCommand(me, null);
        click(me, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.ADV_SERVER, holder(me).route().mode());
        assertUnifiedFooter(me);
        click(me, MenuLayout.CENTER);
        assertEquals(Route.Mode.ADV_LEADERBOARD, holder(me).route().mode());
        assertUnifiedFooter(me);
        Route boardRoute = holder(me).route();
        click(me, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.ADV_MAIN, holder(me).route().mode());
        click(me, MenuLayout.SLOT_BACK);
        assertEquals(boardRoute, holder(me).route());
    }

    @Test void crossDomainFromLeaderboardPlayerPreservesReturnTo() {
        Player me = viewer("Viewer");
        UUID earlyId = UUID.randomUUID();
        statsProfiles.put(earlyId, new PlayerStats(earlyId, "Early", Map.of(STONE, 99L)));
        advProfiles.put(earlyId, new PlayerAdvancements(earlyId, "Early", Map.of(
                stoneAdv.key(), new AdvancementProgressData(true, Map.of("get_stone", Instant.parse("2025-12-01T10:00:00Z")), null)
        )));
        AdvancementSnapshot snapshot = AdvancementSnapshot.aggregate(advCatalog.advancements(), advProfiles, List.of());
        when(advService.snapshot(anyBoolean())).thenReturn(CompletableFuture.completedFuture(snapshot));

        menus.advancementsCommand(me, null);
        click(me, MenuLayout.SLOT_SCOPE); // ADV_SERVER
        click(me, MenuLayout.CENTER);     // ADV_LEADERBOARD
        Route boardRoute = holder(me).route();
        click(me, MenuLayout.contentSlot(0)); // Early's ADV_MAIN (returnTo = boardRoute)
        assertEquals(Route.Mode.ADV_MAIN, holder(me).route().mode());
        assertEquals(earlyId, holder(me).context().advTarget().uuid());

        // Toggle domain to Stats (51) -> MAIN for Early, preserving returnTo
        click(me, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(Route.Mode.MAIN, holder(me).route().mode());
        assertEquals(earlyId, holder(me).context().target().uuid());

        // Back goes directly back to ADV_LEADERBOARD
        click(me, MenuLayout.SLOT_BACK);
        assertEquals(boardRoute, holder(me).route());
    }

    @Test void serverCrossDomainFromAdvancementsToStatsCategoryHandlesNullTarget() {
        Player me = viewer("Viewer");
        AdvancementSnapshot advSnap = AdvancementSnapshot.aggregate(advCatalog.advancements(), advProfiles, List.of());
        Snapshot statsSnap = Snapshot.aggregate(statsProfiles, List.of());
        when(advService.snapshot(anyBoolean())).thenReturn(CompletableFuture.completedFuture(advSnap));
        when(statsService.snapshot(anyBoolean())).thenReturn(CompletableFuture.completedFuture(statsSnap));

        menus.advancementsCommand(me, null);
        click(me, MenuLayout.SLOT_SCOPE);          // ADV_SERVER
        click(me, MenuLayout.SLOT_PRIMARY_ACTION); // SERVER (target == null)
        assertEquals(Route.Mode.SERVER, holder(me).route().mode());
        assertNull(holder(me).context().target());

        // Open MINED server category — StatComparison.of must handle null target without NPE.
        click(me, MenuLayout.slot(Category.MINED));
        assertEquals(Route.Mode.SERVER_CATEGORY, holder(me).route().mode());
        assertNotNull(holder(me).context().comparison());
        assertEquals(0, holder(me).context().comparison().personal());
        assertEquals(10, holder(me).context().comparison().server());
    }

    @Test void categoryScopeTogglesAndFilterSortCycleWithoutPingPong() {
        Player me = viewer("Viewer");
        AdvancementSnapshot advSnap = AdvancementSnapshot.aggregate(advCatalog.advancements(), advProfiles, List.of());
        when(advService.snapshot(anyBoolean())).thenReturn(CompletableFuture.completedFuture(advSnap));

        menus.advancementsCommand(me, null);
        click(me, MenuLayout.ADVANCEMENT_SLOTS[0]);
        assertEquals(Route.Mode.ADV_PERSONAL_CATEGORY, holder(me).route().mode());

        // Cycle Filter (51) and Sort (52)
        assertEquals(0, holder(me).route().filterMode());
        click(me, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(1, holder(me).route().filterMode());
        assertEquals(0, holder(me).route().sortMode());
        click(me, MenuLayout.SLOT_SECONDARY_ACTION);
        assertEquals(1, holder(me).route().sortMode());

        // Toggle scope multiple times: ADV_PERSONAL_CATEGORY <-> ADV_SERVER_CATEGORY
        click(me, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.ADV_SERVER_CATEGORY, holder(me).route().mode());
        click(me, MenuLayout.SLOT_PRIMARY_ACTION);
        assertEquals(1, holder(me).route().filterMode());
        click(me, MenuLayout.SLOT_SECONDARY_ACTION);
        assertEquals(1, holder(me).route().sortMode());
        click(me, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.ADV_PERSONAL_CATEGORY, holder(me).route().mode());
        click(me, MenuLayout.SLOT_SCOPE);
        assertEquals(Route.Mode.ADV_SERVER_CATEGORY, holder(me).route().mode());

        // Back goes cleanly to ADV_SERVER hub.
        click(me, MenuLayout.SLOT_BACK);
        assertEquals(Route.Mode.ADV_SERVER, holder(me).route().mode());
    }

    @Test void paginatedAdvHubPreservesShortcutsForMoreThanFiveCategories() {
        List<AdvancementInfo> many = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String key = "custom:tab" + i + "/root";
            many.add(new AdvancementInfo(key, key, null, "Tab " + i, "Desc " + i,
                    Material.BOOK, null, AdvancementFrame.TASK, false, false, false, true, 0f, 0f,
                    List.of("tick"), List.of(List.of("tick")), 0, List.of(), List.of()));
        }
        AdvancementCatalog customCatalog = new AdvancementCatalog(many, Map.of());
        when(advService.catalog()).thenReturn(customCatalog);
        Plugin plugin = mock(Plugin.class);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        menus = new MenuController(plugin, tasks, statsService, advService, new StatCatalog(), true, 1);

        Player me = viewer("Viewer");
        menus.advancementsCommand(me, null);
        assertEquals(Route.Mode.ADV_MAIN, holder(me).route().mode());
        assertEquals(8, holder(me).rows().size());
        assertEquals(AdvancementMenuRenderer.HubShortcut.MISSING, holder(me).rows().get(0));
        assertEquals(AdvancementMenuRenderer.HubShortcut.ALL, holder(me).rows().get(1));

        // Clicking shortcut 0 opens Missing Advancements
        click(me, MenuLayout.contentSlot(0));
        assertEquals(Route.Mode.ADV_PERSONAL_CATEGORY, holder(me).route().mode());
        assertEquals(Route.MISSING_CATEGORY, holder(me).route().advCategory());
    }

    @Test void progressBarAndWrappingFormatCleanly() {
        assertEquals("§8[§a█████§7█████§8] §f50% §7(5/10)", ProgressBar.bar(5, 10));
        assertEquals("§8[§a█§7█████████§8] §f1% §7(1/100)", ProgressBar.bar(1, 100));
        assertEquals("§8[§a█████████§7█§8] §f99% §7(99/100)", ProgressBar.bar(99, 100));
        assertEquals("§8[§6██████████§8] §f100% §7(10/10)", ProgressBar.serverBar(10, 10));
        assertEquals("Unknown date", ProgressBar.dateTime(null));
        List<String> wrapped = ProgressBar.wrap("one two three four five six", 10, "§7");
        assertTrue(wrapped.size() >= 3);
    }
}
