package me.hackware.client.systems.modules.categories.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.EventPriority;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.api.util.MobHostility;
import me.hackware.api.util.RenderUtils;
import me.hackware.api.util.RotationUtils;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.MultiSelectSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Automatically attacks nearby entities with a sword.
 * <p>Uses SilentSwap normally and Alt-swaps (container SWAP clicks) while eating.</p>
 */
public class SwordAura extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "sword-aura";

    // ─── Singleton ───────────────────────────────────────────────

    private static SwordAura INSTANCE;
    public static SwordAura get() { return INSTANCE; }

    // ═══════════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════════

    // ─── General ─────────────────────────────────────────────────

    private final NumberSetting<Float> range = addSettings(
            new NumberSetting<>("Range", "Attack reach distance.", 3.0f)
                    .min(1.0f).max(6.0f).step(0.1f));

    private final BooleanSetting swordPull = addSettings(
            new BooleanSetting("Sword Pull", "Sends a 180° rotation packet to pull the target.", true));

    private final BooleanSetting motionInAir = addSettings(
            new BooleanSetting("Motion In Air",
                    "Use motion (camera-visible) rotations while airborne instead of silent. "
                  + "Silent rotations in the air desync flight direction and can pull you toward the target.",
                    false));

    private final BooleanSetting fastSwap = addSettings(
            new BooleanSetting("Fast Swap", "Use the held item's attack speed for delay instead of the sword's.", true));

    private final BooleanSetting pauseOnCrystal = addSettings(
            new BooleanSetting("Pause On Crystal", "Don't attack while holding an end crystal in either hand.", false));

    private final BooleanSetting pauseOnEat = addSettings(
            new BooleanSetting("Pause On Eat", "Don't attack while eating or drinking.", true));

    // ─── Crits ───────────────────────────────────────────────────

    private final SettingGroup critGroup = addSettings(
            new SettingGroup("Crits", "Send critical-hit packets when phased in a block (OldWall)."));

    private final BooleanSetting awaitJumpCrit = critGroup.addSettings(
            new BooleanSetting("Await Jump Crit", "Wait until falling after a jump for a vanilla crit.", true));

    private final BooleanSetting critsPauseOnMove = critGroup.addSettings(
            new BooleanSetting("Pause On Move", "Only send crit packets when standing still.", true));

    private final BooleanSetting critsOnlyOnSword = critGroup.addSettings(
            new BooleanSetting("Only On Sword", "Only send crit packets when already holding the sword.", true));

    // ─── Targets ─────────────────────────────────────────────────

    private final SettingGroup targetGroup = addSettings(new SettingGroup("Targets", "Which entities to attack"));

    private final BooleanSetting targetPlayers = targetGroup.addSettings(
            new BooleanSetting("Players", "Attack other players.", true));

    private final SettingGroup targetMobs = targetGroup.addSettings(
            new SettingGroup("Mobs", "Attack mobs").toggleable().defaultValue(true));

    private final BooleanSetting targetHostile = targetMobs.addSettings(
            new BooleanSetting("Hostile", "Attack hostile mobs.", true));

    private final BooleanSetting targetNeutral = targetMobs.addSettings(
            new BooleanSetting("Neutral", "Attack neutral mobs.", false));

    private final BooleanSetting targetPassive = targetMobs.addSettings(
            new BooleanSetting("Passive", "Attack passive mobs.", false));

    private final BooleanSetting ignoreNamed = targetMobs.addSettings(
            new BooleanSetting("Ignore Named", "Skip mobs that have a custom nametag.", true));

    private final MultiSelectSetting customTargets = targetGroup.addSettings(
            new MultiSelectSetting("Custom", MultiSelectSetting.Mode.ENTITIES));

    // ─── Render ──────────────────────────────────────────────────

    private final SettingGroup renderGroup = addSettings(new SettingGroup("Render", "Attack box visuals"));

    private final NumberSetting<Integer> fillAlpha = renderGroup.addSettings(
            new NumberSetting<>("Fill Opacity", "Transparency of the box fill.", 60)
                    .min(0).max(255));

    private final NumberSetting<Integer> lineAlpha = renderGroup.addSettings(
            new NumberSetting<>("Line Opacity", "Transparency of the box outline.", 255)
                    .min(0).max(255));

    private final NumberSetting<Float> lineWidth = renderGroup.addSettings(
            new NumberSetting<>("Line Width", "Width of the box outline.", 1.5f)
                    .min(0.5f).max(5.0f).step(0.5f));

    private final ColorSetting renderColor = renderGroup.addSettings(
            new ColorSetting("Color", "Box color.", 0xFF0000));

    private final NumberSetting<Float> fadeTime = renderGroup.addSettings(
            new NumberSetting<>("Fade Time", "How long the attack indicator fades (seconds).", 0.8f)
                    .min(0.0f).max(2.0f).step(0.1f));

    // ═══════════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════════

    private long lastAttackTime = 0L;
    private List<Entity> targets = null;
    private Entity lastAttackedEntity = null;
    private long lastAttackRenderTime = 0L;
    private int targetIndex = 0;
    private Entity swingTrackingTarget;
    /** True while we have a MOTION rotation request active for still-tracking. */
    private boolean trackingRotationActive = false;

    // ═══════════════════════════════════════════════════════════════
    //  Constructor / lifecycle
    // ═══════════════════════════════════════════════════════════════

    public SwordAura() {
        super("SwordAura", "Automatically attacks entities with your sword.", Category.COMBAT);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        swingTrackingTarget = null;
        lastAttackedEntity = null;
        cancelTrackingRotation();
    }

    @Override
    public String getInfoString() {
        Entity target = null;
        if (targets != null && !targets.isEmpty()) {
            target = targets.get(targetIndex % targets.size());
        } else if (lastAttackedEntity != null && !lastAttackedEntity.isRemoved()) {
            target = lastAttackedEntity;
        }
        return target == null ? null : target.getName().getString();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Tick logic
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent(priority = EventPriority.LOW)
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null
                || mc.player.isDeadOrDying() || mc.player.isSpectator()) {
            swingTrackingTarget = null;
            cancelTrackingRotation();
            return;
        }

        updateSwingTracking();

        if (shouldPauseForHigherPriorityCombat()) {
            swingTrackingTarget = null;
            cancelTrackingRotation();
            return;
        }

        // Find a sword in the hotbar via SwapManager
        FindItemResult result = SwapManager.get().getSlot(Items.NETHERITE_SWORD);
        if (!result.found()) result = SwapManager.get().getSlot(Items.DIAMOND_SWORD);
        if (!result.found()) { cancelTrackingRotation(); return; }

        if (pauseOnCrystal.get()
                && (mc.player.getMainHandItem().is(Items.END_CRYSTAL)
                    || mc.player.getOffhandItem().is(Items.END_CRYSTAL))) {
            cancelTrackingRotation();
            return;
        }

        if (pauseOnEat.get() && mc.player.isUsingItem()) {
            ItemUseAnimation anim = mc.player.getUseItem().getUseAnimation();
            if (anim == ItemUseAnimation.EAT || anim == ItemUseAnimation.DRINK) {
                cancelTrackingRotation();
                return;
            }
        }

        int delayCheckSlot = fastSwap.get()
                ? mc.player.getInventory().getSelectedSlot()
                : result.slot();

        // Find targets
        this.targets = getEntityTargets();
        if (this.targets.isEmpty()) { cancelTrackingRotation(); return; }

        Entity target = this.targets.get(this.targetIndex % this.targets.size());

        if (!delayCheck(delayCheckSlot)) {
            // Not ready to attack yet — if standing still, keep tracking
            // the target with MOTION rotations so the player visually
            // looks at the mob.
            updateStillTracking(target);
            return;
        }

        boolean moving = isMoving();
        boolean isFalling = !mc.player.onGround()
                && mc.player.getDeltaMovement().y < -0.1
                && !mc.player.onClimbable()
                && !mc.player.isPassenger()
                && !mc.player.isFallFlying()
                && !mc.player.isSwimming();
        boolean isStanding = isStandingStill();

        if (moving && isFalling) {
            cancelTrackingRotation();
            return;
        }

        if (!moving && awaitJumpCrit.get() && !mc.player.onGround() && !isFalling && !mc.player.isFallFlying()) {
            cancelTrackingRotation();
            return;
        }

        boolean sendCritPackets = !moving && isStanding && critGroup.get();

        // ─── Rotation ────────────────────────────────────────────
        Vec3 point = getClosestPointOnBox(predictBox(target), mc.player.getEyePosition());

        // Combat aim rotations are dispatched in attack() via requestAimRotation():
        //   on ground  → SILENT (yaw-only look packet)
        //   in the air → MOTION (rotation rides the next move packet)

        // ─── Swap & attack ───────────────────────────────────────
        boolean isHolding = result.isMainHand();
        boolean isEating = mc.player.isUsingItem();

        if (isEating) {
            // Alt swap when eating (container SWAP clicks).
            boolean swapped = false;
            int syncId = mc.player.inventoryMenu.containerId;
            int selectedSlot = mc.player.getInventory().getSelectedSlot();
            int containerSlot = 36 + result.slot();
            try {
                if (!isHolding) {
                    mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, selectedSlot, ClickType.SWAP, mc.player);
                    swapped = true;
                }
                attack(target, !isHolding, sendCritPackets, point);
            } finally {
                if (swapped) {
                    mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, selectedSlot, ClickType.SWAP, mc.player);
                }
            }
        } else {
            // SilentSwap normally
            if (isHolding) {
                attack(target, false, sendCritPackets, point);
            } else {
                boolean swapBegan = false;
                try {
                    if (SwapManager.get().beginSwap(result, true)) {
                        swapBegan = true;
                        attack(target, true, sendCritPackets, point);
                    }
                } finally {
                    if (swapBegan) SwapManager.get().endSwap(true);
                }
            }
        }

        // After the attack, if still standing, keep tracking the target
        // with MOTION rotations; otherwise cancel.
        updateStillTracking(target);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Attack methods
    // ═══════════════════════════════════════════════════════════════

    private void attack(Entity target, boolean didSwap, boolean sendCritPackets, Vec3 aimPoint) {
        if (mc.player == null) return;

        Vec3 targetPoint = aimPoint != null
                ? aimPoint
                : getClosestPointOnBox(predictBox(target), mc.player.getEyePosition());
        float aimYaw = RotationUtils.getYRotToVec(mc.player.getEyePosition(), targetPoint);
        float aimPitch = RotationUtils.getXRotToVec(mc.player.getEyePosition(), targetPoint);

        attack(target, didSwap, sendCritPackets, aimYaw, aimPitch);
    }

    private void attack(Entity target, boolean didSwap, boolean sendCritPackets, float targetYaw, float targetPitch) {
        if (mc.player == null || mc.getConnection() == null) return;

        var net = mc.getConnection();

        boolean pulling = swordPull.get();
        boolean wasSprinting = mc.player.isSprinting() && !mc.player.isFallFlying();

        // SprintE: vanilla melee briefly drops sprint before applying the hit.
        // We bypass mc.gameMode.attack(), so reproduce that packet order:
        // STOP -> aim/crit/attack -> START. Keep local sprint state untouched so
        // vanilla's later sprint sync does not emit duplicate sprint packets.
        if (wasSprinting) {
            net.send(new ServerboundPlayerCommandPacket(
                    mc.player, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
        }

        try {
            // ── 1) Aim rotation — server must have correct aim for hit validation ──
            // Policy: SILENT on ground (Grim accepts silent yaw-only aim), MOTION
            // in air (air movement packets already carry yaw, so a motion rotation
            // looks natural and silent yaw in air is conspicuous).
            requestAimRotation(targetYaw, targetPitch);

            // ── 2) Crit packets (OldWall Y-offset trick) — position only ──
            // AimDuplicateLook flags repeated identical look packets. The single
            // silent rotation above owns the yaw/pitch; crit packets only nudge Y.
            if (sendCritPackets) {
                sendCrits(didSwap);
            }

            // ── 3) Attack ──
            if (target instanceof FakePlayerEntity) {
                mc.player.attack(target);
                mc.player.resetAttackStrengthTicker();
            } else {
                net.send(ServerboundInteractPacket.createAttackPacket(target, mc.player.isShiftKeyDown()));
            }

            // ── 4) Pull rotation AFTER attack (knockback direction exploit) ──
            if (pulling) {
                float spoofYaw = (targetYaw + 180f) % 360f;
                requestAimRotation(spoofYaw, targetPitch);
            }
        } finally {
            if (wasSprinting && mc.player != null && !mc.player.isFallFlying()) {
                net.send(new ServerboundPlayerCommandPacket(
                        mc.player, ServerboundPlayerCommandPacket.Action.START_SPRINTING));
            }
        }

        mc.player.swing(InteractionHand.MAIN_HAND);
        beginSwingTracking(target);

        this.lastAttackedEntity = target;
        this.lastAttackTime = System.currentTimeMillis();
        this.lastAttackRenderTime = System.currentTimeMillis();
        ++this.targetIndex;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Rotation helpers
    // ═══════════════════════════════════════════════════════════════

    // Rotation helpers removed — SwordAura always uses SILENT rotations via
    // sendActionRotation() to avoid corrupting Grim's movement validation.

    // ═══════════════════════════════════════════════════════════════
    //  Delay check (attack cooldown)
    // ═══════════════════════════════════════════════════════════════

    private boolean delayCheck(int slot) {
        if (mc.player == null) return false;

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

        // TPS sync always on
        if (mc.level != null) {
            float tps = mc.level.tickRateManager().tickrate() * 0.95f;
            if (tps < 19.5f) {
                cooldownTicks /= tps / 20.0;
            }
        }

        long now = System.currentTimeMillis();
        return (double) (now - lastAttackTime) / 50.0 > cooldownTicks;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Crit packets (OldWall)
    // ═══════════════════════════════════════════════════════════════

    private void sendCrits(boolean didSwap) {
        if (mc.player == null || mc.getConnection() == null) return;
        if (isMoving()) return;
        if (critsOnlyOnSword.get() && didSwap) return;
        if (!isPlayerPhased()) return;

        var net = mc.getConnection();
        Vec3 pos = mc.player.position();

        net.send(new ServerboundMovePlayerPacket.Pos(pos.x, pos.y, pos.z, true, false));
        net.send(new ServerboundMovePlayerPacket.Pos(pos.x, pos.y + 0.0625, pos.z, false, false));
        net.send(new ServerboundMovePlayerPacket.Pos(pos.x, pos.y + 0.045, pos.z, false, false));
    }

    private boolean shouldPauseForHigherPriorityCombat() {
        // Only pause when SilentMine actively needs the hotbar for a tool swap.
        // AutoCrystal / AnchorAura no longer suppress SwordAura — they run in
        // parallel and share the attack cooldown naturally.
        SilentMine silentMine = SilentMine.get();
        if (silentMine != null && silentMine.isEnabled() && silentMine.needsToolSwap()) return true;

        return false;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Swing tracking (hold rotation during swing animation)
    // ═══════════════════════════════════════════════════════════════

    private void beginSwingTracking(Entity target) {
        if (mc.player == null) return;
        swingTrackingTarget = target;
    }

    private void updateSwingTracking() {
        if (mc.player == null) { swingTrackingTarget = null; return; }
        if (swingTrackingTarget == null) return;
        if (!mc.player.swinging || swingTrackingTarget.isRemoved()) {
            swingTrackingTarget = null;
            return;
        }
    }

    /**
     * Submit the attack aim rotation through the policy that matches the
     * Combat aim rotations: SILENT in all states.
     *
     * <p>Motion rotations in the air make WASD feel inverted for players who
     * aren't sprinting (Move Fix routes input through the spoofed yaw while
     * the camera stays at the real yaw, so walk-forward becomes walk-toward-
     * target). Silent everywhere keeps movement input frame-locked to the
     * camera and only the one outgoing action packet carries the spoofed
     * angle, which is all the server needs for hit validation.
     */
    private void requestAimRotation(float yaw, float pitch) {
        if (mc.player == null) return;
        boolean airborne = mc.player.isFallFlying()
                || mc.player.getAbilities().flying
                || !mc.player.onGround();
        if (motionInAir.get() && airborne) {
            RotationManager.get().requestMotionRotation(ROTATION_ID + "_action", 1000, yaw, pitch);
        } else {
            RotationManager.get().requestSilentRotation(ROTATION_ID + "_action", 1000, yaw, pitch);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Still-tracking (MOTION rotations while standing still)
    // ═══════════════════════════════════════════════════════════════

    /**
     * Previously held a sustained MOTION rotation while airborne and swinging
     * so the visible camera followed the target between hits. That broke WASD
     * for non-sprinting players (Move Fix + motion = inverted-input feel).
     *
     * <p>Now a no-op: each attack already silent-rotates just-in-time for hit
     * validation, and the camera stays under player control everywhere.</p>
     */
    private void updateStillTracking(Entity target) {
        cancelTrackingRotation();
    }

    private void cancelTrackingRotation() {
        if (trackingRotationActive) {
            RotationManager.get().release(ROTATION_ID);
            trackingRotationActive = false;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Render (Box ESP-style with fade)
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (!renderGroup.get()) return;
        if (lastAttackedEntity == null || lastAttackedEntity.isRemoved()) return;

        float fadeSec = fadeTime.get();
        if (fadeSec <= 0) return;

        long elapsed = System.currentTimeMillis() - lastAttackRenderTime;
        float fadeMs = fadeSec * 1000f;
        if (elapsed > fadeMs) {
            lastAttackedEntity = null;
            return;
        }

        float alpha = 1.0f - (elapsed / fadeMs);
        Entity entity = lastAttackedEntity;
        float pt = event.getPartialTick();

        double interpX = entity.xOld + (entity.getX() - entity.xOld) * pt;
        double interpY = entity.yOld + (entity.getY() - entity.yOld) * pt;
        double interpZ = entity.zOld + (entity.getZ() - entity.zOld) * pt;

        AABB box = entity.getBoundingBox().move(
                interpX - entity.getX(),
                interpY - entity.getY(),
                interpZ - entity.getZ()
        );

        int color = renderColor.toARGB();

        int fa = (int) (fillAlpha.get() * alpha);
        if (fa > 0) {
            RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(color, fa));
        }

        int la = (int) (lineAlpha.get() * alpha);
        if (la > 0) {
            RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(color, la), lineWidth.get());
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Entity targeting
    // ═══════════════════════════════════════════════════════════════

    private List<Entity> getEntityTargets() {
        List<Entity> result = new ArrayList<>();
        if (mc.player == null || mc.level == null) return result;

        double r = range.get();
        Vec3 eyePos = mc.player.getEyePosition();

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity == mc.player) continue;
            if (!entity.isAlive()) continue;
            if (entity.isSpectator()) continue;
            if (!(entity instanceof LivingEntity)) continue;

            double dist = eyePos.distanceTo(getClosestPointOnBox(entity.getBoundingBox(), eyePos));
            if (dist > r) continue;

            // Custom targets always match
            String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            if (customTargets.isSelected(entityId)) {
                result.add(entity);
                continue;
            }

            if (entity instanceof Player player) {
                if (!targetPlayers.get()) continue;
                if (!RelationsConfig.get().shouldAttack(player)) continue;
            } else {
                if (!targetMobs.get()) continue;
                MobHostility.HostilityState hostility = MobHostility.getHostility(entity);
                boolean allowed = switch (hostility) {
                    case AGGRESSIVE -> targetHostile.get();
                    case NEUTRAL    -> targetNeutral.get();
                    case PASSIVE    -> targetPassive.get();
                };
                if (!allowed) continue;
                if (ignoreNamed.get() && entity.hasCustomName()) continue;
            }

            result.add(entity);
        }

        // Sort by distance (closest first)
        result.sort(Comparator.comparingDouble(e ->
                eyePos.distanceToSqr(getClosestPointOnBox(e.getBoundingBox(), eyePos))));

        return result;
    }



    // ═══════════════════════════════════════════════════════════════
    //  Geometry helpers
    // ═══════════════════════════════════════════════════════════════

    private Vec3 getClosestPointOnBox(AABB box, Vec3 point) {
        double x = Math.max(box.minX, Math.min(point.x, box.maxX));
        double y = Math.max(box.minY, Math.min(point.y, box.maxY));
        double z = Math.max(box.minZ, Math.min(point.z, box.maxZ));
        return new Vec3(x, y, z);
    }

    private AABB predictBox(Entity target) {
        Vec3 vel = target.getDeltaMovement();
        Vec3 delta = vel.scale(2.0);
        return target.getBoundingBox().move(delta);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Movement helpers
    // ═══════════════════════════════════════════════════════════════

    private boolean isMoving() {
        if (mc.player == null) return false;
        return mc.player.input != null
                && (Math.abs(mc.player.input.getMoveVector().x) > 1e-5f
                    || Math.abs(mc.player.input.getMoveVector().y) > 1e-5f);
    }

    private boolean isStandingStill() {
        if (mc.player == null) return false;
        return mc.player.onGround() && !isMoving()
                && !mc.player.onClimbable() && !mc.player.isPassenger();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Phase detection (for OldWall crits)
    // ═══════════════════════════════════════════════════════════════

    private boolean isPlayerPhased() {
        if (mc.player == null || mc.level == null) return false;

        AABB bb = mc.player.getBoundingBox().deflate(0.05, 0.0, 0.05);

        double sMinX = bb.minX + 0.05, sMaxX = bb.maxX - 0.05;
        if (sMinX > sMaxX) { double mid = (bb.minX + bb.maxX) * 0.5; sMinX = mid; sMaxX = mid; }

        double sMinZ = bb.minZ + 0.05, sMaxZ = bb.maxZ - 0.05;
        if (sMinZ > sMaxZ) { double mid = (bb.minZ + bb.maxZ) * 0.5; sMinZ = mid; sMaxZ = mid; }

        double sampleY = Math.min(bb.minY + 0.2, bb.maxY - 0.05);
        BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();

        for (int xi = 0; xi < 3; xi++) {
            double xS = Mth.lerp(xi / 2.0, sMinX, sMaxX);
            for (int zi = 0; zi < 3; zi++) {
                double zS = Mth.lerp(zi / 2.0, sMinZ, sMaxZ);
                mutable.set(Mth.floor(xS), Mth.floor(sampleY), Mth.floor(zS));

                BlockState state = mc.level.getBlockState(mutable);
                if (state.isAir() || !state.getFluidState().isEmpty()) continue;

                VoxelShape shape = state.getCollisionShape(mc.level, mutable);
                if (shape.isEmpty()) continue;

                double lx = xS - mutable.getX(), ly = sampleY - mutable.getY(), lz = zS - mutable.getZ();
                double eps = 1e-3;

                if (lx <= shape.min(Direction.Axis.X) + eps || lx >= shape.max(Direction.Axis.X) - eps) continue;
                if (ly <= shape.min(Direction.Axis.Y) + eps || ly >= shape.max(Direction.Axis.Y) - eps) continue;
                if (lz <= shape.min(Direction.Axis.Z) + eps || lz >= shape.max(Direction.Axis.Z) - eps) continue;

                return true;
            }
        }
        return false;
    }
}
