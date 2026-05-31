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
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * BoatPhase — Phase through blocks using elytra exemption.
 *
 * Grim completely exempts elytra flight from prediction. By dismounting
 * from a boat, starting elytra flight, and moving through solid blocks
 * (which Grim won't check), then remounting, we can phase through any
 * block.
 *
 * Cycle:
 * 1. Dismount boat
 * 2. Start elytra → Grim exempts
 * 3. Move through blocks (exempt = no collision check by Grim)
 * 4. Remount boat at new position
 */
public class BoatPhase extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    public enum PhaseDir { Down, Forward, Up }

    private final EnumSetting<PhaseDir> direction = addSettings(
        new EnumSetting<>("Direction", "Phase direction.", PhaseDir.Down));

    private final NumberSetting<Double> phaseSpeed = addSettings(
        new NumberSetting<>("Speed", "Blocks per tick during phase.", 0.8)
            .min(0.1).max(3.0).step(0.1));

    private final NumberSetting<Integer> phaseTicks = addSettings(
        new NumberSetting<>("Phase Ticks", "Ticks to spend phasing per cycle.", 3)
            .min(1).max(10).step(1));

    private final NumberSetting<Integer> mountedTicks = addSettings(
        new NumberSetting<>("Mounted Ticks", "Ticks to stay mounted between phases.", 2)
            .min(1).max(10).step(1));

    private final BooleanSetting onlyInBlocks = addSettings(
        new BooleanSetting("Only In Blocks", "Only phase when near solid blocks.", false));

    private final BooleanSetting autoDisable = addSettings(
        new BooleanSetting("Auto Disable", "Disable when not in/near a vehicle.", true));

    private final BooleanSetting continuous = addSettings(
        new BooleanSetting("Continuous", "Keep phasing continuously vs one-shot.", true));

    // State
    private int tickCounter = 0;
    private int cyclePhase = 0; // 0=mounted, 1=phasing(elytra), 2=remounting
    private int phaseTicksLeft = 0;
    private int mountTicksLeft = 0;
    private Entity boatEntity = null;
    private int phasedBlocks = 0;

    public BoatPhase() {
        super("BoatPhase", "Phase through blocks using elytra exemption bypass.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        tickCounter = 0;
        cyclePhase = 0;
        phaseTicksLeft = 0;
        mountTicksLeft = 0;
        boatEntity = null;
        phasedBlocks = 0;
    }

    @Override
    public String getInfoString() {
        if (mc.player == null) return null;
        if (phasedBlocks > 0) return "%d blocks".formatted(phasedBlocks);
        return direction.get().name();
    }

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive() || mc.player == null) return;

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

        tickCounter++;

        switch (cyclePhase) {
            case 0 -> tickMounted();
            case 1 -> tickPhasing();
            case 2 -> tickRemounting();
        }
    }

    private void tickMounted() {
        Entity vehicle = mc.player.getVehicle();
        if (vehicle == null) {
            if (boatEntity != null && boatEntity.isAlive() &&
                mc.player.distanceTo(boatEntity) < 6) {
                mc.getConnection().send(ServerboundInteractPacket.createInteractionPacket(
                    boatEntity, false, InteractionHand.MAIN_HAND));
                mc.player.startRiding(boatEntity, true, false);
            } else if (autoDisable.get()) {
                toggle();
            }
            return;
        }

        boatEntity = vehicle;

        Vec3 phaseDir = getPhaseDirection();
        BlockPos targetBlock = BlockPos.containing(vehicle.position().add(phaseDir.scale(1.0)));
        if (onlyInBlocks.get() && !isSolid(targetBlock)) {
            return;
        }

        mountTicksLeft--;
        if (mountTicksLeft > 0) return;

        if (!hasElytra()) return;

        // Dismount and start elytra
        mc.getConnection().send(new ServerboundPlayerInputPacket(
            new Input(false, false, false, false, false, true, false)));
        mc.player.stopRiding();

        mc.getConnection().send(new ServerboundPlayerCommandPacket(
            mc.player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));

        cyclePhase = 1;
        phaseTicksLeft = phaseTicks.get();
    }

    private void tickPhasing() {
        Vec3 phaseDir = getPhaseDirection();
        Vec3 currentPos = mc.player.position();
        Vec3 newPos = currentPos.add(phaseDir.scale(phaseSpeed.get()));

        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            newPos.x, newPos.y, newPos.z,
            mc.player.getYRot(), mc.player.getXRot(), false, false));
        mc.player.setPos(newPos.x, newPos.y, newPos.z);

        if (boatEntity != null) {
            boatEntity.setPos(newPos.x, newPos.y, newPos.z);
        }

        BlockPos block = BlockPos.containing(newPos);
        if (isSolid(block)) phasedBlocks++;

        phaseTicksLeft--;
        if (phaseTicksLeft <= 0) {
            cyclePhase = 2;
        }
    }

    private void tickRemounting() {
        if (boatEntity != null && boatEntity.isAlive()) {
            mc.getConnection().send(ServerboundInteractPacket.createInteractionPacket(
                boatEntity, false, InteractionHand.MAIN_HAND));
            mc.player.startRiding(boatEntity, true, false);
        }

        mountTicksLeft = mountedTicks.get();
        cyclePhase = 0;

        if (!continuous.get()) {
            toggle();
        }
    }

    private Vec3 getPhaseDirection() {
        return switch (direction.get()) {
            case Down -> new Vec3(0, -1, 0);
            case Up -> new Vec3(0, 1, 0);
            case Forward -> {
                float yaw = mc.player.getYRot();
                double rad = Math.toRadians(yaw);
                yield new Vec3(-Math.sin(rad), 0, Math.cos(rad));
            }
        };
    }

    private boolean isSolid(BlockPos pos) {
        if (mc.level == null) return false;
        BlockState state = mc.level.getBlockState(pos);
        return state.isSolid();
    }

    private boolean hasElytra() {
        return mc.player != null &&
            mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
    }

    @Override
    protected void onDisable() {
        if (mc.player != null && mc.player.isPassenger()) {
            Entity vehicle = mc.player.getVehicle();
            if (vehicle != null) {
                vehicle.setNoGravity(false);
            }
        }
        cyclePhase = 0;
    }
}
