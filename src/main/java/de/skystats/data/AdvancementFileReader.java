package de.skystats.data;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import de.skystats.model.AdvancementProgressData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

public final class AdvancementFileReader {
    private static final DateTimeFormatter MINECRAFT_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT);

    private final long maxBytes;
    private final int maxEntries;

    public AdvancementFileReader(long maxBytes, int maxEntries) {
        this.maxBytes = maxBytes;
        this.maxEntries = maxEntries;
    }

    public Map<String, AdvancementProgressData> read(Path file, Set<String> allowedKeys) throws IOException {
        if (Files.size(file) > maxBytes) throw new IOException("Advancements file exceeds size limit");
        Map<String, AdvancementProgressData> entries = new HashMap<>();
        int count = 0;
        try (JsonReader reader = new JsonReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (key.equals("DataVersion") || key.startsWith("minecraft:recipes/")
                        || (allowedKeys != null && !allowedKeys.contains(key))
                        || reader.peek() != JsonToken.BEGIN_OBJECT) {
                    reader.skipValue();
                    continue;
                }
                if (++count > maxEntries) throw new IOException("Advancements entry limit exceeded");
                boolean done = false;
                Map<String, Instant> criteria = new LinkedHashMap<>();
                reader.beginObject();
                while (reader.hasNext()) {
                    String field = reader.nextName();
                    if (field.equals("done") && reader.peek() == JsonToken.BOOLEAN) {
                        done = reader.nextBoolean();
                    } else if (field.equals("criteria") && reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String criterion = reader.nextName();
                            if (reader.peek() == JsonToken.STRING) {
                                criteria.put(criterion, parseTimestamp(reader.nextString()));
                            } else {
                                reader.skipValue();
                                criteria.put(criterion, null);
                            }
                        }
                        reader.endObject();
                    } else {
                        reader.skipValue();
                    }
                }
                reader.endObject();
                if (done || !criteria.isEmpty()) {
                    entries.put(key, new AdvancementProgressData(done, criteria, null));
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing JSON data");
        } catch (IllegalStateException exception) {
            throw new IOException("Invalid advancements JSON", exception);
        }
        return entries;
    }

    static Instant parseTimestamp(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return OffsetDateTime.parse(raw.trim(), MINECRAFT_TIME).toInstant();
        } catch (DateTimeParseException ignored) {
            try {
                return Instant.parse(raw.trim());
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }
}
