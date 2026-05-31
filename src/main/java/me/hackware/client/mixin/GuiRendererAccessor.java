package me.hackware.client.mixin;

import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.gui.render.state.pip.PictureInPictureRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/**
 * Accessor for {@link GuiRenderer}'s private {@code pictureInPictureRenderers}
 * map so we can register our custom PiP renderer at startup.
 */
@Mixin(GuiRenderer.class)
public interface GuiRendererAccessor {

    @Accessor("pictureInPictureRenderers")
    Map<Class<? extends PictureInPictureRenderState>, PictureInPictureRenderer<?>> hackware$getPictureInPictureRenderers();

    @Mutable
    @Accessor("pictureInPictureRenderers")
    void hackware$setPictureInPictureRenderers(Map<Class<? extends PictureInPictureRenderState>, PictureInPictureRenderer<?>> map);
}
