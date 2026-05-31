package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.EnchantUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.Equippable;

/**
 * Automatically equips the best armor pieces from inventory.
 */
public class AutoArmor extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    /** Maps armorSlotId (0-3) to the corresponding EquipmentSlot. */
    private static final EquipmentSlot[] ARMOR_SLOTS = {
        EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };

    // ═══════════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════════

    // ─── General ─────────────────────────────────────────────────

    private final NumberSetting<Integer> swapDelay = addSettings(
            new NumberSetting<>("Swap Delay", "The delay in ticks between equipping armor pieces.", 0)
                    .min(0).max(5));

    private final BooleanSetting disableInInventory = addSettings(
            new BooleanSetting("Disable In Inventory", "Disables auto armor while inventory is open.", true));

    // ─── Anti-Break (toggleable) ─────────────────────────────────

    private final SettingGroup antiBreakGroup = addSettings(
            new SettingGroup("Anti-Break", "Takes off armor if it is about to break.")
                    .toggleable().defaultValue(true));

    private final NumberSetting<Integer> durabilityThreshold = antiBreakGroup.addSettings(
            new NumberSetting<>("Durability Threshold", "Durability percent used for dequip or minimum swap threshold.", 5)
                    .min(0).max(100));

    // ─── Armor Preferences ───────────────────────────────────────

    private final SettingGroup armorGroup = addSettings(
            new SettingGroup("Armor Preferences", "Preferred protection enchantment per armor slot."));

    private final BooleanSetting blastPriority = armorGroup.addSettings(
            new BooleanSetting("Blast Priority", "Prioritize Blast Protection on every armor slot.", true));

    private final EnumSetting<ProtectionChoice> helmetPref = armorGroup.addSettings(
            new EnumSetting<>("Helmet", "Protection choice for helmet.", ProtectionChoice.Protection));

    private final EnumSetting<ProtectionChoice> chestplatePref = armorGroup.addSettings(
            new EnumSetting<>("Chestplate", "Protection choice for chestplate.", ProtectionChoice.Protection));

    private final EnumSetting<ProtectionChoice> leggingsPref = armorGroup.addSettings(
            new EnumSetting<>("Leggings", "Protection choice for leggings.", ProtectionChoice.BlastProtection));

    private final EnumSetting<ProtectionChoice> bootsPref = armorGroup.addSettings(
            new EnumSetting<>("Boots", "Protection choice for boots.", ProtectionChoice.Protection));

    // ─── Avoided Enchantments ────────────────────────────────────

    private final SettingGroup avoidGroup = addSettings(
            new SettingGroup("Avoided Enchantments", "Enchantments that should be avoided."));

    private final BooleanSetting avoidBindingCurse = avoidGroup.addSettings(
            new BooleanSetting("Binding Curse", "Avoid items with Curse of Binding.", true));

    private final BooleanSetting avoidFrostWalker = avoidGroup.addSettings(
            new BooleanSetting("Frost Walker", "Avoid items with Frost Walker.", true));

    // ─── Elytra (toggleable) ─────────────────────────────────────

    private final SettingGroup elytraGroup = addSettings(
            new SettingGroup("Elytra", "Allows swapping elytra with chestplate.")
                    .toggleable().defaultValue(true));

    private final BooleanSetting elytraAntiBreak = elytraGroup.addSettings(
            new BooleanSetting("Anti-Break", "Swaps elytra when it is about to break while flying.", true));

    private final NumberSetting<Integer> elytraDurabilityThreshold = elytraGroup.addSettings(
            new NumberSetting<>("Durability Threshold", "Remaining durability to trigger elytra swap.", 1)
                    .min(0).max(432)
                    .visible(() -> elytraAntiBreak.get()));

    // ─── ChestSwap Fix ─────────────────────────────────────────────

    private final BooleanSetting chestSwapFix = addSettings(
            new BooleanSetting("ChestSwap Fix", "Prevents AutoArmor from re-equipping elytra after ChestSwap swaps to chestplate.", true));

    // ═══════════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════════

    private int timer;
    private int elytraRecoveryTicks;

    // ═══════════════════════════════════════════════════════════════
    //  Constructor / lifecycle
    // ═══════════════════════════════════════════════════════════════

    public AutoArmor() {
        super("AutoArmor", "Automatically equips the best armor.", Category.COMBAT);
    }

    @Override
    protected void onEnable() {
        timer = 0;
        elytraRecoveryTicks = 0;
    }

    public void onChestSwapToChestplate() {
        if (chestSwapFix.get()) {
            elytraRecoveryTicks = 0;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Tick logic
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;
        if (disableInInventory.get() && mc.screen instanceof InventoryScreen) return;

        trackRecentElytraFlight();
        if (tryRecoverBrokenFlyingElytra()) return;

        if (timer > 0) {
            timer--;
            return;
        }

        if (antiBreakGroup.get() && tryDequipLowDurabilityArmor()) return;
        if (trySwapFlyingElytra()) return;

        if (tryEquipBestArmor(3, helmetPref.get())) return;     // HEAD
        if (tryEquipBestArmor(2, chestplatePref.get())) return;  // CHEST
        if (tryEquipBestArmor(1, leggingsPref.get())) return;    // LEGS
        tryEquipBestArmor(0, bootsPref.get());                    // FEET
    }

    // ═══════════════════════════════════════════════════════════════
    //  Armor equipping
    // ═══════════════════════════════════════════════════════════════

    private boolean tryEquipBestArmor(int armorSlotId, ProtectionChoice preferredProtection) {
        EquipmentSlot slot = ARMOR_SLOTS[armorSlotId];
        ItemStack equipped = mc.player.getItemBySlot(slot);
        boolean isElytraEquipped = equipped.is(Items.ELYTRA);

        // Don't replace an elytra in the chest slot if elytra feature is enabled
        if (armorSlotId == 2 && isElytraEquipped && elytraGroup.get()) return false;

        int currentScore = scoreEquipped(equipped, armorSlotId, preferredProtection);
        int bestScore = currentScore;
        int bestSlot = -1;

        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;

            Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
            if (equippable == null || equippable.slot() != slot) continue;
            if (stack.is(Items.ELYTRA)) continue;

            if (hasBlacklistedEnchantment(stack)) continue;
            if (antiBreakGroup.get() && isBelowDurabilityThreshold(stack)) continue;

            int score = getScore(stack, slot, preferredProtection);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        if (bestSlot != -1) {
            moveToArmor(bestSlot, armorSlotId);
            timer = swapDelay.get();
            return true;
        }

        return false;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Scoring
    // ═══════════════════════════════════════════════════════════════

    private int scoreEquipped(ItemStack equipped, int armorSlotId, ProtectionChoice preferredProtection) {
        if (equipped.isEmpty()) return -1;
        if (equipped.is(Items.ELYTRA)) return elytraGroup.get() ? Integer.MAX_VALUE : -1;

        EquipmentSlot slot = ARMOR_SLOTS[armorSlotId];
        Equippable equippable = equipped.get(DataComponents.EQUIPPABLE);
        if (equippable == null || equippable.slot() != slot) return -1;
        if (hasBlacklistedEnchantment(equipped)) return -1;

        return getScore(equipped, slot, preferredProtection);
    }

    private int getScore(ItemStack stack, EquipmentSlot slot, ProtectionChoice preferredProtection) {
        ResourceKey<Enchantment> preferred = blastPriority.get()
            ? Enchantments.BLAST_PROTECTION
            : preferredProtection.toEnchantment();

        int score = 0;
        score += 3 * EnchantUtil.getLevel(stack, preferred);
        score += EnchantUtil.getLevel(stack, Enchantments.PROTECTION);
        score += EnchantUtil.getLevel(stack, Enchantments.BLAST_PROTECTION);
        score += EnchantUtil.getLevel(stack, Enchantments.FIRE_PROTECTION);
        score += EnchantUtil.getLevel(stack, Enchantments.PROJECTILE_PROTECTION);
        score += EnchantUtil.getLevel(stack, Enchantments.UNBREAKING);
        score += 2 * EnchantUtil.getLevel(stack, Enchantments.MENDING);

        // Defense + Toughness from attribute modifiers
        double[] defense = {0};
        double[] toughness = {0};
        stack.forEachModifier(slot, (attribute, modifier) -> {
            if (attribute.equals(Attributes.ARMOR)) defense[0] += modifier.amount();
            if (attribute.equals(Attributes.ARMOR_TOUGHNESS)) toughness[0] += modifier.amount();
        });
        score += (int) defense[0];
        score += (int) toughness[0];

        return score;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Enchantment blacklist
    // ═══════════════════════════════════════════════════════════════

    private boolean hasBlacklistedEnchantment(ItemStack stack) {
        if (avoidBindingCurse.get() && EnchantUtil.has(stack, Enchantments.BINDING_CURSE)) return true;
        if (avoidFrostWalker.get() && EnchantUtil.has(stack, Enchantments.FROST_WALKER)) return true;
        return false;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Durability helpers
    // ═══════════════════════════════════════════════════════════════

    private boolean isBelowDurabilityThreshold(ItemStack stack) {
        if (!stack.isDamageableItem()) return false;
        int remaining = stack.getMaxDamage() - stack.getDamageValue();
        int threshold = (int) Math.ceil(stack.getMaxDamage() * (durabilityThreshold.get() / 100.0));
        return remaining < threshold;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Anti-break dequip
    // ═══════════════════════════════════════════════════════════════

    private boolean tryDequipLowDurabilityArmor() {
        for (int armorSlotId = 0; armorSlotId < 4; armorSlotId++) {
            ItemStack equipped = mc.player.getItemBySlot(ARMOR_SLOTS[armorSlotId]);
            if (equipped.isEmpty()) continue;
            if (equipped.is(Items.ELYTRA)) continue;
            if (!equipped.isDamageableItem()) continue;

            int remaining = equipped.getMaxDamage() - equipped.getDamageValue();
            int threshold = (int) Math.ceil(equipped.getMaxDamage() * (durabilityThreshold.get() / 100.0));
            if (remaining > threshold) continue;

            int emptySlot = findEmptySlot();
            if (emptySlot == -1) return false;

            moveFromArmor(armorSlotId, emptySlot);
            timer = swapDelay.get();
            return true;
        }

        return false;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Elytra swap
    // ═══════════════════════════════════════════════════════════════

    private boolean trySwapFlyingElytra() {
        if (!elytraGroup.get()) return false;

        ItemStack equipped = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (!equipped.is(Items.ELYTRA)) return false;
        if (!elytraAntiBreak.get()) return false;
        if (!mc.player.isFallFlying()) return false;

        int remaining = equipped.getMaxDamage() - equipped.getDamageValue();
        if (remaining > elytraDurabilityThreshold.get()) return false;

        int bestSlot = -1;
        int bestRemaining = remaining;

        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!stack.is(Items.ELYTRA)) continue;
            if (hasBlacklistedEnchantment(stack)) continue;

            int otherRemaining = stack.getMaxDamage() - stack.getDamageValue();
            if (otherRemaining > bestRemaining) {
                bestRemaining = otherRemaining;
                bestSlot = i;
            }
        }

        if (bestSlot != -1) {
            // Try silent swap if in hotbar, otherwise use inventory clicks
            if (bestSlot >= 0 && bestSlot < 9) {
                InventoryUtil.silentSwapEquipElytra();
            } else {
                moveToArmor(bestSlot, 2); // armorSlotId 2 = CHEST
            }
            timer = swapDelay.get();
            return true;
        }

        return false;
    }

    private void trackRecentElytraFlight() {
        // Clear recovery state the moment the player is no longer airborne.
        // This prevents recovery from firing after landing even if the player recently flew.
        if (mc.player.onGround() || mc.player.isInWater() || mc.player.isInLava()) {
            elytraRecoveryTicks = 0;
            return;
        }

        ItemStack chest = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (mc.player.isFallFlying() && chest.is(Items.ELYTRA)) {
            // Keep a short grace window so we can recover if the current elytra breaks mid-flight.
            elytraRecoveryTicks = 20;
            return;
        }

        if (elytraRecoveryTicks > 0) {
            elytraRecoveryTicks--;
        }
    }

    private boolean tryRecoverBrokenFlyingElytra() {
        if (!elytraGroup.get() || !elytraAntiBreak.get()) return false;
        if (elytraRecoveryTicks <= 0) return false;
        if (mc.player.onGround() || mc.player.isInWater() || mc.player.isInLava()) return false;

        ItemStack chest = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.is(Items.ELYTRA)) return false;

        int bestSlot = -1;
        int bestRemaining = -1;

        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!stack.is(Items.ELYTRA)) continue;
            if (hasBlacklistedEnchantment(stack)) continue;

            int remaining = stack.getMaxDamage() - stack.getDamageValue();
            if (remaining <= elytraDurabilityThreshold.get()) continue;

            if (remaining > bestRemaining) {
                bestRemaining = remaining;
                bestSlot = i;
            }
        }

        if (bestSlot == -1) return false;

        moveToArmor(bestSlot, 2);
        tryStartFallFlying();

        timer = swapDelay.get();
        elytraRecoveryTicks = 0;
        return true;
    }

    private void tryStartFallFlying() {
        if (mc.player.onGround() || mc.player.isInWater() || mc.player.isInLava()) return;
        if (mc.getConnection() != null) {
            mc.getConnection().send(new ServerboundPlayerCommandPacket(
                    mc.player,
                    ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        }
        mc.player.startFallFlying();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Inventory helpers
    // ═══════════════════════════════════════════════════════════════

    /**
     * Moves an item from a player inventory slot to an armor slot using PICKUP clicks.
     * If armor is already equipped, the two items are swapped.
     *
     * @param invSlot     player inventory index (0-35)
     * @param armorSlotId armor slot index (0=feet, 1=legs, 2=chest, 3=head)
     */
    private void moveToArmor(int invSlot, int armorSlotId) {
        int syncId = mc.player.inventoryMenu.containerId;
        int srcContainer = InventoryUtil.toContainerSlot(invSlot);
        int armorContainer = 8 - armorSlotId;
        // Pick up item from inventory
        mc.gameMode.handleInventoryMouseClick(syncId, srcContainer, 0, ClickType.PICKUP, mc.player);
        // Place/swap into armor slot
        mc.gameMode.handleInventoryMouseClick(syncId, armorContainer, 0, ClickType.PICKUP, mc.player);
        // Put old armor piece (if any) back where the new one was
        mc.gameMode.handleInventoryMouseClick(syncId, srcContainer, 0, ClickType.PICKUP, mc.player);
    }

    /**
     * Moves an armor piece to an inventory slot using PICKUP clicks.
     *
     * @param armorSlotId   armor slot index (0=feet, 1=legs, 2=chest, 3=head)
     * @param targetInvSlot player inventory index (0-35)
     */
    private void moveFromArmor(int armorSlotId, int targetInvSlot) {
        int syncId = mc.player.inventoryMenu.containerId;
        int armorContainer = 8 - armorSlotId;
        int targetContainer = InventoryUtil.toContainerSlot(targetInvSlot);
        mc.gameMode.handleInventoryMouseClick(syncId, armorContainer, 0, ClickType.PICKUP, mc.player);
        mc.gameMode.handleInventoryMouseClick(syncId, targetContainer, 0, ClickType.PICKUP, mc.player);
    }

    private int findEmptySlot() {
        for (int i = 0; i < 36; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) return i;
        }
        return -1;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Enums
    // ═══════════════════════════════════════════════════════════════

    public enum ProtectionChoice {
        Protection,
        BlastProtection,
        FireProtection,
        ProjectileProtection;

        public ResourceKey<Enchantment> toEnchantment() {
            return switch (this) {
                case BlastProtection -> Enchantments.BLAST_PROTECTION;
                case FireProtection -> Enchantments.FIRE_PROTECTION;
                case ProjectileProtection -> Enchantments.PROJECTILE_PROTECTION;
                case Protection -> Enchantments.PROTECTION;
            };
        }
    }
}