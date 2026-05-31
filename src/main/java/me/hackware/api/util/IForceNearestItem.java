package me.hackware.api.util;

/**
 * Duck interface implemented on {@link net.minecraft.client.gui.render.state.GuiItemRenderState}
 * via {@link GuiItemRenderStateMixin}.  Allows callers to stamp per-item
 * flags at render-item time so the deferred rendering in
 * {@link net.minecraft.client.gui.render.GuiRenderer} can honour them.
 */
public interface IForceNearestItem {
    boolean hackware$isForceNearest();
    void hackware$setForceNearest(boolean value);

    boolean hackware$isForceDirectRender();
    void hackware$setForceDirectRender(boolean value);
}
