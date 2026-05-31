package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.client.Fonts;
import net.minecraft.client.gui.Font;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Overrides {@link Font#width} to return the custom font's measured width when
 * {@code Fonts.isGlobal()} is on. Without this, vanilla layouts (Nametags,
 * HUD labels, etc.) reserve space using the bitmap font's metrics while
 * {@link GuiGraphicsMixin} draws with the AWT font, causing visible spacing
 * drift and overflow.
 */
@Mixin(Font.class)
public class FontMixin {

    @Inject(method = "width(Ljava/lang/String;)I", at = @At("HEAD"), cancellable = true)
    private void hackware$widthString(String text, CallbackInfoReturnable<Integer> cir) {
        if (text == null || !Fonts.isGlobal()) return;
        try {
            cir.setReturnValue((int) Math.ceil(Fonts.renderer().getTextWidth(text)));
        } catch (Exception ignored) {}
    }

    @Inject(method = "width(Lnet/minecraft/util/FormattedCharSequence;)I", at = @At("HEAD"), cancellable = true)
    private void hackware$widthFcs(FormattedCharSequence text, CallbackInfoReturnable<Integer> cir) {
        if (text == null || !Fonts.isGlobal()) return;
        try {
            cir.setReturnValue((int) Math.ceil(Fonts.renderer().getTextWidth(text)));
        } catch (Exception ignored) {}
    }
}
