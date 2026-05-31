package me.hackware.client.systems.modules.categories.world;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.PacketManager;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.InventoryUtil.FindItemResult;
import me.hackware.api.util.LitematicaSchematics;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.categories.client.Placements;
import me.hackware.client.systems.modules.categories.player.SilentMine;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CaveVinesPlantBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RodBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * Prints Litematica schematics using the AirPlace placement manager.
 * <p>
 * Batch size, batch window, and per-block retry delay are read from the
 * {@link Placements} module — they are not duplicated here.
 */
public class Printer extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static Printer INSTANCE;
    public static Printer get() { return INSTANCE; }

    // ═══════════════════════════════════════════════════════════
    //  Settings
    // ═══════════════════════════════════════════════════════════

    public final NumberSetting<Double> range = addSettings(new NumberSetting<>("Range", "Scan radius around you for schematic blocks", 5.0).min(0.5).max(10.0).step(0.5));
    public final BooleanSetting pauseInteraction = addSettings(new BooleanSetting("Pause", "Pause while eating, using items, or browsing a container", true));
    public final BooleanSetting onlyVisible = addSettings(new BooleanSetting("Visible", "Only print layers currently shown in Litematica rendering layers (hidden layers are skipped until shown)", true));
    public final NumberSetting<Integer> maxBatchVariety = addSettings(new NumberSetting<>("Swap Limit", "Maximum different item types to silent-swap from inventory per tick (hotbar items do not count)", 5).min(1).max(9).step(1));
    public final BooleanSetting rotateWhileMoving = addSettings(new BooleanSetting("Rotate While Moving", "Allow rotation-based placements while moving (can cause rubberbanding on some servers)", false));

    public final SettingGroup interaction = addSettings(new SettingGroup("Interaction", "Settings related to right-click interactions").toggleable().defaultValue(true));
    public final BooleanSetting syncTrapdoorState = interaction.addSettings(new BooleanSetting("SyncTrapdoors", "Toggles trapdoors after placement to match the schematic open/closed state", true));
    public final BooleanSetting stripLogs = interaction.addSettings(new BooleanSetting("StripLogs", "When a stripped log is needed but unavailable, place the unstripped variant and strip it with an axe", true));

    private final SettingGroup sgRender = addSettings(new SettingGroup("Render", "Render boxes for pending placements").toggleable().defaultValue(true));
    public final NumberSetting<Integer> fillOpacity = sgRender.addSettings(new NumberSetting<>("FillOpacity", "Alpha for filled box render", 25).min(0).max(255));
    public final NumberSetting<Integer> outlineOpacity = sgRender.addSettings(new NumberSetting<>("OutlineOpacity", "Alpha for outline render", 180).min(0).max(255));
    public final ColorSetting colorRange = sgRender.addSettings(new ColorSetting("Range Color", "Color for blocks in scan range", 0x00AAFF).toggleable().defaultEnabled(true));
    public final ColorSetting colorBatch = sgRender.addSettings(new ColorSetting("Batch Color", "Color for blocks queued in the next batch", 0x55FF55).toggleable().defaultEnabled(true));
    public final ColorSetting colorActive = sgRender.addSettings(new ColorSetting("Active Color", "Color for blocks being actively placed", 0xFFAA00).toggleable().defaultEnabled(true));

    // ═══════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════

    private final List<Target> targets = new ArrayList<>();
    private final Set<BlockPos> targetPositions = new HashSet<>();
    private final Map<BlockPos, Long> lastPlacementAttemptMs = new HashMap<>();
    private final Map<BlockPos, Long> lastTrapdoorToggleAttemptMs = new HashMap<>();
    private final Map<BlockPos, PendingStrip> pendingStrips = new HashMap<>();
    private final ArrayDeque<Long> placementTimestamps = new ArrayDeque<>();
    private final List<BlockPos> nextBatchPreview = new ArrayList<>();
    private final List<BlockPos> activeBatch = new ArrayList<>();
    private final Map<Item, FindItemResult> hotbarCache = new HashMap<>();

    private boolean warnedMissing;
    private boolean warnedHooks;

    // ═══════════════════════════════════════════════════════════
    //  Constructor
    // ═══════════════════════════════════════════════════════════

    public Printer() {
        super("Printer", "Prints Litematica schematics using the placements engine", Category.WORLD);
        INSTANCE = this;
    }

    // ═══════════════════════════════════════════════════════════
    //  Lifecycle
    // ═══════════════════════════════════════════════════════════

    @Override
    protected void onDisable() {
        targets.clear();
        targetPositions.clear();
        nextBatchPreview.clear();
        activeBatch.clear();
        placementTimestamps.clear();
        lastPlacementAttemptMs.clear();
        lastTrapdoorToggleAttemptMs.clear();
        pendingStrips.clear();
        hotbarCache.clear();
    }

    @Override
    public String getInfoString() {
        return getBlocksPerSecond() + " bps";
    }

    // ═══════════════════════════════════════════════════════════
    //  Tick handler
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        if (mc.player == null || mc.level == null) return;

        if (!LitematicaSchematics.isInstalled()) {
            if (!warnedMissing) {
                info("&cLitematica is not installed.");
                warnedMissing = true;
            }
            targets.clear();
            return;
        }

        if (!LitematicaSchematics.isAvailable()) {
            if (!warnedHooks) {
                info("&eLitematica detected but hooks failed to initialize. Check logs.");
                warnedHooks = true;
            }
            targets.clear();
            return;
        }

        if (pauseInteraction.get() && (isTryingToUse() || mc.screen instanceof AbstractContainerScreen<?>)) {
            targets.clear();
            return;
        }

        nextBatchPreview.clear();
        activeBatch.clear();

        collectTargets();
        if (targets.isEmpty()) return;

        // Clean up stale entries
        if (!lastPlacementAttemptMs.isEmpty()) {
            lastPlacementAttemptMs.keySet().removeIf(pos -> !targetPositions.contains(pos));
        }
        if (!lastTrapdoorToggleAttemptMs.isEmpty()) {
            lastTrapdoorToggleAttemptMs.keySet().removeIf(pos -> !targetPositions.contains(pos));
        }

        // Read placement limits from the Limiter API
        PacketManager lim = PacketLimits.get().interactionLimiter;
        int burstSize = lim.getLimit();
        int blockRetryDelay = Placements.get().blockPlacePerBlockCooldown.get();
        long nowMs = System.currentTimeMillis();
        boolean moving = isMoving();

        hotbarCache.clear();

        // Query the limiter for current budget
        boolean canPlace = lim.canConsume();
        int previewBudget = burstSize;
        int placeBudget = canPlace ? lim.getRemaining() : 0;
        int swapCount = 0;
        int placedThisTick = 0;
        int attemptedThisTick = 0;

        // Process pending axe strips before placements — each strip costs 1 from the budget
        if (stripLogs.get() && canPlace && placeBudget > 0) {
            int stripped = processStrippingQueue(nowMs, placeBudget);
            placeBudget -= stripped;
            attemptedThisTick += stripped;
            placedThisTick += stripped;
        }

        // Only ONE silent rotation packet can be sent per game tick — the
        // RotationManager caps silent PosRot dispatch to 1/tick to avoid
        // tripping anti-cheat movement-packet budgets. If we place a second
        // directional bucket with a *different* facing in the same tick, its
        // rotation packet is dropped and the server validates that placement
        // against the previously-sent angle — or, when Sprint's movement
        // rotation owns the outgoing packets between placement ticks, against
        // the sprint yaw — producing wrongly-oriented blocks (e.g. stairs).
        // Track the single angle we commit to this tick and defer any
        // differently-rotated directional bucket to a later tick.
        RotationHint sentSilentHint = null;
        boolean silentSentThisTick = false;

        int idx = 0;
        while (idx < targets.size() && previewBudget > 0) {
            Target first = targets.get(idx);
            BlockState targetState = first.state();
            BlockPos pos = first.pos();
            BlockState currentState = mc.level.getBlockState(pos);

            // Already correct
            if (currentState.equals(targetState)) {
                lastPlacementAttemptMs.remove(pos);
                lastTrapdoorToggleAttemptMs.remove(pos);
                idx++;
                continue;
            }

            // Trapdoor toggle mismatch
            if (isTrapdoorToggleMismatch(currentState, targetState)) {
                if (canPlace && placeBudget > 0 && !isOnTrapdoorRetryCooldown(pos, nowMs, blockRetryDelay)) {
                    if (toggleTrapdoor(pos, currentState, targetState)) {
                        attemptedThisTick++;
                        placedThisTick++;
                        placeBudget--;
                    }
                    recordTrapdoorToggleAttempt(pos, nowMs, blockRetryDelay);
                }
                idx++;
                continue;
            }

            // Skip air targets (schematic wants air — breaking support not yet implemented)
            if (targetState.isAir()) {
                idx++;
                continue;
            }

            Item originalItem = targetState.getBlock().asItem();
            Item item = originalItem;
            // CaveVinesPlantBlock (vine body segments) have no BlockItem; use glow berries.
            if (item == Items.AIR && targetState.getBlock() instanceof CaveVinesPlantBlock) {
                item = Items.GLOW_BERRIES;
            }
            if (item == Items.AIR || !(item instanceof BlockItem)) { idx++; continue; }
            if (!currentState.canBeReplaced() && !isDoubleSlabMergeCandidate(currentState, targetState)) { idx++; continue; }

            // Find the item in hotbar (or silent-swap from inventory)
            FindItemResult find = hotbarCache.computeIfAbsent(item, key -> InventoryUtil.findInHotbar(stack -> stack.is(key)));
            if (!find.found()) {
                if (swapCount >= maxBatchVariety.get()) break;
                final Item searchItem = item;
                find = InventoryUtil.find(stack -> stack.is(searchItem));
                if (find.found()) {
                    swapCount++;
                    hotbarCache.put(item, find);
                }
            }

            // Stripped log fallback: place unstripped variant, then strip with an axe
            boolean usingUnstrippedFallback = false;
            if (!find.found() && stripLogs.get()) {
                Block unstripped = getUnstrippedVariant(targetState.getBlock());
                if (unstripped != null) {
                    Item unstrippedItem = unstripped.asItem();
                    if (unstrippedItem != Items.AIR && unstrippedItem instanceof BlockItem) {
                        FindItemResult fbFind = hotbarCache.computeIfAbsent(unstrippedItem,
                            key -> InventoryUtil.findInHotbar(stack -> stack.is(key)));
                        if (!fbFind.found()) {
                            if (swapCount < maxBatchVariety.get()) {
                                fbFind = InventoryUtil.find(stack -> stack.is(unstrippedItem));
                                if (fbFind.found()) {
                                    swapCount++;
                                    hotbarCache.put(unstrippedItem, fbFind);
                                }
                            }
                        }
                        if (fbFind.found()) {
                            item = unstrippedItem;
                            find = fbFind;
                            usingUnstrippedFallback = true;
                        }
                    }
                }
            }

            if (!find.found()) { idx++; continue; }

            // Build a batch of placement requests for continuous blocks of the same item+rotation
            RotationHint rotationHint = deriveRotationHint(targetState);
            List<BlockPlacementManager.PlacementRequest> placeBatch = new ArrayList<>();
            List<BlockPos> batchPositions = new ArrayList<>();
            boolean rotationApplied = false;

            // Rod blocks derive their facing from the clicked face, not the
            // player rotation, so they never need a silent rotation packet.
            boolean needsSilentRotation = rotationHint != null
                    && !(targetState.getBlock() instanceof RodBlock);

            // If a different facing already consumed this tick's single silent
            // rotation, skip this whole bucket and let it print next tick —
            // placing it now would orient it against the wrong server-side yaw.
            if (needsSilentRotation && silentSentThisTick
                    && !Objects.equals(rotationHint, sentSilentHint)) {
                int skip = idx;
                while (skip < targets.size()) {
                    Target t = targets.get(skip);
                    if (t.state().getBlock().asItem() != originalItem) break;
                    if (!Objects.equals(deriveRotationHint(t.state()), rotationHint)) break;
                    skip++;
                }
                idx = skip;
                continue;
            }

            int cursor = idx;
            while (cursor < targets.size() && previewBudget > 0) {
                Target t = targets.get(cursor);
                if (t.state().getBlock().asItem() != originalItem) break;
                RotationHint hint = deriveRotationHint(t.state());
                if (!Objects.equals(hint, rotationHint)) break;

                BlockPos p = t.pos();
                BlockState cs = mc.level.getBlockState(p);
                if (cs.equals(t.state())) {
                    lastPlacementAttemptMs.remove(p);
                    cursor++;
                    continue;
                }

                if (isOnRetryCooldown(p, nowMs, blockRetryDelay)) {
                    cursor++;
                    continue;
                }

                if (BlockPlacementManager.get().checkPlacement(item, p, cs, t.state())) {
                    // Cancel SilentMine rebreak at this position so we can print over it
                    SilentMine sm = SilentMine.get();
                    if (sm != null && sm.isEnabled() && sm.isMining(p)) {
                        sm.cancelRebreak(p);
                    }

                    batchPositions.add(p);
                    previewBudget--;

                    if (canPlace && placeBudget > 0) {
                        if (rotationHint != null && moving && !rotateWhileMoving.get()) {
                            cursor++;
                            continue;
                        }

                        placeBatch.add(new BlockPlacementManager.PlacementRequest(p, t.state()));
                        recordPlacementAttempt(p, nowMs, blockRetryDelay);
                        placeBudget--;
                        attemptedThisTick++;
                    }
                }

                cursor++;
            }

            if (!batchPositions.isEmpty()) {
                nextBatchPreview.addAll(batchPositions);

                if (!placeBatch.isEmpty()) {
                    // Apply silent rotation for directional blocks before the batch.
                    // Skip for RodBlocks — they use the clicked face, not player rotation.
                    boolean isRodBlock = targetState.getBlock() instanceof RodBlock;
                    if (rotationHint != null && !isRodBlock) {
                        applySilentRotation(rotationHint);
                        rotationApplied = true;
                        silentSentThisTick = true;
                        sentSilentHint = rotationHint;
                    }

                    List<BlockPos> placed = BlockPlacementManager.get().placeBlocksBatchWithState(placeBatch, item);
                    activeBatch.addAll(placed);
                    placedThisTick += placed.size();
                    for (int i = 0; i < placed.size(); i++) recordPlacement();

                    // Track pending strips for unstripped log fallback
                    if (usingUnstrippedFallback) {
                        Block strippedBlock = targetState.getBlock();
                        Block unstrippedBlock = getUnstrippedVariant(strippedBlock);
                        if (unstrippedBlock != null) {
                            for (BlockPos placedPos : placed) {
                                pendingStrips.put(placedPos.immutable(), new PendingStrip(strippedBlock, unstrippedBlock, nowMs));
                            }
                        }
                    }
                }
            }

            if (rotationApplied) restoreSilentRotation();
            idx = cursor;
        }

        if (placedThisTick == 0) {
            activeBatch.clear();
        }


    }

    // ═══════════════════════════════════════════════════════════
    //  Rendering
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender(Render3DEvent event) {
        if (!sgRender.get()) return;

        int fillAlpha = fillOpacity.get();
        int outlineAlpha = outlineOpacity.get();

        Set<BlockPos> batchSet = nextBatchPreview.isEmpty() ? Collections.emptySet() : new HashSet<>(nextBatchPreview);
        Set<BlockPos> activeSet = activeBatch.isEmpty() ? Collections.emptySet() : new HashSet<>(activeBatch);

        if (colorActive.isEnabled()) {
            int activeRgb = colorActive.get();
            for (BlockPos pos : activeSet) {
                AABB box = new AABB(pos);
                if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(activeRgb, fillAlpha));
                if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(activeRgb, outlineAlpha), 1.5f);
            }
        }

        if (colorBatch.isEnabled()) {
            int batchRgb = colorBatch.get();
            for (BlockPos pos : batchSet) {
                if (activeSet.contains(pos)) continue;
                AABB box = new AABB(pos);
                if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(batchRgb, fillAlpha));
                if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(batchRgb, outlineAlpha), 1.5f);
            }
        }

        if (colorRange.isEnabled()) {
            int rangeRgb = colorRange.get();
            for (Target target : targets) {
                if (batchSet.contains(target.pos())) continue;
                if (activeSet.contains(target.pos())) continue;
                AABB box = new AABB(target.pos());
                if (fillAlpha > 0) RenderUtils.drawBoxFill(box, colorWithAlpha(rangeRgb, fillAlpha));
                if (outlineAlpha > 0) RenderUtils.drawBoxOutline(box, colorWithAlpha(rangeRgb, outlineAlpha), 1.5f);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Target collection
    // ═══════════════════════════════════════════════════════════

    private void collectTargets() {
        targets.clear();
        targetPositions.clear();
        BlockPos origin = mc.player.blockPosition();
        double placeR = range.get();
        int scanR = (int) Math.ceil(placeR);
        Vec3 eyePos = mc.player.getEyePosition();

        double placeSq = placeR * placeR;
        Vec3 look = mc.player.getViewVector(1.0f).normalize();

        for (BlockPos pos : BlockPos.withinManhattan(origin, scanR, scanR, scanR)) {
            int dx = pos.getX() - origin.getX();
            int dy = pos.getY() - origin.getY();
            int dz = pos.getZ() - origin.getZ();
            int distSq = dx * dx + dy * dy + dz * dz;
            boolean inPlaceRange = distSq <= placeSq;

            BlockState targetState = LitematicaSchematics.getSchematicBlockState(pos, onlyVisible.get());
            if (targetState == null) continue;
            if (targetState.isAir()) continue;

            BlockState current = mc.level.getBlockState(pos);
            if (current.equals(targetState)) continue;

            if (isTrapdoorToggleMismatch(current, targetState)) {
                BlockPos immutable = pos.immutable();
                Vec3 center = Vec3.atCenterOf(pos);
                Vec3 toCenter = center.subtract(eyePos);
                double len = toCenter.length();
                double forwardScore = len > 0 ? look.dot(toCenter.scale(1.0 / len)) : -1.0;
                boolean below = pos.getY() <= origin.getY();

                targets.add(new Target(immutable, targetState, eyePos.distanceToSqr(center), forwardScore, below));
                targetPositions.add(immutable);

                if (targets.size() >= 512) break;
                continue;
            }

            if (!current.canBeReplaced() && !targetState.isAir() && !isDoubleSlabMergeCandidate(current, targetState)) continue;
            if (!inPlaceRange) continue;

            BlockPos immutable = pos.immutable();
            Vec3 center = Vec3.atCenterOf(pos);
            Vec3 toCenter = center.subtract(eyePos);
            double len = toCenter.length();
            double forwardScore = len > 0 ? look.dot(toCenter.scale(1.0 / len)) : -1.0;
            boolean below = pos.getY() <= origin.getY();

            targets.add(new Target(immutable, targetState, eyePos.distanceToSqr(center), forwardScore, below));
            targetPositions.add(immutable);

            if (targets.size() >= 512) break;
        }

        targets.sort(Comparator
            .comparing(Target::forwardScore, Comparator.reverseOrder())
            .thenComparing(Target::below, Comparator.reverseOrder())
            .thenComparingDouble(Target::distanceSq));

        regroupTargetsByItem();
    }

    /**
     * Group targets by block item to reduce hotbar swaps; preserves per-item ordering.
     */
    private void regroupTargetsByItem() {
        if (targets.size() < 2) return;

        Map<RotationBucket, List<Target>> buckets = new LinkedHashMap<>();
        for (Target t : targets) {
            Item item = t.state().getBlock().asItem();
            RotationHint hint = deriveRotationHint(t.state());
            buckets.computeIfAbsent(new RotationBucket(item, hint), k -> new ArrayList<>()).add(t);
        }

        targets.clear();
        for (List<Target> bucket : buckets.values()) {
            targets.addAll(bucket);
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Rotation handling
    // ═══════════════════════════════════════════════════════════

    private RotationHint deriveRotationHint(BlockState state) {
        if (state == null) return null;

        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            Direction dir = state.getBlock() instanceof StairBlock ? facing : facing.getOpposite();
            return new RotationHint(dir.toYRot(), 0f);
        }

        if (state.hasProperty(BlockStateProperties.FACING)) {
            Direction facing = state.getValue(BlockStateProperties.FACING);

            // Rod blocks (end rods, lightning rods) use the clicked face, not player rotation.
            // We still return a RotationHint so that different facings are batched separately
            // (prevents a single mega-batch of all rods overwhelming the inner loop).
            if (state.getBlock() instanceof RodBlock) {
                float yaw = facing.toYRot();
                float pitch = switch (facing) {
                    case UP -> -90f;
                    case DOWN -> 90f;
                    default -> 0f;
                };
                return new RotationHint(yaw, pitch);
            }

            Direction dir = state.getBlock() instanceof ObserverBlock ? facing : facing.getOpposite();
            float yaw = dir.toYRot();
            float pitch = switch (dir) {
                case UP -> -90f;
                case DOWN -> 90f;
                default -> 0f;
            };
            return new RotationHint(yaw, pitch);
        }

        return null;
    }

    private static final String ROTATION_ID = "printer";

    private void applySilentRotation(RotationHint hint) {
        if (hint == null || mc.player == null) return;
        RotationManager.get().requestSilentRotation(
            ROTATION_ID, 100, hint.yaw(), hint.pitch());
    }

    private void restoreSilentRotation() {
        if (mc.player == null) return;
        RotationManager.get().requestSilentRotation(
            ROTATION_ID, 100, mc.player.getYRot(), mc.player.getXRot());
    }

    // ═══════════════════════════════════════════════════════════
    //  Trapdoor toggling
    // ═══════════════════════════════════════════════════════════

    private boolean isTrapdoorToggleMismatch(BlockState current, BlockState target) {
        if (!syncTrapdoorState.get()) return false;
        if (current == null || target == null) return false;
        if (!(current.getBlock() instanceof TrapDoorBlock) || !(target.getBlock() instanceof TrapDoorBlock)) return false;
        if (!current.is(target.getBlock())) return false;
        if (!current.hasProperty(BlockStateProperties.OPEN) || !target.hasProperty(BlockStateProperties.OPEN)) return false;
        return current.getValue(BlockStateProperties.OPEN) != target.getValue(BlockStateProperties.OPEN);
    }

    private boolean toggleTrapdoor(BlockPos pos, BlockState current, BlockState target) {
        if (mc.level == null || mc.player == null || mc.getConnection() == null) return false;
        if (!isTrapdoorToggleMismatch(current, target)) return false;

        Direction side = current.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
            ? current.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite()
            : Direction.UP;

        Vec3 hitPos = Vec3.atCenterOf(pos).add(
            side.getStepX() * 0.45,
            side.getStepY() * 0.45,
            side.getStepZ() * 0.45);
        BlockHitResult hit = new BlockHitResult(hitPos, side, pos, false);

        mc.gameMode.startPrediction(mc.level, id ->
            new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, id));

        return true;
    }

    private boolean isOnTrapdoorRetryCooldown(BlockPos pos, long nowMs, int delay) {
        if (delay <= 0) return false;
        Long last = lastTrapdoorToggleAttemptMs.get(pos);
        return last != null && nowMs - last < delay;
    }

    private void recordTrapdoorToggleAttempt(BlockPos pos, long nowMs, int delay) {
        if (delay <= 0) return;
        lastTrapdoorToggleAttemptMs.put(pos, nowMs);
    }

    // ═══════════════════════════════════════════════════════════
    //  Double slab detection
    // ═══════════════════════════════════════════════════════════

    private boolean isDoubleSlabMergeCandidate(BlockState current, BlockState target) {
        if (current == null || target == null) return false;
        if (!current.is(target.getBlock())) return false;
        if (!current.hasProperty(BlockStateProperties.SLAB_TYPE) || !target.hasProperty(BlockStateProperties.SLAB_TYPE)) return false;
        SlabType targetType = target.getValue(BlockStateProperties.SLAB_TYPE);
        SlabType currentType = current.getValue(BlockStateProperties.SLAB_TYPE);
        return targetType == SlabType.DOUBLE && currentType != SlabType.DOUBLE;
    }

    // ═══════════════════════════════════════════════════════════
    //  Retry cooldowns
    // ═══════════════════════════════════════════════════════════

    private boolean isOnRetryCooldown(BlockPos pos, long nowMs, int delay) {
        if (delay <= 0) return false;
        Long last = lastPlacementAttemptMs.get(pos);
        return last != null && nowMs - last < delay;
    }

    private void recordPlacementAttempt(BlockPos pos, long nowMs, int delay) {
        if (delay <= 0) return;
        lastPlacementAttemptMs.put(pos, nowMs);
    }

    // ═══════════════════════════════════════════════════════════
    //  Stripped log fallback
    // ═══════════════════════════════════════════════════════════

    /**
     * Returns the unstripped variant for a stripped log/wood/stem/hyphae block,
     * or null if the block is not a stripped variant or no match exists.
     */
    private static Block getUnstrippedVariant(Block strippedBlock) {
        Identifier id = BuiltInRegistries.BLOCK.getKey(strippedBlock);
        String path = id.getPath();
        if (!path.startsWith("stripped_")) return null;
        String unstrippedPath = path.substring("stripped_".length());
        Identifier unstrippedId = Identifier.fromNamespaceAndPath(id.getNamespace(), unstrippedPath);
        if (!BuiltInRegistries.BLOCK.containsKey(unstrippedId)) return null;
        return BuiltInRegistries.BLOCK.getValue(unstrippedId);
    }

    /**
     * Processes pending log strips — swaps to an axe and right-clicks placed unstripped logs
     * to convert them into their stripped variant.
     */
    private int processStrippingQueue(long nowMs, int budget) {
        if (pendingStrips.isEmpty()) return 0;
        if (mc.level == null || mc.player == null || mc.getConnection() == null) return 0;

        // Pre-find an axe; abort early if none available
        FindItemResult axeResult = InventoryUtil.findInHotbar(stack -> stack.getItem() instanceof AxeItem);
        if (!axeResult.found()) {
            axeResult = InventoryUtil.find(stack -> stack.getItem() instanceof AxeItem);
        }
        if (!axeResult.found()) return 0;

        int stripped = 0;
        var it = pendingStrips.entrySet().iterator();
        while (it.hasNext() && stripped < budget) {
            var entry = it.next();
            BlockPos pos = entry.getKey();
            PendingStrip info = entry.getValue();

            BlockState current = mc.level.getBlockState(pos);

            // Already stripped — done
            if (current.getBlock() == info.strippedBlock()) {
                it.remove();
                continue;
            }

            // Timeout after 5 seconds
            if (nowMs - info.placedAtMs() > 5000) {
                it.remove();
                continue;
            }

            // Not yet placed (still air/replaceable)
            if (current.canBeReplaced() || current.isAir()) continue;

            // Block is the unstripped log — try to strip it
            if (current.getBlock() == info.unstrippedBlock()) {
                if (tryStripBlock(pos, axeResult)) {
                    stripped++;
                    it.remove();
                }
            }
        }
        return stripped;
    }

    private boolean tryStripBlock(BlockPos pos, FindItemResult axeResult) {
        if (mc.level == null || mc.player == null || mc.getConnection() == null) return false;
        if (!axeResult.found()) return false;

        // Swap to axe
        Item axeItem = mc.player.getInventory().getItem(axeResult.slot()).getItem();
        if (!SwapManager.get().beginSwap(axeItem, true)) return false;
        try {
            Direction side = Direction.UP;
            Vec3 hitPos = Vec3.atCenterOf(pos).add(0, 0.45, 0);
            BlockHitResult hit = new BlockHitResult(hitPos, side, pos, false);

            mc.gameMode.startPrediction(mc.level, id ->
                new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, id));
            return true;
        } finally {
            SwapManager.get().endSwap(true);
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers
    // ═══════════════════════════════════════════════════════════

    private boolean isTryingToUse() {
        if (mc.player == null) return false;
        if (mc.player.isUsingItem()) return true;
        if (!mc.options.keyUse.isDown()) return false;
        return isFood(mc.player.getMainHandItem()) || isFood(mc.player.getOffhandItem());
    }

    private boolean isMoving() {
        if (mc.player == null) return false;
        Vec3 velocity = mc.player.getDeltaMovement();
        return velocity.x * velocity.x + velocity.z * velocity.z > 1.0E-8;
    }

    private boolean isFood(ItemStack stack) {
        return !stack.isEmpty() && stack.has(DataComponents.FOOD);
    }

    public boolean isTarget(BlockPos pos) {
        return pos != null && targetPositions.contains(pos);
    }

    private static final long BPS_WINDOW_MS = 5000;

    private void recordPlacement() {
        long now = System.currentTimeMillis();
        placementTimestamps.addLast(now);
        prunePlacementHistory(now);
    }

    private String getBlocksPerSecond() {
        long now = System.currentTimeMillis();
        prunePlacementHistory(now);
        int count = placementTimestamps.size();
        if (count == 0) return "0.0";
        long oldest = placementTimestamps.peekFirst();
        long elapsed = now - oldest;
        if (elapsed < 1000) return String.valueOf(count); // <1s of data, return raw count
        double bps = (double) count / (elapsed / 1000.0);
        return String.format("%.1f", bps);
    }

    private void prunePlacementHistory(long now) {
        long cutoff = now - BPS_WINDOW_MS;
        while (!placementTimestamps.isEmpty() && placementTimestamps.peekFirst() < cutoff) {
            placementTimestamps.removeFirst();
        }
    }

    private static int colorWithAlpha(int rgb, int alpha) {
        return RenderUtils.argb((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, alpha);
    }

    // ═══════════════════════════════════════════════════════════
    //  Records
    // ═══════════════════════════════════════════════════════════

    private record Target(BlockPos pos, BlockState state, double distanceSq, double forwardScore, boolean below) {}
    private record RotationHint(float yaw, float pitch) {}
    private record RotationBucket(Item item, RotationHint hint) {}
    private record PendingStrip(Block strippedBlock, Block unstrippedBlock, long placedAtMs) {}
}
