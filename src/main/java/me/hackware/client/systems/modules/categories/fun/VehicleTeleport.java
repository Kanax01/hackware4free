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
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * Vehicle Teleport Exploit — Dismount desync via Folia vehicle ownership transfer.
 * <p>
 * On Folia, vehicles (boats, horses, minecarts) belong to a specific region.
 * When a vehicle crosses a region boundary while carrying a player:
 * <p>
 * 1. The vehicle entity ownership transfers to the new region
 * 2. The passenger is teleported to the vehicle's new position
 * 3. There's a window between dismount and position sync
 * <p>
 * This module exploits this by:
 * - Forcing dismount at region boundaries (vehicle in new region, player in old)
 * - Sending vehicle position packets to drag the server-side position
 * - Intercepting the post-dismount teleport correction to maintain invalid position
 * - Using the "ghost passenger" window to move freely without collision
 * <p>
 * Additionally, on standard Paper/Spigot, dismounting a vehicle at high speed
 * can cause a position desync where the server's "safe dismount" position
 * differs from where the client ends up.
 */
public class VehicleTeleport extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final int REGION_BLOCKS = 512;

    private final NumberSetting<Integer> dismountDelay = addSettings(
        new NumberSetting<>("Dismount Delay", "Ticks to wait after boundary cross before dismounting.", 2)
            .min(0).max(10).step(1));

    private final BooleanSetting autoDismount = addSettings(
        new BooleanSetting("Auto Dismount", "Automatically dismount at region boundaries.", true));

    private final BooleanSetting spoofVehiclePos = addSettings(
        new BooleanSetting("Spoof Vehicle Pos", "Send fake vehicle position packets before dismount.", true));

    private final NumberSetting<Double> spoofOffset = addSettings(
        new NumberSetting<>("Spoof Offset", "Blocks to offset vehicle position.", 3.0)
            .min(1.0).max(10.0).step(0.5));

    private final BooleanSetting suppressCorrection = addSettings(
        new BooleanSetting("Suppress Correction", "Suppress post-dismount position correction.", true));

    private final NumberSetting<Integer> suppressTicks = addSettings(
        new NumberSetting<>("Suppress Duration", "Ticks to suppress corrections after dismount.", 10)
            .min(1).max(40).step(1));

    private final BooleanSetting logActivity = addSettings(
        new BooleanSetting("Log", "Log vehicle exploit events.", true));

    // State
    private Vec3 lastVehiclePos = null;
    private int lastRegionX = Integer.MIN_VALUE;
    private int lastRegionZ = Integer.MIN_VALUE;
    private int ticksNearBoundary = 0;
    private int suppressionTicksLeft = 0;
    private boolean dismountPending = false;
    private int exploitCount = 0;
    private Vec3 preDismountPos = null;

    public VehicleTeleport() {
        super("VehicleTeleport", "Exploits Folia vehicle dismount at region boundaries for position desync.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        lastVehiclePos = null;
        lastRegionX = Integer.MIN_VALUE;
        lastRegionZ = Integer.MIN_VALUE;
        ticksNearBoundary = 0;
        suppressionTicksLeft = 0;
        dismountPending = false;
        exploitCount = 0;
        preDismountPos = null;
    }

    @Override
    public String getInfoString() {
        if (mc.player != null && mc.player.isPassenger()) {
            return "riding";
        }
        return exploitCount > 0 ? String.valueOf(exploitCount) : null;
    }

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive()) return;
        if (mc.player == null || mc.getConnection() == null) return;

        // Suppress post-dismount position correction
        if (suppressionTicksLeft > 0 && event.getPacket() instanceof ClientboundPlayerPositionPacket tp) {
            if (suppressCorrection.get()) {
                event.cancel();

                // Still ack it so server doesn't kick us
                PositionMoveRotation change = tp.change();
                Vec3 newPos = change.position();
                Set<Relative> rel = tp.relatives();

                double nx = rel.contains(Relative.X) ? mc.player.getX() + newPos.x : newPos.x;
                double ny = rel.contains(Relative.Y) ? mc.player.getY() + newPos.y : newPos.y;
                double nz = rel.contains(Relative.Z) ? mc.player.getZ() + newPos.z : newPos.z;

                mc.getConnection().send(new ServerboundAcceptTeleportationPacket(tp.id()));
                // But confirm with OUR current position, not theirs
                mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                    mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                    mc.player.getYRot(), mc.player.getXRot(), true, false));

                double ignored = mc.player.position().distanceTo(new Vec3(nx, ny, nz));
                if (logActivity.get()) {
                    info("suppress", "&7Suppressed correction &c%.1f &7blocks".formatted(ignored));
                }
            }
        }
    }

    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!event.isSend()) return;
        if (mc.player == null) return;

        // Suppress vanilla ack during suppression window
        if (suppressionTicksLeft > 0 && event.getPacket() instanceof ServerboundAcceptTeleportationPacket) {
            event.cancel();
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;

        // Count down suppression window
        if (suppressionTicksLeft > 0) {
            suppressionTicksLeft--;
            if (suppressionTicksLeft == 0 && logActivity.get()) {
                info("suppress-end", "&7Suppression window ended");
            }
        }

        Entity vehicle = mc.player.getVehicle();

        if (vehicle == null) {
            // Not riding — check if we just dismounted
            if (dismountPending) {
                dismountPending = false;
                suppressionTicksLeft = suppressTicks.get();
                exploitCount++;

                if (logActivity.get()) {
                    Vec3 curPos = mc.player.position();
                    double drift = preDismountPos != null ? curPos.distanceTo(preDismountPos) : 0;
                    info("dismount", "&7Dismounted! Drift: &a%.2f &7blocks. Suppressing corrections for &b%dt"
                        .formatted(drift, suppressTicks.get()));
                }
            }
            lastVehiclePos = null;
            ticksNearBoundary = 0;
            return;
        }

        // We're riding a vehicle
        Vec3 vehiclePos = vehicle.position();
        int regionX = (int) Math.floor(vehiclePos.x / REGION_BLOCKS);
        int regionZ = (int) Math.floor(vehiclePos.z / REGION_BLOCKS);

        // Detect region boundary proximity
        double distToBoundaryX = Math.min(
            Math.abs(vehiclePos.x - regionX * REGION_BLOCKS),
            Math.abs(vehiclePos.x - (regionX + 1) * REGION_BLOCKS));
        double distToBoundaryZ = Math.min(
            Math.abs(vehiclePos.z - regionZ * REGION_BLOCKS),
            Math.abs(vehiclePos.z - (regionZ + 1) * REGION_BLOCKS));
        double minDist = Math.min(distToBoundaryX, distToBoundaryZ);

        boolean nearBoundary = minDist < 16.0;
        boolean crossedBoundary = (lastRegionX != Integer.MIN_VALUE &&
            (regionX != lastRegionX || regionZ != lastRegionZ));

        if (crossedBoundary) {
            if (logActivity.get()) {
                info("boundary", "&7Vehicle crossed region boundary! &c(%d,%d) → (%d,%d)"
                    .formatted(lastRegionX, lastRegionZ, regionX, regionZ));
            }

            if (autoDismount.get()) {
                ticksNearBoundary = dismountDelay.get() > 0 ? 1 : dismountDelay.get() + 1;
            }
        }

        if (nearBoundary && ticksNearBoundary > 0) {
            ticksNearBoundary++;
        }

        // Auto dismount after delay
        if (autoDismount.get() && ticksNearBoundary > dismountDelay.get() && ticksNearBoundary > 0) {
            performExploitDismount(vehicle, vehiclePos);
            ticksNearBoundary = 0;
        }

        // Spoof vehicle position if near boundary
        if (spoofVehiclePos.get() && nearBoundary && lastVehiclePos != null) {
            // Send vehicle position that's offset toward the boundary
            Vec3 towardBoundary = computeBoundaryDirection(vehiclePos, regionX, regionZ);
            double ox = vehiclePos.x + towardBoundary.x * spoofOffset.get();
            double oz = vehiclePos.z + towardBoundary.z * spoofOffset.get();

            mc.getConnection().send(new ServerboundMoveVehiclePacket(
                new Vec3(ox, vehiclePos.y, oz), vehicle.getYRot(), vehicle.getXRot(), vehicle.onGround()));
        }

        lastVehiclePos = vehiclePos;
        lastRegionX = regionX;
        lastRegionZ = regionZ;
    }

    private void performExploitDismount(Entity vehicle, Vec3 vehiclePos) {
        preDismountPos = mc.player.position();
        dismountPending = true;

        if (spoofVehiclePos.get()) {
            // Send one last spoofed position for maximum desync
            int regionX = (int) Math.floor(vehiclePos.x / REGION_BLOCKS);
            int regionZ = (int) Math.floor(vehiclePos.z / REGION_BLOCKS);
            Vec3 towardBoundary = computeBoundaryDirection(vehiclePos, regionX, regionZ);

            mc.getConnection().send(new ServerboundMoveVehiclePacket(
                new Vec3(vehiclePos.x + towardBoundary.x * spoofOffset.get(),
                    vehiclePos.y,
                    vehiclePos.z + towardBoundary.z * spoofOffset.get()),
                vehicle.getYRot(), vehicle.getXRot(), vehicle.onGround()));
        }

        // Send dismount via input packet (shift = dismount)
        mc.getConnection().send(new ServerboundPlayerInputPacket(
            new Input(false, false, false, false, false, true, false)));
        // Also trigger client-side dismount
        mc.player.stopRiding();

        // Send our own position to "claim" where we are
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            mc.player.getX(), mc.player.getY(), mc.player.getZ(),
            mc.player.getYRot(), mc.player.getXRot(), true, false));
    }

    private Vec3 computeBoundaryDirection(Vec3 pos, int regionX, int regionZ) {
        // Find nearest boundary edge and return direction toward it
        double leftX = regionX * REGION_BLOCKS;
        double rightX = (regionX + 1) * REGION_BLOCKS;
        double topZ = regionZ * REGION_BLOCKS;
        double bottomZ = (regionZ + 1) * REGION_BLOCKS;

        double dLeft = Math.abs(pos.x - leftX);
        double dRight = Math.abs(pos.x - rightX);
        double dTop = Math.abs(pos.z - topZ);
        double dBottom = Math.abs(pos.z - bottomZ);

        double minDist = Math.min(Math.min(dLeft, dRight), Math.min(dTop, dBottom));

        if (minDist == dLeft) return new Vec3(-1, 0, 0);
        if (minDist == dRight) return new Vec3(1, 0, 0);
        if (minDist == dTop) return new Vec3(0, 0, -1);
        return new Vec3(0, 0, 1);
    }
}
