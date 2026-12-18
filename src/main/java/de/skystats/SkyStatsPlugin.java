package de.skystats;

import de.skystats.data.*;
import de.skystats.platform.TaskBridge;
import de.skystats.ui.*;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class SkyStatsPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private StatsService service;
    private AdvancementService advancementService;
    private MenuController menus;

    @Override public void onEnable() {
        saveDefaultConfig();
        TaskBridge tasks = new TaskBridge(this);
        StatCatalog catalog = new StatCatalog();
        AdvancementCatalog advancementCatalog = AdvancementCatalog.load(getLogger());
        Path serverRoot = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
        Path primaryWorld = Bukkit.getWorlds().get(0).getWorldFolder().toPath();
        String configured = getConfig().getString("stats-directory", "");
        Path stats = configured.isBlank() ? StatsPaths.primaryStatistics(primaryWorld) : serverRoot.resolve(configured).normalize();
        String configuredAdv = getConfig().getString("advancements-directory", "");
        Path advancements = configuredAdv.isBlank() ? StatsPaths.primaryAdvancements(primaryWorld) : serverRoot.resolve(configuredAdv).normalize();
        PlayerDirectory names = new PlayerDirectory(getDataFolder().toPath().resolve("players.json"),
                uuid -> Bukkit.getOfflinePlayer(uuid).getName());
        int cooldown = positive("refresh-cooldown-seconds", 5, 3600);
        int cacheSeconds = positive("cache-seconds", 30, 86400);
        int batch = positive("live-reads-per-tick", 400, 10000);
        int timeout = positive("live-read-timeout-seconds", 30, 300);
        long maxBytes = positive("max-file-size-mib", 16, 1024) * 1024L * 1024L;
        int maxFiles = positive("max-player-files", 100000, 1000000);
        int maxEntries = positive("max-statistics-per-player", 100000, 1000000);
        Path userCache = Path.of("usercache.json").toAbsolutePath().normalize();
        service = new StatsService(stats, userCache, names,
                new StatsFileReader(maxBytes, maxEntries),
                new LiveStatsReader(tasks, catalog, batch), getLogger(),
                maxFiles, positive("max-total-values", 2000000, 20000000), timeout,
                Duration.ofSeconds(cacheSeconds), Duration.ofSeconds(cooldown));
        advancementService = new AdvancementService(advancements, userCache, names, advancementCatalog,
                new AdvancementFileReader(maxBytes, maxEntries),
                new LiveAdvancementsReader(tasks, advancementCatalog, batch), getLogger(),
                maxFiles, timeout, Duration.ofSeconds(cacheSeconds), Duration.ofSeconds(cooldown));
        menus = new MenuController(this, tasks, service, advancementService, catalog,
                getConfig().getBoolean("hide-zero-values", true), cooldown);
        PluginCommand statsCommand = Objects.requireNonNull(getCommand("stats"));
        statsCommand.setExecutor(this);
        statsCommand.setTabCompleter(this);
        PluginCommand advCommand = Objects.requireNonNull(getCommand("advancements"));
        advCommand.setExecutor(this);
        advCommand.setTabCompleter(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new InventoryGuard(menus), this);
        Bukkit.getOnlinePlayers().forEach(player -> {
            service.joined(player);
            advancementService.joined(player);
            menus.joined(player);
        });
        service.snapshot(false).exceptionally(error -> { getLogger().warning("Initial statistics load failed: " + error); return null; });
        advancementService.snapshot(false).exceptionally(error -> { getLogger().warning("Initial advancements load failed: " + error); return null; });
        getLogger().info("Reading Vanilla statistics from " + stats + " and advancements from " + advancements
                + "; " + catalog.keys().size() + " stat combinations, " + advancementCatalog.advancements().size()
                + " advancements; scheduler=" + (TaskBridge.isFolia() ? "Folia" : "Paper/Spigot"));
    }

    private int positive(String key, int fallback, int maximum) {
        return Math.max(1, Math.min(maximum, getConfig().getInt(key, fallback)));
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean adv = command.getName().equalsIgnoreCase("advancements");
        if (!(sender instanceof Player player)) { sender.sendMessage("This command can only be used in game."); return true; }
        if (!player.hasPermission("stats.use")) {
            player.sendMessage(adv ? "§cYou do not have permission to view advancements." : "§cYou do not have permission to view statistics.");
            return true;
        }
        if (args.length > 1) {
            player.sendMessage(adv ? "§eUsage: /advancements [player]" : "§eUsage: /stats [player]");
            return true;
        }
        if (args.length == 1 && !player.hasPermission("stats.others")
                && !args[0].equalsIgnoreCase(player.getName())
                && !args[0].equalsIgnoreCase(player.getUniqueId().toString())) {
            player.sendMessage(adv ? "§cYou do not have permission to view other players' advancements." : "§cYou do not have permission to view other players' statistics.");
            return true;
        }
        if (adv) menus.advancementsCommand(player, args.length == 0 ? null : args[0]);
        else menus.command(player, args.length == 0 ? null : args[0]);
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1 || !sender.hasPermission("stats.use")) return List.of();
        if (!sender.hasPermission("stats.others")) {
            return sender instanceof Player player && player.getName().toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))
                    ? List.of(player.getName()) : List.of();
        }
        return service.names().complete(args[0]);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        service.joined(event.getPlayer());
        advancementService.joined(event.getPlayer());
        menus.joined(event.getPlayer());
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        service.left(event.getPlayer());
        advancementService.left(event.getPlayer());
        menus.quit(event.getPlayer());
    }

    @Override public void onDisable() {
        if (menus != null) menus.close();
        if (advancementService != null) advancementService.close();
        if (service != null) service.close();
    }
}
