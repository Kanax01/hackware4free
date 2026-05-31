package me.hackware.api.util;

import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

/**
 * Enchantment utilities using the 1.21+ registry-based enchantment system.
 * All methods require a loaded level for registry access.
 */
public final class EnchantUtil {

    private static final Minecraft mc = Minecraft.getInstance();

    private EnchantUtil() {}

    /**
     * Get the level of an enchantment on an item stack.
     *
     * @param stack the item to check
     * @param key   the enchantment resource key (e.g. {@code Enchantments.SILK_TOUCH})
     * @return the enchantment level, or 0 if not present
     */
    public static int getLevel(ItemStack stack, ResourceKey<Enchantment> key) {
        if (mc.level == null || stack.isEmpty()) return 0;
        Holder<Enchantment> holder = getHolder(key);
        if (holder == null) return 0;
        return EnchantmentHelper.getItemEnchantmentLevel(holder, stack);
    }

    /**
     * Check whether an item has at least one level of the given enchantment.
     */
    public static boolean has(ItemStack stack, ResourceKey<Enchantment> key) {
        return getLevel(stack, key) > 0;
    }

    /**
     * Resolve a {@link ResourceKey} to a {@link Holder} using the current level's registry.
     *
     * @return the holder, or null if the level is not loaded or the key is invalid
     */
    public static Holder<Enchantment> getHolder(ResourceKey<Enchantment> key) {
        if (mc.level == null) return null;
        Registry<Enchantment> registry = mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        return registry.getOrThrow(key);
    }
}
