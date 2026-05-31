package me.hackware.client.systems.modules.categories.utility;

import java.util.ArrayList;
import java.util.List;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.DamageUtil;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.telemetry.TelemetryProperty.GameMode;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * Automatically disconnects you when certain conditions are met.
 * Ported from master branch (Meteor) and adapted to Hackware's API.
 */
public class AutoDisconnect extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static boolean skipNextDisconnectedScreen;

    private final BooleanSetting autoDisable = addSettings(new BooleanSetting("Auto Disable", "Disables AutoDisconnect after usage", true));
    private final BooleanSetting disableReconnect = addSettings(new BooleanSetting("Disable Reconnect", "Disables AutoReconnect after usage", true));
    public final BooleanSetting showButton = addSettings(new BooleanSetting("Show Button", "Shows an AutoDisconnect toggle on the disconnected screen", true));
    private final KeybindSetting disconnectBind = addSettings(new KeybindSetting("Disconnect", "Press to immediately disconnect."));

    private boolean disconnectKeyUnpressed = false;

    private final SettingGroup healthCheck = addSettings(new SettingGroup("Health Check", "Disconnect when your health falls below a threshold").toggleable().defaultValue(true));
    private final NumberSetting<Integer> health = healthCheck.addSettings(new NumberSetting<>("Health", "Disconnect when health is at or below this value", 6).min(0).max(19).step(1));
    private final SettingGroup totemCheck = healthCheck.addSettings(new SettingGroup("Totem Check", "Only health-log when you have fewer totems than the limit").toggleable().defaultValue(true));
    private final NumberSetting<Integer> totemThreshold = totemCheck.addSettings(new NumberSetting<>("Totem Limit", "Health disconnect only runs if you hold fewer totems than this", 1).min(0).max(16).step(1));

    private final SettingGroup crystalCheck = addSettings(new SettingGroup("Lethal Crystal", "Disconnect when a nearby crystal can instantly kill you").toggleable().defaultValue(false));
    private final BooleanSetting lethalCrystalTotemCheck = crystalCheck.addSettings(new BooleanSetting("Holding Totem", "Skips lethal crystal logouts if you are holding a totem", true));

    private final SettingGroup pingCheck = addSettings(new SettingGroup("High Ping", "Disconnect when your ping exceeds a threshold").toggleable().defaultValue(false));
    private final NumberSetting<Integer> highPingThreshold = pingCheck.addSettings(new NumberSetting<>("Ping Threshold", "Ping (ms) that triggers a logout when exceeded", 1500).min(200).max(5000).step(50));

    private final SettingGroup yLevelCheck = addSettings(new SettingGroup("Y Level", "Disconnect when your Y position drops below a threshold").toggleable().defaultValue(false));
    private final NumberSetting<Integer> minY = yLevelCheck.addSettings(new NumberSetting<>("Min Y", "Disconnect when your Y position is below this value", 192).min(-64).max(320).step(16));

    public AutoDisconnect() {
        super("AutoDisconnect", "Automatically disconnects you when certain requirements are met", Category.UTILITY);
    }

    // ─── Always listen for disconnect keybind events ─────────────

    @Override
    public void toggle() {
        super.toggle();
        // Re-register on EventBus when disabled so the disconnect keybind still works
        if (!isEnabled()) {
            EventBus.get().register(this);
        }
    }

    @Override
    public void activateFromConfig() {
        super.activateFromConfig();
        // Ensure we're always listening even if module starts disabled
        if (!isEnabled()) {
            EventBus.get().register(this);
        }
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        // Disconnect keybind: works regardless of module enabled state
        pollDisconnectBind();

        // Auto-disconnect logic only runs when module is enabled
        if (!isEnabled()) return;
        if (mc.player == null || mc.level == null) return;

        if (handleYLevelDisconnect()) return;

        float playerHealth = mc.player.getHealth();
        if (playerHealth <= 0) {
            toggle();
            return;
        }

        if (handleHealthDisconnect(playerHealth)) return;
        if (handleLethalCrystalDisconnect()) return;
        checkHighPingLogout();
    }

    private void disconnect(String reason) {
        disconnect(Component.literal(reason));
    }

    private void disconnect(Component reason) {
        disconnect(reason, true);
    }

    private void disconnect(Component reason, boolean respectDisableSetting) {
        List<MutableComponent> lines = new ArrayList<>();
        lines.add(buildNotifierLine("\u26A0", ChatFormatting.YELLOW,
            reason == null ? "" : reason.getString()));

        if (respectDisableSetting && disableReconnect.get()) {
            Module autoReconnect = ModuleManager.get().getModule("AutoReconnect").orElse(null);
            if (autoReconnect != null && autoReconnect.isEnabled()) {
                lines.add(buildNotifierLine("\u2139", ChatFormatting.AQUA, "AutoReconnect was disabled"));
                autoReconnect.toggle();
            }
        }

        MutableComponent message = Component.literal("");
        boolean first = true;
        for (MutableComponent line : lines) {
            message.append(first ? Component.literal(" ") : Component.literal("\n\n"));
            message.append(line);
            first = false;
        }

        if (mc.player == null || mc.player.connection == null) return;
        mc.player.connection.getConnection().disconnect(message);
    }

    private boolean handleHealthDisconnect(float playerHealth) {
        if (!healthCheck.get() || mc.player == null) return false;
        if (totemCheck.get() && getTotemCount() >= totemThreshold.get()) return false;

        if (playerHealth <= health.get()) {
            disconnect("Health was lower than " + health.get() + ".");
            if (autoDisable.get() && isEnabled()) toggle();
            return true;
        }
        return false;
    }

    private boolean handleLethalCrystalDisconnect() {
        if (!crystalCheck.get() || mc.player == null || mc.level == null) return false;
        if (lethalCrystalTotemCheck.get() && isHoldingTotem()) return false;

        Vec3 playerPos = mc.player.position();
        for (EndCrystal crystal : mc.level.getEntitiesOfClass(
                EndCrystal.class,
                mc.player.getBoundingBox().inflate(12),
                EndCrystal::isAlive)) {
            float damage = DamageUtil.crystalDamage(
                mc.player, playerPos, mc.player.getBoundingBox(),
                crystal.position(), DamageUtil.BLOCK_CHECK, false);
            if (damage >= mc.player.getHealth() + mc.player.getAbsorptionAmount()) {
                String msg = String.format("Nearby crystal could deal %.1f damage.", damage);
                disconnect(msg);
                if (autoDisable.get() && isEnabled()) toggle();
                return true;
            }
        }
        return false;
    }

    private boolean checkHighPingLogout() {
        if (!pingCheck.get() || mc.player == null || mc.player.connection == null)
            return false;

        PlayerInfo entry = mc.player.connection.getPlayerInfo(mc.player.getUUID());
        if (entry == null) return false;

        int latency = entry.getLatency();
        if (latency < highPingThreshold.get()) return false;

        disconnect("Ping exceeded " + highPingThreshold.get() + " ms (was " + latency + " ms).");
        if (autoDisable.get() && isEnabled()) toggle();
        return true;
    }

    private boolean handleYLevelDisconnect() {
        if (!yLevelCheck.get() || mc.player == null || !mc.player.gameMode().equals(GameType.SURVIVAL)) return false;

        double y = mc.player.getY();
        if (y >= minY.get()) return false;

        disconnect(String.format("Y level dropped below %d (was %.1f).", minY.get(), y));
        if (autoDisable.get() && isEnabled()) toggle();
        return true;
    }

    private int getTotemCount() {
        if (mc.player == null) return 0;
        int count = 0;
        // Scan main inventory (slots 0-35)
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(Items.TOTEM_OF_UNDYING)) count += stack.getCount();
        }
        // Check offhand
        ItemStack offHand = mc.player.getOffhandItem();
        if (offHand.is(Items.TOTEM_OF_UNDYING)) count += offHand.getCount();
        return count;
    }

    private boolean isHoldingTotem() {
        if (mc.player == null) return false;
        return mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)
            || mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
    }

    private MutableComponent buildNotifierLine(String icon, ChatFormatting iconColor, String detail) {
        return Component.literal("[").withStyle(ChatFormatting.DARK_GRAY)
            .append(Component.literal(icon).withStyle(iconColor))
            .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(detail == null ? "" : detail).withStyle(ChatFormatting.GRAY));
    }

    public static void requestSkipNextDisconnectedScreen() {
        skipNextDisconnectedScreen = true;
    }

    public static boolean consumeSkipNextDisconnectedScreenRequest() {
        boolean skip = skipNextDisconnectedScreen;
        skipNextDisconnectedScreen = false;
        return skip;
    }

    // ─── Disconnect keybind polling ──────────────────────────────

    private void pollDisconnectBind() {
        if (mc.player == null || !disconnectBind.isBound()) return;
        if (mc.getWindow() == null) return;

        boolean pressed = disconnectBind.isDown(mc.getWindow().handle());
        if (!pressed) {
            disconnectKeyUnpressed = true;
        } else if (disconnectKeyUnpressed) {
            disconnectKeyUnpressed = false;
            requestSkipNextDisconnectedScreen();
            disconnect(Component.literal("Manual disconnect."), false);
        }
    }
}
