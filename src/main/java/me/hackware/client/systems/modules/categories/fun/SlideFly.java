package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * SlideFly — Ground elytra sliding exploit.
 *
 * Activates elytra while on the ground and adds velocity in the movement
 * direction, achieving high-speed ground sliding. On rubberband, waits
 * a configurable delay then restarts elytra.
 *
 * Credit to Luna (InLieuOfLuna) for the original Elytra Recast concept.
 */
public class SlideFly extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Double> maxSpeed = addSettings(
        new NumberSetting<>("Max Speed", "Maximum slide speed.", 50.0)
            .min(5.0).max(200.0).step(5.0));

    private final NumberSetting<Double> accel = addSettings(
        new NumberSetting<>("Acceleration", "Slide acceleration factor.", 1.0)
            .min(0.1).max(5.0).step(0.1));

    private final BooleanSetting restart = addSettings(
        new BooleanSetting("Restart", "Restart elytra after rubberband.", true));

    private final NumberSetting<Integer> restartDelay = addSettings(
        new NumberSetting<>("Restart Delay", "Ticks to wait before restarting elytra.", 5)
            .min(0).max(40).step(1));

    private final BooleanSetting sprint = addSettings(
        new BooleanSetting("Sprint", "Force sprint on elytra activation.", true));

    private final BooleanSetting jumpStart = addSettings(
        new BooleanSetting("Jump Start", "Press jump to start elytra mid-air.", true));

    // State
    private boolean rubberbanded = false;
    private int tickDelay = 0;

    public SlideFly() {
        super("SlideFly", "Ground elytra sliding for high-speed movement.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        rubberbanded = false;
        tickDelay = 0;
    }

    @Override
    public String getInfoString() {
        if (mc.player == null) return null;
        Vec3 vel = mc.player.getDeltaMovement();
        double speed = Math.sqrt(vel.x * vel.x + vel.z * vel.z) * 20;
        return "%.1f b/s".formatted(speed);
    }

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive() || mc.player == null) return;

        if (event.getPacket() instanceof ClientboundPlayerPositionPacket) {
            rubberbanded = true;
            mc.player.stopFallFlying();
        }
    }

    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!event.isSend() || mc.player == null) return;

        if (event.getPacket() instanceof ServerboundPlayerCommandPacket cmd) {
            if (cmd.getAction() == ServerboundPlayerCommandPacket.Action.START_FALL_FLYING && sprint.get()) {
                mc.player.setSprinting(true);
            }
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;

        // Jump to start elytra mid-air
        if (jumpStart.get() && mc.options.keyJump.isDown() && !mc.player.isFallFlying()) {
            if (checkConditions()) {
                mc.getConnection().send(new ServerboundPlayerCommandPacket(
                    mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            }
        }

        // Ground sliding logic
        if (checkConditions() && mc.player.onGround()) {
            double yaw = Math.toRadians(mc.player.getYRot());

            // Speed factor: ramps up acceleration, caps at max speed
            double targetSpeed = (100 * accel.get()) / 20.0;
            double currentSpeed = mc.player.getDeltaMovement().length();
            double speedFactor = Math.max(0.1, Math.min(1.0,
                (targetSpeed - currentSpeed) / targetSpeed));

            Vec3 dir = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
            Vec3 boost = dir.scale((maxSpeed.get() / 2000.0) / speedFactor);

            mc.player.setDeltaMovement(mc.player.getDeltaMovement().add(boost));

            // Handle rubberbanding restart
            if (rubberbanded && restart.get()) {
                if (tickDelay > 0) {
                    tickDelay--;
                } else {
                    mc.getConnection().send(new ServerboundPlayerCommandPacket(
                        mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
                    rubberbanded = false;
                    tickDelay = restartDelay.get();
                }
            }
        }
    }

    private boolean checkConditions() {
        if (mc.player == null) return false;
        if (mc.player.isPassenger() || mc.player.onClimbable()) return false;
        if (mc.player.isInWater() || mc.player.hasEffect(MobEffects.LEVITATION)) return false;

        ItemStack chest = mc.player.getItemBySlot(EquipmentSlot.CHEST);
        if (!chest.is(Items.ELYTRA)) return false;
        // Check elytra has durability remaining (same as ElytraItem.isUsable)
        return chest.getDamageValue() < chest.getMaxDamage() - 1;
    }

    @Override
    protected void onDisable() {
        rubberbanded = false;
    }
}
