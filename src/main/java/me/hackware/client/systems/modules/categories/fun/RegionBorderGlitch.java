package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.util.RotationUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Folia Region Border Anti-Cheat Bypass.
 * <p>
 * On Folia, cross-region neighbor updates (redstone, falling blocks, water flow)
 * are <b>silently dropped</b> at region boundaries (0004-Prevent-block-updates patch).
 * GrimAC and other single-threaded anticheats simulate the world as if those
 * updates propagate — creating a desync between what the AC predicts and what
 * the server actually does.
 * <p>
 * This module:
 * 1. Detects region boundaries by observing where block updates stop propagating
 * 2. Positions the player at these boundaries
 * 3. Performs actions that rely on cross-region updates (e.g., walk through a
 *    piston-opened door that the AC thinks is still closed)
 * <p>
 * The AC computes the player's valid position based on surrounding block state
 * INCLUDING the neighbor update. But the server dropped that update, so the
 * block remains in its old state — allowing passage.
 * <p>
 * Practical example: Piston pushes block out of your path from neighboring region.
 * AC thinks block is gone (simulates update), server keeps it (drops update).
 * You can walk INTO the "solid" block because server-side it was never moved.
 * The AC won't flag it because IT thinks the block was moved.
 * <p>
 * Inverse: Walk THROUGH a block the AC thinks exists but server has removed via
 * a cross-region update that the AC models but server dropped.
 */
public class RegionBorderGlitch extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final int REGION_SIZE_BLOCKS = 512; // 32 chunks × 16 blocks
    private static final String ROTATION_ID = "region-glitch";

    private final NumberSetting<Integer> probeIntervalTicks = addSettings(
        new NumberSetting<>("Probe Interval", "Ticks between boundary detection probes.", 60)
            .min(20).max(200).step(10));

    private final NumberSetting<Integer> boundaryRange = addSettings(
        new NumberSetting<>("Boundary Range", "How close to a boundary to detect (blocks).", 4)
            .min(1).max(16).step(1));

    private final BooleanSetting autoPosition = addSettings(
        new BooleanSetting("Auto Position", "Automatically move to detected boundary for exploit.", false));

    private final BooleanSetting sendPhasePackets = addSettings(
        new BooleanSetting("Phase Packets", "Send movement packets through expected-solid blocks at boundary.", false));

    private final BooleanSetting logDetections = addSettings(
        new BooleanSetting("Log Detections", "Report detected boundaries and state mismatches.", true));

    private final NumberSetting<Double> phaseDistance = addSettings(
        new NumberSetting<>("Phase Distance", "Blocks to move through the boundary.", 1.0)
            .min(0.5).max(3.0).step(0.25));

    // Detected region boundaries (chunk positions at boundaries)
    private final Map<Long, BoundaryInfo> detectedBoundaries = new HashMap<>();
    private int tickCounter = 0;
    private int phasesAttempted = 0;
    private BlockPos nearestBoundary = null;
    private Direction boundaryDirection = null;

    public RegionBorderGlitch() {
        super("RegionBorderGlitch", "Exploits Folia's cross-region update suppression to bypass AC at region boundaries.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        detectedBoundaries.clear();
        tickCounter = 0;
        phasesAttempted = 0;
        nearestBoundary = null;
        boundaryDirection = null;
    }

    @Override
    public String getInfoString() {
        if (nearestBoundary == null) return "scanning";
        return "boundary " + formatDistance() + "b";
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        tickCounter++;

        // Check proximity to region boundaries
        updateNearestBoundary();

        if (tickCounter % probeIntervalTicks.get() == 0) {
            probeForBoundaries();
        }

        // If at boundary and phase is enabled, attempt AC-desynced movement
        if (sendPhasePackets.get() && nearestBoundary != null && boundaryDirection != null) {
            Vec3 boundaryVec = new Vec3(nearestBoundary.getX(), nearestBoundary.getY(), nearestBoundary.getZ());
            double dist = mc.player.position().distanceTo(boundaryVec);
            if (dist < boundaryRange.get()) {
                attemptBoundaryPhase();
            }
        }
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;

        // Track block updates to detect where propagation stops
        if (event.getPacket() instanceof ClientboundBlockUpdatePacket update) {
            BlockPos pos = update.getPos();
            checkUpdateAtBoundary(pos);
        }
    }

    private void updateNearestBoundary() {
        if (mc.player == null) return;

        int px = (int) mc.player.getX();
        int pz = (int) mc.player.getZ();

        // Find nearest region boundary (512-block grid)
        int distToXBound = Math.min(
            Math.abs(px % REGION_SIZE_BLOCKS),
            REGION_SIZE_BLOCKS - Math.abs(px % REGION_SIZE_BLOCKS)
        );
        int distToZBound = Math.min(
            Math.abs(pz % REGION_SIZE_BLOCKS),
            REGION_SIZE_BLOCKS - Math.abs(pz % REGION_SIZE_BLOCKS)
        );

        int range = boundaryRange.get();
        if (distToXBound <= range || distToZBound <= range) {
            // Near a boundary
            int nearestX, nearestZ;
            if (distToXBound < distToZBound) {
                // X boundary is closer
                int mod = px % REGION_SIZE_BLOCKS;
                if (mod < 0) mod += REGION_SIZE_BLOCKS;
                nearestX = mod < REGION_SIZE_BLOCKS / 2
                    ? px - mod  // boundary below us
                    : px + (REGION_SIZE_BLOCKS - mod); // boundary above us
                nearestZ = pz;
                boundaryDirection = mod < REGION_SIZE_BLOCKS / 2 ? Direction.WEST : Direction.EAST;
            } else {
                // Z boundary is closer
                int mod = pz % REGION_SIZE_BLOCKS;
                if (mod < 0) mod += REGION_SIZE_BLOCKS;
                nearestX = px;
                nearestZ = mod < REGION_SIZE_BLOCKS / 2
                    ? pz - mod
                    : pz + (REGION_SIZE_BLOCKS - mod);
                boundaryDirection = mod < REGION_SIZE_BLOCKS / 2 ? Direction.NORTH : Direction.SOUTH;
            }
            nearestBoundary = new BlockPos(nearestX, (int) mc.player.getY(), nearestZ);
        } else {
            nearestBoundary = null;
            boundaryDirection = null;
        }
    }

    private void probeForBoundaries() {
        if (mc.player == null || mc.getConnection() == null) return;

        // Send lightweight probe packets at region-boundary-aligned positions
        // These help confirm where the boundary actually is on this server
        int px = (int) mc.player.getX();
        int pz = (int) mc.player.getZ();
        int py = (int) mc.player.getY();

        // Probe at the nearest 512-aligned X and Z
        int boundX = Math.round((float) px / REGION_SIZE_BLOCKS) * REGION_SIZE_BLOCKS;
        int boundZ = Math.round((float) pz / REGION_SIZE_BLOCKS) * REGION_SIZE_BLOCKS;

        // Only probe if within reasonable range
        if (Math.abs(px - boundX) < 32) {
            BlockPos probePos = new BlockPos(boundX, py, pz);
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, probePos, Direction.UP));
        }
        if (Math.abs(pz - boundZ) < 32) {
            BlockPos probePos = new BlockPos(px, py, boundZ);
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, probePos, Direction.UP));
        }
    }

    private void checkUpdateAtBoundary(BlockPos pos) {
        // If we receive a block update right at a region boundary, it means
        // the update DID propagate (same region). If we DON'T receive expected
        // updates at boundary positions, it means cross-region suppression is active.
        int px = pos.getX();
        int pz = pos.getZ();

        int distToXBound = Math.min(
            Math.abs(px % REGION_SIZE_BLOCKS),
            REGION_SIZE_BLOCKS - Math.abs(px % REGION_SIZE_BLOCKS)
        );
        int distToZBound = Math.min(
            Math.abs(pz % REGION_SIZE_BLOCKS),
            REGION_SIZE_BLOCKS - Math.abs(pz % REGION_SIZE_BLOCKS)
        );

        if (distToXBound < 2 || distToZBound < 2) {
            // Update AT the boundary — this means it's same-region
            long key = ChunkPos.asLong(px >> 4, pz >> 4);
            detectedBoundaries.computeIfAbsent(key, k -> new BoundaryInfo()).sameRegionUpdates++;

            if (logDetections.get() && detectedBoundaries.get(key).sameRegionUpdates == 1) {
                info("boundary-update", "&7Block update at boundary &b(" + px + ", " + pz
                    + ") &7→ same-region confirmed");
            }
        }
    }

    private void attemptBoundaryPhase() {
        if (mc.player == null || mc.getConnection() == null || boundaryDirection == null) return;

        // Send a movement packet that crosses the region boundary
        // The AC simulates this WITH the cross-region block updates, but
        // the server has them suppressed — potential AC desync
        double dx = boundaryDirection.getStepX() * phaseDistance.get();
        double dz = boundaryDirection.getStepZ() * phaseDistance.get();

        double newX = mc.player.getX() + dx;
        double newZ = mc.player.getZ() + dz;

        mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
            newX, mc.player.getY(), newZ,
            mc.player.getYRot(), mc.player.getXRot(),
            mc.player.onGround(), false));

        phasesAttempted++;

        if (logDetections.get() && phasesAttempted % 10 == 1) {
            info("phase", "&7Phase attempt &b#" + phasesAttempted
                + " &7across " + boundaryDirection.getName() + " boundary");
        }
    }

    private String formatDistance() {
        if (nearestBoundary == null || mc.player == null) return "?";
        double dist = mc.player.position().distanceTo(
            new net.minecraft.world.phys.Vec3(nearestBoundary.getX(), nearestBoundary.getY(), nearestBoundary.getZ()));
        return String.format("%.0f", dist);
    }

    private static class BoundaryInfo {
        int sameRegionUpdates = 0;
        int crossRegionSuppressed = 0;
        long lastProbe = 0;
    }
}
