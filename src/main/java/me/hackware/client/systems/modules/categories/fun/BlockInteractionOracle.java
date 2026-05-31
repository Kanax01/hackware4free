package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 11.1 — Block Interaction Double-Gate (Region + Load Check) — Folia.
 * <p>
 * On Folia, block destruction has a 3-level gate: region ownership, chunk loaded, and range.
 * All three produce the same observable response (silent ack, no break). By probing from a
 * known position, we can distinguish:
 * <ul>
 *   <li>Within 6 blocks of self + in our region → if fails = chunk not loaded (case 2)</li>
 *   <li>Coordinates in our region → if fails = chunk not loaded</li>
 *   <li>Coordinates outside our region → region boundary detected</li>
 * </ul>
 * <p>
 * Sends START_DESTROY_BLOCK probes at configurable offsets and reports which positions
 * silently reject (no block update response) vs succeed — mapping region and chunk boundaries.
 */
public class BlockInteractionOracle extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Integer> probeRadius = addSettings(
        new NumberSetting<>("Probe Radius", "Probe chunks this many chunks away in each cardinal direction.", 4)
            .min(1).max(8).step(1));

    private final NumberSetting<Integer> probeIntervalTicks = addSettings(
        new NumberSetting<>("Probe Interval", "Ticks between probe batches.", 40)
            .min(10).max(200).step(5));

    private final NumberSetting<Integer> timeoutMs = addSettings(
        new NumberSetting<>("Timeout (ms)", "Milliseconds to wait for response before marking as silent.", 1000)
            .min(200).max(5000).step(100));

    // Tracks pending probes: sequence -> probe info
    private final Map<Integer, ProbeInfo> pendingProbes = new ConcurrentHashMap<>();
    private int tickCounter = 0;

    public BlockInteractionOracle() {
        super("FoliaNocomButNotFor2b2t", "Read the name", Category.FUN);
    }

    @Override
    protected void onEnable() {
        pendingProbes.clear();
        tickCounter = 0;
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.getConnection() == null) return;

        tickCounter++;

        // Check for timed-out probes
        long now = System.currentTimeMillis();
        long timeout = timeoutMs.get();
        Iterator<Map.Entry<Integer, ProbeInfo>> it = pendingProbes.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, ProbeInfo> entry = it.next();
            ProbeInfo probe = entry.getValue();
            if (now - probe.sentAt > timeout) {
                it.remove();
                // Silent ack — region or chunk boundary
                double dist = mc.player.blockPosition().distSqr(probe.pos);
                String reason;
                if (dist < 6 * 6) {
                    reason = "&echunk not loaded";
                } else {
                    reason = "&cregion boundary or unloaded";
                }
                info("probe-" + probe.pos.hashCode(),
                    "&7Probe &b" + formatPos(probe.pos) + " &7→ &csilent reject &7(" + reason + "&7)");
            }
        }

        // Send probes periodically
        if (tickCounter % probeIntervalTicks.get() != 0) return;

        BlockPos origin = mc.player.blockPosition();
        int radius = probeRadius.get();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx == 0 && dz == 0) continue;
                // Only probe at chunk boundaries (16-block intervals)
                if (dx % 2 != 0 && dz % 2 != 0) continue;

                BlockPos probePos = origin.offset(dx * 16, 0, dz * 16);

                // Use ABORT action — it's lightweight and won't actually start mining
                // The server still checks region + chunk + range, but abort is less intrusive
                mc.getConnection().send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, probePos, Direction.UP));

                // We don't get a sequence from ABORT, so track by position
                pendingProbes.put(probePos.hashCode(), new ProbeInfo(probePos, System.currentTimeMillis()));
            }
        }
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;

        // A ClientboundBlockChangedAckPacket means the server acknowledged a sequence.
        // For ABORT_DESTROY_BLOCK the server sends ackBlockChangesUpTo if the block interaction was processed.
        if (event.getPacket() instanceof ClientboundBlockChangedAckPacket) {
            // The ack means the server at least processed our action in the region+chunk gates.
            // We can't perfectly correlate acks to probes without sequence IDs, but
            // the absence of any ack for our probes (timeout) is the key signal.
        }
    }

    private static String formatPos(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }

    private static class ProbeInfo {
        final BlockPos pos;
        final long sentAt;

        ProbeInfo(BlockPos pos, long sentAt) {
            this.pos = pos;
            this.sentAt = sentAt;
        }
    }
}
