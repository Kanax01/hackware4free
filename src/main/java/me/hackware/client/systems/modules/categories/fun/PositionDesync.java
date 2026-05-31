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
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * Position Desync — Persistent server/client position mismatch via teleport manipulation.
 * <p>
 * On Folia, position validation is per-region. When a player's "server position"
 * (what the server thinks) differs from the "client position" (where the player
 * actually renders/interacts), exploitable situations arise:
 * <p>
 * - Anti-cheat checks use the server position → can bypass reach/speed checks
 * - Block interactions use server position → can interact at range
 * - Entity hits use server position → can hit from unexpected angles
 * <p>
 * This module maintains a controlled desync by:
 * 1. Intercepting teleport corrections and acking them with a slightly wrong position
 * 2. Sending periodic "drift" packets that slowly separate client from server pos
 * 3. On Folia specifically, exploiting the fact that position updates from one region
 *    may be silently dropped when the player is at a region boundary
 * <p>
 * The desync distance is kept small enough to avoid triggering kick thresholds
 * but large enough to be useful (typically 1-3 blocks).
 */
public class PositionDesync extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Double> desyncDistance = addSettings(
        new NumberSetting<>("Desync Distance", "Target desync distance in blocks.", 2.0)
            .min(0.5).max(5.0).step(0.5));

    private final NumberSetting<Integer> driftInterval = addSettings(
        new NumberSetting<>("Drift Interval", "Ticks between drift packets.", 5)
            .min(1).max(20).step(1));

    private final BooleanSetting spoofAck = addSettings(
        new BooleanSetting("Spoof Ack", "Ack teleports with offset position to maintain desync.", true));

    private final BooleanSetting adaptiveDesync = addSettings(
        new BooleanSetting("Adaptive", "Reduce desync when moving fast to avoid kicks.", true));

    private final BooleanSetting onlyOnFolia = addSettings(
        new BooleanSetting("Folia Only", "Only activate desync when Folia region boundaries are detected.", false));

    private final BooleanSetting logActivity = addSettings(
        new BooleanSetting("Log", "Log desync events to chat.", true));

    // State
    private Vec3 serverPosition = null;     // What server thinks our position is
    private Vec3 desyncOffset = null;       // Current offset vector
    private int tickCounter = 0;
    private int desyncCount = 0;
    private boolean foliaDetected = false;
    private int lastTeleportId = -1;

    public PositionDesync() {
        super("PositionDesync", "Maintains persistent server/client position mismatch via teleport ack manipulation.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        serverPosition = null;
        desyncOffset = Vec3.ZERO;
        tickCounter = 0;
        desyncCount = 0;
        foliaDetected = false;
        lastTeleportId = -1;
    }

    @Override
    protected void onDisable() {
        // Resync position on disable
        if (mc.player != null && mc.getConnection() != null && serverPosition != null) {
            mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                mc.player.getYRot(), mc.player.getXRot(), true, false));
        }
    }

    @Override
    public String getInfoString() {
        if (desyncOffset == null) return null;
        double dist = desyncOffset.length();
        return dist > 0.1 ? "%.1f".formatted(dist) : null;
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
            float nyaw = rel.contains(Relative.Y_ROT) ? mc.player.getYRot() + change.yRot() : change.yRot();
            float npitch = rel.contains(Relative.X_ROT) ? mc.player.getXRot() + change.xRot() : change.xRot();

            // Detect Folia: rapid teleports with small corrections suggest region handoff
            if (lastTeleportId >= 0 && tp.id() - lastTeleportId == 1) {
                Vec3 correction = new Vec3(nx, ny, nz).subtract(mc.player.position());
                if (correction.length() < 4.0) {
                    foliaDetected = true;
                }
            }
            lastTeleportId = tp.id();

            if (onlyOnFolia.get() && !foliaDetected) return;

            if (spoofAck.get()) {
                // Intercept and ack with offset
                event.cancel();

                serverPosition = new Vec3(nx, ny, nz);

                // Apply position locally (move to correct pos)
                mc.player.setPos(nx, ny, nz);
                mc.player.setYRot(nyaw);
                mc.player.setXRot(npitch);

                // Compute desync: ack with slightly offset position
                Vec3 offset = computeDesyncOffset();
                desyncOffset = offset;

                // Ack the teleport
                mc.getConnection().send(new ServerboundAcceptTeleportationPacket(tp.id()));
                // Send position with offset — server now thinks we're at offset pos
                mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                    nx + offset.x, ny + offset.y, nz + offset.z,
                    nyaw, npitch, true, false));

                // Update server position to include our offset
                serverPosition = new Vec3(nx + offset.x, ny + offset.y, nz + offset.z);

                desyncCount++;
                if (logActivity.get()) {
                    info("desync-tp", "&7Spoofed ack &b#" + tp.id()
                        + " &7offset &a%.2f &7blocks".formatted(offset.length()));
                }
            }
        }
    }

    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!event.isSend()) return;
        if (!spoofAck.get() || serverPosition == null) return;

        // Suppress vanilla ack if we're handling it
        if (event.getPacket() instanceof ServerboundAcceptTeleportationPacket ack) {
            if (ack.getId() == lastTeleportId) {
                event.cancel();
            }
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;
        if (onlyOnFolia.get() && !foliaDetected) return;

        tickCounter++;

        if (tickCounter % driftInterval.get() != 0) return;

        // Send drift packets to maintain/grow desync
        if (serverPosition == null) {
            serverPosition = mc.player.position();
        }

        // Adaptive: reduce desync when moving fast
        double targetDist = desyncDistance.get();
        if (adaptiveDesync.get()) {
            Vec3 velocity = mc.player.getDeltaMovement();
            double speed = velocity.horizontalDistance();
            if (speed > 0.3) {
                targetDist *= 0.3; // Reduce desync during fast movement
            }
        }

        // Compute drift direction (perpendicular to movement for stealth)
        Vec3 currentOffset = desyncOffset != null ? desyncOffset : Vec3.ZERO;
        double currentDist = currentOffset.horizontalDistance();

        if (currentDist < targetDist) {
            // Grow desync — send server position that's offset from real
            Vec3 driftDir = computeDesyncOffset().normalize();
            double step = Math.min(0.5, targetDist - currentDist);
            Vec3 newOffset = currentOffset.add(driftDir.scale(step));

            // Send position packet with growing offset
            Vec3 realPos = mc.player.position();
            mc.getConnection().send(new ServerboundMovePlayerPacket.PosRot(
                realPos.x + newOffset.x, realPos.y, realPos.z + newOffset.z,
                mc.player.getYRot(), mc.player.getXRot(), true, false));

            desyncOffset = newOffset;
            serverPosition = new Vec3(realPos.x + newOffset.x, realPos.y, realPos.z + newOffset.z);
        }
    }

    private Vec3 computeDesyncOffset() {
        if (mc.player == null) return Vec3.ZERO;

        // Offset perpendicular to facing direction for stealth
        float yaw = mc.player.getYRot();
        double rad = Math.toRadians(yaw + 90); // perpendicular
        double dist = desyncDistance.get();

        return new Vec3(Math.cos(rad) * dist, 0, Math.sin(rad) * dist);
    }
}
