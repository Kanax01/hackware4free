package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.DamageUtil;
import me.hackware.api.util.EntityInteractUtil;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RenderUtils;
import me.hackware.api.util.RotationUtils;
import me.hackware.client.mixin.MultiPlayerGameModeAccessor;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.dev.Debuggable.DebugEntry;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.combat.autocrystal.Counter;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2fStack;
import org.joml.Vector3f;



/**
 * Automatically places and detonates Respawn Anchors to harm entities.
 * Ported from Meteor Client's AnchorAura, adapted to Hackware APIs and Mojang mappings.
 */
public class AnchorAura extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static final String ROTATION_ID = "anchor-aura";
    private static final int PENDING_ANCHOR_GRACE_TICKS = 8;

    private static AnchorAura INSTANCE;
    public static AnchorAura get() { return INSTANCE; }

    public enum RenderMode { FADE, NONE }

    // ═══════════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════════

    // ─── General ─────────────────────────────────────────────────

    private final NumberSetting<Double> range = addSettings(
            new NumberSetting<>("Range", "Radius for placing and detonating anchors.", 5.0)
                    .min(0.0).max(6.0).step(0.5));

    private final NumberSetting<Integer> actionDelay = addSettings(
            new NumberSetting<>("Delay", "Tick delay between detonation attempts. 0 pipelines place\u2192charge in one tick, allowing ~10 detonations per second.", 0)
                    .min(0).max(20));

    private final BooleanSetting rotate = addSettings(
            new BooleanSetting("Rotate", "Rotate server-side when interacting.", false));

    private final BooleanSetting strictDirection = addSettings(
            new BooleanSetting("StrictDirection", "Use strict direction checks for Grim bypass.", true));

    private final BooleanSetting airPlace = addSettings(
            new BooleanSetting("AirPlace", "Allow supportless placement for respawn anchors only.", true));

    private final BooleanSetting swapBack = addSettings(
            new BooleanSetting("SwapBack", "Swap back to original item after interaction.", true));

    private final BooleanSetting swing = addSettings(
            new BooleanSetting("Swing", "Swing hand on placement and detonation.", true));

    // ─── Damage ──────────────────────────────────────────────────

    private final SettingGroup damageGroup = addSettings(
            new SettingGroup("Damage", "Damage calculation settings."));

    private final NumberSetting<Double> minDamage = damageGroup.addSettings(
            new NumberSetting<>("MinDamage", "Minimum damage to the target required.", 6.0)
                    .min(0.0).max(20.0).step(0.5));

    private final NumberSetting<Double> maxSelfDamage = damageGroup.addSettings(
            new NumberSetting<>("MaxSelfDamage", "Maximum self-damage allowed.", 8.0)
                    .min(0.0).max(20.0).step(0.5));

    // ─── Render ──────────────────────────────────────────────────

    private final SettingGroup renderGroup = addSettings(
            new SettingGroup("Render", "Rendering options."));

    private final EnumSetting<RenderMode> renderMode = renderGroup.addSettings(
            new EnumSetting<>("Mode", "Render animation mode.", RenderMode.FADE));

    private final NumberSetting<Float> renderFadeTime = renderGroup.addSettings(
            new NumberSetting<>("Fade Time", "Duration of fade animation in seconds.", 1.0f)
                    .min(0.0f).max(2.5f).step(0.25f)
                    .visible(() -> renderMode.get() == RenderMode.FADE));

    private final BooleanSetting renderPos = renderGroup.addSettings(
            new BooleanSetting("RenderPos", "Renders the current anchor target position.", true));

    private final ColorSetting sideColor = renderGroup.addSettings(
            new ColorSetting("SideColor", "Fill color for the target position.", 0xFF0000).alpha().defaultAlpha(75));

    private final ColorSetting lineColor = renderGroup.addSettings(
            new ColorSetting("LineColor", "Outline color for the target position.", 0xFF0000).alpha());

    private final NumberSetting<Float> lineWidth = renderGroup.addSettings(
            new NumberSetting<>("LineWidth", "Width of the outline.", 1.5f)
                    .min(0.5f).max(5.0f).step(0.5f));

    private final BooleanSetting renderDamageText = renderGroup.addSettings(
            new BooleanSetting("DamageText", "Show calculated damage above target position.", false));

    private final NumberSetting<Double> damageTextScale = renderGroup.addSettings(
            new NumberSetting<>("TextScale", "Scale of the floating damage text.", 1.0)
                    .min(0.5).max(2.0).step(0.1));

    // ═══════════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════════

    private int delayLeft;
    private Player target;
    private AnchorPlan currentPlan;
    private BlockPos pendingAnchorPos;
    private int pendingAnchorTicks;
    private float lastCalcTimeMs;
    private final Counter detonationsPerSec = new Counter();

    // Fade render state
    private BlockPos fadePos;
    private long fadeStartMs;
    private BlockPos lastRenderPos;

    public AnchorAura() {
        super("AnchorAura", "Automatically places and detonates Respawn Anchors to harm entities.", Category.COMBAT);
        INSTANCE = this;
    }

    @Override
    public void toggle() {
        boolean wasEnabled = isEnabled();
        super.toggle();
        // Re-register so fade can finish rendering after disable
        if (wasEnabled && !isEnabled() && fadePos != null) {
            me.hackware.api.event.EventBus.get().register(this);
        }
    }

    @Override
    protected void onEnable() {
        delayLeft = 0;
        target = null;
        currentPlan = null;
        pendingAnchorPos = null;
        pendingAnchorTicks = 0;
        lastCalcTimeMs = 0f;
        detonationsPerSec.reset();
        fadePos = null;
        fadeStartMs = 0;
        lastRenderPos = null;
    }

    @Override
    protected void onDisable() {
        // Start fade on current position
        if (lastRenderPos != null) {
            fadePos = lastRenderPos;
            fadeStartMs = System.currentTimeMillis();
        }
        target = null;
        currentPlan = null;
        pendingAnchorPos = null;
        pendingAnchorTicks = 0;
        lastRenderPos = null;
    }

    @Override
    public String getInfoString() {
        if (target == null) return null;
        double dmg = currentPlan == null ? 0.0 : currentPlan.targetDamage;
        return String.format(java.util.Locale.US, "[%.1f, %.2fms, %d APS]",
                dmg, lastCalcTimeMs, detonationsPerSec.getPerSecond());
    }

    /** True when AnchorAura has a pending or valid anchor action this tick. */
    public boolean isActivelyCombating() {
        return isEnabled() && (currentPlan != null || pendingAnchorPos != null);
    }

    public java.util.List<DebugEntry> getDebugEntries() {
        var entries = new java.util.ArrayList<DebugEntry>();
        entries.add(new DebugEntry("Target", target != null ? target.getName().getString() : "none",
                target != null ? 0xFFFF4444 : 0xFF888888));
        if (currentPlan != null) {
            entries.add(new DebugEntry("Damage", String.format(java.util.Locale.US, "%.2f", currentPlan.targetDamage), 0xFF4FC3F7));
            entries.add(new DebugEntry("Pos", currentPlan.pos.toShortString(), 0xFF00FF80));
            entries.add(new DebugEntry("Needs Place", currentPlan.requiresPlacement ? "yes" : "no"));
            entries.add(new DebugEntry("Needs Charge", currentPlan.requiresCharge ? "yes" : "no"));
        } else {
            entries.add(new DebugEntry("Plan", "none", 0xFF888888));
        }
        entries.add(new DebugEntry("Calc Time", String.format(java.util.Locale.US, "%.2fms", lastCalcTimeMs)));
        entries.add(new DebugEntry("APS", String.valueOf(detonationsPerSec.getPerSecond()), 0xFFFFA726));
        if (pendingAnchorPos != null) {
            entries.add(new DebugEntry("Pending", pendingAnchorPos.toShortString() + " (" + pendingAnchorTicks + "t)", 0xFFFF80FF));
        }
        entries.add(new DebugEntry("Delay Left", String.valueOf(delayLeft)));
        return entries;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Tick
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (!isEnabled()) return;
        if (mc.level == null || mc.player == null) {
            currentPlan = null;
            return;
        }

        // Respawn anchors only explode in dimensions where they don't work
        if (mc.level.dimension() == Level.NETHER) {
            info("You are in the Nether... disabling.");
            toggle();
            return;
        }

        if (shouldPause()) {
            currentPlan = null;
            return;
        }

        if (isBadTarget(target)) {
            target = findTarget();
            if (isBadTarget(target)) {
                target = null;
                currentPlan = null;
                pendingAnchorPos = null;
                pendingAnchorTicks = 0;
                return;
            }
        }

        if (pendingAnchorPos != null && handlePendingAnchor()) return;

        delayLeft++;
        if (delayLeft < actionDelay.get()) return;
        delayLeft = 0;

        // Execute multiple anchor cycles per tick to saturate the interaction budget.
        // With 9 interactions per 300ms (30/sec) and 3 per full pipeline, we can fit
        // multiple detonations per 50ms tick window.
        int maxPerTick = 5;
        for (int i = 0; i < maxPerTick; i++) {
            boolean hasAnchorItem = hasAnchorItem();
            boolean hasGlowstone = hasGlowstoneAvailable();
            boolean hasDetonationUse = hasDetonationUse();

            long calcStart = System.nanoTime();
            currentPlan = findBestPlan(target, hasAnchorItem, hasGlowstone, hasDetonationUse);
            lastCalcTimeMs = (System.nanoTime() - calcStart) / 1_000_000f;
            if (currentPlan == null) break;

            if (!execute(currentPlan)) break;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Render
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (renderMode.get() == RenderMode.NONE) {
            if (!isEnabled()) me.hackware.api.event.EventBus.get().unregister(this);
            return;
        }
        if (!renderGroup.get() || !renderPos.get()) {
            if (!isEnabled() && fadePos == null) me.hackware.api.event.EventBus.get().unregister(this);
            return;
        }

        int fillColor = sideColor.toARGB();
        int outlineColor = lineColor.toARGB();
        float lw = lineWidth.get();
        int lineAlpha = (outlineColor >>> 24) & 0xFF;
        int fillAlpha = (fillColor >>> 24) & 0xFF;

        boolean isFade = renderMode.get() == RenderMode.FADE;

        // Render fading old position
        boolean fadeActive = false;
        if (isFade && fadePos != null) {
            float fadeTimeMs = renderFadeTime.get() * 1000f;
            float elapsed = System.currentTimeMillis() - fadeStartMs;
            if (elapsed < fadeTimeMs && fadeTimeMs > 0) {
                fadeActive = true;
                float alpha = 1.0f - (elapsed / fadeTimeMs);
                int fadedFillAlpha = (int) (fillAlpha * alpha);
                int fadedLineAlpha = (int) (lineAlpha * alpha);
                AABB fadeBox = new AABB(fadePos);
                RenderUtils.drawBoxFill(fadeBox, RenderUtils.withAlpha(fillColor, fadedFillAlpha));
                RenderUtils.drawBoxOutline(fadeBox, RenderUtils.withAlpha(outlineColor, fadedLineAlpha), lw);
            } else {
                fadePos = null;
            }
        }

        // Self-unregister when disabled and fade is complete
        if (!isEnabled() && !fadeActive) {
            me.hackware.api.event.EventBus.get().unregister(this);
            return;
        }

        if (!isEnabled() || currentPlan == null) return;

        BlockPos pos = currentPlan.pos;

        // Detect position change — fade old pos
        if (isFade && lastRenderPos != null && !lastRenderPos.equals(pos)) {
            fadePos = lastRenderPos;
            fadeStartMs = System.currentTimeMillis();
        }
        lastRenderPos = pos;

        // Cancel fade if same as current
        if (fadePos != null && fadePos.equals(pos)) fadePos = null;

        AABB box = new AABB(pos);
        RenderUtils.drawBoxFill(box, fillColor);
        RenderUtils.drawBoxOutline(box, outlineColor, lw);
    }

    @SubscribeEvent
    private void onRender2D(Render2DEvent event) {
        if (!isEnabled()) return;
        if (!renderGroup.get() || !renderDamageText.get() || currentPlan == null) return;

        double x = currentPlan.pos.getX() + 0.5;
        double y = currentPlan.pos.getY() + 1.3;
        double z = currentPlan.pos.getZ() + 0.5;

        Vector3f screen = RenderUtils.worldToScreen(x, y, z, mc.gameRenderer.getMainCamera());
        if (screen == null) return;

        String text = String.format("%.1f", currentPlan.targetDamage);
        float scale = damageTextScale.get().floatValue();
        var graphics = event.getGraphics();
        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(screen.x, screen.y);
        pose.scale(scale, scale);

        int textWidth = mc.font.width(text);
        graphics.drawString(mc.font, text, -textWidth / 2, 0, 0xFFFFFFFF, true);

        pose.popMatrix();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Core logic
    // ═══════════════════════════════════════════════════════════════

    @Nullable
    private AnchorPlan findBestPlan(Player target, boolean hasAnchorItem, boolean hasGlowstone, boolean hasDetonationUse) {
        double rangeVal = range.get();
        double rangeSq = rangeVal * rangeVal;
        int r = Mth.ceil(rangeVal);
        AnchorPlan best = null;
        BlockPos center = BlockPos.containing(target.position());
        Vec3 eye = mc.player.getEyePosition();

        // Anchor blasts are radius ~5 from the anchor centre; for a standing
        // player the only useful placement Y is within a couple of blocks of
        // their feet. Restricting the Y span cuts the search volume roughly 4×
        // versus the full cube without losing real candidates.
        int minY = center.getY() - 2;
        int maxY = center.getY() + 2;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        for (int dx = -r; dx <= r; dx++) {
            int dxSq = dx * dx;
            if (dxSq > rangeSq) continue;
            for (int dz = -r; dz <= r; dz++) {
                if (dxSq + dz * dz > rangeSq) continue;
                for (int y = minY; y <= maxY; y++) {
                    cursor.set(center.getX() + dx, y, center.getZ() + dz);

                    double distSq = eye.distanceToSqr(cursor.getX() + 0.5, cursor.getY() + 0.5, cursor.getZ() + 0.5);
                    if (distSq > rangeSq) continue;

                    BlockState state = mc.level.getBlockState(cursor);
                    boolean isExistingAnchor = state.is(Blocks.RESPAWN_ANCHOR);
                    boolean isReplaceable = state.canBeReplaced();

                    if (!isExistingAnchor && !isReplaceable) continue;

                    boolean needsPlace = !isExistingAnchor;
                    boolean needsCharge = true;

                    if (!isExistingAnchor) {
                        if (!hasAnchorItem || !hasGlowstone || !hasDetonationUse) continue;
                        if (!BlockPlacementManager.get().checkPlacement(Items.RESPAWN_ANCHOR, cursor)) continue;
                    } else {
                        int charges = getCharges(state);
                        needsCharge = charges <= 0;
                    }

                    if (needsCharge && (!hasGlowstone || !hasDetonationUse)) continue;
                    if (!needsCharge && !hasDetonationUse) continue;

                    Vec3 explosion = Vec3.atCenterOf(cursor);
                    double targetDamage = calcDamage(target, explosion, cursor);
                    if (targetDamage < minDamage.get()) continue;

                    double selfDamage = calcDamage(mc.player, explosion, cursor);
                    if (selfDamage > maxSelfDamage.get()) continue;

                    AnchorPlan candidate = new AnchorPlan(cursor.immutable(), targetDamage, selfDamage, needsPlace, needsCharge);
                    if (best == null || candidate.targetDamage > best.targetDamage) best = candidate;
                }
            }
        }

        return best;
    }

    private double calcDamage(LivingEntity entity, Vec3 explosionPos, BlockPos anchorPos) {
        Vec3 entityPos = entity.position();
        AABB entityBox = entity.getBoundingBox();
        boolean isTarget = entity != mc.player;

        DamageUtil.BlockRaycastProvider provider = (ctx, blockPos) -> {
            if (blockPos.equals(anchorPos)) return null;

            BlockState bs = mc.level.getBlockState(blockPos);

            if (bs.is(Blocks.OBSIDIAN) || bs.is(Blocks.CRYING_OBSIDIAN)
                    || bs.is(Blocks.BEDROCK) || bs.is(Blocks.RESPAWN_ANCHOR)) {
                return bs.getCollisionShape(mc.level, blockPos)
                        .clip(ctx.start(), ctx.end(), blockPos);
            }

            return null;
        };

        return DamageUtil.bedDamage(entity, entityPos, entityBox, explosionPos, provider, isTarget);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Execution
    // ═══════════════════════════════════════════════════════════════

    /**
     * @return true if a detonation was completed (allows caller to loop for more)
     */
    private boolean execute(AnchorPlan plan) {
        if (plan.requiresPlacement) {
            if (!placeAnchor(plan.pos)) return false;
            // Pipeline: place → charge → detonate in one tick. The server processes
            // packets sequentially so all three actions resolve in order.
            if (hasGlowstoneAvailable()) {
                if (chargeAnchor(plan.pos)) {
                    if (detonateChargedForce(plan.pos)) {
                        detonationsPerSec.updateCounter();
                        return true;
                    }
                }
            }
            trackPendingAnchor(plan.pos);
            return false;
        }

        if (plan.requiresCharge) {
            if (chargeAnchor(plan.pos)) {
                if (detonateChargedForce(plan.pos)) {
                    detonationsPerSec.updateCounter();
                    return true;
                }
                trackPendingAnchor(plan.pos);
            }
            return false;
        }

        if (canDetonateWithAnyDamage(plan.pos)) {
            if (detonateCharged(plan.pos)) {
                detonationsPerSec.updateCounter();
                clearPendingAnchor(plan.pos);
                return true;
            }
        } else {
            trackPendingAnchor(plan.pos);
        }
        return false;
    }

    private boolean handlePendingAnchor() {
        if (pendingAnchorPos == null || mc.level == null || mc.player == null) return false;

        BlockState state = mc.level.getBlockState(pendingAnchorPos);
        if (!state.is(Blocks.RESPAWN_ANCHOR)) {
            if (++pendingAnchorTicks <= PENDING_ANCHOR_GRACE_TICKS) return true;
            pendingAnchorPos = null;
            pendingAnchorTicks = 0;
            currentPlan = null;
            return false;
        }

        pendingAnchorTicks = 0;
        int charges = getCharges(state);
        currentPlan = new AnchorPlan(pendingAnchorPos, pendingDamage(pendingAnchorPos), 0.0, false, charges <= 0);

        if (charges <= 0) {
            if (hasGlowstoneAvailable() && chargeAnchor(pendingAnchorPos)) {
                // Wait for the server/client block-state update before detonation.
                return true;
            }
            return true;
        }

        if (!canDetonateWithAnyDamage(pendingAnchorPos)) return true;

        if (!hasDetonationUse()) {
            pendingAnchorPos = null;
            pendingAnchorTicks = 0;
            currentPlan = null;
            return false;
        }

        if (detonateCharged(pendingAnchorPos)) {
            detonationsPerSec.updateCounter();
            pendingAnchorPos = null;
            pendingAnchorTicks = 0;
            // Return false to allow the tick to continue and find a new target immediately
            return false;
        }
        return true;
    }

    private boolean chargeAnchor(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (!state.is(Blocks.RESPAWN_ANCHOR)) return false;

        int charges = getCharges(state);
        if (charges > 0) return true;

        if (mc.getConnection() == null) return false;
        if (!isWithinInteractRange(pos)) return false;

        boolean isOffhand = mc.player.getOffhandItem().is(Items.GLOWSTONE);
        InventoryUtil.FindItemResult glowstoneResult = InventoryUtil.findInHotbar(Items.GLOWSTONE);

        // Try full inventory if not in hotbar/offhand
        boolean useSwapManager = false;
        if (!glowstoneResult.found() && !isOffhand) {
            glowstoneResult = InventoryUtil.find(Items.GLOWSTONE);
            if (!glowstoneResult.found()) return false;
            useSwapManager = true;
        }

        Direction clickFace = strictDirection.get()
                ? EntityInteractUtil.getBlockInteractDir(pos)
                : Direction.UP;
        Vec3 hitVec = getAnchorHitVec(pos, clickFace);
        BlockHitResult hit = new BlockHitResult(hitVec, clickFace, pos, false);

        if (rotate.get()) {
            float yaw = RotationUtils.getYRotToVec(mc.player, hitVec);
            float pitch = RotationUtils.getXRotToVec(mc.player, hitVec);
            RotationManager.get().requestSilentRotation(ROTATION_ID, 8, yaw, pitch);
        }

        if (useSwapManager) {
            // Inventory swap via SwapManager (container click)
            if (!SwapManager.get().beginSwap(glowstoneResult, true)) return false;
            boolean wasContainerSwap = SwapManager.get().isInstantSwapContainerBased();
            try {
                int packetCost = 1 + (swing.get() ? 1 : 0);
                if (!reserveInteractionBudget(packetCost)) return false;
                sendUseItemOnPacket(InteractionHand.MAIN_HAND, hit);
                if (wasContainerSwap && !mc.player.getAbilities().instabuild) {
                    ItemStack held = mc.player.getMainHandItem();
                    if (!held.isEmpty()) held.shrink(1);
                }
                if (swing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
            } finally {
                SwapManager.get().endSwap(true);
                if (wasContainerSwap && mc.player != null) {
                    mc.player.inventoryMenu.incrementStateId();
                }
            }
        } else {
            // Hotbar/offhand path
            int selectedSlot = mc.player.getInventory().getSelectedSlot();
            boolean spoofSlot = !isOffhand && glowstoneResult.slot() != selectedSlot;
            InteractionHand hand = isOffhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;

            int packetCost = 1 + (swing.get() ? 1 : 0);
            if (spoofSlot) packetCost += swapBack.get() ? 2 : 1;
            if (!reserveInteractionBudget(packetCost)) return false;

            if (spoofSlot) sendCarriedItemPacket(glowstoneResult.slot());
            try {
                sendUseItemOnPacket(hand, hit);
                if (swing.get()) mc.player.swing(hand);
            } finally {
                if (spoofSlot && swapBack.get()) {
                    sendCarriedItemPacket(selectedSlot);
                }
            }
        }

        return true;
    }

    private boolean detonateCharged(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (!state.is(Blocks.RESPAWN_ANCHOR)) return false;
        if (getCharges(state) <= 0) return false;
        if (mc.getConnection() == null) return false;

        DetonationUse use = findDetonationUse();
        if (use == null) return false;
        if (!isWithinInteractRange(pos)) return false;

        int selectedSlot = mc.player.getInventory().getSelectedSlot();
        boolean spoofSlot = use.hand == InteractionHand.MAIN_HAND && use.hotbarSlot != selectedSlot;

        Direction clickFace = strictDirection.get()
                ? EntityInteractUtil.getBlockInteractDir(pos)
                : Direction.UP;
        Vec3 hitVec = getAnchorHitVec(pos, clickFace);
        BlockHitResult hit = new BlockHitResult(hitVec, clickFace, pos, false);

        if (rotate.get()) {
            float yaw = RotationUtils.getYRotToVec(mc.player, hitVec);
            float pitch = RotationUtils.getXRotToVec(mc.player, hitVec);
            RotationManager.get().requestSilentRotation(ROTATION_ID, 8, yaw, pitch);
        }

        if (spoofSlot) sendCarriedItemPacket(use.hotbarSlot);
        try {
            sendUseItemOnPacket(use.hand, hit);
            if (swing.get()) mc.player.swing(use.hand);
        } finally {
            if (spoofSlot && swapBack.get()) {
                sendCarriedItemPacket(selectedSlot);
            }
        }

        return true;
    }

    /**
     * Detonates at a position without checking local block state charges.
     * Used when we just sent a charge packet in the same tick — the server will have
     * processed it by the time it sees this detonation packet.
     */
    private boolean detonateChargedForce(BlockPos pos) {
        if (mc.getConnection() == null) return false;

        DetonationUse use = findDetonationUse();
        if (use == null) return false;
        if (!isWithinInteractRange(pos)) return false;

        int selectedSlot = mc.player.getInventory().getSelectedSlot();
        boolean spoofSlot = use.hand == InteractionHand.MAIN_HAND && use.hotbarSlot != selectedSlot;

        Direction clickFace = strictDirection.get()
                ? EntityInteractUtil.getBlockInteractDir(pos)
                : Direction.UP;
        Vec3 hitVec = getAnchorHitVec(pos, clickFace);
        BlockHitResult hit = new BlockHitResult(hitVec, clickFace, pos, false);

        if (rotate.get()) {
            float yaw = RotationUtils.getYRotToVec(mc.player, hitVec);
            float pitch = RotationUtils.getXRotToVec(mc.player, hitVec);
            RotationManager.get().requestSilentRotation(ROTATION_ID, 8, yaw, pitch);
        }

        if (spoofSlot) sendCarriedItemPacket(use.hotbarSlot);
        try {
            sendUseItemOnPacket(use.hand, hit);
            if (swing.get()) mc.player.swing(use.hand);
        } finally {
            if (spoofSlot && swapBack.get()) {
                sendCarriedItemPacket(selectedSlot);
            }
        }

        return true;
    }

    private boolean canDetonateWithAnyDamage(BlockPos pos) {
        if (target == null || mc.player == null || mc.level == null) return false;

        Vec3 explosion = Vec3.atCenterOf(pos);
        double targetDamage = calcDamage(target, explosion, pos);
        if (targetDamage <= 0.01) return false;

        double selfDamage = calcDamage(mc.player, explosion, pos);
        if (selfDamage > maxSelfDamage.get()) return false;

        currentPlan = new AnchorPlan(pos.immutable(), targetDamage, selfDamage, false, false);
        return true;
    }

    private double pendingDamage(BlockPos pos) {
        if (target == null || mc.player == null || mc.level == null) return 0.0;
        return Math.max(0.0, calcDamage(target, Vec3.atCenterOf(pos), pos));
    }

    private static int getCharges(BlockState state) {
        return state.hasProperty(RespawnAnchorBlock.CHARGE)
                ? state.getValue(RespawnAnchorBlock.CHARGE) : 0;
    }

    private void trackPendingAnchor(BlockPos pos) {
        pendingAnchorPos = pos.immutable();
        pendingAnchorTicks = 0;
    }

    private void clearPendingAnchor(BlockPos pos) {
        if (pendingAnchorPos != null && pendingAnchorPos.equals(pos)) {
            pendingAnchorPos = null;
            pendingAnchorTicks = 0;
        }
    }

    private boolean placeAnchor(BlockPos pos) {
        BlockPlacementManager bpm = BlockPlacementManager.get();
        if (!bpm.checkPlacement(Items.RESPAWN_ANCHOR, pos)) return false;

        if (rotate.get()) {
            Vec3 hitVec = Vec3.atCenterOf(pos);
            float yaw = RotationUtils.getYRotToVec(mc.player, hitVec);
            float pitch = RotationUtils.getXRotToVec(mc.player, hitVec);
            RotationManager.get().requestSilentRotation(ROTATION_ID, 8, yaw, pitch);
        }

        if (!bpm.beginPlacement(pos, mc.level.getBlockState(pos), Items.RESPAWN_ANCHOR)) return false;
        boolean placed = bpm.placeBlock(Items.RESPAWN_ANCHOR, pos);
        bpm.endPlacement();

        if (placed && swing.get()) mc.player.swing(InteractionHand.MAIN_HAND);
        return placed;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Helpers
    // ═══════════════════════════════════════════════════════════════

    private boolean hasDetonationUse() {
        return findDetonationUse() != null;
    }

    @Nullable
    private DetonationUse findDetonationUse() {
        if (mc.player == null) return null;

        int selectedSlot = mc.player.getInventory().getSelectedSlot();
        ItemStack selectedStack = mc.player.getInventory().getItem(selectedSlot);
        if (canUseForDetonation(selectedStack)) {
            return new DetonationUse(InteractionHand.MAIN_HAND, selectedSlot);
        }

        ItemStack offhandStack = mc.player.getOffhandItem();
        if (canUseForDetonation(offhandStack)) {
            return new DetonationUse(InteractionHand.OFF_HAND, -1);
        }

        int emptySlot = -1;
        for (int i = 0; i < 9; i++) {
            if (i == selectedSlot) continue;

            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.isEmpty()) {
                if (emptySlot == -1) emptySlot = i;
                continue;
            }

            if (canUseForDetonation(stack)) {
                return new DetonationUse(InteractionHand.MAIN_HAND, i);
            }
        }

        return emptySlot == -1 ? null : new DetonationUse(InteractionHand.MAIN_HAND, emptySlot);
    }

    private boolean canUseForDetonation(ItemStack stack) {
        return stack.isEmpty() || !stack.is(Items.GLOWSTONE);
    }

    private boolean isWithinInteractRange(BlockPos pos) {
        Vec3 eyePos = mc.player.getEyePosition();
        return eyePos.distanceTo(RotationUtils.getClampClosestPoint(eyePos, new AABB(pos))) <= range.get();
    }

    private Vec3 getAnchorHitVec(BlockPos pos, Direction clickFace) {
        Vec3 playerPos = mc.player.position();
        double offX = Mth.clamp(playerPos.x - Math.floor(playerPos.x), 0.2, 0.8);
        double offY = Mth.clamp(playerPos.y - Math.floor(playerPos.y), 0.2, 0.8);
        double offZ = Mth.clamp(playerPos.z - Math.floor(playerPos.z), 0.2, 0.8);

        Vec3 hitVec = Vec3.atCenterOf(pos);
        return switch (clickFace) {
            case UP, DOWN -> hitVec.add(
                    offX - 0.5,
                    clickFace == Direction.UP ? 0.5 : -0.5,
                    offZ - 0.5);
            case NORTH, SOUTH -> hitVec.add(
                    offX - 0.5,
                    offY - 0.5,
                    clickFace == Direction.SOUTH ? 0.5 : -0.5);
            case EAST, WEST -> hitVec.add(
                    clickFace == Direction.EAST ? 0.5 : -0.5,
                    offY - 0.5,
                    offZ - 0.5);
        };
    }

    private void sendUseItemOnPacket(InteractionHand hand, BlockHitResult hit) {
        var handler = mc.level.getBlockStatePredictionHandler();
        int seq = handler.startPredicting().currentSequence();
        handler.close();
        mc.getConnection().send(new ServerboundUseItemOnPacket(hand, hit, seq));
    }

    private void sendCarriedItemPacket(int slot) {
        if (mc.getConnection() == null) return;
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
        if (mc.gameMode instanceof MultiPlayerGameModeAccessor accessor) {
            accessor.hackware$setCarriedIndex(slot);
        }
    }

    private boolean reserveInteractionBudget(int totalCost) {
        PacketLimits limits = PacketLimits.get();
        if (limits == null) return true;
        if (totalCost <= 0) return true;
        if (limits.interactionLimiter.getRemaining() < totalCost) return false;

        for (int i = 1; i < totalCost; i++) {
            if (!limits.interactionLimiter.tryConsume()) return false;
        }

        return true;
    }

    private boolean hasAnchorItem() {
        return InventoryUtil.findInHotbar(Items.RESPAWN_ANCHOR).found()
                || mc.player.getOffhandItem().is(Items.RESPAWN_ANCHOR)
                || InventoryUtil.find(Items.RESPAWN_ANCHOR).found();
    }

    private boolean hasGlowstoneAvailable() {
        return mc.player.getOffhandItem().is(Items.GLOWSTONE)
                || InventoryUtil.findInHotbar(Items.GLOWSTONE).found()
                || InventoryUtil.find(Items.GLOWSTONE).found();
    }

    @Nullable
    private Player findTarget() {
        if (mc.level == null || mc.player == null) return null;

        Player best = null;
        double bestScore = Double.MAX_VALUE;
        double maxRangeSq = 10.0 * 10.0;

        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;
            if (!player.isAlive()) continue;
            if (player.isSpectator()) continue;
            if (RelationsConfig.get().isFriend(player)) continue;

            double distSq = mc.player.distanceToSqr(player);
            if (distSq > maxRangeSq) continue;

            // Prioritize lowest health
            float health = player.getHealth() + player.getAbsorptionAmount();
            if (health < bestScore) {
                bestScore = health;
                best = player;
            }
        }

        return best;
    }

    private boolean isBadTarget(@Nullable Player target) {
        if (target == null) return true;
        if (!target.isAlive()) return true;
        if (target.isSpectator()) return true;
        return mc.player.distanceToSqr(target) > 10.0 * 10.0;
    }

    private boolean shouldPause() {
        if (mc.player == null) return false;

        if (mc.player.isUsingItem()) {
            ItemUseAnimation anim = mc.player.getUseItem().getUseAnimation();
            if (anim == ItemUseAnimation.EAT || anim == ItemUseAnimation.DRINK) return true;
        }

        return false;
    }

    private record DetonationUse(InteractionHand hand, int hotbarSlot) {}

    // ═══════════════════════════════════════════════════════════════
    //  Inner types
    // ═══════════════════════════════════════════════════════════════

    private static class AnchorPlan {
        final BlockPos pos;
        final double targetDamage;
        final boolean requiresPlacement;
        final boolean requiresCharge;

        AnchorPlan(BlockPos pos, double targetDamage, double selfDamage,
                   boolean requiresPlacement, boolean requiresCharge) {
            this.pos = pos;
            this.targetDamage = targetDamage;
            this.requiresPlacement = requiresPlacement;
            this.requiresCharge = requiresCharge;
        }
    }
}
