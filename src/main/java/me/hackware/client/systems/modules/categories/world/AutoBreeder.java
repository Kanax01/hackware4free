package me.hackware.client.systems.modules.categories.world;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.settings.MultiSelectSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Automatically breeds nearby animals by right-clicking them with the
 * appropriate food item. Skips mobs on breed cooldown (in love mode already
 * or babies).
 */
public class AutoBreeder extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Settings ─────────────────────────────────────────────

    private final MultiSelectSetting targets = addSettings(
        new MultiSelectSetting("Targets", MultiSelectSetting.Mode.BREEDABLE_ENTITIES));

    private final NumberSetting<Float> range = addSettings(
        new NumberSetting<>("Range", "Maximum distance to breed animals.", 3.0f)
            .min(1.0f).max(6.0f).step(0.5f));

    // ─── State ────────────────────────────────────────────────

    private final List<Animal> breedable = new ArrayList<>();

    public AutoBreeder() {
        super("AutoBreeder", "Automatically breeds nearby animals with the correct food.", Category.WORLD);
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        double reach = Math.min(range.get(), mc.player.entityInteractionRange());

        // ── Collect breedable animals in range ────────────────
        breedable.clear();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Animal animal)) continue;
            if (targets.selectedCount() > 0 && !targets.isSelected(entityId(entity))) continue;
            if (animal.isBaby()) continue;
            if (animal.isInLove()) continue;
            if (mc.player.distanceTo(animal) > reach) continue;

            // Check we actually have the food for this animal
            ItemStack mainHand = mc.player.getMainHandItem();
            ItemStack offHand = mc.player.getOffhandItem();
            boolean haveFood = animal.isFood(mainHand)
                    || animal.isFood(offHand)
                    || findFoodInHotbar(animal).found();
            if (!haveFood) continue;

            breedable.add(animal);
        }

        if (breedable.isEmpty()) return;

        // Sort by distance (nearest first)
        breedable.sort(Comparator.comparingDouble(a -> mc.player.distanceTo(a)));

        // ── Feed animals within interaction budget ────────────
        PacketLimits limits = PacketLimits.get();

        for (Animal animal : breedable) {
            if (limits != null && !limits.interactionLimiter.canConsume()) break;

            // Already in love from a previous feed this tick
            if (animal.isInLove()) continue;

            // Determine which hand (or hotbar slot) has the food
            InteractionHand feedHand = null;
            boolean swapped = false;

            if (animal.isFood(mc.player.getMainHandItem())) {
                feedHand = InteractionHand.MAIN_HAND;
            } else if (animal.isFood(mc.player.getOffhandItem())) {
                feedHand = InteractionHand.OFF_HAND;
            } else {
                // Try to swap the food into main hand
                FindItemResult food = findFoodInHotbar(animal);
                if (!food.found()) continue;
                SwapManager swap = SwapManager.get();
                if (!swap.beginSwap(food, true)) continue;
                feedHand = InteractionHand.MAIN_HAND;
                swapped = true;
            }

            // Interact with the entity (mirrors vanilla startUseItem flow: interactAt then interact)
            if (limits != null) limits.interactionLimiter.tryConsume();
            Vec3 hitPos = animal.getEyePosition().subtract(0, animal.getBbHeight() * 0.25, 0);
            EntityHitResult hitResult = new EntityHitResult(animal, hitPos);
            InteractionResult result = mc.gameMode.interactAt(mc.player, animal, hitResult, feedHand);
            if (!result.consumesAction()) {
                mc.gameMode.interact(mc.player, animal, feedHand);
            }

            if (swapped) {
                SwapManager.get().endSwap(true);
            }
        }
    }

    /**
     * Finds a food item for the given animal in the player's hotbar.
     */
    private static FindItemResult findFoodInHotbar(Animal animal) {
        return InventoryUtil.findInHotbar(stack -> animal.isFood(stack));
    }

    private static String entityId(Entity entity) {
        return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                .getKey(entity.getType()).toString();
    }
}
