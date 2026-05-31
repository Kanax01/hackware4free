package me.hackware.client.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.function.Supplier;

/**
 * A UI element that renders a player's face (head) like in the tab list.
 * Accepts a Supplier so the skin can load asynchronously in the background.
 */
public class PlayerHead extends UIElement<PlayerHead> {

    private final Supplier<PlayerSkin> skinSupplier;
    private int faceSize = 8;

    public PlayerHead(Supplier<PlayerSkin> skinSupplier) {
        this.skinSupplier = skinSupplier;
    }

    public PlayerHead(PlayerSkin skin) {
        this.skinSupplier = () -> skin;
    }

    public PlayerHead faceSize(int size) {
        this.faceSize = size;
        return this;
    }

    @Override
    public void measure(Font font) {
        computedWidth = fixedWidth > 0 ? fixedWidth : faceSize + paddingLeft + paddingRight;
        computedHeight = fixedHeight > 0 ? fixedHeight : faceSize + paddingTop + paddingBottom;
    }

    @Override
    public void render(GuiGraphics graphics, Font font) {
        int x = computedX + paddingLeft;
        int y = computedY + paddingTop;
        PlayerSkin skin = skinSupplier.get();
        PlayerFaceRenderer.draw(graphics, skin, x, y, faceSize);
    }
}
