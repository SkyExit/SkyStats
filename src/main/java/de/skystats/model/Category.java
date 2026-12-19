package de.skystats.model;

public enum Category {
    MINED("Blocks mined", "IRON_PICKAXE", "Mined", "Total blocks mined", "Rank all players by total blocks mined."),
    CRAFTED("Items crafted", "CRAFTING_TABLE", "Crafted", "Total items crafted", "Rank all players by total items crafted."),
    USED("Items used", "FLINT_AND_STEEL", "Used", "Total items used", "Rank all players by total items used."),
    PLACED("Blocks placed", "BRICKS", "Placed", "Total blocks placed", "Rank all players by total blocks placed."),
    BROKEN("Items broken", "ANVIL", "Broken", "Total items broken", "Rank all players by total items broken."),
    PICKED_UP("Items picked up", "HOPPER", "Picked up", "Total items picked up", "Rank all players by total items picked up."),
    DROPPED("Items dropped", "DROPPER", "Dropped", "Total items dropped", "Rank all players by total items dropped."),
    KILLED("Entities killed", "IRON_SWORD", "Killed", "Total entities killed", "Rank all players by total entities killed."),
    KILLED_BY("Deaths", "SKELETON_SKULL", "Deaths caused", "Total deaths", "Rank all players by total deaths."),
    MOVEMENT("Movement", "LEATHER_BOOTS", "Distance", "Total distance", "Rank all players by total distance traveled."),
    PLAY_TIME("Play time", "CLOCK", "Time", "Time played", "Rank all players by time played."),
    COMBAT("Combat", "SHIELD", "Value", "Damage dealt", "Rank all players by damage dealt."),
    INTERACTIONS("Interactions", "CHEST", "Interactions", "Total interactions", "Rank all players by total interactions."),
    ACTIVITIES("Activities", "FISHING_ROD", "Value", "Total activities", "Rank all players by total activity counts.");

    private static final StatKey COUNT_UNIT = new StatKey("skystats:summary", "skystats:count");
    private static final StatKey DISTANCE_UNIT = new StatKey("minecraft:custom", "minecraft:walk_one_cm");
    public static final StatKey PLAY_TIME_UNIT = new StatKey("minecraft:custom", "minecraft:play_time");
    public static final StatKey DAMAGE_DEALT_UNIT = new StatKey("minecraft:custom", "minecraft:damage_dealt");

    private final String title, icon, valueLabel, rankingLabel, rankingDescription;
    Category(String title, String icon, String valueLabel, String rankingLabel, String rankingDescription) {
        this.title = title; this.icon = icon; this.valueLabel = valueLabel;
        this.rankingLabel = rankingLabel; this.rankingDescription = rankingDescription;
    }
    public String shortName() { return title; }
    public String title() { return title; }
    public String icon() { return icon; }
    public String valueLabel() { return valueLabel; }
    public String rankingLabel() { return rankingLabel; }
    public String rankingDescription() { return rankingDescription; }

    public StatKey rankingUnit() {
        return switch (this) {
            case MOVEMENT -> DISTANCE_UNIT;
            case PLAY_TIME -> PLAY_TIME_UNIT;
            case COMBAT -> DAMAGE_DEALT_UNIT;
            default -> COUNT_UNIT;
        };
    }

    public long playerValue(PlayerStats player) {
        if (this == PLAY_TIME) return player.value(PLAY_TIME_UNIT);
        if (this == COMBAT) return player.value(DAMAGE_DEALT_UNIT);
        long sum = 0;
        for (var entry : player.values().entrySet()) {
            if (contains(entry.getKey()) && entry.getValue() > 0)
                sum = Snapshot.saturatedAdd(sum, entry.getValue());
        }
        return sum;
    }

    public boolean contains(StatKey key) { return forKey(key) == this; }

    /** Each statistic has exactly one category. */
    public static Category forKey(StatKey key) {
        return switch (key.type()) {
            case "minecraft:mined" -> MINED;
            case "minecraft:crafted" -> CRAFTED;
            case "minecraft:used" -> BlockItems.isPlacement(key.id()) ? PLACED : USED;
            case "minecraft:broken" -> BROKEN;
            case "minecraft:picked_up" -> PICKED_UP;
            case "minecraft:dropped" -> DROPPED;
            case "minecraft:killed" -> KILLED;
            case "minecraft:killed_by", "skystats:deaths" -> KILLED_BY;
            case "minecraft:custom" -> {
                if (key.equals(PlayerStats.PLAYER_KILLS)) yield KILLED;
                if (key.isDistance()) yield MOVEMENT;
                if (key.isTime()) yield PLAY_TIME;
                if (key.isDamage() || switch (key.id()) {
                    case "minecraft:deaths", "minecraft:mob_kills",
                         "minecraft:raid_trigger", "minecraft:raid_win", "minecraft:target_hit" -> true;
                    default -> false;
                }) yield COMBAT;
                String path = key.id().substring(key.id().indexOf(':') + 1);
                if (path.startsWith("interact_with_") || path.startsWith("open_") || path.startsWith("inspect_")
                        || path.startsWith("clean_") || switch (path) {
                    case "talk_to_villager", "traded_with_villager", "fill_cauldron", "use_cauldron",
                         "play_noteblock", "tune_noteblock", "pot_flower", "trigger_trapped_chest",
                         "enchant_item", "play_record", "bell_ring" -> true;
                    default -> false;
                }) yield INTERACTIONS;
                yield ACTIVITIES;
            }
            default -> ACTIVITIES;
        };
    }
}
