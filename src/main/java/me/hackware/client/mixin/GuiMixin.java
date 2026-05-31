package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.client.screen.clickgui.hud.elements.impl.BossBarHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.HotbarHud;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link Render2DEvent} before native HUD elements so that custom 2D
 * renders (nametags, indicators, etc.) appear behind the hotbar, chat,
 * tab list and other vanilla overlays.  Hooks various HUD render methods
 * for the {@link NoRender} module.
 */
@Mixin(Gui.class)
public class GuiMixin {

    @Shadow private Component overlayMessageString;

    // ─── Render2DEvent ───────────────────────────────────────────

    /** Push hotbar cluster offset before ALL bottom-HUD rendering. */
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Gui;renderHotbarAndDecorations(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V"))
    private void hackware$pushHotbarOffset(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        HotbarHud.pushOffset(graphics);
    }

    /** Pop hotbar cluster offset after bottom-HUD; fire Render2DEvent before effects. */
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Gui;renderEffects(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V"))
    private void hackware$onRender2D(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        HotbarHud.popOffset(graphics);
        Minecraft mc = Minecraft.getInstance();
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();
        EventBus.get().post(new Render2DEvent(graphics, partialTick, width, height));
    }

    // ─── NoRender: HUD element cancellations ─────────────────────

    @Inject(method = "renderEffects", at = @At("HEAD"), cancellable = true)
    private void hackware$noPotionIcons(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noPotionIcons()) ci.cancel();
    }

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void hackware$noCrosshair(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noCrosshair()) ci.cancel();
    }

    @Inject(method = "renderTitle", at = @At("HEAD"), cancellable = true)
    private void hackware$noTitle(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noTitle()) ci.cancel();
    }

    @Inject(method = "renderOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void hackware$noActionBar(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr == null) return;
        if (nr.noActionBar()) { ci.cancel(); return; }
        if (nr.no2b2tActionText() && overlayMessageString != null
                && "2b2t.org".equals(overlayMessageString.getString())) {
            ci.cancel();
        }
    }

    @Inject(method = "renderSelectedItemName", at = @At("HEAD"), cancellable = true)
    private void hackware$noHeldItemName(GuiGraphics graphics, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noHeldItemName()) ci.cancel();
    }

    @Inject(method = "renderItemHotbar", at = @At("HEAD"), cancellable = true)
    private void hackware$noHotbar(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noHotbarHud()) ci.cancel();
    }

    /**
     * The vanilla hotbar selection sprite ({@code hud/hotbar_selection}) is 24×23 in 1.21+
     * (trimmed bottom border row). Draw the missing 1px black border at the bottom after
     * vanilla renders the selection so it looks correct when the hotbar is offset.
     */
    @Inject(method = "renderItemHotbar",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V",
                    ordinal = 1, shift = At.Shift.AFTER))
    private void hackware$patchSelectionBorder(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        Player player = Minecraft.getInstance().player;
        if (player == null) return;
        int slot = player.getInventory().getSelectedSlot();
        int selX = graphics.guiWidth() / 2 - 91 - 1 + slot * 20;
        int selY = graphics.guiHeight() - 22 - 1;
        // Bottom border (all slots)
        graphics.fill(selX, selY + 23, selX + 24, selY + 24, 0xFF000000);
        // Left border for first slot
        if (slot == 0) graphics.fill(selX, selY, selX + 1, selY + 24, 0xFF000000);
        // Right border for last slot
        if (slot == 8) graphics.fill(selX + 23, selY, selX + 24, selY + 24, 0xFF000000);
    }

    @Inject(method = "renderPlayerHealth", at = @At("HEAD"), cancellable = true)
    private void hackware$noPlayerHealth(GuiGraphics graphics, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr == null) return;
        // If ALL health HUD elements are hidden, cancel the whole method
        if (nr.noArmorHud() && nr.noHearts() && nr.noHunger() && nr.noOxygenBar()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderArmor", at = @At("HEAD"), cancellable = true)
    private static void hackware$noArmorBar(GuiGraphics graphics, Player player, int y, int x, int heartRows, int armorValue, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noArmorHud()) ci.cancel();
    }

    @Inject(method = "renderHearts", at = @At("HEAD"), cancellable = true)
    private void hackware$noHearts(GuiGraphics graphics, Player player, int x, int y, int height, int offsetHeartIndex, float maxHealth, int health, int displayHealth, int absorptionAmount, boolean blinking, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noHearts()) ci.cancel();
    }

    @Inject(method = "renderFood", at = @At("HEAD"), cancellable = true)
    private void hackware$noHunger(GuiGraphics graphics, Player player, int top, int right, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noHunger()) ci.cancel();
    }

    @Inject(method = "renderAirBubbles", at = @At("HEAD"), cancellable = true)
    private void hackware$noOxygen(GuiGraphics graphics, Player player, int top, int left, int right, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noOxygenBar()) ci.cancel();
    }

    @Inject(method = "renderVehicleHealth", at = @At("HEAD"), cancellable = true)
    private void hackware$noMountHearts(GuiGraphics graphics, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noMountHearts()) ci.cancel();
    }

    // ─── NoRender: Overlay cancellations ─────────────────────────

    @Inject(method = "renderPortalOverlay", at = @At("HEAD"), cancellable = true)
    private void hackware$noPortalOverlay(GuiGraphics graphics, float alpha, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noPortalOverlay()) ci.cancel();
    }

    @Inject(method = "renderVignette", at = @At("HEAD"), cancellable = true)
    private void hackware$noVignette(GuiGraphics graphics, Entity entity, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noVignetteOverlay()) ci.cancel();
    }

    @Inject(method = "renderSpyglassOverlay", at = @At("HEAD"), cancellable = true)
    private void hackware$noSpyglass(GuiGraphics graphics, float scale, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noSpyglassOverlay()) ci.cancel();
    }

    @Inject(method = "renderConfusionOverlay", at = @At("HEAD"), cancellable = true)
    private void hackware$noNausea(GuiGraphics graphics, float strength, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noNauseaOverlay()) ci.cancel();
    }

    @Inject(method = "renderScoreboardSidebar", at = @At("HEAD"), cancellable = true)
    private void hackware$noScoreboard(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noScoreboard()) ci.cancel();
    }

    @Inject(method = "renderBossOverlay", at = @At("HEAD"), cancellable = true)
    private void hackware$noBossBar(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noBossBar()) ci.cancel();
    }

    /** Push boss-bar cluster offset before vanilla draws the boss overlay. */
    @Inject(method = "renderBossOverlay", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/BossHealthOverlay;render(Lnet/minecraft/client/gui/GuiGraphics;)V"))
    private void hackware$pushBossBarOffset(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        BossBarHud.pushOffset(graphics);
    }

    /** Pop boss-bar cluster offset after vanilla draws the boss overlay. */
    @Inject(method = "renderBossOverlay", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/BossHealthOverlay;render(Lnet/minecraft/client/gui/GuiGraphics;)V",
            shift = At.Shift.AFTER))
    private void hackware$popBossBarOffset(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        BossBarHud.popOffset(graphics);
    }

    @Inject(method = "renderTextureOverlay", at = @At("HEAD"), cancellable = true)
    private void hackware$noPumpkinOverlay(GuiGraphics graphics, Identifier texture, float alpha, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noPumpkinOverlay() && texture.getPath().contains("pumpkin")) {
            ci.cancel();
        }
    }
}
