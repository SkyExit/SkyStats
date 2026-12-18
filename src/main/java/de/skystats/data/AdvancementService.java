package de.skystats.data;

import de.skystats.model.AdvancementProgressData;
import de.skystats.model.AdvancementSnapshot;
import de.skystats.model.PlayerAdvancements;
import org.bukkit.entity.Player;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.logging.Logger;

public final class AdvancementService implements AutoCloseable {
    private final Path directory, userCache;
    private final PlayerDirectory names;
    private final AdvancementCatalog catalog;
    private final AdvancementFileReader reader;
    private final LiveAdvancementsReader liveReader;
    private final ConcurrentMap<UUID, Player> online = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<PlayerAdvancements>> liveReads = new HashMap<>();
    private final ThreadPoolExecutor executor;
    private final Logger logger;
    private final int maxFiles, timeoutSeconds;
    private final Duration cacheDuration, minimumRefresh;
    private volatile AdvancementSnapshot cached;
    private CompletableFuture<AdvancementSnapshot> inFlight;
    private Instant lastAttempt = Instant.EPOCH;
    private volatile boolean closed;

    public AdvancementService(Path directory, Path userCache, PlayerDirectory names,
                              AdvancementCatalog catalog, AdvancementFileReader reader,
                              LiveAdvancementsReader liveReader, Logger logger,
                              int maxFiles, int timeoutSeconds,
                              Duration cacheDuration, Duration minimumRefresh) {
        this.directory = directory;
        this.userCache = userCache;
        this.names = names;
        this.catalog = catalog;
        this.reader = reader;
        this.liveReader = liveReader;
        this.logger = logger;
        this.maxFiles = maxFiles;
        this.timeoutSeconds = timeoutSeconds;
        this.cacheDuration = cacheDuration;
        this.minimumRefresh = minimumRefresh;
        executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), runnable -> {
            Thread thread = new Thread(runnable, "SkyStats-adv");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    }

    public void joined(Player player) { names.remember(player.getUniqueId(), player.getName()); online.put(player.getUniqueId(), player); }
    public void left(Player player) { online.remove(player.getUniqueId(), player); }
    public PlayerDirectory names() { return names; }
    public AdvancementCatalog catalog() { return catalog; }
    public AdvancementSnapshot cached() { return cached; }

    public <T> CompletableFuture<T> compute(Supplier<T> supplier) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Plugin disabled"));
        try { return CompletableFuture.supplyAsync(supplier, executor); }
        catch (RejectedExecutionException error) { return CompletableFuture.failedFuture(error); }
    }

    public synchronized CompletableFuture<AdvancementSnapshot> snapshot(boolean refresh) {
        if (closed) return CompletableFuture.failedFuture(new IllegalStateException("Plugin disabled"));
        if (inFlight != null && !inFlight.isDone()) return inFlight;
        Instant now = Instant.now();
        if (cached != null && ((!refresh && Duration.between(cached.createdAt(), now).compareTo(cacheDuration) < 0)
                || Duration.between(lastAttempt, now).compareTo(minimumRefresh) < 0)) {
            return CompletableFuture.completedFuture(cached);
        }
        if (cached == null && Duration.between(lastAttempt, now).compareTo(minimumRefresh) < 0) {
            return CompletableFuture.failedFuture(new IllegalStateException("Please wait before trying to load again."));
        }
        lastAttempt = now;
        Map<UUID, Player> capturedOnline = Map.copyOf(online);
        inFlight = compute(this::readDisk).thenCompose(disk -> {
            Map<UUID, CompletableFuture<PlayerAdvancements>> pending = new HashMap<>();
            capturedOnline.forEach((uuid, player) -> {
                PlayerAdvancements diskPlayer = disk.players.get(uuid);
                pending.put(uuid, readLive(uuid, player, diskPlayer).handle((data, error) -> {
                    if (error == null) return data;
                    if (closed) throw new CancellationException("Advancement service stopped");
                    Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
                    logger.warning("Falling back to disk advancements for " + uuid + ": " + cause.getMessage());
                    return diskPlayer != null ? diskPlayer : new PlayerAdvancements(uuid, player.getName(), Map.of());
                }));
            });
            return CompletableFuture.allOf(pending.values().toArray(CompletableFuture[]::new))
                    .orTimeout(timeoutSeconds, TimeUnit.SECONDS).thenApplyAsync(ignored -> {
                        pending.forEach((uuid, result) -> {
                            PlayerAdvancements data = result.join();
                            if (data != null) disk.players.put(uuid, data);
                        });
                        // Include every player known from statistics so server comparisons always show all players.
                        for (UUID known : names.knownUuids()) {
                            disk.players.computeIfAbsent(known, id -> new PlayerAdvancements(id, names.name(id), Map.of()));
                        }
                        AdvancementSnapshot snapshot = AdvancementSnapshot.aggregate(catalog.advancements(), disk.players, disk.warnings);
                        names.publish("advancements", disk.players.keySet());
                        try { names.save(); } catch (IOException error) { logger.warning("Cannot persist player names: " + error.getMessage()); }
                        if (!closed) cached = snapshot;
                        return snapshot;
                    }, executor);
        });
        return inFlight;
    }

    public CompletableFuture<PlayerAdvancements> personal(UUID uuid) {
        AdvancementSnapshot snapshot = cached;
        Player player = online.get(uuid);
        PlayerAdvancements disk = snapshot == null ? null : snapshot.players().get(uuid);
        if (player != null) return readLive(uuid, player, disk);
        return compute(() -> {
            Path file = directory.resolve(uuid + ".json");
            if (!Files.isRegularFile(file)) {
                return new PlayerAdvancements(uuid, names.name(uuid), Map.of());
            }
            try {
                Map<String, AdvancementProgressData> entries = reader.read(file, catalog.keys());
                return new PlayerAdvancements(uuid, names.name(uuid), entries);
            } catch (IOException error) {
                throw new CompletionException(error);
            }
        });
    }

    private synchronized CompletableFuture<PlayerAdvancements> readLive(UUID uuid, Player player, PlayerAdvancements disk) {
        CompletableFuture<PlayerAdvancements> pending = liveReads.get(uuid);
        if (pending != null && !pending.isDone()) return pending;
        CompletableFuture<PlayerAdvancements> read = liveReader.read(player, disk).orTimeout(timeoutSeconds, TimeUnit.SECONDS);
        liveReads.put(uuid, read);
        read.whenComplete((result, error) -> { synchronized (this) { liveReads.remove(uuid, read); } });
        return read;
    }

    private record DiskData(Map<UUID, PlayerAdvancements> players, List<String> warnings) {}

    private DiskData readDisk() {
        Map<UUID, PlayerAdvancements> players = new HashMap<>();
        List<String> warnings = new ArrayList<>();
        names.load(userCache, warnings);
        if (Files.isDirectory(directory)) {
            Set<String> allowed = catalog.keys();
            try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
                int count = 0, failed = 0;
                for (Path file : files) {
                    if (closed || Thread.currentThread().isInterrupted()) throw new CancellationException("Advancement service stopped");
                    String filename = file.getFileName().toString();
                    UUID uuid;
                    try { uuid = UUID.fromString(filename.substring(0, filename.length() - 5)); }
                    catch (IllegalArgumentException ignored) { continue; }
                    if (++count > maxFiles) throw new IOException("Player file limit exceeded; increase max-player-files");
                    try {
                        Map<String, AdvancementProgressData> entries = reader.read(file, allowed);
                        names.resolve(uuid, warnings);
                        players.put(uuid, new PlayerAdvancements(uuid, names.name(uuid), entries));
                    } catch (IOException | RuntimeException error) {
                        if (++failed <= 5) logger.warning("Skipping invalid advancements file " + filename + ": " + error.getMessage());
                    }
                }
                if (failed > 0) warnings.add(failed + " invalid advancements file(s) skipped");
            } catch (IOException error) {
                throw new CompletionException(error);
            }
        } else {
            warnings.add("Advancements directory not found: " + directory);
            logger.warning("Advancements directory not found: " + directory + "; check advancements-directory in config.yml");
        }
        return new DiskData(players, warnings);
    }

    @Override public synchronized void close() {
        closed = true;
        if (inFlight != null) inFlight.cancel(false);
        List.copyOf(liveReads.values()).forEach(future -> future.cancel(false));
        liveReads.clear();
        online.clear();
        executor.shutdownNow();
    }
}
