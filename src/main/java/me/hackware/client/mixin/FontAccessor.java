package me.hackware.client.mixin;

import net.minecraft.client.gui.Font;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes a setter for {@link Font#lineHeight} so {@code Fonts} can keep
 * vanilla layout helpers (everywhere using {@code font.lineHeight}) in sync
 * with the rendered AWT font's actual height when the global override is on.
 */
@Mixin(Font.class)
public interface FontAccessor {

    @Accessor("lineHeight")
    @Mutable
    void hackware$setLineHeight(int value);
}
