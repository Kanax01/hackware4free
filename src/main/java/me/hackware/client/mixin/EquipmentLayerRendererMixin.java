package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.client.ViaTweaks;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * ViaTweaks: ensure a Via-rewritten armor stack has its TRIM component
 * restored from custom_data <em>before</em> {@code renderLayers} reads
 * {@code DataComponents.TRIM}. Targeting only this entry point — instead
 * of every {@code getComponents()} call game-wide — keeps the swap free
 * of the per-frame, per-component-read overhead that crushed FPS.
 *
 * <p>Both overloads of {@code renderLayers} have {@code ItemStack} as
 * their 5th parameter; a method-name {@code @ModifyVariable} matches
 * both without needing a full descriptor.</p>
 */
@Mixin(EquipmentLayerRenderer.class)
public abstract class EquipmentLayerRendererMixin {

    @ModifyVariable(method = "renderLayers", at = @At("HEAD"), argsOnly = true)
    private ItemStack hackware$ensureViaTrim(ItemStack stack) {
        ViaTweaks.ensureSwapped(stack);
        return stack;
    }
}
