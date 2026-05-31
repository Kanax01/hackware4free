package me.hackware.client.mixin;

import net.minecraft.client.model.animal.fish.SalmonModel;
import net.minecraft.client.renderer.entity.SalmonRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SalmonRenderer.class)
public interface SalmonRendererAccessor {

    @Accessor("smallSalmonModel")
    SalmonModel hackware$getSmallModel();

    @Accessor("mediumSalmonModel")
    SalmonModel hackware$getMediumModel();

    @Accessor("largeSalmonModel")
    SalmonModel hackware$getLargeModel();
}
