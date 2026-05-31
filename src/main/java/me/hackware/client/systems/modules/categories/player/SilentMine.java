package me.hackware.client.systems.modules.categories.player;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.SilentMineFinishedEvent;
import me.hackware.api.event.impl.player.StartBreakingBlockEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.BlockUtils;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.render.postprocess.WireframeBloom;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.dev.Debuggable.DebugEntry;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Silently mines blocks without requiring the player to hold a pickaxe.
 * Supports double-mining (two blocks at once) and automatic re-breaking.
 */
public class SilentMine extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    /** Ticks to wait before retrying a failed single-break. */

    /** Max failed rebreak attempts before giving up on a double-mine block. */
    private static final int MAX_REBREAK_ATTEMPTS = 40;

    enum BlockWhitelistMode {
        WHITELIST, BLACKLIST, ALL
    }

    enum RenderAnimation {
        NONE, GROW, SHRINK, SMOOTH
    }

    enum RenderMode {
        BOX, SHADER
    }

    enum RebreakMode {
        /** Prefer Instant; switch to Aggressive when our feet phase into a block. */
        AUTO,
        /** Tick-rate-limited break packets + client-side block hide. */
        INSTANT,
        /** Wall-clock-driven break packets at ~30 PPS from the render thread. */
        AGGRESSIVE
    }

    // ─── Settings ────────────────────────────────────────────────

    private final NumberSetting<Double> range = addSettings(new NumberSetting<Double>("Range", "Range to activate use at", 5.14).min(0.0).max(7.0).step(0.01));
    private final NumberSetting<Integer> retryDelay = addSettings(new NumberSetting<Integer>("Retry Delay", "Ticks to wait before retrying a failed single-break.", 5).min(1).max(20));

    private final SettingGroup doubleMine = addSettings(new SettingGroup("Double Mine", "Mine two blocks simultaneously.").toggleable().defaultValue(true));
    private final KeybindSetting doubleMineCancelKey = doubleMine.addSettings(new KeybindSetting("Abort", "Press to cancel the queued double-mine block."));
    private final NumberSetting<Double> doubleMineThreshold = doubleMine.addSettings(new NumberSetting<Double>("Threshold", "Break progress to start finishing the double mine block.", 0.7).min(0.0).max(1.0).step(0.01));

    private final SettingGroup queueing = addSettings(new SettingGroup("Queue", "Add blocks to a queue to be mined sequentially").toggleable());
    private final EnumSetting<BlockWhitelistMode> queueingMode = queueing.addSettings(new EnumSetting<>("Mode", "Whether the block list is a whitelist or blacklist, or whether to queue all blocks.", BlockWhitelistMode.WHITELIST));
    private final ListSetting<Block> queueingBlocks = queueing.addSettings(new ListSetting<Block>("Blocks", "Blocks to queue when mined.")
        .options(new java.util.ArrayList<>(BuiltInRegistries.BLOCK.stream().toList()))
        .defaultValue(Set.of(Blocks.OBSIDIAN, Blocks.CRYING_OBSIDIAN))
        .nameMapper(block -> block.getName().getString())
        .idMapper(block -> BuiltInRegistries.BLOCK.getKey(block).toString())
        .visible(() -> queueingMode.get() != BlockWhitelistMode.ALL));
    private final KeybindSetting queueClearKey = queueing.addSettings(new KeybindSetting("Clear", "Press to clear the current queue."));

    private final SettingGroup rebreak = addSettings(new SettingGroup("Rebreak", "Automatically rebreaks the last block you mined").toggleable().defaultValue(true));
    private final KeybindSetting rebreakCancelKey = rebreak.addSettings(new KeybindSetting("Abort", "Press to cancel the current rebreak block."));
    private final EnumSetting<RebreakMode> rebreakMode = rebreak.addSettings(new EnumSetting<>("Mode", "How rebreak attempts are driven.", RebreakMode.AUTO));
    private final NumberSetting<Integer> rebreakSpeed = rebreak.addSettings(new NumberSetting<Integer>("Speed", "Maximum rebreak attempts per second.", 20).min(1).max(20)).visible(() -> rebreakMode.get() != RebreakMode.AGGRESSIVE);
    private final SettingGroup rebreakRender = rebreak.addSettings(new SettingGroup("Render", "Render options for the rebreak target").toggleable().defaultValue(true));
    private final NumberSetting<Integer> rebreakFillAlpha = rebreakRender.addSettings(new NumberSetting<Integer>("Fill Opacity", "Transparency of the rebreak box fill.", 0).min(0).max(255));

    private final SettingGroup render = addSettings(new SettingGroup("Render", "Render options for blocks being mined").toggleable().defaultValue(true));
    private final EnumSetting<RenderMode> renderMode = render.addSettings(new EnumSetting<>("Mode", "BOX = classic fill+outline. SHADER = replaces the box with a glow-only shader pass driven by the animation curve.", RenderMode.BOX));
    private final EnumSetting<RenderAnimation> renderAnimation = render.addSettings(new EnumSetting<>("Animation", "How the box animates as the block breaks.", RenderAnimation.GROW));
    private final ColorSetting renderStartColor = render.addSettings(new ColorSetting("Start Color", "Color at the beginning of mining.", 0xFF0000));
    private final ColorSetting renderEndColor = render.addSettings(new ColorSetting("End Color", "Color when the block is fully mined.", 0x00FF00));
    private final NumberSetting<Integer> renderFillAlpha = render.addSettings(new NumberSetting<Integer>("Fill Opacity", "Transparency of the animated box fill.", 40).min(0).max(255).visible(() -> renderMode.get() == RenderMode.BOX));
    private final NumberSetting<Integer> renderLineAlpha = render.addSettings(new NumberSetting<Integer>("Line Opacity", "Transparency of the animated box outline.", 180).min(0).max(255));
    private final NumberSetting<Float> renderLineWidth = render.addSettings(new NumberSetting<Float>("Line Width", "Thickness of the animated box outline.", 1.5f).min(0.5f).max(5.0f).step(0.5f));
    private final NumberSetting<Integer> borderAlpha = render.addSettings(new NumberSetting<Integer>("Border Opacity", "Transparency of the static full-size border.", 180).min(0).max(255).visible(() -> renderMode.get() == RenderMode.BOX));
    private final NumberSetting<Float> borderWidth = render.addSettings(new NumberSetting<Float>("Border Width", "Thickness of the static full-size border.", 1.5f).min(0.5f).max(5.0f).step(0.5f).visible(() -> renderMode.get() == RenderMode.BOX));
    private final ColorSetting borderColor = render.addSettings(new ColorSetting("Border Color", "Color of the static full-size border.", 0xFF0000).visible(() -> renderMode.get() == RenderMode.BOX));

    // Shader glow — only visible in SHADER render mode. Drives the WireframeBloom post-process pass.
    private final SettingGroup shaderGlow = render.addSettings(new SettingGroup("Glow", "Soft glow halo applied around the shader-mode outline.")
            .toggleable().defaultValue(true)
            .visible(() -> renderMode.get() == RenderMode.SHADER));
    private final NumberSetting<Float> shaderGlowRadius = shaderGlow.addSettings(new NumberSetting<Float>("Radius", "Halo radius in screen pixels.", 14.0f).min(1.0f).max(64.0f).step(1.0f));
    private final NumberSetting<Float> shaderGlowIntensity = shaderGlow.addSettings(new NumberSetting<Float>("Intensity", "Halo brightness multiplier.", 1.6f).min(0.1f).max(4.0f).step(0.1f));
    private final NumberSetting<Float> shaderGlowFalloff = shaderGlow.addSettings(new NumberSetting<Float>("Falloff", "Higher = tighter halo (gaussian sharpness).", 3.0f).min(0.5f).max(8.0f).step(0.5f));

    // ─── State ───────────────────────────────────────────────────

    private MineTarget delayedDestroy;
    private MineTarget rebreakTarget;

    private boolean needDelayedDestroySwapBack;

    private long rebreakWindowStartMs = -1;
    private int rebreakPacketsInWindow;

    // Render-driven instant rebreak throttle (30 attempts/sec, decoupled from tick rate)
    private long lastInstantRebreakMs = -1;
    private static final long INSTANT_REBREAK_INTERVAL_MS = 1000L / 30L;
    // Extra delay added between instant-rebreak attempts while the player is eating/drinking.
    private static final long INSTANT_REBREAK_EATING_EXTRA_MS = 75L;

    // Cancel key edge detection
    private boolean doubleMineCancelWasDown;
    private boolean rebreakCancelWasDown;

    // Queue state
    private final LinkedHashMap<BlockPos, QueuedBlock> queuedBlocks = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, QueuedBlock> activeQueuedBlocks = new LinkedHashMap<>();
    private boolean queueClearWasDown;



    // ─── Lifecycle ───────────────────────────────────────────────

    public SilentMine() {
        super("SilentMine", "Allows you to mine blocks without holding the mine tool.", Category.PLAYER);
    }

    @Override
    public void onDisable() {
        if (needDelayedDestroySwapBack) {
            SwapManager.get().endSwap(false);
        }
        delayedDestroy = null;
        rebreakTarget = null;
        needDelayedDestroySwapBack = false;
        rebreakWindowStartMs = -1;
        rebreakPacketsInWindow = 0;
        lastInstantRebreakMs = -1;
        clearQueue();
    }

    // ─── Tick ────────────────────────────────────────────────────

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;
        if (mc.player.getAbilities().instabuild) return;

        // Accumulate break progress for active targets using current-tick conditions
        if (delayedDestroy != null) delayedDestroy.tickProgress();
        if (rebreakTarget != null) rebreakTarget.tickProgress();

        pollCancelKeys();

        // Clear finished delayed destroy
        if (delayedDestroy != null) {
            BlockState ddState = mc.level.getBlockState(delayedDestroy.blockPos);
            if (ddState.isAir() || !BlockUtils.canBreak(delayedDestroy.blockPos)) {
                EventBus.get().post(new SilentMineFinishedEvent.Post(delayedDestroy.blockPos, false));
                if (delayedDestroy.fromQueue) {
                    activeQueuedBlocks.remove(delayedDestroy.blockPos);
                }
                delayedDestroy = null;
            }
        }

        // Update rebreak phase — mark beenAir when block disappears
        if (rebreakTarget != null) {
            BlockState rbState = mc.level.getBlockState(rebreakTarget.blockPos);
            if (rbState.isAir() || !BlockUtils.canBreak(rebreakTarget.blockPos)) {
                if (rebreakTarget.fromQueue && !rebreakTarget.beenAir) {
                    activeQueuedBlocks.remove(rebreakTarget.blockPos);
                    rebreakTarget = null;
                } else {
                    rebreakTarget.beenAir = true;
                }
            }
        }

        // Prune stale blocks
        if (isDoubleMining() && rebreakTarget.timesSendBreakPacket > MAX_REBREAK_ATTEMPTS
                && !isRebreakReady()) {
            rebreakTarget.cancelBreaking();
            rebreakTarget = null;
        }
        if (!doubleMine.get() && rebreakTarget != null && !rebreakTarget.beenAir) {
            rebreakTarget.cancelBreaking();
            rebreakTarget = null;
        }
        if (!rebreak.get() && rebreakTarget != null && rebreakTarget.beenAir) {
            rebreakTarget = null;
        }

        // ── Tick delayed destroy ─────────────────────────────────
        // Just hold the correct tool.  The server's hasDelayedDestroy /
        // incrementDestroyProgress checks getDestroyProgress(player) each
        // tick using the player's *current* held item.  We swap visibly
        // and count ticks until it either breaks or we retry.
        if (delayedDestroy != null
                && delayedDestroy.ticksHeldPickaxe <= retryDelay.get()
                && delayedDestroy.isReady()) {
            BlockState blockState = mc.level.getBlockState(delayedDestroy.blockPos);
            FindItemResult tool = BlockUtils.findFastestTool(blockState);

            if (tool.found() && !needDelayedDestroySwapBack) {
                if (SwapManager.get().beginSwap(tool, false)) {
                    needDelayedDestroySwapBack = true;
                }
            }

            // Only count ticks while the tool is actually held
            if (!tool.found() || needDelayedDestroySwapBack) {
                delayedDestroy.ticksHeldPickaxe++;
            }
        }

        // ── Tick rebreak / double-mine ───────────────────────────
        // Send STOP+ABORT packets to break or re-break the block.
        // In Aggressive mode the break attempts are driven from onRender3D at
        // ~30 PPS instead — tick path is bypassed so we are not capped by the
        // 20 Hz tick rate. Auto mode falls into Aggressive when our feet are
        // phased inside a block.
        if (rebreakTarget != null && rebreakTarget.isReady()) {
            if (!inBreakRange(rebreakTarget.blockPos)) {
                rebreakTarget = null;
            } else if (!useAggressiveRebreak()) {
                BlockState blockState = mc.level.getBlockState(rebreakTarget.blockPos);
                FindItemResult tool;
                if (blockState.isAir()) {
                    tool = BlockUtils.findFastestToolHotbar(blockState);
                } else {
                    tool = BlockUtils.findFastestTool(blockState);
                }

                EventBus.get().post(new SilentMineFinishedEvent.Pre(rebreakTarget.blockPos, true));

                // Instant server-side swap for the break attempts.
                // Wrapped in try/finally so isSwapped is always cleared —
                // if an exception escapes, a stuck instant swap permanently
                // blocks all future beginSwap() calls.
                boolean didSwap = tool.found() && SwapManager.get().beginSwap(tool, true);
                try {
                    // PPS-limited break attempts
                    long now = System.currentTimeMillis();
                    if (rebreakWindowStartMs == -1 || now - rebreakWindowStartMs >= 1000) {
                        rebreakWindowStartMs = now;
                        rebreakPacketsInWindow = 0;
                    }

                    int remaining = Math.max(rebreakSpeed.get() - rebreakPacketsInWindow, 1);
                    for (int i = 0; i < remaining; i++) {
                        rebreakTarget.tryBreak();
                        rebreakPacketsInWindow++;
                        if (isRebreakReady()) break;
                    }
                } finally {
                    if (didSwap) {
                        SwapManager.get().endSwap(true);
                    }
                }

                // Instant mode: hide the broken block client-side once the
                // server has acknowledged the break, for the "instant" feel.
                if (isRebreakReady()) {
                    mc.level.setBlockAndUpdate(rebreakTarget.blockPos, Blocks.AIR.defaultBlockState());
                }
            }
        }

        // ── Retry failed delayed destroy ─────────────────────────
        if (delayedDestroy != null
                && delayedDestroy.ticksHeldPickaxe > retryDelay.get()) {
            if (inBreakRange(delayedDestroy.blockPos)) {
                delayedDestroy.startBreaking(true);
            } else {
                delayedDestroy.cancelBreaking();
                delayedDestroy = null;
            }
        }

        // ── Finalize delayed destroy swap ────────────────────────
        // Release the tool once the block has broken or is no longer ready.
        boolean delayedDestroyFinished = !(delayedDestroy != null && delayedDestroy.isReady());
        if (needDelayedDestroySwapBack && delayedDestroyFinished) {
            SwapManager.get().endSwap(false);
            needDelayedDestroySwapBack = false;
        }

        processQueue();
    }

    private void pollCancelKeys() {
        long window = mc.getWindow().handle();

        // Double-mine cancel
        if (doubleMineCancelKey.isBound()) {
            boolean down = doubleMineCancelKey.isDown(window);
            if (down && !doubleMineCancelWasDown && isDoubleMining()) {
                rebreakTarget.cancelBreaking();
                rebreakTarget = null;
            }
            doubleMineCancelWasDown = down;
        }

        // Rebreak cancel
        if (rebreakCancelKey.isBound()) {
            boolean down = rebreakCancelKey.isDown(window);
            if (down && !rebreakCancelWasDown && isRebreakReady()) {
                rebreakTarget = null;
            }
            rebreakCancelWasDown = down;
        }

        // Queue clear
        if (queueClearKey.isBound()) {
            boolean down = queueClearKey.isDown(window);
            if (down && !queueClearWasDown) {
                clearQueue();
            }
            queueClearWasDown = down;
        }
    }

    // ─── Mining API ──────────────────────────────────────────────

    /** Returns the SilentMine instance, or null if not registered. */
    public static SilentMine get() {
        return ModuleManager.get().getModule(SilentMine.class);
    }

    /** Returns the position of the block being rebroken, or null. */
    public BlockPos getRebreakPos() {
        return isRebreakReady() ? rebreakTarget.blockPos : null;
    }

    /**
     * True when the rebreak target has already sent break packets to the server
     * (i.e., it WILL break on the next server tick). Use this to gate damage
     * passthrough: only treat the rebreak block as air when it's about to pop.
     */
    public boolean isRebreakMineFinished() {
        return isRebreakReady() && rebreakTarget.timesSendBreakPacket > 0;
    }

    /** Returns true if the given position is the current rebreak target. */
    public static boolean isRebreakTarget(BlockPos pos) {
        if (pos == null) return false;
        SilentMine sm = get();
        if (sm == null || !sm.isEnabled()) return false;
        BlockPos rebreak = sm.getRebreakPos();
        return rebreak != null && rebreak.equals(pos);
    }

    /** Returns the position of the double-mine block (not yet broken), or null. */
    public BlockPos getDoubleMinePos() {
        return isDoubleMining() ? rebreakTarget.blockPos : null;
    }

    /** Returns the position of the primary block being mined, or null. */
    public BlockPos getDelayedDestroyPos() {
        return delayedDestroy != null ? delayedDestroy.blockPos : null;
    }

    /** True if SilentMine is actively mining or tracking any block. */
    public boolean isMining() {
        return delayedDestroy != null || rebreakTarget != null;
    }

    /** True when delayed-destroy mining needs ownership of the selected slot for a tool swap. */
    public boolean needsToolSwap() {
        if (needDelayedDestroySwapBack) return true;
        if (mc.player == null || mc.level == null) return false;
        if (delayedDestroy == null || !delayedDestroy.isReady()) return false;

        BlockState blockState = mc.level.getBlockState(delayedDestroy.blockPos);
        FindItemResult tool = BlockUtils.findFastestTool(blockState);
        return tool.found() && !tool.isMainHand();
    }

    /** True if SilentMine is actively mining or tracking the given position. */
    public boolean isMining(BlockPos pos) {
        return alreadyBreaking(pos);
    }

    /** Cancels the rebreak / double-mine block if it matches the given position. */
    public void cancelRebreak(BlockPos pos) {
        if (rebreakTarget != null && rebreakTarget.blockPos.equals(pos)) {
            if (!rebreakTarget.beenAir) rebreakTarget.cancelBreaking();
            rebreakTarget = null;
        }
    }

    /** Cancels the rebreak / double-mine block unconditionally. */
    public void cancelRebreak() {
        if (rebreakTarget != null) {
            if (!rebreakTarget.beenAir) rebreakTarget.cancelBreaking();
            rebreakTarget = null;
        }
    }

    /**
     * Returns the break progress of the primary block (0.0–1.0), or -1 if nothing is being mined.
     * Includes all modifiers: tool, haste, efficiency, water, on-ground.
     * Uses the current game tick for calculation.
     */
    /**
     * True if the primary block has been flagged as ready to break
     * (break packets already sent or progress reached 1.0).
     * During retries, accumulated progress resets to 0 — callers
     * should treat this as still ready / 100%.
     */
    public boolean isPrimaryReady() {
        return delayedDestroy != null && delayedDestroy.timesSendBreakPacket > 0;
    }

    public double getPrimaryProgress() {
        return delayedDestroy != null ? delayedDestroy.getBreakProgress() : -1;
    }

    /**
     * Returns the break progress of the primary block with time-based
     * sub-tick interpolation for smooth rendering. Returns -1 if nothing is being mined.
     */
    public double getPrimaryRenderProgress() {
        return delayedDestroy != null ? delayedDestroy.getRenderProgress() : -1;
    }

    /**
     * Returns the break progress of the double-mine block (0.0–1.0), or -1 if not double-mining.
     * Only returns progress while the block hasn't broken yet (pre-rebreak phase).
     */
    /**
     * True if the double-mine block has been flagged as ready.
     */
    public boolean isDoubleMineReady() {
        return isDoubleMining() && rebreakTarget.timesSendBreakPacket > 0;
    }

    public double getDoubleMineProgress() {
        return isDoubleMining() ? rebreakTarget.getBreakProgress() : -1;
    }

    /** Returns the break progress tracked for the active rebreak block, or -1 if there is none. */
    public double getRebreakProgress() {
        return isRebreakReady() ? rebreakTarget.getBreakProgress() : -1;
    }

    /**
     * Returns the break progress of the double-mine block with time-based
     * sub-tick interpolation for smooth rendering. Returns -1 if not double-mining.
     */
    public double getDoubleMineRenderProgress() {
        return isDoubleMining() ? rebreakTarget.getRenderProgress() : -1;
    }

    /**
     * Returns the initial block state of the primary mining target, or null.
     * Useful for rendering the block shape even after it becomes air.
     */
    public BlockState getPrimaryInitialState() {
        return delayedDestroy != null ? delayedDestroy.initialState : null;
    }

    /**
     * Returns the initial block state of the double-mine target, or null.
     */
    public BlockState getDoubleMineInitialState() {
        return isDoubleMining() ? rebreakTarget.initialState : null;
    }

    /**
     * Returns the double-mine threshold setting (0.0–1.0).
     * The DM block will be considered "done" when it reaches this progress.
     */
    public double getDoubleMineThreshold() {
        return doubleMineThreshold.get();
    }

    public void silentBreakBlock(BlockPos pos, double priority) {
        silentBreakBlock(pos, Direction.UP, priority);
    }

    public void silentBreakBlock(BlockPos blockPos, Direction direction, double priority) {
        if (!isEnabled()) return;
        if (mc.player == null || mc.level == null) return;
        if (mc.player.getAbilities().instabuild) return;
        if (blockPos == null || alreadyBreaking(blockPos)) return;
        if (!BlockUtils.canBreak(blockPos, mc.level.getBlockState(blockPos))) return;
        if (!inBreakRange(blockPos)) return;

        if (delayedDestroy == null) {
            boolean willResetPrimary = rebreakTarget != null && !isRebreakReady();
            if (willResetPrimary && rebreakTarget.priority < priority) return;

            delayedDestroy = new MineTarget(blockPos, direction, priority, false);
            delayedDestroy.startBreaking(true);

            if (willResetPrimary) {
                rebreakTarget.startBreaking(false);
            }
        }

        if (alreadyBreaking(blockPos)) return;

        if (doubleMine.get()) {
            if (rebreakTarget != null && delayedDestroy != null
                    && (priority >= rebreakTarget.priority || isRebreakReady())) {
                if (delayedDestroy.getBreakProgress() <= 0.8) {
                    rebreakTarget = null;
                }
            }

            if (rebreakTarget == null) {
                rebreakTarget = new MineTarget(blockPos, direction, priority, true);
                rebreakTarget.startBreaking(false);
            }
        }
    }

    // ─── Event handlers ──────────────────────────────────────────

    @SubscribeEvent
    private void onStartBreakingBlock(StartBreakingBlockEvent event) {
        if (mc.player != null && mc.player.getAbilities().instabuild) return;
        event.cancel();
        BlockPos pos = event.getBlockPos();
        Direction dir = event.getDirection();

        if (queueing.get() && passesQueueFilter(mc.level.getBlockState(pos))) {
            // If a slot is free, skip the queue and start mining immediately
            boolean primaryFree = delayedDestroy == null;
            boolean secondaryFree = doubleMine.get() && rebreakTarget == null;
            if (primaryFree || secondaryFree) {
                silentBreakBlock(pos, dir, 100f);
            } else {
                enqueueBreak(pos, dir, 100f);
            }
        } else {
            silentBreakBlock(pos, dir, 100f);
        }
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        if (mc.level == null) return;

        // Instant rebreak: fire actual break packets from the render thread at
        // ~30 attempts/sec so the server processes the break promptly instead
        // of being capped by the 20 Hz tick rate.
        tickInstantRebreakRender();

        if (!render.get()) return;

        // SHADER render mode: redirect this module's draws into the WireframeBloom FBO
        // so the box outline gets replaced by a soft glow halo on composite.
        boolean useShader = renderMode.get() == RenderMode.SHADER && shaderGlow.get();
        if (useShader) {
            RenderUtils.flushPendingBatches();
            WireframeBloom.get().begin();
        }

        // Rebreak target (fully mined, awaiting re-place)
        if (isRebreakReady() && rebreakRender.get()) {
            renderRebreakBlock(rebreakTarget.blockPos);
        }

        // Primary block being mined — time-based interpolation for smooth animation
        if (delayedDestroy != null) {
            double progress = Math.min(delayedDestroy.getRenderProgress(), 1.0);
            renderBlock(delayedDestroy.blockPos, progress);
        }

        // Double-mine block (not yet broken) — scale progress by threshold
        if (isDoubleMining()) {
            double threshold = doubleMineThreshold.get();
            double raw = rebreakTarget.getRenderProgress();
            double progress = threshold > 0 ? Math.min(raw / threshold, 1.0) : Math.min(raw, 1.0);
            renderBlock(rebreakTarget.blockPos, progress);
        }

        // Queue render — static border only (no progress animation)
        if (!queuedBlocks.isEmpty() || !activeQueuedBlocks.isEmpty()) {
            for (QueuedBlock queued : queuedBlocks.values()) {
                if (alreadyBreaking(queued.blockPos)) continue;
                BlockState state = mc.level.getBlockState(queued.blockPos);
                if (state.isAir()) continue;
                renderBorder(queued.blockPos);
            }
            for (QueuedBlock queued : activeQueuedBlocks.values()) {
                if (alreadyBreaking(queued.blockPos)) continue;
                BlockState state = mc.level.getBlockState(queued.blockPos);
                if (state.isAir()) continue;
                renderBorder(queued.blockPos);
            }
        }

        if (useShader) {
            RenderUtils.flushPendingBatches();
            WireframeBloom.get().end();
            WireframeBloom.get().requestComposite(
                    shaderGlowRadius.get(),
                    shaderGlowIntensity.get(),
                    shaderGlowFalloff.get());
        }
    }

    private AABB getBlockBox(BlockPos pos) {
        VoxelShape shape = mc.level.getBlockState(pos).getShape(mc.level, pos);
        return (shape == null || shape.isEmpty())
                ? new AABB(pos)
                : shape.bounds().move(pos);
    }

    private void renderBorder(BlockPos pos) {
        if (renderMode.get() == RenderMode.SHADER) return; // static border belongs to BOX mode only
        int bAlpha = borderAlpha.get();
        if (bAlpha <= 0) return;
        AABB fullBox = getBlockBox(pos);
        RenderUtils.drawBoxOutline(fullBox, RenderUtils.withAlpha(borderColor.get(), bAlpha), borderWidth.get());
    }

    private void renderBlock(BlockPos pos, double progress) {
        AABB fullBox = getBlockBox(pos);
        boolean shaderMode = renderMode.get() == RenderMode.SHADER;

        // Static full-size border outline (BOX mode only)
        if (!shaderMode) {
            int bAlpha = borderAlpha.get();
            if (bAlpha > 0) {
                RenderUtils.drawBoxOutline(fullBox, RenderUtils.withAlpha(borderColor.get(), bAlpha), borderWidth.get());
            }
        }

        // Animated inner box (fill + outline) with gradient color
        AABB box = applyAnimation(fullBox, progress);
        int color = lerpColor(renderStartColor.get(), renderEndColor.get(), progress);

        int fillAlpha = renderFillAlpha.get();
        int lineAlpha = renderLineAlpha.get();

        if (!shaderMode && fillAlpha > 0) {
            RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(color, fillAlpha));
        }
        if (lineAlpha > 0) {
            RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(color, lineAlpha), renderLineWidth.get());
        }
    }

    private void renderRebreakBlock(BlockPos pos) {
        AABB fullBox = getBlockBox(pos);
        boolean shaderMode = renderMode.get() == RenderMode.SHADER;

        // Same border as main render (BOX mode only)
        if (!shaderMode) {
            int bAlpha = borderAlpha.get();
            if (bAlpha > 0) {
                RenderUtils.drawBoxOutline(fullBox, RenderUtils.withAlpha(borderColor.get(), bAlpha), borderWidth.get());
            }
        }

        // Same animation + color gradient at progress=1.0, but with rebreak-specific fill alpha
        AABB box = applyAnimation(fullBox, 1.0);
        int color = lerpColor(renderStartColor.get(), renderEndColor.get(), 1.0);

        int fillAlpha = rebreakFillAlpha.get();
        if (!shaderMode && fillAlpha > 0) {
            RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(color, fillAlpha));
        }

        int lineAlpha = renderLineAlpha.get();
        if (lineAlpha > 0) {
            RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(color, lineAlpha), renderLineWidth.get());
        }
    }

    private AABB applyAnimation(AABB box, double progress) {
        return switch (renderAnimation.get()) {
            case GROW -> scaleBox(box, progress);
            case SHRINK -> scaleBox(box, 1.0 - progress);
            case SMOOTH -> {
                double t = progress < 0.5
                        ? 4 * progress * progress * progress
                        : 1 - Math.pow(-2 * progress + 2, 3) / 2;
                yield scaleBox(box, t);
            }
            case NONE -> box;
        };
    }

    private static AABB scaleBox(AABB box, double scale) {
        if (scale >= 1.0) return box;
        if (scale <= 0.0) scale = 0.001;
        double cx = (box.minX + box.maxX) / 2;
        double cy = (box.minY + box.maxY) / 2;
        double cz = (box.minZ + box.maxZ) / 2;
        double hw = (box.maxX - box.minX) / 2 * scale;
        double hh = (box.maxY - box.minY) / 2 * scale;
        double hd = (box.maxZ - box.minZ) / 2 * scale;
        return new AABB(cx - hw, cy - hh, cz - hd, cx + hw, cy + hh, cz + hd);
    }

    private static int lerpColor(int from, int to, double t) {
        int r1 = (from >> 16) & 0xFF, g1 = (from >> 8) & 0xFF, b1 = from & 0xFF;
        int r2 = (to >> 16) & 0xFF, g2 = (to >> 8) & 0xFF, b2 = to & 0xFF;
        int r = (int) (r1 + (r2 - r1) * t);
        int g = (int) (g1 + (g2 - g1) * t);
        int b = (int) (b1 + (b2 - b1) * t);
        return (r << 16) | (g << 8) | b;
    }


    /** True when a double-mine block is active and hasn't broken yet. */
    private boolean isDoubleMining() {
        return rebreakTarget != null && !rebreakTarget.beenAir;
    }

    /**
     * Render-driven rebreak attempt loop for Aggressive mode.
     * Sends real STOP+ABORT break packets at ~30 PPS (capped to one attempt
     * per ~33 ms) so the server actually processes the break, free of the
     * 20 Hz tick cap. Instant/Auto-not-phased stay on the tick handler.
     */
    private void tickInstantRebreakRender() {
        if (!isEnabled()) return;
        if (mc.player == null || mc.level == null || mc.gameMode == null) return;
        if (!useAggressiveRebreak()) return;
        if (rebreakTarget == null || !rebreakTarget.isReady()) return;
        if (!inBreakRange(rebreakTarget.blockPos)) return;

        long now = System.currentTimeMillis();
        long interval = INSTANT_REBREAK_INTERVAL_MS;
        // Throttle down while the player is consuming food/drink so we don't
        // race the eating animation off and cancel it.
        if (isEatingOrDrinking()) interval += INSTANT_REBREAK_EATING_EXTRA_MS;
        if (lastInstantRebreakMs != -1 && now - lastInstantRebreakMs < interval) return;
        lastInstantRebreakMs = now;

        BlockState blockState = mc.level.getBlockState(rebreakTarget.blockPos);
        FindItemResult tool = blockState.isAir()
                ? BlockUtils.findFastestToolHotbar(blockState)
                : BlockUtils.findFastestTool(blockState);

        EventBus.get().post(new SilentMineFinishedEvent.Pre(rebreakTarget.blockPos, true));

        boolean didSwap = tool.found() && SwapManager.get().beginSwap(tool, true);
        try {
            rebreakTarget.tryBreak();
        } finally {
            if (didSwap) {
                SwapManager.get().endSwap(true);
            }
        }
    }

    /** True when the rebreak block has broken and is awaiting re-placement. */
    private boolean isRebreakReady() {
        return rebreakTarget != null && rebreakTarget.beenAir;
    }

    /** True when the local player is mid-consume on a food or drink item. */
    private boolean isEatingOrDrinking() {
        if (mc.player == null || !mc.player.isUsingItem()) return false;
        ItemStack using = mc.player.getUseItem();
        if (using == null || using.isEmpty()) return false;
        return using.get(DataComponents.FOOD) != null;
    }

    /**
     * Resolves whether the aggressive (render-thread, 30 PPS) rebreak path
     * should be used right now, based on the configured mode. In Auto we
     * prefer Instant and only escalate to Aggressive when our feet are
     * phased inside a block (e.g. trapped, need to escape ASAP).
     */
    private boolean useAggressiveRebreak() {
        RebreakMode mode = rebreakMode.get();
        if (mode == RebreakMode.AGGRESSIVE) return true;
        if (mode == RebreakMode.AUTO) return feetPhasedInBlock();
        return false;
    }

    /** True when the player's feet are clipping into a collidable block. */
    private boolean feetPhasedInBlock() {
        if (mc.player == null || mc.level == null) return false;
        AABB box = mc.player.getBoundingBox().deflate(0.001);
        // Limit to the bottom ~half of the bounding box ("feet").
        AABB feet = new AABB(box.minX, box.minY, box.minZ,
                box.maxX, Math.min(box.minY + 0.5, box.maxY), box.maxZ);
        BlockPos min = BlockPos.containing(feet.minX, feet.minY, feet.minZ);
        BlockPos max = BlockPos.containing(feet.maxX, feet.maxY, feet.maxZ);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockState state = mc.level.getBlockState(pos);
            VoxelShape shape = state.getCollisionShape(mc.level, pos);
            if (shape.isEmpty()) continue;
            for (AABB shapeBox : shape.toAabbs()) {
                if (shapeBox.move(pos).intersects(feet)) return true;
            }
        }
        return false;
    }

    private boolean inBreakRange(BlockPos blockPos) {
        if (mc.player == null) return false;
        double rangeSq = range.get() * range.get();
        return new AABB(blockPos).distanceToSqr(mc.player.getEyePosition()) <= rangeSq;
    }

    private boolean alreadyBreaking(BlockPos blockPos) {
        return (rebreakTarget != null && blockPos.equals(rebreakTarget.blockPos))
                || (delayedDestroy != null && blockPos.equals(delayedDestroy.blockPos));
    }

    // ─── Queue ───────────────────────────────────────────────────

    /**
     * Checks if the given block state passes the queue whitelist/blacklist filter.
     */
    private boolean passesQueueFilter(BlockState state) {
        if (state == null || state.isAir()) return false;
        BlockWhitelistMode mode = queueingMode.get();
        if (mode == BlockWhitelistMode.ALL) return true;

        Set<Block> blocks = queueingBlocks.get();
        if (blocks == null || blocks.isEmpty()) return mode != BlockWhitelistMode.WHITELIST;

        boolean contains = blocks.contains(state.getBlock());
        return mode == BlockWhitelistMode.WHITELIST ? contains : !contains;
    }

    /**
     * Enqueues a block for future mining if it passes the queue filter and isn't
     * already queued or actively being broken.
     */
    private void enqueueBreak(BlockPos blockPos, Direction direction, double priority) {
        if (mc.level == null || mc.player == null || blockPos == null) return;
        if (!BlockUtils.canBreak(blockPos, mc.level.getBlockState(blockPos))) return;
        if (!inBreakRange(blockPos)) return;

        BlockPos immutable = blockPos.immutable();
        if (alreadyBreaking(immutable)) return;
        if (queuedBlocks.containsKey(immutable)) return;
        if (activeQueuedBlocks.containsKey(immutable)) return;

        queuedBlocks.put(immutable, new QueuedBlock(immutable, direction, priority));
    }

    /**
     * Processes the queue each tick — feeds blocks into silentBreakBlock as slots become free.
     * At most one new block is started per tick to avoid packet spam.
     */
    private void processQueue() {
        if (!queueing.get()) {
            if (!queuedBlocks.isEmpty()) clearQueue();
            return;
        }

        cleanupActiveQueuedBlocks();

        if (queuedBlocks.isEmpty()) return;

        // Only start a new block from the queue if we have a free slot
        boolean primaryFree = delayedDestroy == null;
        boolean secondaryFree = doubleMine.get() && rebreakTarget == null;
        if (!primaryFree && !secondaryFree) return;

        int started = 0;
        Iterator<Map.Entry<BlockPos, QueuedBlock>> it = queuedBlocks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, QueuedBlock> entry = it.next();
            QueuedBlock queued = entry.getValue();

            // Prune stale entries
            BlockState state = mc.level.getBlockState(queued.blockPos);
            if (state.isAir() || !BlockUtils.canBreak(queued.blockPos, state)) {
                it.remove();
                continue;
            }
            if (!inBreakRange(queued.blockPos)) {
                it.remove();
                continue;
            }

            // Try to start breaking this block
            it.remove();
            activeQueuedBlocks.put(queued.blockPos, queued);
            silentBreakBlock(queued.blockPos, queued.direction, queued.priority);

            if (alreadyBreaking(queued.blockPos)) {
                started++;
                // Stop when both slots filled or started 2 this tick
                if (started >= 2 || (delayedDestroy != null && rebreakTarget != null)) break;
            } else {
                // silentBreakBlock didn't pick it up — remove from active
                activeQueuedBlocks.remove(queued.blockPos);
            }
        }
    }

    /**
     * Re-enqueues active queue blocks that are no longer being broken
     * (e.g. got displaced by a manual break). Removes completed ones.
     */
    private void cleanupActiveQueuedBlocks() {
        Iterator<Map.Entry<BlockPos, QueuedBlock>> it = activeQueuedBlocks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, QueuedBlock> entry = it.next();
            BlockPos pos = entry.getKey();
            QueuedBlock queued = entry.getValue();

            if (alreadyBreaking(pos)) continue;

            it.remove();
            BlockState state = mc.level.getBlockState(pos);
            if (state.isAir() || !BlockUtils.canBreak(pos, state)) continue;

            // Re-enqueue for another attempt
            queuedBlocks.put(pos, queued);
        }
    }

    /** Clears the entire mining queue. */
    private void clearQueue() {
        queuedBlocks.clear();
        activeQueuedBlocks.clear();
    }

    /** Returns true if the given position is queued or actively owned by the queue. */
    public boolean isQueued(BlockPos pos) {
        if (pos == null) return false;
        return queuedBlocks.containsKey(pos) || activeQueuedBlocks.containsKey(pos);
    }

    // ─── Utilities ───────────────────────────────────────────────

    /**
     * Opens a prediction sequence and immediately closes it, returning the id.
     * Closing prevents {@code isPredicting} from staying permanently true, which
     * would cause stale predictions and rubberband via {@code syncBlockState}.
     */
    private int getSeq() {
        BlockStatePredictionHandler handler = mc.level.getBlockStatePredictionHandler();
        int seq = handler.startPredicting().currentSequence();
        handler.close();
        return seq;
    }

    // ═════════════════════════════════════════════════════════════
    //  QueuedBlock — a block waiting in the mining queue
    // ═════════════════════════════════════════════════════════════

    private static class QueuedBlock {
        final BlockPos blockPos;
        final Direction direction;
        final double priority;

        QueuedBlock(BlockPos blockPos, Direction direction, double priority) {
            this.blockPos = blockPos;
            this.direction = direction;
            this.priority = priority;
        }
    }

    // ─── Debuggable ────────────────────────────────────────────

    public java.util.List<DebugEntry> getDebugEntries() {
        var entries = new java.util.ArrayList<DebugEntry>();
        if (delayedDestroy != null) {
            entries.add(new DebugEntry("Primary", delayedDestroy.blockPos.toShortString(), 0xFF4FC3F7));
            entries.add(new DebugEntry("  Progress", String.format(java.util.Locale.US, "%.1f%%", delayedDestroy.getBreakProgress() * 100)));
            entries.add(new DebugEntry("  Packets Sent", String.valueOf(delayedDestroy.timesSendBreakPacket)));
            entries.add(new DebugEntry("  Ready", delayedDestroy.isReady() ? "yes" : "no", delayedDestroy.isReady() ? 0xFF00FF00 : 0xFFFF8800));
        } else {
            entries.add(new DebugEntry("Primary", "none", 0xFF888888));
        }
        if (rebreakTarget != null) {
            String label = rebreakTarget.beenAir ? "Rebreak" : "Double Mine";
            entries.add(new DebugEntry(label, rebreakTarget.blockPos.toShortString(), 0xFFFFA726));
            entries.add(new DebugEntry("  Progress", String.format(java.util.Locale.US, "%.1f%%", rebreakTarget.getBreakProgress() * 100)));
            entries.add(new DebugEntry("  Packets Sent", String.valueOf(rebreakTarget.timesSendBreakPacket)));
            entries.add(new DebugEntry("  BeenAir", String.valueOf(rebreakTarget.beenAir)));
        }
        if (!queuedBlocks.isEmpty()) {
            entries.add(new DebugEntry("Queue Size", String.valueOf(queuedBlocks.size()), 0xFFFF80FF));
        }
        entries.add(new DebugEntry("Mode", rebreakMode.get().name()));
        if (useAggressiveRebreak()) {
            entries.add(new DebugEntry("Aggressive", "active", 0xFFFF4444));
        }
        return entries;
    }

    // ═════════════════════════════════════════════════════════════
    //  MineTarget — represents a single block being silently mined
    // ═════════════════════════════════════════════════════════════

    private class MineTarget {
        final BlockPos blockPos;
        final Direction direction;
        final double priority;
        final boolean isRebreak;
        final boolean fromQueue;
        final BlockState initialState;

        boolean beenAir;
        int timesSendBreakPacket;
        int ticksHeldPickaxe;

        private double accumulatedProgress;   // tick-by-tick accumulated break progress
        private float lastTickDelta;           // break-delta on the most recent tick (for render interpolation)
        private long lastTickNanos;            // wall-clock time of last tickProgress() call
        private int lastSequenceId = -1;

        MineTarget(BlockPos blockPos, Direction direction, double priority, boolean isRebreak) {
            this.blockPos = blockPos;
            this.direction = direction;
            this.priority = priority;
            this.isRebreak = isRebreak;
            this.fromQueue = activeQueuedBlocks.containsKey(blockPos);
            this.initialState = mc.level.getBlockState(blockPos);
        }

        boolean isReady() {
            if (!BlockUtils.canBreak(blockPos) && !mc.level.getBlockState(blockPos).isAir()) {
                return false;
            }
            double threshold;
            if (!isRebreak) {
                threshold = 1.0;
            } else if (!beenAir) {
                threshold = doubleMineThreshold.get();
            } else {
                threshold = 0.7;
            }
            return getBreakProgress() >= threshold || timesSendBreakPacket > 0;
        }

        void startBreaking(boolean isDelayedDestroy) {
            ticksHeldPickaxe = 0;
            timesSendBreakPacket = 0;
            lastSequenceId = -1;
            accumulatedProgress = 0;
            lastTickDelta = 0;

            if (isDelayedDestroy && isRebreakReady()) {
                rebreakTarget = null;
            }

            // For single-block mining, check if the block can be insta-broken.
            // Use the same 6-packet sequence but with the correct tool already
            // instant-swapped so the server's STOP handler sees getDestroyProgress
            // >= 0.7 and breaks immediately.  This keeps the server state machine
            // consistent (destroyPos, hasDelayedDestroy, isDestroyingBlock) while
            // still getting an instant break.
            if (isDelayedDestroy) {
                BlockState state = mc.level.getBlockState(blockPos);
                if (!state.isAir()) {
                    FindItemResult tool = findBestTool(state);
                    int toolSlot = tool.found() ? tool.slot() : mc.player.getInventory().getSelectedSlot();

                    Freecam freecam = Freecam.get();
                    boolean inFreecam = freecam != null && freecam.isEnabled();
                    boolean onGround = inFreecam || mc.player.onGround();
                    float speed = BlockUtils.getBlockBreakingSpeed(toolSlot, state, onGround);

                    ItemStack toolStack = (toolSlot >= 0 && toolSlot < mc.player.getInventory().getContainerSize())
                            ? mc.player.getInventory().getItem(toolSlot)
                            : mc.player.getMainHandItem();

                    float breakDelta = BlockUtils.getBreakDelta(speed, state, blockPos, toolStack);

                    if (breakDelta * 0.7f >= 1.0f) {
                        // Instabreak: instant-swap + 3-packet sequence + swap back.
                        // Hardness-0 blocks break on the START packet via the server's
                        // instabreak path, so we only need STOP, START, STOP once.
                        boolean didSwap = tool.found() && SwapManager.get().beginSwap(tool, true);
                        try {
                            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
                            sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK);
                            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
                        } finally {
                            if (didSwap) SwapManager.get().endSwap(true);
                        }
                        return;
                    }
                }
            }

            // STOP+START+STOP × 2  —  matches Meteor's packet sequence
            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
            sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK);
            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);

            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
            sendAction(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK);
            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
        }

        /** Sends STOP + ABORT to attempt breaking the block. */
        void tryBreak() {
            sendAction(ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK);
            sendAction(ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK);
            timesSendBreakPacket++;
        }

        void cancelBreaking() {
            sendAbort(lastSequenceId);
            sendAbort(getSeq());
        }

        /**
         * Accumulates one tick's worth of break progress using the player's
         * current state (on-ground, underwater, etc.).  Must be called once
         * per game tick so that state changes only affect the rate going
         * forward instead of retroactively recalculating existing progress.
         */
        void tickProgress() {
            if (mc.player == null || mc.level == null) return;

            BlockState liveState = mc.level.getBlockState(blockPos);
            BlockState state = liveState.isAir() ? initialState : liveState;

            FindItemResult tool = findBestTool(state);
            int toolSlot = tool.found() ? tool.slot() : mc.player.getInventory().getSelectedSlot();

            Freecam freecam = Freecam.get();
            boolean inFreecam = freecam != null && freecam.isEnabled();
            boolean onGround = inFreecam || mc.player.onGround() || (willBeOnGround() && !isRebreak);
            float speed = BlockUtils.getBlockBreakingSpeed(toolSlot, state, onGround);

            ItemStack toolStack = (toolSlot >= 0 && toolSlot < mc.player.getInventory().getContainerSize())
                    ? mc.player.getInventory().getItem(toolSlot)
                    : mc.player.getMainHandItem();

            lastTickDelta = BlockUtils.getBreakDelta(speed, state, blockPos, toolStack);
            accumulatedProgress = Math.min(accumulatedProgress + lastTickDelta, 1.0);
            lastTickNanos = System.nanoTime();
        }

        double getBreakProgress() {
            return accumulatedProgress;
        }

        /**
         * Returns accumulated break progress with time-based sub-tick
         * interpolation.  Uses wall-clock nanos elapsed since the last
         * game tick to produce a smooth value at any frame rate.
         */
        double getRenderProgress() {
            if (lastTickNanos == 0) return accumulatedProgress;
            double elapsed = (System.nanoTime() - lastTickNanos) / 50_000_000.0; // fraction of a tick (50ms)
            double fractional = Math.max(0, Math.min(elapsed, 1.0));
            return Math.min(accumulatedProgress + lastTickDelta * fractional, 1.0);
        }

        private boolean willBeOnGround() {
            AABB bbox = mc.player.getBoundingBox();
            double feetY = bbox.minY;
            AABB groundBox = new AABB(bbox.minX, feetY - 0.2, bbox.minZ, bbox.maxX, feetY, bbox.maxZ);

            for (BlockPos pos : BlockUtils.iterate(groundBox)) {
                BlockState blockState = mc.level.getBlockState(pos);
                if (!blockState.isSolidRender()) continue;
                double dist = feetY - (pos.getY() + 1.0);
                if (dist >= 0 && dist < Math.abs(mc.player.getDeltaMovement().y * 2)) {
                    return true;
                }
            }
            return false;
        }

        private FindItemResult findBestTool(BlockState state) {
            if (state.requiresCorrectToolForDrops()) {
                FindItemResult res = BlockUtils.findFastestToolHotbar(state);
                if (res.found()) return res;
            }

            int bestSlot = -1;
            float bestSpeed = 1.0f;
            for (int i = 0; i < 9; i++) {
                ItemStack stack = mc.player.getInventory().getItem(i);
                float spd = stack.getDestroySpeed(state);
                if (spd > bestSpeed) {
                    bestSpeed = spd;
                    bestSlot = i;
                }
            }

            if (bestSlot != -1) {
                ItemStack target = mc.player.getInventory().getItem(bestSlot);
                FindItemResult res = InventoryUtil.findInHotbar(s -> s == target);
                if (res.found()) return res;
            }

            return BlockUtils.findFastestTool(state);
        }

        private void sendAction(ServerboundPlayerActionPacket.Action action) {
            int seq = getSeq();
            mc.getConnection().send(new ServerboundPlayerActionPacket(action, blockPos, direction, seq));
            lastSequenceId = seq;
        }

        private void sendAbort(int seq) {
            if (seq < 0) return;
            mc.getConnection().send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, blockPos, direction, seq));
            lastSequenceId = seq;
        }
    }
}
