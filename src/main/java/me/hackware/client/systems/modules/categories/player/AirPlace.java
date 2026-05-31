package me.hackware.client.systems.modules.categories.player;

import java.util.List;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.BlockPlacementManager;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.render.BlockSelection;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.groups.BoxSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.RodBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public class AirPlace extends Module {

    private static AirPlace INSTANCE;

    public static AirPlace get() {
        return INSTANCE;
    }

    private final BooleanSetting cancelContainers = addSettings(new BooleanSetting("Cancel Containers", "Prevent opening containers when holding a placeable block.", true));
    private final BooleanSetting render = addSettings(new BooleanSetting("Render", "Render a block overlay at the placement position.", true));
    private final ColorSetting color = addSettings(new ColorSetting("Color", "The color of the placement preview.", 0xCC0000));
    private final BoxSettings boxSettings = new BoxSettings();

    private BlockHitResult placeHitResult;
    private int delay = 0;

    public AirPlace() {
        super("AirPlace", "Places blocks where your crosshair is pointing at, even in air.", Category.PLAYER);
        addSettings(boxSettings.boxFillAlpha, boxSettings.boxLineAlpha, boxSettings.lineWidth);
        INSTANCE = this;
    }

    @Override
    public void onEnable() {
        super.onEnable();
        delay = Integer.MAX_VALUE / 2;
        placeHitResult = null;
    }

    @Override
    public void onDisable() {
        super.onDisable();
        placeHitResult = null;
        delay = 0;
    }

    /**
     * Returns true if AirPlace should suppress BlockSelection's render
     * (when we have a valid placeable target to show our own overlay).
     */
    public boolean suppressBlockSelection() {
        if (!isEnabled() || !render.get()) return false;
        if (placeHitResult == null) return false;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;

        if (!isHoldingPlaceable(mc)) return false;

        BlockState state = mc.level.getBlockState(placeHitResult.getBlockPos());
        return state.canBeReplaced() || !mc.level.getFluidState(placeHitResult.getBlockPos()).isEmpty();
    }

    @SubscribeEvent
    private void onPreTick(PreTickEvent event) {
        Minecraft mc = Minecraft.getInstance();
        // Snap rotation whenever another module is MOTION-spoofing the server-side
        // yaw (e.g. Sprint sprinting backward). Without a snap, the server processes
        // the place packet with the spoofed yaw — wrong block orientation and often
        // a failed reach / look-direction check that drops the placement entirely.
        boolean needsSnap = RotationManager.get().isMotionActive();
        runPlacementTick(mc, needsSnap);
    }

    /**
     * Public entry point so other modules (Freecam, Sprint) can drive
     * AirPlace placement even when this module is disabled.
     * When {@code snapRotate} is true, a silent rotation is requested to
     * face the correct orientation before the packet is sent, so directional
     * blocks (HORIZONTAL_FACING / FACING) place with the intended axis.
     */
    public void tickForced(boolean snapRotate) {
        runPlacementTick(Minecraft.getInstance(), snapRotate);
    }

    private static final String FORCE_ROTATION_ID = "airplace-force";

    private void runPlacementTick(Minecraft mc, boolean snapRotate) {
        if (mc.player == null || mc.level == null) return;

        delay++;

        if (!isHoldingPlaceable(mc)) {
            placeHitResult = null;
            return;
        }

        double range = mc.player.blockInteractionRange();
        HitResult hitResult = pickFromView(mc, range, 0f);

        placeHitResult = hitResult instanceof BlockHitResult bhr
            ? computePlacementHit(bhr, mc)
            : null;

        if (placeHitResult == null) return;
        if (!isHoldingPlaceable(mc)) return;

        // Right-click cooldown: 1 tick (~20/s) when FastUse applies to this
        // stack, otherwise vanilla 4 ticks (5/s).
        ItemStack heldStack = mc.player.getMainHandItem();
        int effectiveDelay;
        FastUse fu = FastUse.get();
        if (fu != null && fu.isEnabled()) {
            effectiveDelay = fu.getItemUseCooldown(heldStack);
        } else {
            effectiveDelay = 4;
        }
        if (delay < effectiveDelay) return;

        BlockPos targetPos = placeHitResult.getBlockPos();
        BlockState targetState = mc.level.getBlockState(targetPos);
        if (!targetState.canBeReplaced() && mc.level.getFluidState(targetPos).isEmpty()) return;

        if (mc.options.keyUse.isDown()) {
            if (heldStack.getItem() instanceof BlockItem blockItem) {
                // Gate placements the server would reject: another block already
                // occupies the spot, or an entity is intersecting the placed
                // shape. Mirrors vanilla BlockPlaceContext.canPlace().
                BlockHitResult predictedHit = buildPlacementHitResult(mc, targetPos);
                BlockPlaceContext ctx = new BlockPlaceContext(mc.level, mc.player, InteractionHand.MAIN_HAND, heldStack, predictedHit);
                BlockState placedState = blockItem.getBlock().getStateForPlacement(ctx);
                if (placedState == null) return;
                if (!mc.level.isUnobstructed(placedState, targetPos, CollisionContext.of(mc.player))) return;

                if (snapRotate) snapRotationForPlacement(mc, blockItem, targetPos);

                boolean started = BlockPlacementManager.get().beginPlacement(
                    List.of(targetPos), blockItem);
                try {
                    if (started) {
                        BlockPlacementManager.get().placeBlock(blockItem, targetPos);
                        if (hasSolidNeighbor(mc, targetPos)) {
                            BlockPlacementManager.get().removePendingSound(targetPos);
                        }
                    }
                } finally {
                    if (started) BlockPlacementManager.get().endPlacement();
                }

                if (mc.player.getMainHandItem().getCount() <= 1) {
                    placeHitResult = null;
                }
            }

            mc.player.swing(InteractionHand.MAIN_HAND);
            delay = 0;
        }
    }

    /**
     * Silently snap the server-side rotation to face the correct orientation
     * for the block that would be placed. Mirrors Printer's deriveRotationHint.
     */
    private void snapRotationForPlacement(Minecraft mc, BlockItem blockItem, BlockPos targetPos) {
        BlockHitResult predicted = buildPlacementHitResult(mc, targetPos);
        BlockPlaceContext ctx = new BlockPlaceContext(mc.level, mc.player, InteractionHand.MAIN_HAND,
                mc.player.getMainHandItem(), predicted);
        BlockState placed = blockItem.getBlock().getStateForPlacement(ctx);
        if (placed == null) return;

        Float yaw = null, pitch = null;
        if (placed.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction facing = placed.getValue(BlockStateProperties.HORIZONTAL_FACING);
            Direction dir = placed.getBlock() instanceof StairBlock ? facing : facing.getOpposite();
            yaw = dir.toYRot();
            pitch = 0f;
        } else if (placed.hasProperty(BlockStateProperties.FACING)) {
            Direction facing = placed.getValue(BlockStateProperties.FACING);
            Direction dir = placed.getBlock() instanceof RodBlock ? facing : facing.getOpposite();
            yaw = dir.toYRot();
            pitch = switch (dir) {
                case UP -> -90f;
                case DOWN -> 90f;
                default -> 0f;
            };
        }

        // Non-directional block (cobblestone, dirt, etc.): no orientation snap
        // needed, but if another module is spoofing the server-side yaw away from
        // the camera (Sprint backward, etc.), the server will reject the placement
        // because its view vector doesn't line up with the hit position. Snap to a
        // yaw/pitch that looks straight at the predicted hit point so reach and
        // line-of-sight checks pass.
        if (yaw == null) {
            Vec3 from = mc.player.getEyePosition();
            Vec3 hit = predicted.getLocation();
            double dx = hit.x - from.x;
            double dy = hit.y - from.y;
            double dz = hit.z - from.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        }

        RotationManager.get().requestSilentRotation(FORCE_ROTATION_ID, 100, yaw, pitch);
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (!render.get()) return;
        if (!isHoldingPlaceable(mc)) return;

        // Recompute per-frame using partial tick for smooth preview position
        double range = mc.player.blockInteractionRange();
        HitResult frameHit = pickFromView(mc, range, event.getPartialTick());
        BlockHitResult renderHitResult = frameHit instanceof BlockHitResult bhr
            ? computePlacementHit(bhr, mc)
            : null;
        if (renderHitResult == null) return;

        BlockPos targetPos = renderHitResult.getBlockPos();
        BlockState targetState = mc.level.getBlockState(targetPos);
        if (!targetState.canBeReplaced() && mc.level.getFluidState(targetPos).isEmpty()) return;

        int rgb = color.get();
        int fillColor = RenderUtils.withAlpha(rgb, boxSettings.boxFillAlpha.get());
        int lineColor = RenderUtils.withAlpha(rgb, boxSettings.boxLineAlpha.get());

        // Predict the shape of the block that would be placed
        List<AABB> boxes;
        ItemStack stack = mc.player.getMainHandItem();
        if (stack.getItem() instanceof BlockItem blockItem) {
            BlockHitResult predictedHit = buildPlacementHitResult(mc, targetPos);
            BlockPlaceContext ctx = new BlockPlaceContext(mc.level, mc.player, InteractionHand.MAIN_HAND, stack, predictedHit);
            BlockState placedState = blockItem.getBlock().getStateForPlacement(ctx);
            if (placedState != null) {
                VoxelShape shape = placedState.getShape(mc.level, targetPos);
                boxes = shape.toAabbs();
            } else {
                boxes = List.of(new AABB(0, 0, 0, 1, 1, 1));
            }
        } else {
            boxes = List.of(new AABB(0, 0, 0, 1, 1, 1));
        }

        BlockSelection bs = BlockSelection.get();
        if (bs != null) {
            bs.renderBlocks(boxes, targetPos, fillColor, lineColor, boxSettings.lineWidth.get());
        } else {
            for (AABB box : boxes) {
                AABB worldBox = box.move(targetPos);
                if ((fillColor >>> 24) > 0) RenderUtils.drawBoxFill(worldBox, fillColor);
                if ((lineColor >>> 24) > 0) RenderUtils.drawBoxOutline(worldBox, lineColor, boxSettings.lineWidth.get());
            }
        }
    }

    private BlockHitResult computePlacementHit(BlockHitResult original, Minecraft mc) {
        BlockPos targetPos = original.getBlockPos();
        BlockState state = mc.level.getBlockState(targetPos);

        if (!state.canBeReplaced() && mc.level.getFluidState(targetPos).isEmpty()) {
            targetPos = targetPos.relative(original.getDirection());
        }

        return new BlockHitResult(original.getLocation(), original.getDirection(), targetPos, original.isInside());
    }

    /**
     * Raycast from the camera — honors Freecam so airplace targets the block
     * under the camera crosshair, not the body's eye position.
     */
    private static HitResult pickFromView(Minecraft mc, double range, float partialTick) {
        me.hackware.client.systems.modules.categories.movement.Freecam fc =
                me.hackware.client.systems.modules.categories.movement.Freecam.get();
        if (fc == null || !fc.isActive()) {
            return mc.player.pick(range, partialTick, false);
        }

        double px = fc.getPrevCamX() + (fc.getCamX() - fc.getPrevCamX()) * partialTick;
        double py = fc.getPrevCamY() + (fc.getCamY() - fc.getPrevCamY()) * partialTick;
        double pz = fc.getPrevCamZ() + (fc.getCamZ() - fc.getPrevCamZ()) * partialTick;
        Vec3 from = new Vec3(px, py, pz);
        Vec3 look = viewVector(fc.getCamPitch(), fc.getCamYaw());
        Vec3 to = from.add(look.x * range, look.y * range, look.z * range);

        return mc.level.clip(new net.minecraft.world.level.ClipContext(
                from, to,
                net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE,
                mc.player));
    }

    private static Vec3 viewVector(float xRot, float yRot) {
        float f = xRot * ((float) Math.PI / 180f);
        float g = -yRot * ((float) Math.PI / 180f);
        float cosG = net.minecraft.util.Mth.cos(g);
        float sinG = net.minecraft.util.Mth.sin(g);
        float cosF = net.minecraft.util.Mth.cos(f);
        float sinF = net.minecraft.util.Mth.sin(f);
        return new Vec3(sinG * cosF, -sinF, cosG * cosF);
    }

    /**
     * Called from MultiPlayerGameModeMixin to cancel block interactions
     * (e.g. opening containers) when holding a placeable item and not sneaking.
     */
    public boolean shouldCancelInteraction(net.minecraft.client.player.LocalPlayer player, BlockHitResult hitResult) {
        if (!isEnabled() || !cancelContainers.get()) return false;
        if (player == null || !isHoldingPlaceable(Minecraft.getInstance())) return false;
        if (player.isShiftKeyDown()) return false;
        BlockPos pos = hitResult.getBlockPos();
        BlockState state = player.level().getBlockState(pos);
        return state.hasBlockEntity() || state.getMenuProvider(player.level(), pos) != null;
    }

    /**
     * Build a BlockHitResult that matches what BlockPlacementManager would
     * send in the placement packet, so getStateForPlacement produces the
     * correct orientation.
     */
    private static BlockHitResult buildPlacementHitResult(Minecraft mc, BlockPos pos) {
        Direction placeSide = BlockPlacementManager.getPlaceOnDirection(pos);
        if (placeSide != null) {
            // Normal placement against a solid neighbor
            Vec3 hitPos = Vec3.atCenterOf(pos).relative(placeSide, 0.5);
            BlockPos neighbour = pos.relative(placeSide);
            Direction hitSide = placeSide.getOpposite();
            return new BlockHitResult(hitPos, hitSide, neighbour, false);
        } else {
            // Air placement — use closest face direction from the view origin
            // (camera in Freecam, else the player eye).
            me.hackware.client.systems.modules.categories.movement.Freecam fc =
                    me.hackware.client.systems.modules.categories.movement.Freecam.get();
            Vec3 eyePos = (fc != null && fc.isActive())
                    ? new Vec3(fc.getCamX(), fc.getCamY(), fc.getCamZ())
                    : mc.player.getEyePosition();
            Direction bestDir = Direction.UP;
            double bestDist = Double.MAX_VALUE;
            for (Direction dir : Direction.values()) {
                Vec3 face = Vec3.atCenterOf(pos).relative(dir, 0.5);
                double dist = eyePos.distanceToSqr(face);
                if (dist < bestDist) {
                    bestDist = dist;
                    bestDir = dir;
                }
            }
            Vec3 hitPos = Vec3.atCenterOf(pos).relative(bestDir, 0.5);
            return new BlockHitResult(hitPos, bestDir, pos, true);
        }
    }

    private static boolean isHoldingPlaceable(Minecraft mc) {
        return mc.player.getMainHandItem().getItem() instanceof BlockItem
            || mc.player.getMainHandItem().getItem() instanceof SpawnEggItem;
    }

    private static boolean hasSolidNeighbor(Minecraft mc, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (mc.level.getBlockState(pos.relative(dir)).isSolidRender()) return true;
        }
        return false;
    }
}
