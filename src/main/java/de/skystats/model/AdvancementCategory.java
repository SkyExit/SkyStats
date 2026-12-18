package de.skystats.model;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import java.util.List;
import java.util.Objects;

public record AdvancementCategory(String rootKey, String title, String description,
                                  Material iconMaterial, ItemStack iconTemplate,
                                  List<AdvancementInfo> advancements) {
    public AdvancementCategory {
        Objects.requireNonNull(rootKey, "rootKey");
        title = title == null || title.isBlank() ? rootKey : title;
        description = description == null ? "" : description;
        iconMaterial = iconMaterial != null && iconMaterial != Material.AIR && iconMaterial.isItem() ? iconMaterial : Material.BOOK;
        if (iconTemplate != null && iconTemplate.getType() != Material.AIR && iconTemplate.getType().isItem()) {
            ItemStack copy = iconTemplate.clone();
            copy.setAmount(1);
            iconTemplate = copy;
        } else {
            iconTemplate = null;
        }
        advancements = List.copyOf(advancements);
    }

    public ItemStack icon() {
        if (iconTemplate != null) {
            ItemStack copy = iconTemplate.clone();
            copy.setAmount(1);
            return copy;
        }
        return new ItemStack(iconMaterial);
    }
}
