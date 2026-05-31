package me.hackware.client.systems.modules.categories.fun;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;

/**
 * 13.4 — Fresh Mob Spawn Wave Detection.
 * When a previously-unloaded chunk becomes active (a player loads it), the spawning
 * system populates it with mobs. A sudden burst of entity spawn packets from a
 * direction indicates another player just loaded those chunks.
 * <p>
 * Renders a highlight around chunk sections that receive a burst of mob spawns.
 */
public class SpawnWaveDetector extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Integer> burstThreshold = addSettings(
        new NumberSetting<>("Burst Threshold", "Number of mob spawns in a chunk section within the time window to flag as fresh.", 3)
            .min(2).max(10).step(1));

    private final NumberSetting<Integer> timeWindowMs = addSettings(
        new NumberSetting<>("Time Window (ms)", "Time window in milliseconds to count spawn bursts.", 2000)
            .min(500).max(10000).step(250));

    private final NumberSetting<Double> fadeSeconds = addSettings(
        new NumberSetting<>("Fade Time", "Seconds to display the highlight.", 5.0)
            .min(1.0).max(30.0).step(0.5));

    private final NumberSetting<Float> lineWidth = addSettings(
        new NumberSetting<>("Line Width", "Width of the outline.", 2.0f)
            .min(0.5f).max(5.0f).step(0.5f));

    private final ColorSetting sideColor = addSettings(
        new ColorSetting("Side Color", "Fill color for flagged chunk sections.", 0xFF6600).alpha().defaultAlpha(25));

    private final ColorSetting lineColor = addSettings(
        new ColorSetting("Line Color", "Outline color for flagged chunk sections.", 0xFF6600).alpha().defaultAlpha(100));

    // Track spawn counts per chunk section (keyed by long-packed section pos)
    private final Map<Long, SpawnBurst> spawnBursts = new ConcurrentHashMap<>();
    // Flagged sections with render time
    private final Map<Long, Long> flaggedSections = new ConcurrentHashMap<>();

    public SpawnWaveDetector() {
        super("SpawnWaveDetector", "Highlights chunks that receive fresh mob spawn bursts (player nearby).", Category.FUN);
    }

    @Override
    protected void onEnable() {
        spawnBursts.clear();
        flaggedSections.clear();
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;
        if (!(event.getPacket() instanceof ClientboundAddEntityPacket packet)) return;

        // Only count hostile/ambient mob types — not items, XP orbs, players, etc.
        EntityType<?> type = packet.getType();
        if (!isMobType(type)) return;

        // Ignore spawns very close to us (those are our own loaded chunks)
        double x = packet.getX();
        double z = packet.getZ();
        if (mc.player != null) {
            double distSq = mc.player.distanceToSqr(x, packet.getY(), z);
            if (distSq < 32 * 32) return; // Ignore within 32 blocks of self
        }

        long sectionKey = SectionPos.asLong(
            SectionPos.blockToSectionCoord((int) x),
            SectionPos.blockToSectionCoord((int) packet.getY()),
            SectionPos.blockToSectionCoord((int) z)
        );

        long now = System.currentTimeMillis();
        SpawnBurst burst = spawnBursts.computeIfAbsent(sectionKey, k -> new SpawnBurst(now));
        burst.count++;

        // Clean old window
        if (now - burst.windowStart > timeWindowMs.get()) {
            burst.windowStart = now;
            burst.count = 1;
        }

        if (burst.count >= burstThreshold.get() && !flaggedSections.containsKey(sectionKey)) {
            flaggedSections.put(sectionKey, now);

            int cx = SectionPos.x(sectionKey) << 4;
            int cz = SectionPos.z(sectionKey) << 4;
            info("spawn-burst-" + sectionKey, "&c\u26A0 Fresh spawn burst &7at chunk section &b("
                + (cx >> 4) + ", " + (SectionPos.y(sectionKey)) + ", " + (cz >> 4)
                + ")&7 — possible player loading chunks");
        }
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (flaggedSections.isEmpty()) return;

        long now = System.currentTimeMillis();
        long fadeMs = (long) (fadeSeconds.get() * 1000);

        Iterator<Map.Entry<Long, Long>> it = flaggedSections.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Long> entry = it.next();
            long elapsed = now - entry.getValue();
            if (elapsed > fadeMs) {
                it.remove();
                spawnBursts.remove(entry.getKey());
                continue;
            }

            double alpha = 1.0 - (double) elapsed / fadeMs;
            long key = entry.getKey();
            int sx = SectionPos.x(key) << 4;
            int sy = SectionPos.y(key) << 4;
            int sz = SectionPos.z(key) << 4;

            AABB box = new AABB(sx, sy, sz, sx + 16, sy + 16, sz + 16);

            int side = sideColor.toARGB();
            int line = lineColor.toARGB();
            side = RenderUtils.withAlpha(side, (int) (((side >> 24) & 0xFF) * alpha));
            line = RenderUtils.withAlpha(line, (int) (((line >> 24) & 0xFF) * alpha));

            RenderUtils.drawBoxFill(box, side);
            RenderUtils.drawBoxOutline(box, line, lineWidth.get());
        }
    }

    private static boolean isMobType(EntityType<?> type) {
        return type == EntityType.ZOMBIE || type == EntityType.SKELETON || type == EntityType.CREEPER
            || type == EntityType.SPIDER || type == EntityType.ENDERMAN || type == EntityType.WITCH
            || type == EntityType.DROWNED || type == EntityType.HUSK || type == EntityType.STRAY
            || type == EntityType.PHANTOM || type == EntityType.SLIME || type == EntityType.CAVE_SPIDER
            || type == EntityType.PILLAGER || type == EntityType.VINDICATOR || type == EntityType.RAVAGER
            || type == EntityType.ZOMBIFIED_PIGLIN || type == EntityType.PIGLIN || type == EntityType.HOGLIN
            || type == EntityType.BLAZE || type == EntityType.GHAST || type == EntityType.MAGMA_CUBE
            || type == EntityType.WITHER_SKELETON || type == EntityType.GUARDIAN || type == EntityType.ELDER_GUARDIAN
            || type == EntityType.COW || type == EntityType.PIG || type == EntityType.SHEEP
            || type == EntityType.CHICKEN || type == EntityType.WOLF || type == EntityType.RABBIT
            || type == EntityType.BAT || type == EntityType.SQUID || type == EntityType.GLOW_SQUID;
    }

    private static class SpawnBurst {
        long windowStart;
        int count;

        SpawnBurst(long windowStart) {
            this.windowStart = windowStart;
            this.count = 0;
        }
    }
}
