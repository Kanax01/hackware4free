package me.hackware.api.event.impl.render;

import me.hackware.api.event.Event;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Fired during 2D HUD rendering (overlay pass).
 * Use this for drawing HUD elements, overlays, indicators, etc.
 */
public class Render2DEvent extends Event {

    private final GuiGraphics graphics;
    private final float partialTick;
    private final int screenWidth;
    private final int screenHeight;

    public Render2DEvent(GuiGraphics graphics, float partialTick, int screenWidth, int screenHeight) {
        this.graphics = graphics;
        this.partialTick = partialTick;
        this.screenWidth = screenWidth;
        this.screenHeight = screenHeight;
    }

    public GuiGraphics getGraphics() { return graphics; }
    public float getPartialTick() { return partialTick; }
    public int getScreenWidth() { return screenWidth; }
    public int getScreenHeight() { return screenHeight; }
}
