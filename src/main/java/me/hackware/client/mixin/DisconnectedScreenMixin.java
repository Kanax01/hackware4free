package me.hackware.client.mixin;

import me.hackware.client.screen.AutoReconnectDelaySlider;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.utility.AutoDisconnect;
import me.hackware.client.systems.modules.categories.utility.AutoReconnect;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds AutoReconnect / AutoDisconnect controls to the vanilla disconnected screen.
 * Ported from master branch (Meteor) and adapted to Hackware's mixin style and 1.21.11 mappings.
 */
@Mixin(DisconnectedScreen.class)
public abstract class DisconnectedScreenMixin extends Screen {

    @Shadow @Final private LinearLayout layout;
    @Shadow @Final private DisconnectionDetails details;

    @Unique private static final int MAX_DELAY_SECONDS = 30;
    @Unique private static final int BUTTON_WIDTH = 200;
    @Unique private static final int BUTTON_HEIGHT = 20;

    @Unique private Button reconnectBtn;
    @Unique private Button toggleBtn;
    @Unique private Button autoDisconnectBtn;
    @Unique private AutoReconnectDelaySlider delaySlider;
    @Unique private double hackware$time;
    @Unique private boolean hackware$wasAutoReconnectActive;

    protected DisconnectedScreenMixin(Component title) {
        super(title);
    }

    // ─── Skip screen for manual disconnect ───────────────────────

    @Inject(method = "init", at = @At("HEAD"), cancellable = true)
    private void hackware$skipForManualDisconnect(CallbackInfo ci) {
        if (!AutoDisconnect.consumeSkipNextDisconnectedScreenRequest()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc != null) mc.setScreen(new JoinMultiplayerScreen(new TitleScreen()));
        ci.cancel();
    }

    // ─── Add buttons before layout finalization ──────────────────

    @Inject(method = "init",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/client/gui/layouts/LinearLayout;arrangeElements()V"))
    private void hackware$addButtons(CallbackInfo ci) {
        AutoReconnect autoReconnect = (AutoReconnect) ModuleManager.get()
            .getModule("AutoReconnect").orElse(null);
        AutoDisconnect autoDisconnect = (AutoDisconnect) ModuleManager.get()
            .getModule("AutoDisconnect").orElse(null);

        if (autoReconnect == null) return;

        hackware$time = hackware$getConfiguredDelaySeconds(autoReconnect) * 20.0;
        hackware$wasAutoReconnectActive = autoReconnect.isEnabled();

        if (!autoReconnect.showButtons.get() || autoReconnect.lastServerAddress == null) return;

        // Reconnect button
        reconnectBtn = hackware$createButton(Component.literal("Reconnect"), button -> hackware$tryConnecting());
        layout.addChild(reconnectBtn);

        // AutoDisconnect toggle button
        if (autoDisconnect != null && autoDisconnect.showButton.get()) {
            autoDisconnectBtn = hackware$createButton(hackware$getAutoDisconnectText(autoDisconnect), button -> {
                autoDisconnect.toggle();
                hackware$updateAutoDisconnectButton(autoDisconnect);
            });
            layout.addChild(autoDisconnectBtn);
        }

        // AutoReconnect toggle button (with countdown)
        toggleBtn = hackware$createButton(hackware$getToggleText(autoReconnect), button -> {
            autoReconnect.toggle();
            hackware$time = hackware$getConfiguredDelaySeconds(autoReconnect) * 20.0;
            hackware$wasAutoReconnectActive = autoReconnect.isEnabled();
            hackware$updateControlMessages(autoReconnect);
        });
        layout.addChild(toggleBtn);

        // Delay slider
        delaySlider = new AutoReconnectDelaySlider(
            BUTTON_WIDTH,
            BUTTON_HEIGHT,
            MAX_DELAY_SECONDS,
            () -> autoReconnect.delay.get(),
            seconds -> {
                autoReconnect.delay.setValue(seconds);
                hackware$time = seconds * 20.0;
            }
        );
        layout.addChild(delaySlider);
        hackware$updateDelaySliderVisibility(autoReconnect);
    }

    // ─── Tick: countdown and auto-reconnect ──────────────────────

    @Override
    public void tick() {
        AutoReconnect autoReconnect = (AutoReconnect) ModuleManager.get()
            .getModule("AutoReconnect").orElse(null);
        if (autoReconnect == null || autoReconnect.lastServerAddress == null) return;

        boolean active = autoReconnect.isEnabled();

        // If toggled on mid-screen, reset timer
        if (active && !hackware$wasAutoReconnectActive) {
            hackware$time = hackware$getConfiguredDelaySeconds(autoReconnect) * 20.0;
        }

        if (active) {
            if (hackware$time <= 0) {
                hackware$tryConnecting();
                return;
            }
            hackware$time--;
        } else {
            hackware$time = hackware$getConfiguredDelaySeconds(autoReconnect) * 20.0;
        }

        hackware$wasAutoReconnectActive = active;

        if (autoReconnect.showButtons.get()) {
            hackware$updateControlMessages(autoReconnect);
        }
    }

    // ─── Render: smooth countdown ────────────────────────────────

    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        AutoReconnect autoReconnect = (AutoReconnect) ModuleManager.get()
            .getModule("AutoReconnect").orElse(null);
        if (toggleBtn == null || autoReconnect == null || !autoReconnect.showButtons.get()) return;
        toggleBtn.setMessage(hackware$getToggleText(autoReconnect, hackware$time - delta));
    }

    // ─── Helpers ─────────────────────────────────────────────────

    @Unique
    private void hackware$updateControlMessages(AutoReconnect autoReconnect) {
        if (reconnectBtn != null) reconnectBtn.setMessage(Component.literal("Reconnect"));
        if (toggleBtn != null) toggleBtn.setMessage(hackware$getToggleText(autoReconnect));
        AutoDisconnect autoDisconnect = (AutoDisconnect) ModuleManager.get()
            .getModule("AutoDisconnect").orElse(null);
        if (autoDisconnectBtn != null && autoDisconnect != null) {
            hackware$updateAutoDisconnectButton(autoDisconnect);
        }
        if (delaySlider != null) {
            delaySlider.sync();
            hackware$updateDelaySliderVisibility(autoReconnect);
        }
    }

    @Unique
    private Component hackware$getToggleText(AutoReconnect autoReconnect) {
        return hackware$getToggleText(autoReconnect, hackware$time);
    }

    @Unique
    private Component hackware$getToggleText(AutoReconnect autoReconnect, double displayTicks) {
        MutableComponent text = Component.literal("AutoReconnect ");
        if (autoReconnect.isEnabled()) {
            long remainingMs = Math.max(0L, Math.round((Math.max(displayTicks, 0.0) / 20.0) * 1000.0));
            text.append(Component.literal(remainingMs + "ms").withStyle(ChatFormatting.GREEN));
        } else {
            text.append(Component.literal("OFF").withStyle(ChatFormatting.RED));
        }
        return text;
    }

    @Unique
    private int hackware$getConfiguredDelaySeconds(AutoReconnect autoReconnect) {
        return Mth.clamp((int) Math.round(autoReconnect.delay.get()), 0, MAX_DELAY_SECONDS);
    }

    @Unique
    private void hackware$tryConnecting() {
        AutoReconnect autoReconnect = (AutoReconnect) ModuleManager.get()
            .getModule("AutoReconnect").orElse(null);
        if (autoReconnect == null || autoReconnect.lastServerAddress == null) return;
        ConnectScreen.startConnecting(
            new TitleScreen(), Minecraft.getInstance(),
            autoReconnect.lastServerAddress, autoReconnect.lastServerData,
            false, null);
    }

    @Unique
    private void hackware$updateAutoDisconnectButton(AutoDisconnect autoDisconnect) {
        if (autoDisconnect == null || autoDisconnectBtn == null) return;
        autoDisconnectBtn.setMessage(hackware$getAutoDisconnectText(autoDisconnect));
    }

    @Unique
    private Component hackware$getAutoDisconnectText(AutoDisconnect autoDisconnect) {
        boolean active = autoDisconnect != null && autoDisconnect.isEnabled();
        return Component.literal("AutoDisconnect ")
            .append(Component.literal(active ? "ON" : "OFF")
                .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.RED));
    }

    @Unique
    private Button hackware$createButton(Component label, Button.OnPress action) {
        return Button.builder(label, action).size(BUTTON_WIDTH, BUTTON_HEIGHT).build();
    }

    @Unique
    private void hackware$updateDelaySliderVisibility(AutoReconnect autoReconnect) {
        if (delaySlider == null) return;
        boolean visible = !autoReconnect.isEnabled();
        if (delaySlider.visible == visible) {
            delaySlider.active = visible;
            return;
        }
        delaySlider.visible = visible;
        delaySlider.active = visible;
        layout.arrangeElements();
    }
}
