package me.hackware.client.systems.modules.categories.fun;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;

/**
 * 10.1 — Entity.SHARED_RANDOM — Global Shared RNG (Paper).
 * <p>
 * Paper replaces per-entity RandomSource.create() with a single global SHARED_RANDOM.
 * Every entity shares the same 48-bit LCG. By observing item drop positions and velocities
 * (which encode consecutive nextFloat/nextDouble outputs), the full LCG state can be
 * recovered via lattice reduction.
 * <p>
 * This module collects item entity spawn data (position scatter) and reports
 * the captured float sequences to chat. With 3+ consecutive floats, the 48-bit seed
 * can be cracked externally.
 */
public class SharedRNGCracker extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final NumberSetting<Integer> maxSamples = addSettings(
        new NumberSetting<>("Max Samples", "Maximum item drop samples to collect before reporting.", 10)
            .min(3).max(50).step(1));

    private final ArrayDeque<ItemDropSample> samples = new ArrayDeque<>();
    // Track recently spawned item entities to read velocity next tick
    private final ArrayDeque<PendingEntity> pendingEntities = new ArrayDeque<>();

    public SharedRNGCracker() {
        super("SharedRNGCracker", "Collects item drop RNG outputs for Paper SHARED_RANDOM cracking.", Category.FUN);
    }

    @Override
    protected void onEnable() {
        samples.clear();
        pendingEntities.clear();
    }

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;

        // Item entity spawn — gives us position (3 doubles from nextDouble())
        if (event.getPacket() instanceof ClientboundAddEntityPacket packet) {
            if (packet.getType() != EntityType.ITEM) return;

            pendingEntities.addLast(new PendingEntity(
                packet.getId(), packet.getX(), packet.getY(), packet.getZ(), System.currentTimeMillis()));

            // Cap pending queue
            if (pendingEntities.size() > 50) pendingEntities.pollFirst();
        }
    }

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.level == null) return;

        // Read velocity from entities that have been spawned and had their velocity applied
        while (!pendingEntities.isEmpty()) {
            PendingEntity pending = pendingEntities.peekFirst();
            // Wait at least 1 tick for the entity to be created client-side
            if (System.currentTimeMillis() - pending.timestamp < 100) break;
            pendingEntities.pollFirst();

            Entity entity = mc.level.getEntity(pending.entityId);
            double vx = 0, vy = 0, vz = 0;
            if (entity instanceof ItemEntity) {
                Vec3 vel = entity.getDeltaMovement();
                vx = vel.x;
                vy = vel.y;
                vz = vel.z;
            }

            ItemDropSample sample = new ItemDropSample(pending.x, pending.y, pending.z, vx, vy, vz, pending.timestamp);
            samples.addLast(sample);

            if (samples.size() > maxSamples.get()) {
                samples.pollFirst();
            }

            // Report each sample
            info("rng-sample-" + samples.size(),
                "&7Item drop #&b" + samples.size()
                + "&7: pos(&f" + fmt(pending.x) + "&7, &f" + fmt(pending.y) + "&7, &f" + fmt(pending.z)
                + "&7) vel(&f" + fmt(vx) + "&7, &f" + fmt(vy) + "&7, &f" + fmt(vz) + "&7)");

            // When we have enough samples, extract the float sequences
            if (samples.size() >= 3 && samples.size() % 3 == 0) {
                reportFloatSequence();
            }
        }
    }

    private void reportFloatSequence() {
        StringBuilder sb = new StringBuilder();
        sb.append("&7RNG float sequence (&b").append(samples.size()).append(" samples&7):");

        int i = 0;
        for (ItemDropSample s : samples) {
            if (i >= 6) break;
            double fracX = s.x - Math.floor(s.x);
            double fracZ = s.z - Math.floor(s.z);
            sb.append("\n  &8[").append(i).append("] &ffracX=").append(fmt(fracX))
              .append(" &ffracZ=").append(fmt(fracZ))
              .append(" &fvy=").append(fmt(s.vy));
            i++;
        }

        sb.append("\n&7Feed these into an LLL lattice solver to recover the 48-bit LCG seed.");
        info("rng-sequence", sb.toString());
    }

    private static String fmt(double d) {
        return String.format("%.6f", d);
    }

    private static class PendingEntity {
        final int entityId;
        final double x, y, z;
        final long timestamp;

        PendingEntity(int entityId, double x, double y, double z, long timestamp) {
            this.entityId = entityId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.timestamp = timestamp;
        }
    }

    private static class ItemDropSample {
        final double x, z;
        final double vy;

        ItemDropSample(double x, double y, double z, double vx, double vy, double vz, long timestamp) {
            this.x = x;
            this.z = z;
            this.vy = vy;
        }
    }
}
