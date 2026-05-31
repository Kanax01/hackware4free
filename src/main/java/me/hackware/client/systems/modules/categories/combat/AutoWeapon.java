package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.AttackEntityEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.api.util.EnchantUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RotationUtils;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

/**
 * Finds the best weapon in your hotbar and switches to it when attacking.
 */
public class AutoWeapon extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static final double BREACH_ARMOR_REDUCTION_PER_LEVEL = 0.15;
    private static final String ROTATION_ID = "auto-weapon";

    // ─── Settings ────────────────────────────────────────────────

    private final EnumSetting<Weapon> weapon = addSettings(new EnumSetting<>("Weapon", "Preferred weapon type.", Weapon.Sword));
    private final NumberSetting<Integer> threshold = addSettings(new NumberSetting<>("Threshold", "Damage lead required for a non-preferred weapon to be favoured.", 4).min(0).max(20).step(1));
    private final BooleanSetting antiBreak = addSettings(new BooleanSetting("Anti Break", "Prevents you from breaking your weapon.", false));
    private final BooleanSetting rotate = addSettings(new BooleanSetting("Rotate", "Send a rotation packet towards the target when attacking to prevent misses.", false));
    private final BooleanSetting silentSwap = addSettings(new BooleanSetting("Silent Swap", "Use the swap manager to change weapons without visibly switching.", false));
    private final BooleanSetting swapBack = addSettings(new BooleanSetting("Swap Back", "Swap back to your previous slot after attacking.", false).visible(() -> !silentSwap.get()));

    // ─── State ───────────────────────────────────────────────────

    private int previousSlot = -1;
    private boolean pendingSwapBack;
    private boolean silentSwapActive;
    private boolean pendingSilentSwapEnd;
    private boolean pendingRotationCancel;

    // ─── Constructor ─────────────────────────────────────────────

    public AutoWeapon() {
        super("AutoWeapon", "Finds the best weapon to use in your hotbar.", Category.COMBAT);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onDisable() {
        pendingSwapBack = false;
        previousSlot = -1;
        pendingSilentSwapEnd = false;
        pendingRotationCancel = false;
        RotationManager.get().release(ROTATION_ID);
        if (silentSwapActive) stopSilentSwap();
    }

    // ─── Attack handler ──────────────────────────────────────────

    @SubscribeEvent
    private void onAttack(AttackEntityEvent event) {
        if (mc.player == null) return;
        if (!(event.getEntity() instanceof LivingEntity livingEntity)) return;

        // Rotate towards the target so the hit registers even when sprinting / looking away
        if (rotate.get()) {
            rotateToEntity(livingEntity);
            pendingRotationCancel = true;
        }

        int best = getBestWeapon(livingEntity);
        if (best < 0 || best > 8) return;

        int currentSlot = mc.player.getInventory().getSelectedSlot();
        if (best == currentSlot) {
            pendingSilentSwapEnd = silentSwapActive && silentSwap.get();
            return;
        }

        if (silentSwap.get()) {
            if (performSilentSwap(best)) {
                pendingSilentSwapEnd = true;
            } else {
                InventoryUtil.swap(best);
            }
            return;
        }

        if (swapBack.get()) {
            previousSlot = currentSlot;
            pendingSwapBack = true;
        }

        InventoryUtil.swap(best);
    }

    // ─── Tick handler ────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null) return;

        // Cancel the rotation request one tick after the attack so it only lasts a single packet
        if (pendingRotationCancel) {
            RotationManager.get().release(ROTATION_ID);
            pendingRotationCancel = false;
        }

        if (silentSwapActive && !silentSwap.get()) {
            stopSilentSwap();
        }

        if (pendingSilentSwapEnd && silentSwapActive && silentSwap.get()) {
            stopSilentSwap();
            pendingSilentSwapEnd = false;
        }

        if (!silentSwap.get()) {
            pendingSilentSwapEnd = false;
            if (swapBack.get() && pendingSwapBack) {
                swapBackToPrevious();
            }
        } else {
            pendingSwapBack = false;
            previousSlot = -1;
        }
    }

    // ─── Best weapon selection ───────────────────────────────────

    private int getBestWeapon(LivingEntity target) {
        double swordDamage = Double.NEGATIVE_INFINITY;
        double axeDamage = Double.NEGATIVE_INFINITY;
        double maceDamage = Double.NEGATIVE_INFINITY;
        int swordSlot = -1;
        int axeSlot = -1;
        int maceSlot = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            if (!canUse(stack)) continue;

            if (stack.getItem() instanceof MaceItem) {
                double damage = getMaceDamage(target, stack);
                if (damage > maceDamage) {
                    maceDamage = damage;
                    maceSlot = i;
                }
            } else if (stack.getItem() instanceof AxeItem) {
                double damage = getAttackDamage(stack);
                if (damage > axeDamage) {
                    axeDamage = damage;
                    axeSlot = i;
                }
            } else if (isWeapon(stack) && !(stack.getItem() instanceof AxeItem)) {
                // Swords and other weapon items (not axes, not maces)
                double damage = getAttackDamage(stack);
                if (damage > swordDamage) {
                    swordDamage = damage;
                    swordSlot = i;
                }
            }
        }

        Weapon preferred = weapon.get();
        double preferredDamage = switch (preferred) {
            case Sword -> swordDamage;
            case Axe -> axeDamage;
            case Mace -> maceDamage;
        };
        int preferredSlot = switch (preferred) {
            case Sword -> swordSlot;
            case Axe -> axeSlot;
            case Mace -> maceSlot;
        };

        // Find best non-preferred weapon
        double bestOtherDamage = Double.NEGATIVE_INFINITY;
        int bestOtherSlot = -1;
        if (preferred != Weapon.Sword && swordSlot != -1 && swordDamage > bestOtherDamage) {
            bestOtherDamage = swordDamage;
            bestOtherSlot = swordSlot;
        }
        if (preferred != Weapon.Axe && axeSlot != -1 && axeDamage > bestOtherDamage) {
            bestOtherDamage = axeDamage;
            bestOtherSlot = axeSlot;
        }
        if (preferred != Weapon.Mace && maceSlot != -1 && maceDamage > bestOtherDamage) {
            bestOtherDamage = maceDamage;
            bestOtherSlot = maceSlot;
        }

        // Best of any type
        double bestAvailableDamage = Double.NEGATIVE_INFINITY;
        int bestAvailableSlot = -1;
        if (swordSlot != -1 && swordDamage > bestAvailableDamage) {
            bestAvailableDamage = swordDamage;
            bestAvailableSlot = swordSlot;
        }
        if (axeSlot != -1 && axeDamage > bestAvailableDamage) {
            bestAvailableDamage = axeDamage;
            bestAvailableSlot = axeSlot;
        }
        if (maceSlot != -1 && maceDamage > bestAvailableDamage) {
            bestAvailableDamage = maceDamage;
            bestAvailableSlot = maceSlot;
        }

        // Selection logic
        if (preferredSlot == -1) {
            if (bestOtherSlot != -1) return bestOtherSlot;
            if (bestAvailableSlot != -1) return bestAvailableSlot;
            return mc.player.getInventory().getSelectedSlot();
        }

        if (bestOtherSlot == -1) return preferredSlot;

        double diff = bestOtherDamage - preferredDamage;
        if (diff > threshold.get()) return bestOtherSlot;
        return preferredSlot;
    }

    // ─── Damage calculation ──────────────────────────────────────

    /**
     * Computes the base attack damage an item would deal from its attribute modifiers.
     * This reads the item's ATTACK_DAMAGE modifiers for the main hand slot and
     * adds the player's base attack damage attribute.
     */
    private double getAttackDamage(ItemStack stack) {
        if (mc.player == null) return 0;

        // Start with the player's base attack damage (usually 1.0)
        double baseDamage = mc.player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        double[] itemBonus = {0};

        stack.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            if (attribute.equals(Attributes.ATTACK_DAMAGE)) {
                if (modifier.operation() == AttributeModifier.Operation.ADD_VALUE) {
                    itemBonus[0] += modifier.amount();
                }
            }
        });

        return baseDamage + itemBonus[0];
    }

    /**
     * Mace damage with Breach enchantment consideration.
     */
    private double getMaceDamage(LivingEntity target, ItemStack stack) {
        double base = getAttackDamage(stack);
        int breachLevel = EnchantUtil.getLevel(stack, Enchantments.BREACH);
        if (breachLevel <= 0) return base;

        // Breach reduces armor effectiveness — for comparison purposes,
        // treat it as bonus damage proportional to target's armor.
        double targetArmor = target.getArmorValue();
        double armorReduction = targetArmor * BREACH_ARMOR_REDUCTION_PER_LEVEL * breachLevel;
        return base + Math.min(armorReduction, targetArmor);
    }

    // ─── Rotation ─────────────────────────────────────────────────

    private void rotateToEntity(Entity target) {
        Vec3 eyePos = mc.player.getEyePosition();
        Vec3 closest = RotationUtils.getClosestPointToEye(eyePos, target.getBoundingBox());
        float yRot = RotationUtils.getYRotToVec(eyePos, closest);
        float xRot = RotationUtils.getXRotToVec(eyePos, closest);
        RotationManager.get().requestSilentRotation(ROTATION_ID, 50, yRot, xRot);
    }

    // ─── Helpers ─────────────────────────────────────────────────

    /**
     * Whether the item is a weapon (has the WEAPON data component).
     */
    private static boolean isWeapon(ItemStack stack) {
        return stack.has(DataComponents.WEAPON);
    }

    private boolean canUse(ItemStack stack) {
        return !antiBreak.get() || (stack.getMaxDamage() - stack.getDamageValue()) > 10;
    }

    // ─── Silent swap ─────────────────────────────────────────────

    private boolean performSilentSwap(int slot) {
        if (mc.player == null) return false;
        SwapManager swap = SwapManager.get();
        if (slot == mc.player.getInventory().getSelectedSlot()) return false;

        ItemStack stack = mc.player.getInventory().getItem(slot);
        FindItemResult result = new FindItemResult(slot, stack.getCount());
        boolean swapped = swap.beginSwap(result, true);
        if (swapped) {
            silentSwapActive = true;
            return true;
        }
        return false;
    }

    private void stopSilentSwap() {
        if (!silentSwapActive) return;
        SwapManager.get().endSwap(true);
        silentSwapActive = false;
        pendingSilentSwapEnd = false;
    }

    private void swapBackToPrevious() {
        if (previousSlot == -1) {
            pendingSwapBack = false;
            return;
        }

        if (previousSlot >= 0 && previousSlot < 9
            && mc.player.getInventory().getSelectedSlot() != previousSlot) {
            InventoryUtil.swap(previousSlot);
        }

        pendingSwapBack = false;
        previousSlot = -1;
    }

    // ─── Enums ───────────────────────────────────────────────────

    public enum Weapon {
        Sword,
        Axe,
        Mace
    }
}
