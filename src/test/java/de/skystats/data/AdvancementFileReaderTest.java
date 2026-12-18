package de.skystats.data;

import de.skystats.model.AdvancementProgressData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AdvancementFileReaderTest {
    @TempDir Path temp;

    @Test void parsesCompletedAndPartialAdvancementsWithTimezonesAndSkipsRecipes() throws Exception {
        Path file = temp.resolve("player.json");
        Files.writeString(file, """
                {
                  "minecraft:recipes/decorations/crafting_table": {"criteria": {"unlock": "2026-01-01 10:00:00 +0000"}, "done": true},
                  "minecraft:story/mine_stone": {
                    "criteria": {
                      "get_stone": "2026-01-01 12:00:00 +0200",
                      "other": "2026-01-01 11:30:00 +0000"
                    },
                    "done": true
                  },
                  "minecraft:adventure/adventuring_time": {
                    "criteria": {
                      "minecraft:plains": "2026-01-02 08:00:00 +0000",
                      "minecraft:forest": "not-a-timestamp"
                    },
                    "done": false
                  },
                  "minecraft:unknown/ignored": {"done": true, "criteria": {}},
                  "DataVersion": 5023
                }
                """);
        AdvancementFileReader reader = new AdvancementFileReader(1024 * 1024, 100);
        Map<String, AdvancementProgressData> result = reader.read(file, Set.of("minecraft:story/mine_stone", "minecraft:adventure/adventuring_time"));

        assertEquals(2, result.size());
        AdvancementProgressData stone = result.get("minecraft:story/mine_stone");
        assertTrue(stone.done());
        // 11:30 UTC is later than 12:00+0200 (10:00 UTC)
        assertEquals(Instant.parse("2026-01-01T11:30:00Z"), stone.completedAt());
        assertEquals(Instant.parse("2026-01-01T10:00:00Z"), stone.awardedCriteria().get("get_stone"));

        AdvancementProgressData time = result.get("minecraft:adventure/adventuring_time");
        assertFalse(time.done());
        assertNull(time.completedAt());
        assertEquals(2, time.awardedCriteria().size());
        assertEquals(Instant.parse("2026-01-02T08:00:00Z"), time.awardedCriteria().get("minecraft:plains"));
        assertTrue(time.awardedCriteria().containsKey("minecraft:forest"));
        assertNull(time.awardedCriteria().get("minecraft:forest"));
    }

    @Test void rejectsMalformedJsonAndEnforcesLimits() throws Exception {
        Path broken = temp.resolve("broken.json");
        Files.writeString(broken, "{\"minecraft:story/root\":");
        AdvancementFileReader reader = new AdvancementFileReader(1024 * 1024, 100);
        assertThrows(IOException.class, () -> reader.read(broken, null));

        Path trailing = temp.resolve("trailing.json");
        Files.writeString(trailing, "{} {}");
        assertThrows(IOException.class, () -> reader.read(trailing, null));

        Path big = temp.resolve("big.json");
        Files.writeString(big, "{\"a\":{\"done\":true},\"b\":{\"done\":true}}");
        assertThrows(IOException.class, () -> new AdvancementFileReader(10, 100).read(big, null));
        assertThrows(IOException.class, () -> new AdvancementFileReader(1024, 1).read(big, null));
    }
}
