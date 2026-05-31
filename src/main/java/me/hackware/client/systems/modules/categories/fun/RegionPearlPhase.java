package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * Pearl Phase — Ender Pearl Region Boundary Phaser.
 * <p>
 * On Folia, ender pearl teleportation triggers a cross-region transfer when
 * the pearl lands in a different region than the thrower. The server:
 * 1. Removes player from old region
 * 2. Sends ClientboundPlayerPositionPacket (teleport to pearl landing)
 * 3. Waits for ack before adding player to new region
 * <p>
 * During step 2→3, the player exists in NEITHER region. This module exploits
 * this by sending position packets that place the player inside solid blocks
 * at the pearl landing site before acking. Since the new region hasn't claimed
 * the player yet, the position validation is weakened.
 * <p>
 * The module also detects when a teleport crosses a region boundary and
 * injects intermediate position packets to "phase" through blocks near
 * the boundary line (512-block grid).
 */
public class RegionPearlPhase extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final int REGION_BLOCKS = 512;

    private final NumberSetting<Integer> phaseOffset = addSettings(
        new NumberSetting<>("Phase Offset", "Blocks to offset position into solid blocks before ack.", 2)
            .min(1).max(6).step(1));

    private final NumberSetting<Integer> preAckPackets = addSettings(
        new NumberSetting<>("Pre-Ack Packets", "Number of spoofed position packets to send before ack.", 3)
            .min(1).max(10).step(1));

    private final BooleanSetting onlyRegionBoundary = addSettings(
        new BooleanSetting("Boundary Only", "Only phase when teleport crosses a region boundary.", true));

    private final BooleanSetting downwardPhase = addSettings(
        new BooleanSetting("Downward Phase", "Phase downward into floors instead of horizontally.", false));

    private final BooleanSetting logActivity = addSettings(
        new BooleanSetting("Log", "Log phase attempts to chat.", true));

    // State
    private PendingPhase pendingPhase = null;
    private int phaseCount = 0;

    public RegionPearlPhase() {
        super("RegionPearlPhase", "Phases through blocks at ender pearl landing via Folia region transfer window.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        pendingPhase = null;
        phaseCount = 0;
    }

    @Override
    public String getInfoString() {
        return phaseCount > 0 ? String.valueOf(phaseCount) : null;
    }

    @SubscribeEvent
    private void onPacketReceive(PacketEvent event) {
        if (!event.isReceive()) return;
        if (mc.player == null || mc.getConnection() == null) return;

        if (event.getPacket() instanceof ClientboundPlayerPositionPacket tp) {
            PositionMoveRotation change = tp.change();
            Vec3 newPos = change.position();
            Set<Relative> rel = tp.relatives();

            double nx = rel.contains(Relative.X) ? mc.player.getX() + newPos.x : newPos.x;
            double ny = rel.contains(Relative.Y) ? mc.player.getY() + newPos.y : newPos.y;
            double nz = rel.contains(Relative.Z) ? mc.player.getZ() + newPos.z : newPos.z;

            Vec3 oldPos = mc.player.position();
            double distance = oldPos.distanceTo(new Vec3(nx, ny, nz));

            // Pearl teleports are typically >8 blocks (unlike regular rubber-bands which are small corrections)
            if (distance < 8.0) return;

            // Check if this crosses a region boundary
            boolean crossesBoundary = crossesRegionBoundary(oldPos, new Vec3(nx, ny, nz));

            if (onlyRegionBoundary.get() && !crossesBoundary) return;

            // Intercept — we'll handle the ack ourselves
            event.cancel();

            float nyaw = rel.contains(Relative.Y_ROT) ? mc.player.getYRot() + change.yRot() : change.yRot();
            float npitch = rel.contains(Relative.X_ROT) ? mc.player.getXRot() + change.xRot() : change.xRot();

            pendingPhase = new PendingPhase(tp.id(), nx, ny, nz, nyaw, npitch, oldPos, crossesBoundary);

            if (logActivity.get()) {
                info("pearl-detect", "&7Pearl teleport detected &b%.1f &7blocks"
                    .formatted(distance) + (crossesBoundary ? " &c(cross-region)" : ""));
            }
        }
    }

    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!event.isSend()) return;
        if (pendingPhase == null) return;

        // Suppress vanilla auto-ack
        if (event.getPacket() instanceof ServerboundAcceptTeleportationPacket ack) {
            if (ack.getId() == pendingPhase.teleportId) {
                event.cancel();
            }
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;
        if (pendingPhase == null) return;

        PendingPhase phase = pendingPhase;
        pendingPhase = null;

        // Send spoofed position packets that place us inside blocks
        Vec3 target = new Vec3(phase.x, phase.y, phase.z);
        Vec3 phaseDir = computePhaseDirection(phase.oldPos, target);

        for (int i = 0; i < preAckPackets.get(); i++) {
            // Gradually push into solid geometry
            double fraction = (double) (i + 1) / preAckPackets.get();
            double offsetDist = phaseOffset.get() * fraction;

            double px = phase.x + phaseDir.x * offsetDist;
            double py = phase.y + (downwardPhase.get() ? -offsetDist : phaseDir.y * offsetDist);
            double pz = phase.z + phaseDir.z * offsetDist;

            mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                px, py, pz, phase.yaw, phase.pitch, true, false));
        }

        // Send position at the actual target (so server records us there)
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            phase.x, phase.y, phase.z, phase.yaw, phase.pitch, true, false));

        // Now ack the teleport
        mc.getConnection().send(new ServerboundAcceptTeleportationPacket(phase.teleportId));

        // Confirmation position
        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            phase.x, phase.y, phase.z, phase.yaw, phase.pitch, true, false));

        // Apply position locally
        mc.player.setPos(phase.x, phase.y, phase.z);
        mc.player.setYRot(phase.yaw);
        mc.player.setXRot(phase.pitch);

        phaseCount++;

        if (logActivity.get()) {
            BlockPos landingBlock = BlockPos.containing(phase.x, phase.y, phase.z);
            boolean solid = mc.level != null && mc.level.getBlockState(landingBlock).isSolid();
            info("pearl-phase", "&7Phased at &b%d %d %d &7(%s) &8[#%d]"
                .formatted(landingBlock.getX(), landingBlock.getY(), landingBlock.getZ(),
                    solid ? "&aIN BLOCK" : "&7clear", phaseCount));
        }
    }

    private Vec3 computePhaseDirection(Vec3 from, Vec3 to) {
        if (downwardPhase.get()) {
            return new Vec3(0, -1, 0);
        }
        // Direction of travel, normalized to XZ plane
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.01) return new Vec3(1, 0, 0); // fallback
        return new Vec3(dx / len, 0, dz / len);
    }

    private boolean crossesRegionBoundary(Vec3 from, Vec3 to) {
        int fromRegionX = (int) Math.floor(from.x / REGION_BLOCKS);
        int fromRegionZ = (int) Math.floor(from.z / REGION_BLOCKS);
        int toRegionX = (int) Math.floor(to.x / REGION_BLOCKS);
        int toRegionZ = (int) Math.floor(to.z / REGION_BLOCKS);
        return fromRegionX != toRegionX || fromRegionZ != toRegionZ;
    }

    private record PendingPhase(int teleportId, double x, double y, double z,
                                float yaw, float pitch, Vec3 oldPos, boolean crossedBoundary) {}
}
