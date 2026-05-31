package me.hackware.client.mixin;

import me.hackware.api.util.tooltip.ContainerTooltipComponent;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.render.Tooltips;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin extends Screen {

    @Shadow protected @Nullable Slot hoveredSlot;

    @Unique private int hackware$lastMouseX;
    @Unique private int hackware$lastMouseY;

    protected AbstractContainerScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "renderTooltip", at = @At("HEAD"), cancellable = true)
    private void hackware$onRenderTooltip(GuiGraphics graphics, int mouseX, int mouseY, CallbackInfo ci) {
        Tooltips tooltips = (Tooltips) ModuleManager.get().getModule("Tooltips").orElse(null);
        if (tooltips == null || !tooltips.isEnabled()) return;

        boolean lockHeld = tooltips.isLockKeyHeld();

        if (lockHeld) {
            // First frame the lock key is pressed — lock current tooltip (only if it has a container preview)
            if (!tooltips.isTooltipLocked()) {
                if (hoveredSlot != null && hoveredSlot.hasItem() && tooltips.hasContainerPreview(hoveredSlot.getItem())) {
                    tooltips.lockTooltip(hoveredSlot.getItem(), mouseX, mouseY);
                }
            }

            // Track real mouse position for grid interaction
            hackware$lastMouseX = mouseX;
            hackware$lastMouseY = mouseY;

            // While held, render the locked tooltip instead of whatever is hovered
            ItemStack lockedStack = tooltips.getLockedStack();
            if (!lockedStack.isEmpty()) {
                Minecraft mc = Minecraft.getInstance();

                // Disable highlight during all renders — we draw it manually afterward
                ContainerTooltipComponent.setHighlightedSlot(-1);

                // Render background layers (older tooltips in the stack) — show clicked-slot highlight
                ContainerTooltipComponent.setRenderingTopmost(false);
                for (Tooltips.LockedTooltipLayer layer : tooltips.getTooltipLayers()) {
                    ContainerTooltipComponent.setHighlightedSlot(layer.clickedSlotIndex);
                    if (layer.fixedY) {
                        hackware$renderFixedTooltip(graphics, mc, layer.stack, layer.mouseX, layer.mouseY);
                    } else {
                        hackware$renderLayerTooltip(graphics, mc, layer.stack, layer.mouseX, layer.mouseY);
                    }
                }
                ContainerTooltipComponent.setRenderingTopmost(true);
                ContainerTooltipComponent.setHighlightedSlot(-1);

                // Render topmost locked tooltip immediately at its frozen position
                // (rendered last so sLastRendered points to the topmost grid)
                if (tooltips.isLockedFixedY()) {
                    hackware$renderFixedTooltip(graphics, mc, lockedStack,
                        tooltips.getLockedMouseX(), tooltips.getLockedMouseY());
                } else {
                    hackware$renderLayerTooltip(graphics, mc, lockedStack,
                        tooltips.getLockedMouseX(), tooltips.getLockedMouseY());
                }

                // Only allow grid interaction if the topmost item actually has a container preview
                if (tooltips.hasContainerPreview(lockedStack)) {
                    // Save topmost grid state for click detection
                    ContainerTooltipComponent.saveTopmostState();

                    // Draw highlight on the topmost grid only
                    ContainerTooltipComponent.renderHighlightForHoveredSlot(graphics, mouseX, mouseY);

                    // If hovering a grid item in the topmost grid, show its tooltip at the cursor
                    ItemStack hoveredGridItem = ContainerTooltipComponent.getTopmostHoveredSlotItem(mouseX, mouseY);
                    if (!hoveredGridItem.isEmpty()) {
                        hackware$renderLayerTooltip(graphics, mc, hoveredGridItem, mouseX, mouseY);
                    }
                } else {
                    // No grid in topmost — disable all grid interaction
                    ContainerTooltipComponent.clearTopmostState();
                }

                ci.cancel();
            }
        } else if (tooltips.isTooltipLocked()) {
            // Lock key released — unlock as a fallback (also handled in Tooltips.onTick)
            tooltips.unlockTooltip();
        }
    }

    /** Renders a tooltip for a background layer directly via the internal rendering path. */
    @Unique
    private void hackware$renderLayerTooltip(GuiGraphics graphics, Minecraft mc, ItemStack stack, int mouseX, int mouseY) {
        List<Component> lines = Screen.getTooltipFromItem(mc, stack);
        Optional<TooltipComponent> image = stack.getTooltipImage();
        Identifier style = stack.get(DataComponents.TOOLTIP_STYLE);

        List<ClientTooltipComponent> clientComponents = new ArrayList<>();
        for (Component line : lines) {
            clientComponents.add(ClientTooltipComponent.create(line.getVisualOrderText()));
        }
        // Insert image at index 1 (after title), matching vanilla behavior
        image.ifPresent(data -> clientComponents.add(clientComponents.isEmpty() ? 0 : 1, ClientTooltipComponent.create(data)));

        graphics.renderTooltip(this.font, clientComponents, mouseX, mouseY,
            DefaultTooltipPositioner.INSTANCE, style);
    }

    /**
     * Renders a tooltip at an exact screen position (x is cursor-relative via default positioner,
     * y is fixed at the given absolute coordinate).
     */
    @Unique
    private void hackware$renderFixedTooltip(GuiGraphics graphics, Minecraft mc, ItemStack stack, int mouseX, int fixedY) {
        List<Component> lines = Screen.getTooltipFromItem(mc, stack);
        Optional<TooltipComponent> image = stack.getTooltipImage();
        Identifier style = stack.get(DataComponents.TOOLTIP_STYLE);

        List<ClientTooltipComponent> clientComponents = new ArrayList<>();
        for (Component line : lines) {
            clientComponents.add(ClientTooltipComponent.create(line.getVisualOrderText()));
        }
        // Insert image at index 1 (after title), matching vanilla behavior
        image.ifPresent(data -> clientComponents.add(clientComponents.isEmpty() ? 0 : 1, ClientTooltipComponent.create(data)));

        final int targetY = fixedY;
        graphics.renderTooltip(this.font, clientComponents, mouseX, fixedY,
            (screenW, screenH, cursorX, cursorY, tipW, tipH) -> {
                int x = Math.max(4, Math.min(cursorX + 12, screenW - tipW - 4));
                int y = Math.min(targetY, screenH - tipH - 4);
                if (y < 4) y = 4;
                return new org.joml.Vector2i(x, y);
            }, style);
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void hackware$onMouseClicked(MouseButtonEvent event, boolean bl, CallbackInfoReturnable<Boolean> cir) {
        Tooltips tooltips = (Tooltips) ModuleManager.get().getModule("Tooltips").orElse(null);
        if (tooltips == null || !tooltips.isEnabled()) return;

        // Only intercept when the tooltip is locked
        if (!tooltips.isTooltipLocked()) return;

        // Only allow interaction with the topmost (deepest) grid — not parent layers or inventory slots
        ItemStack gridItem = ContainerTooltipComponent.getTopmostHoveredSlotItem(
            hackware$lastMouseX, hackware$lastMouseY);
        if (!gridItem.isEmpty() && tooltips.hasContainerPreview(gridItem)) {
            int clickedSlot = ContainerTooltipComponent.getTopmostSlotIndexAt(
                hackware$lastMouseX, hackware$lastMouseY);
            // Only lock items that have a container preview — plain items stay transient
            if (!tooltips.hasContainerPreview(tooltips.getLockedStack())) {
                // Current topmost is a plain item — replace it, keeps parent grid active
                tooltips.replaceTopmostStack(gridItem, hackware$lastMouseX, hackware$lastMouseY, false);
            } else {
                // Current topmost has a grid — push new layer
                tooltips.pushTooltipLayer(gridItem, hackware$lastMouseX, hackware$lastMouseY, false, clickedSlot);
            }
        }

        // Cancel click to prevent shift-click item movement while locked
        cir.setReturnValue(true);
    }
}
