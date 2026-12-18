package de.skystats.model;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import java.util.List;
import java.util.Objects;

public final class AdvancementInfo {
    private final String key;
    private final String categoryKey;
    private final String parentKey;
    private final String title;
    private final String description;
    private final Material iconMaterial;
    private final ItemStack iconTemplate;
    private final AdvancementFrame frame;
    private final boolean hidden;
    private final boolean showToast;
    private final boolean announceToChat;
    private final boolean root;
    private final float x;
    private final float y;
    private final List<String> criteria;
    private final List<List<String>> requirements;
    private final int rewardExperience;
    private final List<String> rewardRecipes;
    private final List<String> rewardLoot;

    public AdvancementInfo(String key, String categoryKey, String parentKey, String title, String description,
                           Material iconMaterial, ItemStack iconTemplate, AdvancementFrame frame,
                           boolean hidden, boolean showToast, boolean announceToChat, boolean root,
                           float x, float y, List<String> criteria, List<List<String>> requirements,
                           int rewardExperience, List<String> rewardRecipes, List<String> rewardLoot) {
        this.key = Objects.requireNonNull(key, "key");
        this.categoryKey = Objects.requireNonNull(categoryKey, "categoryKey");
        this.parentKey = parentKey;
        this.title = title == null || title.isBlank() ? key : title;
        this.description = description == null ? "" : description;
        this.iconMaterial = safeMaterial(iconMaterial);
        this.iconTemplate = safeTemplate(iconTemplate, this.iconMaterial);
        this.frame = frame == null ? AdvancementFrame.TASK : frame;
        this.hidden = hidden;
        this.showToast = showToast;
        this.announceToChat = announceToChat;
        this.root = root;
        this.x = x;
        this.y = y;
        this.criteria = List.copyOf(criteria);
        if (!requirements.isEmpty()) {
            this.requirements = requirements.stream().map(List::copyOf).toList();
        } else if (!this.criteria.isEmpty()) {
            this.requirements = this.criteria.stream().map(List::of).toList();
        } else {
            this.requirements = List.of();
        }
        this.rewardExperience = Math.max(0, rewardExperience);
        this.rewardRecipes = List.copyOf(rewardRecipes);
        this.rewardLoot = List.copyOf(rewardLoot);
    }

    private static Material safeMaterial(Material material) {
        return material != null && material != Material.AIR && material.isItem() ? material : Material.BOOK;
    }

    private static ItemStack safeTemplate(ItemStack template, Material fallback) {
        if (template == null || template.getType() == Material.AIR || !template.getType().isItem()) return null;
        ItemStack copy = template.clone();
        copy.setAmount(1);
        return copy;
    }

    public String key() { return key; }
    public String categoryKey() { return categoryKey; }
    public String parentKey() { return parentKey; }
    public String title() { return title; }
    public String description() { return description; }
    public Material iconMaterial() { return iconMaterial; }
    public ItemStack icon() {
        if (iconTemplate != null) {
            ItemStack copy = iconTemplate.clone();
            copy.setAmount(1);
            return copy;
        }
        return new ItemStack(iconMaterial);
    }
    public AdvancementFrame frame() { return frame; }
    public boolean hidden() { return hidden; }
    public boolean showToast() { return showToast; }
    public boolean announceToChat() { return announceToChat; }
    public boolean root() { return root; }
    public float x() { return x; }
    public float y() { return y; }
    public List<String> criteria() { return criteria; }
    public List<List<String>> requirements() { return requirements; }
    public int rewardExperience() { return rewardExperience; }
    public List<String> rewardRecipes() { return rewardRecipes; }
    public List<String> rewardLoot() { return rewardLoot; }
    public int totalRequirements() { return Math.max(1, requirements.size()); }
    public boolean hasRewards() { return rewardExperience > 0 || !rewardRecipes.isEmpty() || !rewardLoot.isEmpty(); }
    public boolean multiCriteria() { return criteria.size() > 1 || requirements.size() > 1; }
}
