package me.hackware.client.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntity.class)
public interface LivingEntityAccessor {

    @Accessor("noJumpDelay")
    int getNoJumpDelay();

    @Accessor("noJumpDelay")
    void setNoJumpDelay(int value);

    @Invoker("getCurrentSwingDuration")
    int invokeGetCurrentSwingDuration();
}
