package me.hackware.client.mixin;

import me.hackware.api.util.IForceNearestItem;
import me.hackware.api.util.RenderUtils;
import net.minecraft.client.gui.render.state.GuiItemRenderState;
import net.minecraft.client.gui.render.state.GuiRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts {@link GuiRenderState#submitItem} to stamp the per-item
 * forceNearest flag while the synchronous {@code renderItem()} call is
 * still on the stack (i.e. while {@link RenderUtils#forceNearestItems}
 * is still {@code true}).  The flag is later read by
 * {@link GuiRendererMixin} during the deferred blit.
 */
@Mixin(GuiRenderState.class)
public class GuiRenderStateMixin {

    @Inject(method = "submitItem", at = @At("HEAD"))
    private void hackware$stampForceNearest(GuiItemRenderState state, CallbackInfo ci) {
        if (RenderUtils.forceNearestItems) {
            ((IForceNearestItem) (Object) state).hackware$setForceNearest(true);
        }
        if (RenderUtils.forceDirectRenderItems) {
            ((IForceNearestItem) (Object) state).hackware$setForceDirectRender(true);
        }
    }
}
