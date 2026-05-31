package me.hackware.api.util;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.monster.EnderMan;

/**
 * Runtime hostility classification for any entity.
 * <p>
 * Static type info (passive / neutral / hostile) is combined with live
 * client-synced state so that, for example, an enderman flips from
 * {@link HostilityState#NEUTRAL} → {@link HostilityState#AGGRESSIVE}
 * the moment it starts staring or is attacked, and zombified piglins
 * all flip when any one of them is provoked.
 */
public final class MobHostility {

    public enum HostilityState {
        PASSIVE,
        NEUTRAL,
        AGGRESSIVE
    }

    private MobHostility() {}

    /**
     * Determine the <em>current</em> hostility of {@code entity}.
     * <p>
     * Uses client-synced flags wherever possible:
     * <ul>
     *   <li>{@link Mob#isAggressive()} — entity-data flag set when a mob
     *       has an active attack target (synced to client).</li>
     *   <li>{@link EnderMan#isCreepy()} — synced stare / anger flag.</li>
     *   <li>{@link NeutralMob#isAngry()} — works for mobs that sync anger
     *       through their own entity data (wolf, bee, etc.).</li>
     * </ul>
     */
    public static HostilityState getHostility(Entity entity) {
        if (!(entity instanceof LivingEntity)) return HostilityState.PASSIVE;

        MobCategory category = entity.getType().getCategory();

        // ── Neutral mobs (NeutralMob interface) ──────────────────────
        if (entity instanceof NeutralMob neutralMob) {
            if (isNeutralCurrentlyAngry(entity, neutralMob)) {
                return HostilityState.AGGRESSIVE;
            }
            return HostilityState.NEUTRAL;
        }

        // ── Pure hostile mobs (zombie, skeleton, creeper …) ──────────
        if (category == MobCategory.MONSTER) {
            return HostilityState.AGGRESSIVE;
        }

        // ── Normally-passive mob that is somehow aggressive ──────────
        if (entity instanceof Mob mob && mob.isAggressive()) {
            return HostilityState.AGGRESSIVE;
        }

        return HostilityState.PASSIVE;
    }

    /**
     * Static hostility from entity type alone (no runtime state).
     * Used when only an {@link net.minecraft.world.entity.EntityType} is
     * available (e.g. wireframe/chams colour by type).
     */
    public static HostilityState getStaticHostility(MobCategory category, boolean isNeutralMob) {
        if (category == MobCategory.MONSTER) {
            return isNeutralMob ? HostilityState.NEUTRAL : HostilityState.AGGRESSIVE;
        }
        if (isNeutralMob) return HostilityState.NEUTRAL;
        return HostilityState.PASSIVE;
    }

    // ─── internals ─────────────────────────────────────────────────

    private static boolean isNeutralCurrentlyAngry(Entity entity, NeutralMob neutralMob) {
        // 1. Mob.isAggressive() — synced entity-data flag, most reliable
        if (entity instanceof Mob mob && mob.isAggressive()) return true;

        // 2. Enderman-specific: DATA_CREEPY is synced to client
        if (entity instanceof EnderMan enderman && enderman.isCreepy()) return true;

        // 3. Generic NeutralMob.isAngry() — works for mobs that sync
        //    anger through entity data (wolf, bee, etc.)
        if (neutralMob.isAngry()) return true;

        return false;
    }
}
