package de.skystats.ui;

import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.meta.ItemMeta;
import java.lang.reflect.Method;

/** Applies enchantment glint and clean tooltip flags across Spigot/Paper 1.18–26.3. */
public final class ItemGlint {
    private static final Method GLINT_OVERRIDE = findGlintOverride();
    private static final ItemFlag EXTRA_TOOLTIP_FLAG = findExtraTooltipFlag();

    private ItemGlint() {}

    private static Method findGlintOverride() {
        try {
            return ItemMeta.class.getMethod("setEnchantmentGlintOverride", Boolean.class);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static ItemFlag findExtraTooltipFlag() {
        for (String name : new String[] {"HIDE_ADDITIONAL_TOOLTIP", "HIDE_POTION_EFFECTS"}) {
            try {
                return ItemFlag.valueOf(name);
            } catch (IllegalArgumentException ignored) {}
        }
        return null;
    }

    public static void apply(ItemMeta meta, boolean glint) {
        if (meta == null) return;
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
        if (EXTRA_TOOLTIP_FLAG != null) meta.addItemFlags(EXTRA_TOOLTIP_FLAG);
        if (glint) {
            meta.addEnchant(Enchantment.MENDING, 1, true);
        } else {
            for (Enchantment enchant : meta.getEnchants().keySet()) {
                meta.removeEnchant(enchant);
            }
        }
        if (GLINT_OVERRIDE != null) {
            try {
                GLINT_OVERRIDE.invoke(meta, glint ? Boolean.TRUE : Boolean.FALSE);
            } catch (ReflectiveOperationException ignored) {}
        }
    }
}
