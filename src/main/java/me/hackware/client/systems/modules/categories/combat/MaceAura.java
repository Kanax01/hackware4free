package me.hackware.client.systems.modules.categories.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RotationUtils;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Automatically attacks targets with a mace using vanilla delays.
 */
public class MaceAura extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "mace-aura";

    // ─── Settings ────────────────────────────────────────────────

    private final NumberSetting<Float> range = addSettings(
        new NumberSetting<>("Range", "Attack reach distance.", 3.0f)
            .min(1.0f).max(6.0f).step(0.1f));

    private final BooleanSetting rotate = addSettings(
        new BooleanSetting("Rotate", "Rotate to face the target before attacking.", true));

    private final BooleanSetting fastSwap = addSettings(
        new BooleanSetting("Fast Swap", "Use held item's attack speed for delay instead of the mace's.", true));

    private final NumberSetting<Integer> hitCooldownMs = addSettings(
        new NumberSetting<>("Hit Cooldown", "Minimum time between attack packets (ms).", 150)
            .min(0).max(1000).step(10));

    private final SettingGroup chestSwapGroup = addSettings(
        new SettingGroup("Chest Swap", "Swap elytra to chestplate when a target is nearby.").toggleable());

    private final NumberSetting<Float> swapRange = chestSwapGroup.addSettings(
        new NumberSetting<>("Swap Range", "Range to trigger chestplate swap.", 6.0f)
            .min(1.0f).max(12.0f).step(0.5f));

    // ─── Targets ─────────────────────────────────────────────────

    private final SettingGroup targetGroup = addSettings(new SettingGroup("Targets", "Which entities to attack."));

    private final BooleanSetting targetPlayers = targetGroup.addSettings(
        new BooleanSetting("Players", "Attack other players.", true));

    private final BooleanSetting targetMobs = targetGroup.addSettings(
        new BooleanSetting("Mobs", "Attack hostile and neutral mobs.", false));

    private final BooleanSetting targetAnimals = targetGroup.addSettings(
        new BooleanSetting("Animals", "Attack passive animals.", false));

    // ─── Constants ───────────────────────────────────────────────

    private static final double PREDICTION_MS = 120.0;
    private static final double ELYTRA_PREDICTION_SCALE = 1.4;
    private static final double FLYING_RANGE_BONUS = 0.3;
    private static final double AIM_Y_OFFSET = -0.2;

    // ─── State ───────────────────────────────────────────────────

    private long lastAttackTimeMs = 0L;

    // ─── Constructor ─────────────────────────────────────────────

    public MaceAura() {
        super("MaceAura", "Automatically attacks targets with a mace using vanilla delays.", Category.COMBAT);
    }

    @Override
    protected void onDisable() {
        RotationManager.get().release(ROTATION_ID);
    }

    // ─── Tick logic ──────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.player.isDeadOrDying() || mc.player.isSpectator()) return;

        // Get mace or netherite axe slot for silent swap
        FindItemResult mace = SwapManager.get().getSlot(Items.MACE);
        FindItemResult netheriteAxe = SwapManager.get().getSlot(Items.NETHERITE_AXE);
        FindItemResult mainWeapon = mace.found() ? mace : netheriteAxe;
        if (!mainWeapon.found()) { RotationManager.get().release(ROTATION_ID); return; }
        if (SwapManager.get().isSlotLocked(mainWeapon.slot())) { RotationManager.get().release(ROTATION_ID); return; }

        // Find targets
        List<Entity> targets = getEntityTargets();
        if (targets.isEmpty()) { RotationManager.get().release(ROTATION_ID); return; }

        Entity best = null;
        double bestDist = Double.MAX_VALUE;
        Vec3 eyes = mc.player.getEyePosition();
        for (Entity e : targets) {
            double acqRange = range.get();
            if (isEntityFlying(e)) acqRange += FLYING_RANGE_BONUS;
            double d = getClosestPointOnBox(e.getBoundingBox(), eyes).distanceTo(eyes);
            if (d <= acqRange && d < bestDist) {
                best = e;
                bestDist = d;
            }
        }
        if (best == null) { RotationManager.get().release(ROTATION_ID); return; }

        // ChestSwap: if elytra equipped and target within swap range, swap to chestplate
        if (chestSwapGroup.get() && mc.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            double swapDist = getClosestPointOnBox(best.getBoundingBox(), eyes).distanceTo(eyes);
            if (swapDist <= swapRange.get()) {
                InventoryUtil.silentSwapEquipChestplate();
            }
        }

        // Rotation
        if (rotate.get()) {
            Vec3 point = predictedAimPoint(best, eyes);
            float aimYaw = RotationUtils.getYRotToVec(eyes, point);
            float aimPitch = RotationUtils.getXRotToVec(eyes, point);

            RotationManager.get().requestSilentRotation(ROTATION_ID + "_action", 1000, aimYaw, aimPitch);
        }

        // Delay check
        int delayCheckSlot = fastSwap.get()
            ? mc.player.getInventory().getSelectedSlot()
            : mainWeapon.slot();
        if (!delayReady(delayCheckSlot)) return;

        // Swap & attack
        boolean isHolding = mainWeapon.isMainHand();
        if (isHolding) {
            attack(best);
        } else {
            boolean swapBegan = false;
            try {
                if (SwapManager.get().beginSwap(mainWeapon, true)) {
                    swapBegan = true;
                    attack(best);
                }
            } finally {
                if (swapBegan) SwapManager.get().endSwap(true);
            }
        }

        RotationManager.get().release(ROTATION_ID);
    }

    // ─── Attack ──────────────────────────────────────────────────

    private void attack(Entity target) {
        if (mc.player == null || mc.getConnection() == null) return;

        if (target instanceof FakePlayerEntity) {
            mc.player.attack(target);
            mc.player.resetAttackStrengthTicker();
        } else {
            mc.getConnection().send(ServerboundInteractPacket.createAttackPacket(target, mc.player.isShiftKeyDown()));
        }

        // Re-sync sprint after attack (server resets it on knockback)
        if (mc.player.isSprinting()) {
            mc.getConnection().send(new ServerboundPlayerCommandPacket(
                mc.player, ServerboundPlayerCommandPacket.Action.START_SPRINTING));
        }

        mc.player.swing(InteractionHand.MAIN_HAND);
        lastAttackTimeMs = System.currentTimeMillis();
    }

    // ─── Delay check ─────────────────────────────────────────────

    private boolean delayReady(int slot) {
        if (mc.player == null) return false;
        if (!packetCooldownReady()) return false;

        ItemStack stack = mc.player.getInventory().getItem(slot);
        double attackSpeedBase = mc.player.getAttributeBaseValue(Attributes.ATTACK_SPEED);
        double[] bonus = {0};

        stack.forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            if (attribute.equals(Attributes.ATTACK_SPEED)
                && modifier.operation() == AttributeModifier.Operation.ADD_VALUE) {
                bonus[0] += modifier.amount();
            }
        });

        double attackSpeed = attackSpeedBase + bonus[0];
        double cooldownTicks = 1.0 / attackSpeed * 20.0;

        // TPS sync
        if (mc.level != null) {
            float tps = mc.level.tickRateManager().tickrate() * 0.95f;
            if (tps < 19.5f) {
                cooldownTicks /= tps / 20.0;
            }
        }

        long now = System.currentTimeMillis();
        return (double) (now - lastAttackTimeMs) / 50.0 > cooldownTicks;
    }

    private boolean packetCooldownReady() {
        if (hitCooldownMs.get() <= 0) return true;
        long now = System.currentTimeMillis();
        return now - lastAttackTimeMs >= hitCooldownMs.get();
    }

    // ─── Entity targeting ────────────────────────────────────────

    private List<Entity> getEntityTargets() {
        List<Entity> result = new ArrayList<>();
        if (mc.player == null || mc.level == null) return result;

        double r = range.get() + FLYING_RANGE_BONUS; // max acquisition range
        Vec3 eyePos = mc.player.getEyePosition();

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity == mc.player) continue;
            if (!entity.isAlive()) continue;
            if (entity.isSpectator()) continue;
            if (!(entity instanceof LivingEntity living)) continue;

            double dist = eyePos.distanceTo(getClosestPointOnBox(entity.getBoundingBox(), eyePos));
            if (dist > r) continue;

            if (entity instanceof Player player) {
                if (!targetPlayers.get()) continue;
                if (!RelationsConfig.get().shouldAttack(player)) continue;
            } else if (isHostile(living)) {
                if (!targetMobs.get()) continue;
            } else {
                if (!targetAnimals.get()) continue;
            }

            result.add(entity);
        }

        result.sort(Comparator.comparingDouble(e ->
            eyePos.distanceToSqr(getClosestPointOnBox(e.getBoundingBox(), eyePos))));

        return result;
    }

    private static boolean isHostile(LivingEntity entity) {
        return entity instanceof net.minecraft.world.entity.monster.Monster;
    }

    // ─── Geometry / prediction helpers ───────────────────────────

    private static Vec3 getClosestPointOnBox(AABB box, Vec3 point) {
        double x = Math.max(box.minX, Math.min(point.x, box.maxX));
        double y = Math.max(box.minY, Math.min(point.y, box.maxY));
        double z = Math.max(box.minZ, Math.min(point.z, box.maxZ));
        return new Vec3(x, y, z);
    }

    private boolean isEntityFlying(Entity e) {
        return e.getDeltaMovement().y < -0.1 || e.getDeltaMovement().y > 0.1 || e.fallDistance > 1.5;
    }

    private Vec3 predictedAimPoint(Entity target, Vec3 eyes) {
        Vec3 base = getClosestPointOnBox(target.getBoundingBox(), eyes);
        Vec3 vel = target.getDeltaMovement();
        if (isEntityFlying(target)) vel = vel.scale(ELYTRA_PREDICTION_SCALE);
        Vec3 lead = vel.scale(PREDICTION_MS / 1000.0);
        return base.add(lead.x, lead.y + AIM_Y_OFFSET, lead.z);
    }
}
