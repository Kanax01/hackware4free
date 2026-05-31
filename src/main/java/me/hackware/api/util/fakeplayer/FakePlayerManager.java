package me.hackware.api.util.fakeplayer;

import me.hackware.api.util.DamageUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Manages client-side fake players used for testing.
 */
public class FakePlayerManager {

    private static final List<FakePlayerEntity> ENTITIES = new ArrayList<>();

    private FakePlayerManager() {}

    public static List<FakePlayerEntity> getFakePlayers() {
        return ENTITIES;
    }

    public static FakePlayerEntity get(String name) {
        for (FakePlayerEntity fp : ENTITIES) {
            if (fp.getName().getString().equals(name)) return fp;
        }
        return null;
    }

    public static void add(String name, float health, boolean copyInv) {
        add(name, health, copyInv, false);
    }

    public static void add(String name, float health, boolean copyInv, boolean weak) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        FakePlayerEntity fakePlayer = new FakePlayerEntity(mc.player, name, health, copyInv);
        fakePlayer.weak = weak;
        fakePlayer.spawn();
        ENTITIES.add(fakePlayer);
    }

    public static void remove(FakePlayerEntity fp) {
        ENTITIES.removeIf(fp1 -> {
            if (fp1.getName().getString().equals(fp.getName().getString())) {
                fp1.despawn();
                return true;
            }
            return false;
        });
    }

    public static void clear() {
        if (ENTITIES.isEmpty()) return;
        ENTITIES.forEach(FakePlayerEntity::despawn);
        ENTITIES.clear();
    }

    public static void forEach(Consumer<FakePlayerEntity> action) {
        for (FakePlayerEntity fakePlayer : ENTITIES) {
            action.accept(fakePlayer);
        }
    }

    public static int count() {
        return ENTITIES.size();
    }

    public static Stream<FakePlayerEntity> stream() {
        return ENTITIES.stream();
    }

    public static boolean contains(FakePlayerEntity fp) {
        return ENTITIES.contains(fp);
    }

    public static void applyExplosionDamage(Vec3 center, float radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || center == null || radius <= 0.0f || ENTITIES.isEmpty()) return;

        DamageSource source = mc.level.damageSources().explosion(null);
        for (FakePlayerEntity fakePlayer : new ArrayList<>(ENTITIES)) {
            if (fakePlayer == null || fakePlayer.isRemoved()) continue;
            float damage = DamageUtil.explosionDamage(fakePlayer, fakePlayer.position(),
                    fakePlayer.getBoundingBox(), center, radius,
                    DamageUtil.BLOCK_CHECK, false);
            if (damage > 0.0f) {
                fakePlayer.simulateDamage(source, damage, true);
            }
        }
    }
}
