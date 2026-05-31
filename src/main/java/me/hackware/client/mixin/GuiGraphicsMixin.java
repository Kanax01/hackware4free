package me.hackware.client.mixin;

import me.hackware.api.util.BatchedText;
import me.hackware.api.util.tooltip.BannerTooltipComponent;
import me.hackware.api.util.tooltip.ContainerTooltipComponent;
import me.hackware.api.util.tooltip.MapTooltipComponent;
import me.hackware.client.screen.clickgui.hud.HudTheme;
import me.hackware.client.systems.modules.categories.client.Fonts;
import me.hackware.client.systems.modules.categories.render.Tooltips;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2ic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import me.hackware.client.systems.modules.categories.render.Thumbnails;

import java.util.List;

@Mixin(GuiGraphics.class)
public abstract class GuiGraphicsMixin {

    @Unique private ContainerTooltipComponent hackware$outsideComponent;
    @Unique private MapTooltipComponent hackware$outsideMapComponent;
    @Unique private BannerTooltipComponent hackware$outsideBannerComponent;
    @Unique private int hackware$outsideExtraHeight;
    @Unique private int hackware$tooltipAnchorX, hackware$tooltipAnchorY;
    @Unique private int hackware$tooltipContentHeight;

    @Inject(method = "renderTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;Lnet/minecraft/resources/Identifier;)V", at = @At("HEAD"))
    private void hackware$beginTooltipRendering(Font font, List<ClientTooltipComponent> components, int mouseX, int mouseY, ClientTooltipPositioner positioner, @Nullable Identifier style, CallbackInfo ci) {
        // Extract outside-positioned container tooltip component from the list
        hackware$outsideComponent = null;
        hackware$outsideMapComponent = null;
        hackware$outsideBannerComponent = null;
        hackware$outsideExtraHeight = 0;
        for (int i = 0; i < components.size(); i++) {
            ClientTooltipComponent comp = components.get(i);
            if (comp instanceof ContainerTooltipComponent ctc) {
                if (ctc.getPosition() != ContainerTooltipComponent.Position.INSIDE) {
                    hackware$outsideComponent = ctc;
                    components.remove(i);
                    break;
                }
            } else if (comp instanceof MapTooltipComponent mtc) {
                if (mtc.getPosition() != MapTooltipComponent.Position.INSIDE) {
                    hackware$outsideMapComponent = mtc;
                    components.remove(i);
                    break;
                } else {
                    // Move INSIDE map to between map detail lines and advanced lines
                    components.remove(i);
                    int insertIdx = Tooltips.sMapComponentInsertIndex;
                    if (insertIdx >= 0 && insertIdx <= components.size()) {
                        components.add(insertIdx, mtc);
                    } else {
                        components.add(mtc); // fallback: append to end
                    }
                    break;
                }
            } else if (comp instanceof BannerTooltipComponent btc) {
                if (btc.getPosition() != BannerTooltipComponent.Position.INSIDE) {
                    hackware$outsideBannerComponent = btc;
                    components.remove(i);
                    break;
                }
            }
        }

        // When the preview is below the tooltip, inflate the height the positioner sees
        // so the entire unit (text + preview) is kept on-screen together.
        if (hackware$outsideComponent != null
                && hackware$outsideComponent.getPosition() == ContainerTooltipComponent.Position.BELOW) {
            hackware$outsideExtraHeight = hackware$outsideComponent.getHeight(font);
        } else if (hackware$outsideMapComponent != null
                && hackware$outsideMapComponent.getPosition() == MapTooltipComponent.Position.BELOW) {
            hackware$outsideExtraHeight = hackware$outsideMapComponent.getHeight(font);
        } else if (hackware$outsideBannerComponent != null
                && hackware$outsideBannerComponent.getPosition() == BannerTooltipComponent.Position.BELOW) {
            hackware$outsideExtraHeight = hackware$outsideBannerComponent.getHeight(font);
        }

        // Inject pending status effect custom components (replacing placeholder text lines)
        if (!Tooltips.sPendingEffectComponents.isEmpty() && Tooltips.sPendingInsertIndex >= 0) {
            int idx = Tooltips.sPendingInsertIndex;
            // Account for image component that vanilla inserts at index 1
            // (container previews that are INSIDE add 1 to indices >= 1)
            boolean hasInsideImage = false;
            for (ClientTooltipComponent c : components) {
                if (c instanceof ContainerTooltipComponent ctc && ctc.getPosition() == ContainerTooltipComponent.Position.INSIDE) {
                    hasInsideImage = true;
                    break;
                }
            }
            if (hasInsideImage && idx >= 1) idx++;

            java.util.List<net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent> pending = Tooltips.sPendingEffectComponents;
            for (int pi = 0; pi < pending.size() && (idx + pi) < components.size(); pi++) {
                components.set(idx + pi, pending.get(pi));
            }
            Tooltips.sPendingEffectComponents = new java.util.ArrayList<>();
            Tooltips.sPendingInsertIndex = -1;
        }

        Thumbnails.pushOverlaySuppression();
    }

    @Redirect(
        method = "renderTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;Lnet/minecraft/resources/Identifier;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;positionTooltip(IIIIII)Lorg/joml/Vector2ic;"))
    private Vector2ic hackware$adjustTooltipPosition(ClientTooltipPositioner positioner, int screenW, int screenH, int mouseX, int mouseY, int tipW, int tipH) {
        hackware$tooltipContentHeight = tipH;
        Vector2ic result = positioner.positionTooltip(screenW, screenH, mouseX, mouseY, tipW, tipH + hackware$outsideExtraHeight);
        hackware$tooltipAnchorX = result.x();
        hackware$tooltipAnchorY = result.y();
        Thumbnails.recordTooltipMask(result.x() - 4, result.y() - 4, tipW + 8, tipH + 8);
        return result;
    }

    @Inject(method = "renderTooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;Lnet/minecraft/resources/Identifier;)V", at = @At("RETURN"))
    private void hackware$endTooltipRendering(Font font, List<ClientTooltipComponent> components, int mouseX, int mouseY, ClientTooltipPositioner positioner, @Nullable Identifier style, CallbackInfo ci) {
        // Render outside-positioned container preview above or below the main tooltip
        if (hackware$outsideComponent != null) {
            GuiGraphics self = (GuiGraphics) (Object) this;
            ContainerTooltipComponent outside = hackware$outsideComponent;
            hackware$outsideComponent = null;

            int compWidth = outside.getWidth(font);
            int compHeight = outside.getHeight(font);
            int outsideX = hackware$tooltipAnchorX - 4;
            int outsideY;
            int spacing = 2;

            if (outside.getPosition() == ContainerTooltipComponent.Position.ABOVE) {
                outsideY = hackware$tooltipAnchorY - 4 - spacing - compHeight + 2;
                // If preview would go off-screen above, flip to below the tooltip
                if (outsideY < 0) {
                    outsideY = hackware$tooltipAnchorY + hackware$tooltipContentHeight + 4 + spacing - 2;
                }
                // Final clamp
                if (outsideY + compHeight > self.guiHeight()) outsideY = self.guiHeight() - compHeight;
                if (outsideY < 0) outsideY = 0;
            } else { // Below — positioner already accounted for combined height
                outsideY = hackware$tooltipAnchorY + hackware$tooltipContentHeight + 4 + spacing - 2;
            }

            // X clamping
            if (outsideX + compWidth > self.guiWidth()) outsideX = self.guiWidth() - compWidth;
            if (outsideX < 0) outsideX = 0;

            self.pose().pushMatrix();
            outside.renderImage(font, outsideX, outsideY, compWidth, compHeight, self);
            self.pose().popMatrix();

            // Record mask for outside component too
            Thumbnails.recordTooltipMask(outsideX, outsideY, compWidth, compHeight);
        }

        // Render outside-positioned map preview above or below the main tooltip
        if (hackware$outsideMapComponent != null) {
            GuiGraphics self = (GuiGraphics) (Object) this;
            MapTooltipComponent outsideMap = hackware$outsideMapComponent;
            hackware$outsideMapComponent = null;

            int compWidth = outsideMap.getWidth(font);
            int compHeight = outsideMap.getHeight(font);
            int outsideX = hackware$tooltipAnchorX - 4;
            int outsideY;
            int spacing = 2;

            if (outsideMap.getPosition() == MapTooltipComponent.Position.ABOVE) {
                outsideY = hackware$tooltipAnchorY - 4 - spacing - compHeight + 2;
                if (outsideY < 0) {
                    outsideY = hackware$tooltipAnchorY + hackware$tooltipContentHeight + 4 + spacing - 2;
                }
                if (outsideY + compHeight > self.guiHeight()) outsideY = self.guiHeight() - compHeight;
                if (outsideY < 0) outsideY = 0;
            } else { // Below
                outsideY = hackware$tooltipAnchorY + hackware$tooltipContentHeight + 4 + spacing - 2;
            }

            if (outsideX + compWidth > self.guiWidth()) outsideX = self.guiWidth() - compWidth;
            if (outsideX < 0) outsideX = 0;

            self.pose().pushMatrix();
            outsideMap.renderImage(font, outsideX, outsideY, compWidth, compHeight, self);
            self.pose().popMatrix();

            Thumbnails.recordTooltipMask(outsideX, outsideY, compWidth, compHeight);
        }

        // Render outside-positioned banner preview above or below the main tooltip
        if (hackware$outsideBannerComponent != null) {
            GuiGraphics self = (GuiGraphics) (Object) this;
            BannerTooltipComponent outsideBanner = hackware$outsideBannerComponent;
            hackware$outsideBannerComponent = null;

            int compWidth = outsideBanner.getWidth(font);
            int compHeight = outsideBanner.getHeight(font);
            int outsideX = hackware$tooltipAnchorX - 4;
            int outsideY;
            int spacing = 2;

            if (outsideBanner.getPosition() == BannerTooltipComponent.Position.ABOVE) {
                outsideY = hackware$tooltipAnchorY - 4 - spacing - compHeight + 2;
                if (outsideY < 0) {
                    outsideY = hackware$tooltipAnchorY + hackware$tooltipContentHeight + 4 + spacing - 2;
                }
                if (outsideY + compHeight > self.guiHeight()) outsideY = self.guiHeight() - compHeight;
                if (outsideY < 0) outsideY = 0;
            } else { // Below
                outsideY = hackware$tooltipAnchorY + hackware$tooltipContentHeight + 4 + spacing - 2;
            }

            if (outsideX + compWidth > self.guiWidth()) outsideX = self.guiWidth() - compWidth;
            if (outsideX < 0) outsideX = 0;

            self.pose().pushMatrix();
            outsideBanner.renderImage(font, outsideX, outsideY, compWidth, compHeight, self);
            self.pose().popMatrix();

            Thumbnails.recordTooltipMask(outsideX, outsideY, compWidth, compHeight);
        }

        Thumbnails.popOverlaySuppression();
    }

    @Inject(method = "renderItemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V", at = @At("TAIL"))
    private void hackware$renderShulkerThumbnail(Font font, ItemStack stack, int x, int y, @Nullable String text, CallbackInfo ci) {
        Thumbnails thumbnails = Thumbnails.get();
        if (thumbnails == null || Thumbnails.areOverlaysSuppressed()) return;

        GuiGraphics self = (GuiGraphics) (Object) this;
        if (thumbnails.shouldRenderMapPreview(stack)) {
            thumbnails.drawMapPreview(self, stack, x, y);
            // Re-draw item count on top of the map preview (vanilla rendered it before this mixin)
            if (stack.getCount() != 1 || text != null) {
                String countText = text == null ? String.valueOf(stack.getCount()) : text;
                self.drawString(font, countText, x + 19 - 2 - font.width(countText), y + 6 + 3, -1, true);
            }
        }
        thumbnails.drawOverlay(self, stack, x, y);
    }

    // ─── Custom font override: redirect drawString to Fonts renderer ──

    @Inject(method = "drawString(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)V",
            at = @At("HEAD"), cancellable = true)
    private void hackware$onDrawString(Font font, String text, int x, int y, int color, boolean shadow, CallbackInfo ci) {
        if (text == null || text.isEmpty()) return;
        if (HudTheme.GUARD.get()) return; // recursive re-issue from us
        GuiGraphics self = (GuiGraphics) (Object) this;

        // Per-character horizontal gradient: draw each codepoint separately so
        // its color is sampled at that glyph's x position.
        if (HudTheme.get().isPerCharGradient()) {
            HudTheme.GUARD.set(Boolean.TRUE);
            try {
                int cx = x;
                int i = 0;
                while (i < text.length()) {
                    int cp = text.codePointAt(i);
                    int charLen = Character.charCount(cp);
                    String segment = text.substring(i, i + charLen);
                    int segColor = HudTheme.get().maybeOverride(color, cx, y);
                    self.drawString(font, segment, cx, y, segColor, shadow);
                    cx += font.width(segment);
                    i += charLen;
                }
            } finally {
                HudTheme.GUARD.set(Boolean.FALSE);
            }
            ci.cancel();
            return;
        }

        int finalColor = HudTheme.get().maybeOverride(color, x, y);
        boolean fontsActive = Fonts.isGlobal() || Fonts.isForceActive();
        boolean colorChanged = finalColor != color;
        if (!fontsActive && !colorChanged) return;
        try {
            if (fontsActive) {
                if (shadow) {
                    Fonts.drawStringWithShadow(self, text, (float) x, (float) y, finalColor);
                } else {
                    Fonts.drawText(self, text, (float) x, (float) y, finalColor);
                }
                ci.cancel();
            } else {
                HudTheme.GUARD.set(Boolean.TRUE);
                try {
                    self.drawString(font, text, x, y, finalColor, shadow);
                } finally {
                    HudTheme.GUARD.set(Boolean.FALSE);
                }
                ci.cancel();
            }
        } catch (Exception ignored) {}
    }

    @Inject(method = "drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
            at = @At("HEAD"), cancellable = true)
    private void hackware$onDrawFormattedText(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow, CallbackInfo ci) {
        // Pipeline-level text batching: redirect to shared buffer for deferred flush
        if (BatchedText.isBuilding() && !(Fonts.isGlobal() || Fonts.isForceActive())) {
            GuiGraphics self = (GuiGraphics) (Object) this;
            org.joml.Matrix3x2fStack pose = self.pose();
            org.joml.Matrix4f matrix = new org.joml.Matrix4f(
                    pose.m00, pose.m01, 0, 0,
                    pose.m10, pose.m11, 0, 0,
                    0, 0, 1, 0,
                    pose.m20, pose.m21, 0, 1
            );
            int themeColor = HudTheme.get().maybeOverride(color, x, y);
            font.drawInBatch(text, x, y, themeColor, shadow, matrix, BatchedText.getImmediate(),
                    Font.DisplayMode.NORMAL, 0, net.minecraft.client.renderer.LightTexture.FULL_BRIGHT);
            ci.cancel();
            return;
        }
        if (text == null) return;
        int finalColor = HudTheme.get().maybeOverride(color, x, y);
        boolean fontsActive = Fonts.isGlobal() || Fonts.isForceActive();
        boolean colorChanged = finalColor != color;
        if (!fontsActive && !colorChanged) return;
        try {
            GuiGraphics self = (GuiGraphics) (Object) this;
            if (fontsActive) {
                Fonts.drawText(self, text, (float) x, (float) y, finalColor, shadow);
                ci.cancel();
            } else {
                if (HudTheme.GUARD.get()) return;
                HudTheme.GUARD.set(Boolean.TRUE);
                try {
                    self.drawString(font, text, x, y, finalColor, shadow);
                } finally {
                    HudTheme.GUARD.set(Boolean.FALSE);
                }
                ci.cancel();
            }
        } catch (Exception ignored) {}
    }
}
