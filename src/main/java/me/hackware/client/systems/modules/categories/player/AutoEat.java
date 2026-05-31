package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.combat.AutoTotem;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Automatically eats food or golden apples based on hunger and health thresholds.
 * Delegates to {@link AutoTotem}'s offhand eating API when available.
 */
public class AutoEat extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final int HOTBAR_SIZE = 9;
    private static final int OFFHAND_SLOT = 40;

    private static final Set<Item> DEFAULT_FOOD_ITEMS = Set.of(
        Items.COOKED_BEEF,
        Items.COOKED_PORKCHOP,
        Items.GOLDEN_CARROT,
        Items.COOKED_MUTTON,
        Items.BAKED_POTATO
    );

    // ─── Settings ────────────────────────────────────────────────

    private final BooleanSetting continueUntilFull = addSettings(
        new BooleanSetting("Eat to Full", "Continue eating food until you are completely full.", false));

    private final BooleanSetting swapBack = addSettings(
        new BooleanSetting("Swap Back", "Swap back to your previous slot after eating.", true));

    private final SettingGroup foodGroup = addSettings(
        new SettingGroup("Food", "Enable automatic food eating.").toggleable().defaultValue(true));

    private final ListSetting<Item> foodWhitelist = foodGroup.addSettings(
        new ListSetting<Item>("Foods", "Food items that may be eaten automatically.")
            .options(getConsumableItems())
            .nameMapper(item -> item.getName().getString())
            .idMapper(item -> BuiltInRegistries.ITEM.getKey(item).toString())
            .defaultValue(new LinkedHashSet<>(DEFAULT_FOOD_ITEMS)));

    private final NumberSetting<Integer> hungerThreshold = foodGroup.addSettings(
        new NumberSetting<>("Hunger Threshold", "Start eating food when hunger falls below this level.", 16)
            .min(1).max(20).step(1));

    private final SettingGroup gappleGroup = addSettings(
        new SettingGroup("Golden Apples", "Enable automatic golden apple usage.").toggleable().defaultValue(true));

    private final NumberSetting<Double> gappleHealthThreshold = gappleGroup.addSettings(
        new NumberSetting<>("Min Health", "Eat a golden apple when health (with absorption) is at or below this value.", 12.0)
            .min(1.0).max(36.0).step(0.5));

    private final BooleanSetting gappleOnFire = gappleGroup.addSettings(
        new BooleanSetting("On Fire", "Eat a golden apple whenever you start burning.", true));

    // ─── State ───────────────────────────────────────────────────

    private boolean eating;
    private boolean usingAutoTotem;
    private EatMode eatMode = EatMode.NONE;
    private int currentSlot = -1;
    private int prevSlot = -1;
    private boolean lastBurning;
    private AutoTotem delegatedAutoTotem;

    // ─── Constructor ─────────────────────────────────────────────

    /** Returns all registered items that have a {@link DataComponents#FOOD} component (consumable). */
    private static List<Item> getConsumableItems() {
        List<Item> items = new ArrayList<>();
        for (Item item : BuiltInRegistries.ITEM) {
            if (item.components().get(DataComponents.FOOD) != null) {
                items.add(item);
            }
        }
        return items;
    }

    public AutoEat() {
        super("AutoEat", "Automatically eats food or golden apples.", Category.PLAYER);
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onDisable() {
        if (eating) stopEating();
    }

    // ─── Tick handler ────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null) return;

        boolean burning = mc.player.isOnFire();
        boolean burningStarted = !lastBurning && burning;

        if (eating) {
            if (!shouldContinue(burning)) {
                stopEating();
                lastBurning = burning;
                return;
            }

            if (!ensureValidItem()) {
                stopEating();
                lastBurning = burning;
                return;
            }

            eat();
        } else {
            EatPlan plan = planNextAction(burningStarted);
            if (plan != null) startEating(plan);
        }

        lastBurning = burning;
    }

    // ─── Planning ────────────────────────────────────────────────

    private EatPlan planNextAction(boolean burningStarted) {
        if (shouldEatGapple(burningStarted)) {
            int gapSlot = findGappleSlot();
            if (gapSlot != -1) return new EatPlan(EatMode.GAPPLE, gapSlot);
        }

        if (shouldEatFood()) {
            int foodSlot = findFoodSlot();
            if (foodSlot != -1) return new EatPlan(EatMode.FOOD, foodSlot);
        }

        return null;
    }

    // ─── Start / stop eating ─────────────────────────────────────

    private void startEating(EatPlan plan) {
        eatMode = plan.mode;
        currentSlot = plan.slot;
        prevSlot = -1;
        usingAutoTotem = false;
        delegatedAutoTotem = null;

        if (!tryUseAutoTotem(plan.slot)) {
            if (swapBack.get()) prevSlot = mc.player.getInventory().getSelectedSlot();
            if (!SwapManager.get().beginSwapSlot(plan.slot, false)) return;
            currentSlot = plan.slot;
        }

        eat();
    }

    private void stopEating() {
        if (!eating) return;

        setUseKeyPressed(false);
        eating = false;

        if (usingAutoTotem && delegatedAutoTotem != null) {
            delegatedAutoTotem.endExternalEatAssist();
        } else if (swapBack.get() && prevSlot != -1) {
            SwapManager.get().endSwap(false);
        }

        usingAutoTotem = false;
        delegatedAutoTotem = null;
        prevSlot = -1;
        currentSlot = -1;
        eatMode = EatMode.NONE;
    }

    /**
     * Attempts to delegate to AutoTotem's offhand eating system.
     * Returns true if AutoTotem took over the eat operation.
     */
    private boolean tryUseAutoTotem(int slot) {
        if (slot == -1 || slot == OFFHAND_SLOT) return false;

        AutoTotem autoTotem = ModuleManager.get().getModule("AutoTotem")
            .filter(m -> m instanceof AutoTotem)
            .map(m -> (AutoTotem) m)
            .orElse(null);

        if (autoTotem == null || !autoTotem.isEnabled() || !autoTotem.canAssistAutoEat()) return false;
        if (!autoTotem.beginExternalEatAssist(slot, swapBack.get())) return false;

        usingAutoTotem = true;
        delegatedAutoTotem = autoTotem;
        return true;
    }

    private void eat() {
        setUseKeyPressed(true);
        if (!mc.player.isUsingItem()) {
            // Trigger right click to start using the item
            mc.gameMode.useItem(mc.player, mc.player.getUsedItemHand() != null
                ? mc.player.getUsedItemHand() : net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        eating = true;
    }

    private void setUseKeyPressed(boolean pressed) {
        mc.options.keyUse.setDown(pressed);
    }

    // ─── Condition checks ────────────────────────────────────────

    private boolean shouldEatFood() {
        if (!foodGroup.get()) return false;
        return mc.player.getFoodData().getFoodLevel() <= hungerThreshold.get();
    }

    private boolean shouldEatGapple(boolean burningStarted) {
        if (!gappleGroup.get()) return false;
        double health = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        if (health <= gappleHealthThreshold.get()) return true;
        return gappleOnFire.get() && burningStarted && !hasFireResistance();
    }

    private boolean shouldContinue(boolean burning) {
        return switch (eatMode) {
            case FOOD -> shouldContinueFood();
            case GAPPLE -> shouldContinueGapple(burning);
            default -> false;
        };
    }

    private boolean shouldContinueFood() {
        if (!foodGroup.get()) return false;
        int hunger = mc.player.getFoodData().getFoodLevel();
        return continueUntilFull.get() ? hunger < 20 : hunger <= hungerThreshold.get();
    }

    private boolean shouldContinueGapple(boolean burning) {
        if (!gappleGroup.get()) return false;
        double health = mc.player.getHealth() + mc.player.getAbsorptionAmount();
        if (health <= gappleHealthThreshold.get()) return true;
        return gappleOnFire.get() && burning && !hasFireResistance();
    }

    private boolean hasFireResistance() {
        return mc.player != null && mc.player.hasEffect(MobEffects.FIRE_RESISTANCE);
    }

    // ─── Ensure valid food / gapple in hand ──────────────────────

    private boolean ensureValidItem() {
        return switch (eatMode) {
            case FOOD -> ensureFoodItem();
            case GAPPLE -> ensureGappleItem();
            default -> false;
        };
    }

    private boolean ensureFoodItem() {
        if (usingAutoTotem && delegatedAutoTotem != null) {
            if (mc.player == null) return false;
            if (isFoodStack(mc.player.getMainHandItem())) return true;

            if (delegatedAutoTotem.getFoodHandPreference() == AutoTotem.Hand.LEFT
                    && isFoodStack(mc.player.getOffhandItem())) {
                return true;
            }

            int nextSlot = findFoodSlot();
            if (nextSlot == -1) return false;
            return delegatedAutoTotem.updateExternalEatAssist(nextSlot);
        }

        if (currentSlot != -1 && isFoodStack(mc.player.getInventory().getItem(currentSlot))) return true;
        int nextSlot = findFoodSlot();
        if (nextSlot == -1) return false;
        SwapManager.get().endSwap(false);
        if (!SwapManager.get().beginSwapSlot(nextSlot, false)) return false;
        currentSlot = nextSlot;
        return true;
    }

    private boolean ensureGappleItem() {
        if (usingAutoTotem && delegatedAutoTotem != null) {
            if (mc.player == null) return false;
            if (isGapple(mc.player.getMainHandItem())) return true;

            if (delegatedAutoTotem.getFoodHandPreference() == AutoTotem.Hand.LEFT
                    && isGapple(mc.player.getOffhandItem())) {
                return true;
            }

            int nextSlot = findGappleSlot();
            if (nextSlot == -1) return false;
            return delegatedAutoTotem.updateExternalEatAssist(nextSlot);
        }

        if (currentSlot != -1 && isGapple(mc.player.getInventory().getItem(currentSlot))) return true;
        int nextSlot = findGappleSlot();
        if (nextSlot == -1) return false;
        SwapManager.get().endSwap(false);
        if (!SwapManager.get().beginSwapSlot(nextSlot, false)) return false;
        currentSlot = nextSlot;
        return true;
    }

    // ─── Slot helpers ────────────────────────────────────────────

    /**
     * Finds the best food slot in the hotbar (highest nutrition, then saturation).
     * Also checks the offhand.
     */
    private int findFoodSlot() {
        int slot = -1;
        int bestNutrition = -1;
        float bestSaturation = -1;

        for (int i = 0; i < HOTBAR_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (!isFoodStack(stack)) continue;

            FoodProperties food = stack.getItem().components().get(DataComponents.FOOD);
            if (food == null) continue;
            int nutrition = food.nutrition();
            float saturation = food.saturation();

            if (nutrition > bestNutrition || (nutrition == bestNutrition && saturation > bestSaturation)) {
                slot = i;
                bestNutrition = nutrition;
                bestSaturation = saturation;
            }
        }

        ItemStack offHand = mc.player.getOffhandItem();
        if (isFoodStack(offHand)) {
            FoodProperties food = offHand.getItem().components().get(DataComponents.FOOD);
            if (food != null && (food.nutrition() > bestNutrition
                    || (food.nutrition() == bestNutrition && food.saturation() > bestSaturation))) {
                slot = OFFHAND_SLOT;
            }
        }

        return slot;
    }

    /**
     * Finds a golden apple slot in the hotbar (enchanted preferred).
     * Also checks the offhand.
     */
    private int findGappleSlot() {
        int goldenAppleSlot = -1;

        for (int i = 0; i < HOTBAR_SIZE; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.is(Items.ENCHANTED_GOLDEN_APPLE)) return i;
            if (stack.is(Items.GOLDEN_APPLE) && goldenAppleSlot == -1) goldenAppleSlot = i;
        }

        ItemStack offHand = mc.player.getOffhandItem();
        if (offHand.is(Items.ENCHANTED_GOLDEN_APPLE)) return OFFHAND_SLOT;
        if (offHand.is(Items.GOLDEN_APPLE) && goldenAppleSlot == -1) return OFFHAND_SLOT;

        return goldenAppleSlot;
    }

    // ─── Item checks ─────────────────────────────────────────────

    private boolean isFoodStack(ItemStack stack) {
        if (stack.isEmpty()) return false;
        Item item = stack.getItem();
        if (!foodWhitelist.isSelected(item)) return false;
        return item.components().get(DataComponents.FOOD) != null;
    }

    private boolean isGapple(ItemStack stack) {
        return stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    // ─── Inner types ─────────────────────────────────────────────

    private enum EatMode {
        NONE,
        FOOD,
        GAPPLE
    }

    private static final class EatPlan {
        private final EatMode mode;
        private final int slot;

        private EatPlan(EatMode mode, int slot) {
            this.mode = mode;
            this.slot = slot;
        }
    }
}
