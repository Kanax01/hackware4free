package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * BoatClip — Instant position clipping using elytra exemption.
 *
 * Dismounts from boat, starts elytra (Grim exempt), sends rapid position
 * packets to clip to target, then optionally remounts. Because Grim accepts
 * ANY movement during elytra flight, the clip is unrestricted.
 *
 * Unlike BoatPhase (continuous), this is a one-shot instant clip activated
 * on module enable. Clips the full distance in a single tick burst.
 *
 * Modes:
 * - Down: Clip through floors
 * - Up: Clip through ceilings
 * - Forward: Clip through walls in look direction
 * - Targeted: Clip to specific Y level
 */
public class BoatClip extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    public enum Mode { Down, Up, Forward, Targeted }

    private final EnumSetting<Mode> mode = addSettings(
        new EnumSetting<>("Mode", "Clip direction.", Mode.Down));

    private final NumberSetting<Double> clipDistance = addSettings(
        new NumberSetting<>("Distance", "Total blocks to clip.", 10.0)
            .min(1.0).max(50.0).step(1.0));

    private final NumberSetting<Integer> targetY = addSettings(
        new NumberSetting<>("Target Y", "Y level to clip to (Targeted mode).", -60)
            .min(-64).max(319).step(1));

    private final NumberSetting<Double> stepSize = addSettings(
        new NumberSetting<>("Step Size", "Blocks per position packet.", 5.0)
            .min(0.5).max(10.0).step(0.5));

    private final NumberSetting<Integer> stepsPerTick = addSettings(
        new NumberSetting<>("Steps/Tick", "Position packets per tick.", 3)
            .min(1).max(10).step(1));

    private final BooleanSetting autoRemount = addSettings(
        new BooleanSetting("Auto Remount", "Remount boat after clip.", false));

    private final NumberSetting<Integer> suppressTicks = addSettings(
        new NumberSetting<>("Suppress Ticks", "Ticks to suppress corrections after clip.", 20)
            .min(5).max(60).step(5));

    // State
    private boolean clipping = false;
    private int suppressionLeft = 0;
    private double distanceRemaining = 0;
    private Vec3 clipDirection = Vec3.ZERO;
    private Entity boatEntity = null;
    private boolean dismounted = false;

    public BoatClip() {
        super("BoatClip", "Instant block clipping via elytra exemption — one-shot clip.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        clipping = true;
        suppressionLeft = 0;
        distanceRemaining = 0;
        dismounted = false;
        boatEntity = null;
    }

    @Override
    public String getInfoString() {
        if (clipping && distanceRemaining > 0) return "%.1f left".formatted(distanceRemaining);
        if (suppressionLeft > 0) return "done";
        return null;
    }

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive()) return;
        if (mc.player == null || mc.getConnection() == null) return;
        if (suppressionLeft <= 0 && !clipping) return;

        if (event.getPacket() instanceof ClientboundPlayerPositionPacket tp) {
            event.cancel();
            mc.getConnection().send(new ServerboundAcceptTeleportationPacket(tp.id()));
            mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                mc.player.getYRot(), mc.player.getXRot(), true, false));
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;

        // Suppression countdown after clip
        if (suppressionLeft > 0) {
            suppressionLeft--;
            if (suppressionLeft == 0) {
                toggle();
            }
            return;
        }

        if (!clipping) return;

        // Step 1: Dismount from boat and start elytra
        if (!dismounted) {
            Entity vehicle = mc.player.getVehicle();
            if (vehicle != null) {
                boatEntity = vehicle;
                // Dismount
                mc.getConnection().send(new ServerboundPlayerInputPacket(
                    new Input(false, false, false, false, false, true, false)));
                mc.player.stopRiding();
            }

            // Start elytra — Grim will fully exempt our movement
            if (hasElytra()) {
                mc.getConnection().send(new ServerboundPlayerCommandPacket(
                    mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
            }

            // Calculate clip parameters
            calculateClip();
            dismounted = true;
            return; // Wait one tick for server to process dismount
        }

        // Step 2: Perform clip (elytra exempt — no distance/collision checks)
        performClipSteps();
    }

    private void calculateClip() {
        Vec3 pos = mc.player.position();

        switch (mode.get()) {
            case Down -> {
                clipDirection = new Vec3(0, -1, 0);
                distanceRemaining = clipDistance.get();
            }
            case Up -> {
                clipDirection = new Vec3(0, 1, 0);
                distanceRemaining = clipDistance.get();
            }
            case Forward -> {
                float yaw = mc.player.getYRot();
                double rad = Math.toRadians(yaw);
                clipDirection = new Vec3(-Math.sin(rad), 0, Math.cos(rad));
                distanceRemaining = clipDistance.get();
            }
            case Targeted -> {
                double deltaY = targetY.get() - pos.y;
                clipDirection = new Vec3(0, Math.signum(deltaY), 0);
                distanceRemaining = Math.abs(deltaY);
            }
        }
    }

    /**
     * Send rapid position packets. Grim is elytra-exempt so these are
     * accepted regardless of distance or collision.
     */
    private void performClipSteps() {
        Vec3 currentPos = mc.player.position();
        float yaw = mc.player.getYRot();
        float pitch = mc.player.getXRot();

        for (int i = 0; i < stepsPerTick.get() && distanceRemaining > 0; i++) {
            double thisStep = Math.min(stepSize.get(), distanceRemaining);
            Vec3 nextPos = currentPos.add(clipDirection.scale(thisStep));

            mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                nextPos.x, nextPos.y, nextPos.z, yaw, pitch, false, false));

            currentPos = nextPos;
            distanceRemaining -= thisStep;
        }

        // Update local position
        mc.player.setPos(currentPos.x, currentPos.y, currentPos.z);

        // Move boat to our new position
        if (boatEntity != null && boatEntity.isAlive()) {
            boatEntity.setPos(currentPos.x, currentPos.y, currentPos.z);
        }

        // Check if clip is complete
        if (distanceRemaining <= 0) {
            clipping = false;

            if (autoRemount.get() && boatEntity != null && boatEntity.isAlive()) {
                mc.getConnection().send(ServerboundInteractPacket.createInteractionPacket(
                    boatEntity, false, InteractionHand.MAIN_HAND));
                mc.player.startRiding(boatEntity, true, false);
            }

            suppressionLeft = suppressTicks.get();
        }
    }

    private boolean hasElytra() {
        return mc.player != null &&
            mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
    }

    @Override
    protected void onDisable() {
        clipping = false;
        distanceRemaining = 0;
        boatEntity = null;
    }
}
