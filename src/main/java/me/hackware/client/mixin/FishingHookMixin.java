package me.hackware.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.hackware.client.systems.modules.categories.movement.Velocity;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Prevents fishing rod pull when the Velocity module's fishing setting is enabled.
 * Hooks {@code handleEntityEvent} which calls {@code pullEntity(Entity)} when the
 * server signals a successful hook retraction (status byte 31).
 */
@Mixin(FishingHook.class)
public abstract class FishingHookMixin {

    @WrapOperation(
            method = "handleEntityEvent",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/entity/projectile/FishingHook;pullEntity(Lnet/minecraft/world/entity/Entity;)V"))
    private void hackware$cancelFishingPull(FishingHook instance, Entity entity, Operation<Void> original) {
        Minecraft mc = Minecraft.getInstance();
        // Only cancel for the local player; let everything else through
        if (entity != mc.player) {
            original.call(instance, entity);
            return;
        }

        Velocity v = Velocity.get();
        if (v == null || !v.isEnabled() || !v.shouldCancelPulling()) {
            original.call(instance, entity);
        }
    }
}
