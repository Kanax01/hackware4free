package me.hackware.api.event.impl.render;

import me.hackware.api.event.Event;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Fired after all world + HUD rendering is complete, but before the
 * frame is presented. Use for final-pass overlays.
 */
public class RenderOverlayEvent extends Event {

    private final GuiGraphics graphics;
    private final float partialTick;

    public RenderOverlayEvent(GuiGraphics graphics, float partialTick) {
        this.graphics = graphics;
        this.partialTick = partialTick;
    }

    public GuiGraphics getGraphics() { return graphics; }
    public float getPartialTick() { return partialTick; }
}
