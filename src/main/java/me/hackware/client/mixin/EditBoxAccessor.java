package me.hackware.client.mixin;

import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(EditBox.class)
public interface EditBoxAccessor {

    @Accessor("displayPos")
    int hackware$getDisplayPos();

    @Accessor("formatters")
    List<EditBox.TextFormatter> hackware$getFormatters();
}
