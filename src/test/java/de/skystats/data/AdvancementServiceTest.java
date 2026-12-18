package de.skystats.data;

import de.skystats.model.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdvancementServiceTest {
    @TempDir Path root;

    @Test void overlaysLiveDataOnceIncludesKnownPlayersAndReturnsEmptyForMissingOfflineFile() throws Exception {
        Path advDir = Files.createDirectories(root.resolve("advancements"));
        UUID onlineId = UUID.randomUUID(), offlineId = UUID.randomUUID(), statsOnlyId = UUID.randomUUID();
        Files.writeString(advDir.resolve(onlineId + ".json"),
                "{\"minecraft:story/root\":{\"done\":false,\"criteria\":{}}}");
        Files.writeString(advDir.resolve(offlineId + ".json"),
                "{\"minecraft:story/root\":{\"done\":true,\"criteria\":{\"tick\":\"2026-01-01 00:00:00 +0000\"}}}");
        Files.writeString(advDir.resolve(UUID.randomUUID() + ".json"), "{broken");

        PlayerDirectory names = new PlayerDirectory(root.resolve("players.json"));
        names.remember(onlineId, "LivePlayer");
        names.remember(offlineId, "OfflinePlayer");
        names.remember(statsOnlyId, "StatsOnly");
        names.publish("stats", Set.of(onlineId, offlineId, statsOnlyId));

        AdvancementInfo rootAdv = new AdvancementInfo("minecraft:story/root", "minecraft:story/root", null,
                "Minecraft", "Root", Material.GRASS_BLOCK, null, AdvancementFrame.TASK,
                false, true, true, true, 0f, 0f, List.of("tick"), List.of(List.of("tick")), 0, List.of(), List.of());
        AdvancementCatalog catalog = new AdvancementCatalog(List.of(rootAdv), Map.of());

        LiveAdvancementsReader live = mock(LiveAdvancementsReader.class);
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(onlineId);
        when(player.getName()).thenReturn("LivePlayer");
        Instant liveTime = Instant.parse("2026-01-02T00:00:00Z");
        when(live.read(eq(player), any())).thenReturn(CompletableFuture.completedFuture(
                new PlayerAdvancements(onlineId, "LivePlayer",
                        Map.of("minecraft:story/root", new AdvancementProgressData(true, Map.of("tick", liveTime), liveTime)))));

        try (AdvancementService service = new AdvancementService(
                advDir, root.resolve("usercache.json"), names, catalog,
                new AdvancementFileReader(1024 * 1024, 100), live, Logger.getAnonymousLogger(),
                100, 5, Duration.ofSeconds(30), Duration.ofSeconds(1))) {
            service.joined(player);
            AdvancementSnapshot snapshot = service.snapshot(false).join();

            assertEquals(3, snapshot.totalPlayers());
            assertEquals(2, snapshot.completedCount("minecraft:story/root"));
            assertEquals("OfflinePlayer", snapshot.serverFirst("minecraft:story/root").name());
            assertTrue(snapshot.position("minecraft:story/root", onlineId).done());
            assertEquals(liveTime, snapshot.position("minecraft:story/root", onlineId).completedAt());
            assertFalse(snapshot.position("minecraft:story/root", statsOnlyId).done());
            assertEquals(1, snapshot.warnings().size());

            PlayerAdvancements missing = service.personal(statsOnlyId).join();
            assertEquals(statsOnlyId, missing.uuid());
            assertTrue(missing.entries().isEmpty());
        }
    }
}
