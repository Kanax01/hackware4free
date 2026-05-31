package me.hackware.client.mixin;

import me.hackware.api.util.IForceNearestItem;
import net.minecraft.client.gui.render.state.GuiItemRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Injects flags into every {@link GuiItemRenderState}:
 * <ul>
 *   <li>{@code forceNearest} — forces NEAREST filtering on atlas blits</li>
 *   <li>{@code forceDirectRender} — redirects items to a separate high-resolution
 *       atlas so they remain crisp at any zoom level (used by Nametags).</li>
 * </ul>
 */
@Mixin(GuiItemRenderState.class)
public class GuiItemRenderStateMixin implements IForceNearestItem {

    @Unique
    private boolean hackware$forceNearest;

    @Unique
    private boolean hackware$forceDirectRender;

    @Override
    public boolean hackware$isForceNearest() {
        return hackware$forceNearest;
    }

    @Override
    public void hackware$setForceNearest(boolean value) {
        this.hackware$forceNearest = value;
    }

    @Override
    public boolean hackware$isForceDirectRender() {
        return hackware$forceDirectRender;
    }

    @Override
    public void hackware$setForceDirectRender(boolean value) {
        this.hackware$forceDirectRender = value;
    }
}
