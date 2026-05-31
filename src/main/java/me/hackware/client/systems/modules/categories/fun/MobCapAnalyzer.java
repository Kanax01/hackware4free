package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.EntityType;

/**
 * 10.7 — Per-Player Mob Spawns — Spawn Count Side-Channel.
 * <p>
 * With Paper's per-player mob spawns, each player's mob cap is individual. By measuring
 * your personal spawn rate at different locations, you can infer player density:
 * <ul>
 *   <li>High spawn rate → few entities nearby → sparse area → no other players</li>
 *   <li>Low spawn rate → many entities counted against your cap → another player's
 *       mob farm or more players within tick-view distance</li>
 * </ul>
 * Reports spawn rate changes to chat.
 */
public class MobCapAnalyzer extends Module {

    private final NumberSetting<Integer> windowSeconds = addSettings(
        new NumberSetting<>("Window (seconds)", "Time window for spawn rate measurement.", 30)
            .min(5).max(120).step(5));

    private final NumberSetting<Double> changeThreshold = addSettings(
        new NumberSetting<>("Change Threshold", "Minimum rate change ratio to report (e.g. 0.3 = ±30%).", 0.3)
            .min(0.1).max(1.0).step(0.05));

    private final EnumSetting<MobCategory> trackCategory = addSettings(
        new EnumSetting<>("Track Category", "Which mob category to track spawn rates for.", MobCategory.HOSTILE));

    private int spawnCount = 0;
    private int tickCounter = 0;
    private double lastRate = -1;
    private long windowStartTime = 0;

    public MobCapAnalyzer() {
        super("MobCapAnalyzer", "Tracks mob spawn rates to infer nearby player density (Paper).", Category.FUN);
    }

    @Override
    protected void onEnable() {
        spawnCount = 0;
        tickCounter = 0;
        lastRate = -1;
        windowStartTime = System.currentTimeMillis();
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;
        if (!(event.getPacket() instanceof ClientboundAddEntityPacket packet)) return;

        EntityType<?> type = packet.getType();
        if (matchesCategory(type, trackCategory.get())) {
            spawnCount++;
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        tickCounter++;
        // Report every window
        if (tickCounter % (windowSeconds.get() * 20) != 0) return;

        long now = System.currentTimeMillis();
        double elapsedSec = (now - windowStartTime) / 1000.0;
        if (elapsedSec < 1) return;

        double rate = spawnCount / elapsedSec;

        if (lastRate >= 0) {
            double change = lastRate > 0 ? (rate - lastRate) / lastRate : (rate > 0 ? 1.0 : 0.0);

            if (Math.abs(change) >= changeThreshold.get()) {
                String direction = change > 0 ? "&a\u2191 +" : "&c\u2193 ";
                String inference;
                if (change < -changeThreshold.get()) {
                    inference = "&7 — &eplayer density increased &7(more entities sharing your cap)";
                } else {
                    inference = "&7 — &aplayer density decreased &7(fewer entities nearby)";
                }
                info("mobcap-change",
                    "&7Spawn rate: &b" + String.format("%.2f", rate) + "/s "
                    + direction + String.format("%.0f%%", change * 100)
                    + inference);
            } else {
                info("mobcap-stable",
                    "&7Spawn rate: &b" + String.format("%.2f", rate) + "/s &7(stable, ~"
                    + spawnCount + " spawns/" + windowSeconds.get() + "s)");
            }
        } else {
            info("mobcap-baseline",
                "&7Spawn rate baseline: &b" + String.format("%.2f", rate) + "/s &7("
                + spawnCount + " spawns/" + windowSeconds.get() + "s)");
        }

        lastRate = rate;
        spawnCount = 0;
        windowStartTime = now;
    }

    private static boolean matchesCategory(EntityType<?> type, MobCategory category) {
        return switch (category) {
            case HOSTILE -> isHostile(type);
            case PASSIVE -> isPassive(type);
            case ALL -> isHostile(type) || isPassive(type);
        };
    }

    private static boolean isHostile(EntityType<?> type) {
        return type == EntityType.ZOMBIE || type == EntityType.SKELETON || type == EntityType.CREEPER
            || type == EntityType.SPIDER || type == EntityType.ENDERMAN || type == EntityType.WITCH
            || type == EntityType.DROWNED || type == EntityType.HUSK || type == EntityType.STRAY
            || type == EntityType.PHANTOM || type == EntityType.SLIME || type == EntityType.CAVE_SPIDER
            || type == EntityType.ZOMBIFIED_PIGLIN || type == EntityType.PIGLIN || type == EntityType.HOGLIN
            || type == EntityType.BLAZE || type == EntityType.GHAST || type == EntityType.MAGMA_CUBE
            || type == EntityType.WITHER_SKELETON || type == EntityType.GUARDIAN;
    }

    private static boolean isPassive(EntityType<?> type) {
        return type == EntityType.COW || type == EntityType.PIG || type == EntityType.SHEEP
            || type == EntityType.CHICKEN || type == EntityType.WOLF || type == EntityType.RABBIT
            || type == EntityType.BAT || type == EntityType.SQUID || type == EntityType.GLOW_SQUID;
    }

    public enum MobCategory {
        HOSTILE, PASSIVE, ALL
    }
}
