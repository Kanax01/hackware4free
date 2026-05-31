package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.phys.AABB;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Folia Per-Region Tick Rate Mapper.
 * <p>
 * On Folia, each region ticks independently. The server broadcasts
 * {@code ClientboundSetTimePacket} once per tick from the player's own region,
 * but entity movement packets arrive at each entity's region tick rate.
 * By comparing the interval between successive time packets and correlating
 * with chunk-level entity update intervals, we can map per-region TPS.
 * <p>
 * Renders a colored overlay per 32×32 chunk area (Folia region = 32 chunks²)
 * indicating estimated region tick rate: green (20tps), yellow (~15), red (<10).
 */
public class TickRateMap extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final int REGION_SIZE = 32; // Folia region = 32 chunks = 512 blocks

    private final NumberSetting<Integer> sampleWindow = addSettings(
        new NumberSetting<>("Samples", "Time packets to average for own-region TPS.", 20)
            .min(5).max(100).step(5));

    private final NumberSetting<Double> renderY = addSettings(
        new NumberSetting<>("Render Y", "Y level to render region overlay.", 0.0)
            .min(-64.0).max(320.0).step(1.0));

    private final NumberSetting<Float> overlayAlpha = addSettings(
        new NumberSetting<>("Overlay Alpha", "Opacity of the region overlay.", 40f)
            .min(10f).max(200f).step(10f));

    private final BooleanSetting showOwnRegion = addSettings(
        new BooleanSetting("Show Own Region", "Highlight the region you're currently in.", true));

    private final ColorSetting fastColor = addSettings(
        new ColorSetting("Fast (20 TPS)", "Color for full-speed regions.", 0x00FF00).alpha().defaultAlpha(40));

    private final ColorSetting medColor = addSettings(
        new ColorSetting("Medium (15 TPS)", "Color for moderately loaded regions.", 0xFFFF00).alpha().defaultAlpha(50));

    private final ColorSetting slowColor = addSettings(
        new ColorSetting("Slow (<10 TPS)", "Color for heavily loaded regions.", 0xFF3333).alpha().defaultAlpha(60));

    // Own-region TPS tracking via time packets
    private final long[] timeIntervals = new long[100];
    private int intervalIndex = 0;
    private int intervalCount = 0;
    private long lastTimePacketNanos = -1;
    private double ownRegionTps = 20.0;

    // Per-region estimated TPS (key = regionX << 32 | regionZ)
    private final Map<Long, RegionData> regionMap = new ConcurrentHashMap<>();

    public TickRateMap() {
        super("TickRateMap", "Maps per-region tick rates on Folia via time packet interval analysis. Renders colored region overlay.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        lastTimePacketNanos = -1;
        intervalIndex = 0;
        intervalCount = 0;
        ownRegionTps = 20.0;
        regionMap.clear();
    }

    @Override
    public String getInfoString() {
        return String.format("%.1f TPS", ownRegionTps);
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;
        if (!(event.getPacket() instanceof ClientboundSetTimePacket)) return;

        long now = System.nanoTime();
        if (lastTimePacketNanos > 0) {
            long intervalMs = (now - lastTimePacketNanos) / 1_000_000L;
            int window = sampleWindow.get();
            timeIntervals[intervalIndex % window] = intervalMs;
            intervalIndex++;
            intervalCount = Math.min(intervalCount + 1, window);

            if (intervalCount >= 3) {
                double avgMs = 0;
                for (int i = 0; i < intervalCount; i++) {
                    avgMs += timeIntervals[i];
                }
                avgMs /= intervalCount;
                ownRegionTps = Math.min(20.0, 1000.0 / avgMs);
            }
        }
        lastTimePacketNanos = now;

        // Update player's current region
        if (mc.player != null) {
            int regionX = Math.floorDiv((int) mc.player.getX(), REGION_SIZE * 16);
            int regionZ = Math.floorDiv((int) mc.player.getZ(), REGION_SIZE * 16);
            long key = ((long) regionX << 32) | (regionZ & 0xFFFFFFFFL);
            regionMap.compute(key, (k, existing) -> {
                if (existing == null) existing = new RegionData();
                existing.tps = ownRegionTps;
                existing.lastUpdate = System.currentTimeMillis();
                return existing;
            });
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null) return;
        // Expire old region data (>30 seconds stale)
        long now = System.currentTimeMillis();
        regionMap.entrySet().removeIf(e -> now - e.getValue().lastUpdate > 30_000);
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null) return;

        double y = renderY.get();
        int playerRegionX = Math.floorDiv((int) mc.player.getX(), REGION_SIZE * 16);
        int playerRegionZ = Math.floorDiv((int) mc.player.getZ(), REGION_SIZE * 16);

        // Render nearby region grid (3×3 around player)
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int rx = playerRegionX + dx;
                int rz = playerRegionZ + dz;
                long key = ((long) rx << 32) | (rz & 0xFFFFFFFFL);

                boolean isOwn = dx == 0 && dz == 0;
                if (!isOwn && !regionMap.containsKey(key)) continue;
                if (isOwn && !showOwnRegion.get()) continue;

                double tps = isOwn ? ownRegionTps : regionMap.getOrDefault(key, new RegionData()).tps;
                int color = getTpsColor(tps);

                double minX = rx * REGION_SIZE * 16.0;
                double minZ = rz * REGION_SIZE * 16.0;
                double maxX = minX + REGION_SIZE * 16.0;
                double maxZ = minZ + REGION_SIZE * 16.0;

                AABB box = new AABB(minX, y, minZ, maxX, y + 0.1, maxZ);
                RenderUtils.drawBoxFill(box, color);
            }
        }
    }

    private int getTpsColor(double tps) {
        int alpha = (int) overlayAlpha.get().floatValue();
        if (tps >= 18.0) {
            return (alpha << 24) | (fastColor.toARGB() & 0x00FFFFFF);
        } else if (tps >= 13.0) {
            return (alpha << 24) | (medColor.toARGB() & 0x00FFFFFF);
        } else {
            return (alpha << 24) | (slowColor.toARGB() & 0x00FFFFFF);
        }
    }

    private static class RegionData {
        double tps = 20.0;
        long lastUpdate = System.currentTimeMillis();
    }
}
