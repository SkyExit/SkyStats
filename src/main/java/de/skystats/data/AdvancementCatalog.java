package de.skystats.data;

import com.google.gson.*;
import de.skystats.model.*;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.advancement.Advancement;
import org.bukkit.inventory.ItemStack;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Logger;

/**
 * Loads displayable advancements and English translations without binding to
 * Paper- or Spigot-specific AdvancementDisplay return types.
 */
public final class AdvancementCatalog {
    private static final List<String> VANILLA_TAB_ORDER = List.of(
            "minecraft:story/root",
            "minecraft:nether/root",
            "minecraft:end/root",
            "minecraft:adventure/root",
            "minecraft:husbandry/root"
    );

    private static final Map<String, String> SPECIAL_ICONS = Map.ofEntries(
            Map.entry("ender_dragon", "DRAGON_HEAD"),
            Map.entry("wither", "NETHER_STAR"),
            Map.entry("iron_golem", "IRON_BLOCK"),
            Map.entry("snow_golem", "CARVED_PUMPKIN"),
            Map.entry("illusioner", "BOW"),
            Map.entry("giant", "ZOMBIE_HEAD"),
            Map.entry("player", "PLAYER_HEAD"),
            Map.entry("evocation_illager", "TOTEM_OF_UNDYING"),
            Map.entry("vindication_illager", "IRON_AXE")
    );

    private static final List<String> LANG_PREFIXES = List.of(
            "biome.minecraft.",
            "entity.minecraft.",
            "item.minecraft.",
            "block.minecraft.",
            "effect.minecraft."
    );

    private final Map<String, AdvancementInfo> byKey;
    private final List<AdvancementInfo> ordered;
    private final List<AdvancementCategory> categories;
    private final Map<String, AdvancementCategory> categoryByKey;
    private final Map<String, String> lang;
    private final Map<String, Advancement> liveHandles;

    private record RawDisplay(String title, String description, ItemStack iconTemplate, Material iconMaterial,
                              AdvancementFrame frame, boolean hidden, boolean showToast, boolean announceToChat,
                              float x, float y) {}

    private record JsonMeta(RawDisplay display, String parentKey, List<List<String>> requirements,
                            int rewardXp, List<String> rewardRecipes, List<String> rewardLoot) {}

    private record PartialAdv(Advancement handle, String key, String parentKey, RawDisplay display,
                              List<String> criteria, List<List<String>> requirements,
                              int rewardXp, List<String> rewardRecipes, List<String> rewardLoot,
                              String runtimeRootKey) {}

    /** Test-friendly constructor that does not touch Bukkit. */
    public AdvancementCatalog(List<AdvancementInfo> infos, Map<String, String> lang) {
        this.lang = Map.copyOf(lang);
        this.liveHandles = Map.of();
        Map<String, AdvancementInfo> map = new LinkedHashMap<>();
        for (AdvancementInfo info : infos) map.put(info.key(), info);
        this.byKey = Collections.unmodifiableMap(map);
        this.categories = buildCategories(map);
        Map<String, AdvancementCategory> catMap = new LinkedHashMap<>();
        List<AdvancementInfo> all = new ArrayList<>();
        for (AdvancementCategory category : categories) {
            catMap.put(category.rootKey(), category);
            all.addAll(category.advancements());
        }
        this.categoryByKey = Collections.unmodifiableMap(catMap);
        this.ordered = List.copyOf(all);
    }

    private AdvancementCatalog(Map<String, AdvancementInfo> byKey, List<AdvancementCategory> categories,
                               Map<String, String> lang, Map<String, Advancement> liveHandles) {
        this.byKey = Collections.unmodifiableMap(byKey);
        this.categories = List.copyOf(categories);
        Map<String, AdvancementCategory> catMap = new LinkedHashMap<>();
        List<AdvancementInfo> all = new ArrayList<>();
        for (AdvancementCategory category : categories) {
            catMap.put(category.rootKey(), category);
            all.addAll(category.advancements());
        }
        this.categoryByKey = Collections.unmodifiableMap(catMap);
        this.ordered = List.copyOf(all);
        this.lang = Map.copyOf(lang);
        this.liveHandles = Collections.unmodifiableMap(liveHandles);
    }

    public static AdvancementCatalog load(Logger logger) {
        Map<String, String> lang = loadEnglishLang();
        List<ClassLoader> loaders = new ArrayList<>();
        addLoader(loaders, Bukkit.class.getClassLoader());
        addLoader(loaders, Advancement.class.getClassLoader());

        Map<String, PartialAdv> partials = new LinkedHashMap<>();
        Map<String, Advancement> handles = new LinkedHashMap<>();
        boolean loadersChecked = false;
        Iterator<Advancement> iterator = Bukkit.advancementIterator();
        while (iterator.hasNext()) {
            Advancement advancement = iterator.next();
            if (advancement == null) continue;
            if (!loadersChecked) {
                addLoader(loaders, advancement.getClass().getClassLoader());
                if (lang.isEmpty()) lang = loadEnglishLang(loaders);
                loadersChecked = true;
            }
            NamespacedKey namespacedKey = advancement.getKey();
            String key = namespacedKey.toString();
            if (key.startsWith("minecraft:recipes/")) continue;

            JsonMeta json = readJsonMeta(loaders, namespacedKey, lang);
            RawDisplay display = readRuntimeDisplay(advancement, lang);
            if (display == null) display = json == null ? null : json.display();
            if (display == null) continue;

            String parentKey = readRuntimeKey(advancement, "getParent");
            if (parentKey == null && json != null) parentKey = json.parentKey();
            String rootKey = readRuntimeKey(advancement, "getRoot");

            List<String> criteria = new ArrayList<>();
            try {
                Collection<String> rawCriteria = advancement.getCriteria();
                if (rawCriteria != null) {
                    for (String criterion : rawCriteria) {
                        if (criterion != null && !criterion.isBlank()) criteria.add(criterion);
                    }
                }
            } catch (RuntimeException ignored) {}

            List<List<String>> requirements = readRuntimeRequirements(advancement);
            if (requirements.isEmpty() && json != null) requirements = json.requirements();
            if (requirements.isEmpty() && !criteria.isEmpty()) {
                requirements = criteria.stream().map(List::of).toList();
            }

            // Ensure every criterion referenced by requirements is known.
            Set<String> criteriaSet = new LinkedHashSet<>(criteria);
            for (List<String> group : requirements) criteriaSet.addAll(group);
            criteria = new ArrayList<>(criteriaSet);

            int xp = json == null ? 0 : json.rewardXp();
            List<String> recipes = json == null ? List.of() : json.rewardRecipes();
            List<String> loot = json == null ? List.of() : json.rewardLoot();

            partials.put(key, new PartialAdv(advancement, key, parentKey, display, criteria, requirements, xp, recipes, loot, rootKey));
            handles.put(key, advancement);
        }

        // Resolve category root keys cleanly for both modern Paper and older Spigot/Paper 1.18.
        Map<String, AdvancementInfo> infos = new LinkedHashMap<>();
        for (PartialAdv partial : partials.values()) {
            String categoryKey = resolveCategoryKey(partial, partials);
            boolean isRoot = partial.key().equals(categoryKey) || partial.parentKey() == null;
            RawDisplay d = partial.display();
            infos.put(partial.key(), new AdvancementInfo(
                    partial.key(), categoryKey, partial.parentKey(),
                    d.title(), d.description(), d.iconMaterial(), d.iconTemplate(),
                    d.frame(), d.hidden(), d.showToast(), d.announceToChat(), isRoot,
                    d.x(), d.y(), partial.criteria(), partial.requirements(),
                    partial.rewardXp(), partial.rewardRecipes(), partial.rewardLoot()
            ));
        }

        List<AdvancementCategory> categories = buildCategories(infos);
        logger.info("Loaded " + infos.size() + " advancements across " + categories.size() + " categories (" + lang.size() + " lang entries).");
        return new AdvancementCatalog(infos, categories, lang, handles);
    }

    private static String resolveCategoryKey(PartialAdv partial, Map<String, PartialAdv> partials) {
        if (partial.runtimeRootKey() != null && partials.containsKey(partial.runtimeRootKey())) {
            return partial.runtimeRootKey();
        }
        String current = partial.key();
        Set<String> visited = new HashSet<>();
        while (visited.add(current)) {
            PartialAdv node = partials.get(current);
            if (node == null) break;
            if (node.parentKey() == null || !partials.containsKey(node.parentKey())) {
                return node.key();
            }
            current = node.parentKey();
        }
        int colon = partial.key().indexOf(':');
        if (colon > 0) {
            String ns = partial.key().substring(0, colon);
            String path = partial.key().substring(colon + 1);
            int slash = path.indexOf('/');
            if (slash > 0) {
                String candidate = ns + ":" + path.substring(0, slash) + "/root";
                if (partials.containsKey(candidate)) return candidate;
                return ns + ":" + path.substring(0, slash);
            }
            String root = ns + ":root";
            if (partials.containsKey(root)) return root;
        }
        return partial.key();
    }

    private static List<AdvancementCategory> buildCategories(Map<String, AdvancementInfo> infos) {
        Map<String, List<AdvancementInfo>> grouped = new LinkedHashMap<>();
        for (AdvancementInfo info : infos.values()) {
            grouped.computeIfAbsent(info.categoryKey(), ignored -> new ArrayList<>()).add(info);
        }
        Map<String, Integer> depths = new HashMap<>();
        for (AdvancementInfo info : infos.values()) {
            depths.put(info.key(), computeDepth(info, infos));
        }
        List<AdvancementCategory> result = new ArrayList<>();
        for (Map.Entry<String, List<AdvancementInfo>> entry : grouped.entrySet()) {
            String rootKey = entry.getKey();
            List<AdvancementInfo> list = entry.getValue();
            list.sort(Comparator
                    .comparing((AdvancementInfo info) -> !info.key().equals(rootKey))
                    .thenComparingInt(info -> depths.getOrDefault(info.key(), 0))
                    .thenComparingDouble(AdvancementInfo::x)
                    .thenComparingDouble(AdvancementInfo::y)
                    .thenComparing(AdvancementInfo::title, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(AdvancementInfo::key));

            AdvancementInfo root = infos.get(rootKey);
            String title = root != null ? root.title() : defaultCategoryTitle(rootKey);
            String description = root != null ? root.description() : "";
            Material iconMaterial = root != null ? root.iconMaterial() : list.get(0).iconMaterial();
            ItemStack iconTemplate = root != null ? root.icon() : list.get(0).icon();
            result.add(new AdvancementCategory(rootKey, title, description, iconMaterial, iconTemplate, list));
        }
        result.sort((a, b) -> {
            int ia = VANILLA_TAB_ORDER.indexOf(a.rootKey());
            int ib = VANILLA_TAB_ORDER.indexOf(b.rootKey());
            if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
            if (ia >= 0) return -1;
            if (ib >= 0) return 1;
            return String.CASE_INSENSITIVE_ORDER.compare(a.title(), b.title());
        });
        return result;
    }

    private static int computeDepth(AdvancementInfo info, Map<String, AdvancementInfo> infos) {
        int depth = 0;
        String current = info.parentKey();
        Set<String> seen = new HashSet<>();
        seen.add(info.key());
        while (current != null && seen.add(current) && infos.containsKey(current)) {
            depth++;
            current = infos.get(current).parentKey();
        }
        return depth;
    }

    private static String defaultCategoryTitle(String rootKey) {
        int colon = rootKey.indexOf(':');
        String path = colon >= 0 ? rootKey.substring(colon + 1) : rootKey;
        if (path.endsWith("/root")) path = path.substring(0, path.length() - 5);
        return humanize(path.replace('/', ' '));
    }

    private static RawDisplay readRuntimeDisplay(Advancement advancement, Map<String, String> lang) {
        try {
            Method getDisplay = advancement.getClass().getMethod("getDisplay");
            Object display = getDisplay.invoke(advancement);
            if (display == null) return null;

            String title = null, description = "";
            ItemStack icon = null;
            AdvancementFrame frame = AdvancementFrame.TASK;
            boolean hidden = false, toast = true, chat = true;
            float x = 0f, y = 0f;

            // Paper AdvancementDisplay: title() / description() / icon() / frame()
            Method paperTitle = findMethod(display.getClass(), "title");
            if (paperTitle != null) {
                title = componentToPlain(paperTitle.invoke(display), lang);
                Method paperDesc = findMethod(display.getClass(), "description");
                if (paperDesc != null) description = componentToPlain(paperDesc.invoke(display), lang);
                Method paperIcon = findMethod(display.getClass(), "icon");
                if (paperIcon != null && paperIcon.invoke(display) instanceof ItemStack stack) icon = stack;
                Method paperFrame = findMethod(display.getClass(), "frame");
                if (paperFrame != null) frame = AdvancementFrame.parse(String.valueOf(paperFrame.invoke(display)));
                Method paperHidden = findMethod(display.getClass(), "isHidden");
                if (paperHidden != null && paperHidden.invoke(display) instanceof Boolean b) hidden = b;
                Method paperToast = findMethod(display.getClass(), "doesShowToast");
                if (paperToast != null && paperToast.invoke(display) instanceof Boolean b) toast = b;
                Method paperChat = findMethod(display.getClass(), "doesAnnounceToChat");
                if (paperChat != null && paperChat.invoke(display) instanceof Boolean b) chat = b;
                Method paperX = findMethod(display.getClass(), "getX");
                if (paperX != null && paperX.invoke(display) instanceof Number n) x = n.floatValue();
                Method paperY = findMethod(display.getClass(), "getY");
                if (paperY != null && paperY.invoke(display) instanceof Number n) y = n.floatValue();
            } else {
                // Spigot AdvancementDisplay: getTitle() / getDescription() / getIcon() / getType()
                Method bukkitTitle = findMethod(display.getClass(), "getTitle");
                if (bukkitTitle == null) return null;
                title = stripColor(String.valueOf(bukkitTitle.invoke(display)));
                Method bukkitDesc = findMethod(display.getClass(), "getDescription");
                if (bukkitDesc != null) description = stripColor(String.valueOf(bukkitDesc.invoke(display)));
                Method bukkitIcon = findMethod(display.getClass(), "getIcon");
                if (bukkitIcon != null && bukkitIcon.invoke(display) instanceof ItemStack stack) icon = stack;
                Method bukkitType = findMethod(display.getClass(), "getType");
                if (bukkitType != null) frame = AdvancementFrame.parse(String.valueOf(bukkitType.invoke(display)));
                Method bukkitHidden = findMethod(display.getClass(), "isHidden");
                if (bukkitHidden != null && bukkitHidden.invoke(display) instanceof Boolean b) hidden = b;
                Method bukkitToast = findMethod(display.getClass(), "shouldShowToast");
                if (bukkitToast != null && bukkitToast.invoke(display) instanceof Boolean b) toast = b;
                Method bukkitChat = findMethod(display.getClass(), "shouldAnnounceChat");
                if (bukkitChat != null && bukkitChat.invoke(display) instanceof Boolean b) chat = b;
                Method bukkitX = findMethod(display.getClass(), "getX");
                if (bukkitX != null && bukkitX.invoke(display) instanceof Number n) x = n.floatValue();
                Method bukkitY = findMethod(display.getClass(), "getY");
                if (bukkitY != null && bukkitY.invoke(display) instanceof Number n) y = n.floatValue();
            }

            if (title == null || title.isBlank()) return null;
            Material material = icon != null && icon.getType() != Material.AIR && icon.getType().isItem()
                    ? icon.getType() : Material.BOOK;
            return new RawDisplay(title, description == null ? "" : description, icon, material, frame, hidden, toast, chat, x, y);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static String readRuntimeKey(Advancement advancement, String methodName) {
        try {
            Method method = advancement.getClass().getMethod(methodName);
            Object value = method.invoke(advancement);
            if (value instanceof Advancement other) return other.getKey().toString();
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        return null;
    }

    private static List<List<String>> readRuntimeRequirements(Advancement advancement) {
        try {
            Method getReqs = advancement.getClass().getMethod("getRequirements");
            Object reqsObj = getReqs.invoke(advancement);
            if (reqsObj == null) return List.of();
            Method listMethod = findMethod(reqsObj.getClass(), "getRequirements");
            if (listMethod == null || !(listMethod.invoke(reqsObj) instanceof Collection<?> reqs)) return List.of();
            List<List<String>> result = new ArrayList<>();
            for (Object req : reqs) {
                if (req == null) continue;
                Method critMethod = findMethod(req.getClass(), "getRequiredCriteria");
                if (critMethod != null && critMethod.invoke(req) instanceof Collection<?> raw) {
                    List<String> group = new ArrayList<>();
                    for (Object item : raw) if (item != null) group.add(item.toString());
                    if (!group.isEmpty()) result.add(List.copyOf(group));
                }
            }
            return List.copyOf(result);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return List.of();
        }
    }

    private static String componentToPlain(Object component, Map<String, String> lang) {
        if (component == null) return "";
        StringBuilder out = new StringBuilder();
        appendComponent(component, lang, out);
        return stripColor(out.toString()).trim();
    }

    private static void appendComponent(Object component, Map<String, String> lang, StringBuilder out) {
        if (component == null) return;
        try {
            Method keyMethod = findMethod(component.getClass(), "key");
            Method contentMethod = findMethod(component.getClass(), "content");
            if (keyMethod != null) {
                Object keyVal = keyMethod.invoke(component);
                String key = keyVal == null ? "" : keyVal.toString();
                String template = lang.get(key);
                if (template == null) {
                    Method fallbackMethod = findMethod(component.getClass(), "fallback");
                    Object fallback = fallbackMethod == null ? null : fallbackMethod.invoke(component);
                    template = fallback != null ? fallback.toString() : humanize(key);
                }
                List<String> args = new ArrayList<>();
                Method argsMethod = findMethod(component.getClass(), "arguments");
                if (argsMethod == null) argsMethod = findMethod(component.getClass(), "args");
                if (argsMethod != null && argsMethod.invoke(component) instanceof Collection<?> rawArgs) {
                    for (Object arg : rawArgs) {
                        Method asComponent = findMethod(arg.getClass(), "asComponent");
                        Object child = asComponent != null ? asComponent.invoke(arg) : arg;
                        args.add(componentToPlain(child, lang));
                    }
                }
                out.append(applyPlaceholders(template, args));
            } else if (contentMethod != null) {
                Object content = contentMethod.invoke(component);
                if (content != null) out.append(content);
            }
            Method childrenMethod = findMethod(component.getClass(), "children");
            if (childrenMethod != null && childrenMethod.invoke(component) instanceof Collection<?> children) {
                for (Object child : children) appendComponent(child, lang, out);
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
    }

    private static String applyPlaceholders(String template, List<String> args) {
        if (args.isEmpty() || !template.contains("%")) return template;
        String result = template;
        for (int i = 0; i < args.size(); i++) {
            result = result.replace("%" + (i + 1) + "$s", args.get(i));
        }
        for (String arg : args) {
            int index = result.indexOf("%s");
            if (index < 0) break;
            result = result.substring(0, index) + arg + result.substring(index + 2);
        }
        return result.replace("%%", "%");
    }

    private static JsonMeta readJsonMeta(List<ClassLoader> loaders, NamespacedKey key, Map<String, String> lang) {
        String[] paths = {
                "data/" + key.getNamespace() + "/advancement/" + key.getKey() + ".json",
                "data/" + key.getNamespace() + "/advancements/" + key.getKey() + ".json"
        };
        for (ClassLoader loader : loaders) {
            for (String path : paths) {
                try (InputStream stream = loader.getResourceAsStream(path)) {
                    if (stream == null) continue;
                    JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                    String parent = root.has("parent") && root.get("parent").isJsonPrimitive() ? root.get("parent").getAsString() : null;
                    RawDisplay display = null;
                    if (root.has("display") && root.get("display").isJsonObject()) {
                        JsonObject d = root.getAsJsonObject("display");
                        String title = jsonText(d.get("title"), lang);
                        String desc = jsonText(d.get("description"), lang);
                        Material mat = jsonIcon(d.get("icon"));
                        AdvancementFrame frame = d.has("frame") && d.get("frame").isJsonPrimitive()
                                ? AdvancementFrame.parse(d.get("frame").getAsString()) : AdvancementFrame.TASK;
                        boolean hidden = d.has("hidden") && d.get("hidden").getAsBoolean();
                        boolean toast = !d.has("show_toast") || d.get("show_toast").getAsBoolean();
                        boolean chat = !d.has("announce_to_chat") || d.get("announce_to_chat").getAsBoolean();
                        if (title != null && !title.isBlank()) {
                            display = new RawDisplay(title, desc, new ItemStack(mat), mat, frame, hidden, toast, chat, 0f, 0f);
                        }
                    }
                    List<List<String>> reqs = new ArrayList<>();
                    if (root.has("requirements") && root.get("requirements").isJsonArray()) {
                        for (JsonElement groupEl : root.getAsJsonArray("requirements")) {
                            if (!groupEl.isJsonArray()) continue;
                            List<String> group = new ArrayList<>();
                            for (JsonElement item : groupEl.getAsJsonArray()) {
                                if (item.isJsonPrimitive()) group.add(item.getAsString());
                            }
                            if (!group.isEmpty()) reqs.add(List.copyOf(group));
                        }
                    }
                    int xp = 0;
                    List<String> recipes = new ArrayList<>();
                    List<String> loot = new ArrayList<>();
                    if (root.has("rewards") && root.get("rewards").isJsonObject()) {
                        JsonObject rewards = root.getAsJsonObject("rewards");
                        if (rewards.has("experience") && rewards.get("experience").isJsonPrimitive()) {
                            xp = Math.max(0, rewards.get("experience").getAsInt());
                        }
                        if (rewards.has("recipes") && rewards.get("recipes").isJsonArray()) {
                            for (JsonElement el : rewards.getAsJsonArray("recipes")) {
                                if (el.isJsonPrimitive()) recipes.add(el.getAsString());
                            }
                        }
                        if (rewards.has("loot") && rewards.get("loot").isJsonArray()) {
                            for (JsonElement el : rewards.getAsJsonArray("loot")) {
                                if (el.isJsonPrimitive()) loot.add(el.getAsString());
                            }
                        }
                    }
                    return new JsonMeta(display, parent, List.copyOf(reqs), xp, List.copyOf(recipes), List.copyOf(loot));
                } catch (IOException | RuntimeException ignored) {}
            }
        }
        return null;
    }

    private static String jsonText(JsonElement element, Map<String, String> lang) {
        if (element == null || element.isJsonNull()) return "";
        if (element.isJsonPrimitive()) return stripColor(element.getAsString());
        if (element.isJsonArray()) {
            StringBuilder out = new StringBuilder();
            for (JsonElement child : element.getAsJsonArray()) out.append(jsonText(child, lang));
            return out.toString();
        }
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            StringBuilder out = new StringBuilder();
            if (obj.has("translate") && obj.get("translate").isJsonPrimitive()) {
                String key = obj.get("translate").getAsString();
                String template = lang.getOrDefault(key, obj.has("fallback") ? obj.get("fallback").getAsString() : humanize(key));
                List<String> args = new ArrayList<>();
                if (obj.has("with") && obj.get("with").isJsonArray()) {
                    for (JsonElement arg : obj.getAsJsonArray("with")) args.add(jsonText(arg, lang));
                }
                out.append(applyPlaceholders(template, args));
            } else if (obj.has("text") && obj.get("text").isJsonPrimitive()) {
                out.append(obj.get("text").getAsString());
            }
            if (obj.has("extra") && obj.get("extra").isJsonArray()) {
                for (JsonElement child : obj.getAsJsonArray("extra")) out.append(jsonText(child, lang));
            }
            return stripColor(out.toString());
        }
        return "";
    }

    private static Material jsonIcon(JsonElement element) {
        if (element == null || !element.isJsonObject()) return Material.BOOK;
        JsonObject obj = element.getAsJsonObject();
        String id = obj.has("id") && obj.get("id").isJsonPrimitive() ? obj.get("id").getAsString()
                : obj.has("item") && obj.get("item").isJsonPrimitive() ? obj.get("item").getAsString() : null;
        Material match = matchMaterial(id);
        return match != null ? match : Material.BOOK;
    }

    private static Map<String, String> loadEnglishLang() {
        List<ClassLoader> loaders = new ArrayList<>();
        addLoader(loaders, Bukkit.class.getClassLoader());
        addLoader(loaders, Advancement.class.getClassLoader());
        addLoader(loaders, Thread.currentThread().getContextClassLoader());
        return loadEnglishLang(loaders);
    }

    private static Map<String, String> loadEnglishLang(List<ClassLoader> loaders) {
        for (ClassLoader loader : loaders) {
            try (InputStream stream = loader.getResourceAsStream("assets/minecraft/lang/en_us.json")) {
                if (stream == null) continue;
                JsonObject obj = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                Map<String, String> map = new HashMap<>(obj.size());
                for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) {
                        map.put(entry.getKey(), entry.getValue().getAsString());
                    }
                }
                return Collections.unmodifiableMap(map);
            } catch (IOException | RuntimeException ignored) {}
        }
        return Map.of();
    }

    private static void addLoader(List<ClassLoader> loaders, ClassLoader loader) {
        if (loader != null && !loaders.contains(loader)) loaders.add(loader);
    }

    private static Method findMethod(Class<?> type, String name) {
        try {
            Method method = type.getMethod(name);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static String stripColor(String input) {
        if (input == null) return "";
        String stripped = ChatColor.stripColor(input);
        return stripped == null ? input : stripped;
    }

    public List<AdvancementInfo> advancements() { return ordered; }
    public List<AdvancementCategory> categories() { return categories; }
    public AdvancementInfo info(String key) { return byKey.get(key); }
    public AdvancementCategory category(String rootKey) { return categoryByKey.get(rootKey); }
    public Set<String> keys() { return byKey.keySet(); }
    public Advancement handle(String key) { return liveHandles.get(key); }
    public List<AdvancementInfo> advancementsIn(String categoryKey) {
        if (categoryKey == null || categoryKey.equals("__ALL__")) return ordered;
        AdvancementCategory category = categoryByKey.get(categoryKey);
        return category == null ? List.of() : category.advancements();
    }

    public String criterionLabel(String criterionKey) {
        if (criterionKey == null || criterionKey.isBlank()) return "Unknown";
        String id = criterionKey.contains(":") ? criterionKey.substring(criterionKey.indexOf(':') + 1) : criterionKey;
        for (String prefix : LANG_PREFIXES) {
            String value = lang.get(prefix + id);
            if (value != null && !value.isBlank()) return value;
        }
        return humanize(id);
    }

    public Material criterionIcon(String criterionKey, boolean done) {
        if (criterionKey != null && !criterionKey.isBlank()) {
            String id = criterionKey.contains(":") ? criterionKey.substring(criterionKey.indexOf(':') + 1) : criterionKey;
            Material direct = matchMaterial(id);
            if (direct != null) return direct;
            Material egg = matchMaterial(id + "_spawn_egg");
            if (egg != null) return egg;
            String special = SPECIAL_ICONS.get(id.toLowerCase(Locale.ROOT));
            if (special != null) {
                Material specialMat = matchMaterial(special);
                if (specialMat != null) return specialMat;
            }
        }
        return done ? Material.LIME_DYE : Material.GRAY_DYE;
    }

    public String rewardLabel(String key) {
        if (key == null || key.isBlank()) return "";
        String id = key.contains(":") ? key.substring(key.indexOf(':') + 1) : key;
        int slash = id.lastIndexOf('/');
        if (slash >= 0) id = id.substring(slash + 1);
        return humanize(id);
    }

    private static Material matchMaterial(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String id = raw.contains(":") ? raw.substring(raw.indexOf(':') + 1) : raw;
        String upper = id.toUpperCase(Locale.ROOT);
        Material material = Material.matchMaterial(upper);
        if (material == null) material = Material.getMaterial(upper);
        return material != null && material != Material.AIR && material.isItem() ? material : null;
    }

    public static String humanize(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String cleaned = raw.contains(":") ? raw.substring(raw.indexOf(':') + 1) : raw;
        String[] parts = cleaned.replace('.', '_').replace('/', '_').replace('-', '_').split("_+");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) out.append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return out.toString();
    }
}
