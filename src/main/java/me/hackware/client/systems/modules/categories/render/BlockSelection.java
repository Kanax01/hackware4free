package me.hackware.client.systems.modules.categories.render;

import java.util.ArrayList;
import java.util.List;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.player.AirPlace;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.groups.BoxSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public class BlockSelection extends Module {

    public enum Mode {
        BOX, SURFACE, WIREFRAME
    }

    private static BlockSelection INSTANCE;

    public static BlockSelection get() {
        return INSTANCE;
    }

    private final ColorSetting color = addSettings(new ColorSetting("Color", "The color of the block selection box", 0xFFFFFF));
    private final EnumSetting<Mode> mode = addSettings(new EnumSetting<>("Mode", "How the block selection is rendered.", Mode.BOX));
    private final BooleanSetting hideInside = addSettings(new BooleanSetting("Ignore Phased", "Hide selection when inside the target block.", true));
    private final BooleanSetting merge = addSettings(new BooleanSetting("Merge", "Merge connected blocks like beds and double chests.", true));
    private final BooleanSetting smooth = addSettings(new BooleanSetting("Smooth", "Smoothly interpolate the selection box between blocks.", false));
    private final BoxSettings boxSettings = new BoxSettings();

    // ─── Smooth-mode state ────────────────────────────────────────
    private double dispMinX, dispMinY, dispMinZ;
    private double dispMaxX, dispMaxY, dispMaxZ;
    private float visibility = 0f;
    private boolean primed = false;

    public BlockSelection() {
        super("BlockSelection", "Customizes the block selection box when looking at blocks.", Category.RENDER);
        addSettings(boxSettings.boxFillAlpha, boxSettings.boxLineAlpha, boxSettings.lineWidth);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        visibility = 0f;
        primed = false;
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        // Let AirPlace render its own overlay instead
        AirPlace airPlace = AirPlace.get();
        if (airPlace != null && airPlace.suppressBlockSelection()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        int rgb = color.get();
        int fillAlpha = boxSettings.boxFillAlpha.get();
        int lineAlpha = boxSettings.boxLineAlpha.get();
        float lineWidth = boxSettings.lineWidth.get();

        // Resolve current target (may be null = no eligible hit)
        AABB target = resolveTarget(mc);

        if (smooth.get()) {
            renderSmoothed(target, rgb, fillAlpha, lineAlpha, lineWidth);
            return;
        }

        if (target == null) return;

        // Non-smooth path — keep existing per-sub-box rendering modes.
        BlockPos pos = ((BlockHitResult) mc.hitResult).getBlockPos();
        BlockState state = mc.level.getBlockState(pos);
        VoxelShape shape = state.getShape(mc.level, pos);
        List<AABB> allBoxes = new ArrayList<>(shape.toAabbs());
        if (merge.get()) {
            for (BlockPos other : getConnectedPositions(pos, state, mc.level)) {
                if (other.equals(pos)) continue;
                VoxelShape otherShape = mc.level.getBlockState(other).getShape(mc.level, other);
                int dx = other.getX() - pos.getX();
                int dy = other.getY() - pos.getY();
                int dz = other.getZ() - pos.getZ();
                for (AABB aabb : otherShape.toAabbs()) {
                    allBoxes.add(aabb.move(dx, dy, dz));
                }
            }
        }

        int fillColor = RenderUtils.withAlpha(rgb, fillAlpha);
        int lineColor = RenderUtils.withAlpha(rgb, lineAlpha);

        switch (mode.get()) {
            case BOX -> renderBox(allBoxes, pos, fillColor, lineColor, lineWidth);
            case WIREFRAME -> renderWireframe(allBoxes, pos, fillColor, lineColor, lineWidth);
            case SURFACE -> renderSurface(allBoxes, pos, fillColor, lineColor, lineWidth);
        }
    }

    /**
     * Returns the world-space merged bounding AABB of the currently targeted block (and
     * any merge-partner block), or {@code null} when there is no eligible target or it
     * should be hidden by {@code hideInside}.
     */
    private AABB resolveTarget(Minecraft mc) {
        if (!(mc.hitResult instanceof BlockHitResult bhr)) return null;
        if (bhr.getType() != HitResult.Type.BLOCK) return null;

        BlockPos pos = bhr.getBlockPos();
        BlockState state = mc.level.getBlockState(pos);
        VoxelShape shape = state.getShape(mc.level, pos);
        if (shape.isEmpty()) return null;

        List<AABB> allBoxes = new ArrayList<>(shape.toAabbs());
        if (merge.get()) {
            for (BlockPos other : getConnectedPositions(pos, state, mc.level)) {
                if (other.equals(pos)) continue;
                VoxelShape otherShape = mc.level.getBlockState(other).getShape(mc.level, other);
                int dx = other.getX() - pos.getX();
                int dy = other.getY() - pos.getY();
                int dz = other.getZ() - pos.getZ();
                for (AABB aabb : otherShape.toAabbs()) {
                    allBoxes.add(aabb.move(dx, dy, dz));
                }
            }
        }

        if (hideInside.get()) {
            var camPosVec = mc.gameRenderer.getMainCamera().position();
            BlockPos camBlock = BlockPos.containing(camPosVec);
            BlockState camState = mc.level.getBlockState(camBlock);
            if (!camState.isAir() && !camState.getCollisionShape(mc.level, camBlock).isEmpty()) return null;

            AABB bounds = computeBounds(allBoxes).move(pos);
            if (bounds.contains(camPosVec)) return null;
        }

        return computeBounds(allBoxes).move(pos);
    }

    /**
     * Smoothed render — lerps a single morphing AABB toward the current target and
     * fades alpha through fadeSpeed when the target disappears. Speeds are fixed to
     * the BlockHighlight defaults (position 0.30, size 0.25, fade 0.20).
     */
    private void renderSmoothed(AABB target, int rgb, int fillAlpha, int lineAlpha, float lineWidth) {
        final float posSpeed = 0.30f;
        final float sizeSpeed = 0.25f;
        final float fadeSpeed = 0.20f;

        float targetVis = (target != null) ? 1f : 0f;
        visibility += (targetVis - visibility) * fadeSpeed;

        if (target != null) {
            if (!primed) {
                dispMinX = target.minX; dispMinY = target.minY; dispMinZ = target.minZ;
                dispMaxX = target.maxX; dispMaxY = target.maxY; dispMaxZ = target.maxZ;
                primed = true;
            } else {
                double cx = (dispMinX + dispMaxX) * 0.5, hx = (dispMaxX - dispMinX) * 0.5;
                double cy = (dispMinY + dispMaxY) * 0.5, hy = (dispMaxY - dispMinY) * 0.5;
                double cz = (dispMinZ + dispMaxZ) * 0.5, hz = (dispMaxZ - dispMinZ) * 0.5;

                double tcx = (target.minX + target.maxX) * 0.5, thx = (target.maxX - target.minX) * 0.5;
                double tcy = (target.minY + target.maxY) * 0.5, thy = (target.maxY - target.minY) * 0.5;
                double tcz = (target.minZ + target.maxZ) * 0.5, thz = (target.maxZ - target.minZ) * 0.5;

                cx += (tcx - cx) * posSpeed; cy += (tcy - cy) * posSpeed; cz += (tcz - cz) * posSpeed;
                hx += (thx - hx) * sizeSpeed; hy += (thy - hy) * sizeSpeed; hz += (thz - hz) * sizeSpeed;

                dispMinX = cx - hx; dispMaxX = cx + hx;
                dispMinY = cy - hy; dispMaxY = cy + hy;
                dispMinZ = cz - hz; dispMaxZ = cz + hz;
            }
        }

        if (visibility < 0.01f || !primed) return;

        int fa = Math.round(fillAlpha * visibility);
        int la = Math.round(lineAlpha * visibility);
        int fillColor = RenderUtils.withAlpha(rgb, fa);
        int lineColor = RenderUtils.withAlpha(rgb, la);

        AABB box = new AABB(dispMinX, dispMinY, dispMinZ, dispMaxX, dispMaxY, dispMaxZ);
        if (fa > 0) RenderUtils.drawBoxFill(box, fillColor);
        if (la > 0) RenderUtils.drawBoxOutline(box, lineColor, lineWidth);
    }

    private static AABB computeBounds(List<AABB> boxes) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (AABB b : boxes) {
            if (b.minX < minX) minX = b.minX;
            if (b.minY < minY) minY = b.minY;
            if (b.minZ < minZ) minZ = b.minZ;
            if (b.maxX > maxX) maxX = b.maxX;
            if (b.maxY > maxY) maxY = b.maxY;
            if (b.maxZ > maxZ) maxZ = b.maxZ;
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private List<BlockPos> getConnectedPositions(BlockPos pos, BlockState state, ClientLevel level) {
        List<BlockPos> positions = new ArrayList<>();
        positions.add(pos);

        Block block = state.getBlock();

        if (block instanceof ChestBlock) {
            ChestType type = state.getValue(ChestBlock.TYPE);
            if (type != ChestType.SINGLE) {
                Direction facing = state.getValue(ChestBlock.FACING);
                BlockPos other = type == ChestType.LEFT
                    ? pos.relative(facing.getClockWise())
                    : pos.relative(facing.getCounterClockWise());
                if (level.getBlockState(other).getBlock() instanceof ChestBlock) {
                    positions.add(other);
                }
            }
        } else if (block instanceof BedBlock) {
            BedPart part = state.getValue(BedBlock.PART);
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            BlockPos other = part == BedPart.HEAD
                ? pos.relative(facing.getOpposite())
                : pos.relative(facing);
            if (level.getBlockState(other).getBlock() instanceof BedBlock) {
                positions.add(other);
            }
        }

        return positions;
    }

    public void renderBlocks(List<AABB> boxes, BlockPos pos, int fillColor, int lineColor, float lineWidth) {
        switch (mode.get()) {
            case BOX -> renderBox(boxes, pos, fillColor, lineColor, lineWidth);
            case WIREFRAME -> renderWireframe(boxes, pos, fillColor, lineColor, lineWidth);
            case SURFACE -> renderSurface(boxes, pos, fillColor, lineColor, lineWidth);
        }
    }

    private void renderBox(List<AABB> boxes, BlockPos pos, int fillColor, int lineColor, float lineWidth) {
        AABB box = computeBounds(boxes).move(pos);
        if ((fillColor >>> 24) > 0) RenderUtils.drawBoxFill(box, fillColor);
        if ((lineColor >>> 24) > 0) RenderUtils.drawBoxOutline(box, lineColor, lineWidth);
    }

    private void renderWireframe(List<AABB> boxes, BlockPos pos, int fillColor, int lineColor, float lineWidth) {
        double ox = pos.getX(), oy = pos.getY(), oz = pos.getZ();

        // Draw fill for each sub-box, culling interior faces between sub-boxes
        if ((fillColor >>> 24) > 0) {
            for (AABB aabb : boxes) {
                double x1 = aabb.minX + ox, y1 = aabb.minY + oy, z1 = aabb.minZ + oz;
                double x2 = aabb.maxX + ox, y2 = aabb.maxY + oy, z2 = aabb.maxZ + oz;
                for (Direction face : Direction.values()) {
                    if (isFaceInterior(aabb, face, boxes)) continue;
                    renderFace(face, x1, y1, z1, x2, y2, z2, fillColor);
                }
            }
        }

        // Draw lines tracing every edge — build a merged VoxelShape for correct edge merging
        if ((lineColor >>> 24) > 0) {
            VoxelShape merged = Shapes.empty();
            for (AABB aabb : boxes) {
                merged = Shapes.or(merged, Shapes.create(aabb));
            }
            merged.forAllEdges((x1, y1, z1, x2, y2, z2) ->
                RenderUtils.emitLine(
                    x1 + ox, y1 + oy, z1 + oz,
                    x2 + ox, y2 + oy, z2 + oz,
                    lineColor, lineWidth
                )
            );
        }
    }

    /**
     * Returns true if the given face of {@code box} is interior — either
     * flush-covered by a sibling sub-box, or inside another sub-box's volume.
     */
    private boolean isFaceInterior(AABB box, Direction face, List<AABB> boxes) {
        double e = 1e-6;
        for (AABB o : boxes) {
            if (o == box) continue;
            // Check if the face plane sits inside the other box's volume and they overlap in 2D
            boolean inside = switch (face) {
                case DOWN  -> o.minY < box.minY - e && o.maxY > box.minY + e && overlaps2D_XZ(box, o);
                case UP    -> o.minY < box.maxY - e && o.maxY > box.maxY + e && overlaps2D_XZ(box, o);
                case NORTH -> o.minZ < box.minZ - e && o.maxZ > box.minZ + e && overlaps2D_XY(box, o);
                case SOUTH -> o.minZ < box.maxZ - e && o.maxZ > box.maxZ + e && overlaps2D_XY(box, o);
                case WEST  -> o.minX < box.minX - e && o.maxX > box.minX + e && overlaps2D_YZ(box, o);
                case EAST  -> o.minX < box.maxX - e && o.maxX > box.maxX + e && overlaps2D_YZ(box, o);
            };
            if (inside) return true;
            // Check if the other box is flush against this face and fully covers it
            boolean flush = switch (face) {
                case DOWN  -> eq(o.maxY, box.minY) && o.minX <= box.minX + e && o.maxX >= box.maxX - e && o.minZ <= box.minZ + e && o.maxZ >= box.maxZ - e;
                case UP    -> eq(o.minY, box.maxY) && o.minX <= box.minX + e && o.maxX >= box.maxX - e && o.minZ <= box.minZ + e && o.maxZ >= box.maxZ - e;
                case NORTH -> eq(o.maxZ, box.minZ) && o.minX <= box.minX + e && o.maxX >= box.maxX - e && o.minY <= box.minY + e && o.maxY >= box.maxY - e;
                case SOUTH -> eq(o.minZ, box.maxZ) && o.minX <= box.minX + e && o.maxX >= box.maxX - e && o.minY <= box.minY + e && o.maxY >= box.maxY - e;
                case WEST  -> eq(o.maxX, box.minX) && o.minY <= box.minY + e && o.maxY >= box.maxY - e && o.minZ <= box.minZ + e && o.maxZ >= box.maxZ - e;
                case EAST  -> eq(o.minX, box.maxX) && o.minY <= box.minY + e && o.maxY >= box.maxY - e && o.minZ <= box.minZ + e && o.maxZ >= box.maxZ - e;
            };
            if (flush) return true;
        }
        return false;
    }

    private static boolean overlaps2D_XZ(AABB a, AABB b) { return a.minX < b.maxX && a.maxX > b.minX && a.minZ < b.maxZ && a.maxZ > b.minZ; }
    private static boolean overlaps2D_XY(AABB a, AABB b) { return a.minX < b.maxX && a.maxX > b.minX && a.minY < b.maxY && a.maxY > b.minY; }
    private static boolean overlaps2D_YZ(AABB a, AABB b) { return a.minY < b.maxY && a.maxY > b.minY && a.minZ < b.maxZ && a.maxZ > b.minZ; }

    private static boolean eq(double a, double b) {
        return Math.abs(a - b) < 1e-6;
    }

    private void renderSurface(List<AABB> boxes, BlockPos anchor,
                                int fillColor, int lineColor, float lineWidth) {
        Minecraft mc = Minecraft.getInstance();
        double ox = anchor.getX(), oy = anchor.getY(), oz = anchor.getZ();
        net.minecraft.world.phys.Vec3 cam = mc.gameRenderer.getMainCamera().position();

        for (AABB aabb : boxes) {
            double x1 = aabb.minX + ox, y1 = aabb.minY + oy, z1 = aabb.minZ + oz;
            double x2 = aabb.maxX + ox, y2 = aabb.maxY + oy, z2 = aabb.maxZ + oz;

            for (Direction face : Direction.values()) {
                // Back-face cull: only render faces whose normal points toward the camera
                if (!isFaceVisible(face, x1, y1, z1, x2, y2, z2, cam)) continue;

                // Skip interior faces between sub-boxes
                if (isFaceInterior(aabb, face, boxes)) continue;

                // Check world neighbor for occlusion at this face's actual position
                BlockPos neighborPos = worldNeighborPos(aabb, face, anchor);
                BlockState neighborState = mc.level.getBlockState(neighborPos);
                VoxelShape neighborShape = neighborState.getShape(mc.level, neighborPos);
                if (!neighborShape.isEmpty()
                    && Shapes.faceShapeOccludes(Shapes.empty(), neighborShape.getFaceShape(face.getOpposite()))) continue;

                if ((fillColor >>> 24) > 0) {
                    renderFace(face, x1, y1, z1, x2, y2, z2, fillColor);
                }
                if ((lineColor >>> 24) > 0) {
                    renderFaceOutline(face, x1, y1, z1, x2, y2, z2, lineColor, lineWidth);
                }
            }
        }
    }

    /**
     * Computes the world-space BlockPos of the neighbor block adjacent to this face
     * of an anchor-local sub-box.
     */
    private static BlockPos worldNeighborPos(AABB localBox, Direction face, BlockPos anchor) {
        double ox = anchor.getX(), oy = anchor.getY(), oz = anchor.getZ();
        double cx = ox + (localBox.minX + localBox.maxX) * 0.5;
        double cy = oy + (localBox.minY + localBox.maxY) * 0.5;
        double cz = oz + (localBox.minZ + localBox.maxZ) * 0.5;
        return switch (face) {
            case DOWN  -> BlockPos.containing(cx, oy + localBox.minY - 0.01, cz);
            case UP    -> BlockPos.containing(cx, oy + localBox.maxY + 0.01, cz);
            case NORTH -> BlockPos.containing(cx, cy, oz + localBox.minZ - 0.01);
            case SOUTH -> BlockPos.containing(cx, cy, oz + localBox.maxZ + 0.01);
            case WEST  -> BlockPos.containing(ox + localBox.minX - 0.01, cy, cz);
            case EAST  -> BlockPos.containing(ox + localBox.maxX + 0.01, cy, cz);
        };
    }

    /**
     * Returns true if the face's normal points toward the camera (back-face cull).
     * Computes the dot product of (camera - faceCenter) with the face normal.
     */
    private static boolean isFaceVisible(Direction face, double x1, double y1, double z1,
                                          double x2, double y2, double z2,
                                          net.minecraft.world.phys.Vec3 cam) {
        return switch (face) {
            case DOWN  -> cam.y < y1;
            case UP    -> cam.y > y2;
            case NORTH -> cam.z < z1;
            case SOUTH -> cam.z > z2;
            case WEST  -> cam.x < x1;
            case EAST  -> cam.x > x2;
        };
    }

    private void renderFace(Direction dir, double x1, double y1, double z1,
                             double x2, double y2, double z2, int color) {
        switch (dir) {
            case DOWN  -> RenderUtils.emitFillQuad(x1,y1,z1, x2,y1,z1, x2,y1,z2, x1,y1,z2, color);
            case UP    -> RenderUtils.emitFillQuad(x1,y2,z1, x1,y2,z2, x2,y2,z2, x2,y2,z1, color);
            case NORTH -> RenderUtils.emitFillQuad(x1,y1,z1, x1,y2,z1, x2,y2,z1, x2,y1,z1, color);
            case SOUTH -> RenderUtils.emitFillQuad(x1,y1,z2, x2,y1,z2, x2,y2,z2, x1,y2,z2, color);
            case WEST  -> RenderUtils.emitFillQuad(x1,y1,z1, x1,y1,z2, x1,y2,z2, x1,y2,z1, color);
            case EAST  -> RenderUtils.emitFillQuad(x2,y1,z1, x2,y2,z1, x2,y2,z2, x2,y1,z2, color);
        }
    }

    private void renderFaceOutline(Direction dir, double x1, double y1, double z1,
                                    double x2, double y2, double z2, int color, float lw) {
        switch (dir) {
            case DOWN -> {
                RenderUtils.emitLine(x1,y1,z1, x2,y1,z1, color, lw);
                RenderUtils.emitLine(x2,y1,z1, x2,y1,z2, color, lw);
                RenderUtils.emitLine(x2,y1,z2, x1,y1,z2, color, lw);
                RenderUtils.emitLine(x1,y1,z2, x1,y1,z1, color, lw);
            }
            case UP -> {
                RenderUtils.emitLine(x1,y2,z1, x2,y2,z1, color, lw);
                RenderUtils.emitLine(x2,y2,z1, x2,y2,z2, color, lw);
                RenderUtils.emitLine(x2,y2,z2, x1,y2,z2, color, lw);
                RenderUtils.emitLine(x1,y2,z2, x1,y2,z1, color, lw);
            }
            case NORTH -> {
                RenderUtils.emitLine(x1,y1,z1, x2,y1,z1, color, lw);
                RenderUtils.emitLine(x2,y1,z1, x2,y2,z1, color, lw);
                RenderUtils.emitLine(x2,y2,z1, x1,y2,z1, color, lw);
                RenderUtils.emitLine(x1,y2,z1, x1,y1,z1, color, lw);
            }
            case SOUTH -> {
                RenderUtils.emitLine(x1,y1,z2, x2,y1,z2, color, lw);
                RenderUtils.emitLine(x2,y1,z2, x2,y2,z2, color, lw);
                RenderUtils.emitLine(x2,y2,z2, x1,y2,z2, color, lw);
                RenderUtils.emitLine(x1,y2,z2, x1,y1,z2, color, lw);
            }
            case WEST -> {
                RenderUtils.emitLine(x1,y1,z1, x1,y1,z2, color, lw);
                RenderUtils.emitLine(x1,y1,z2, x1,y2,z2, color, lw);
                RenderUtils.emitLine(x1,y2,z2, x1,y2,z1, color, lw);
                RenderUtils.emitLine(x1,y2,z1, x1,y1,z1, color, lw);
            }
            case EAST -> {
                RenderUtils.emitLine(x2,y1,z1, x2,y1,z2, color, lw);
                RenderUtils.emitLine(x2,y1,z2, x2,y2,z2, color, lw);
                RenderUtils.emitLine(x2,y2,z2, x2,y2,z1, color, lw);
                RenderUtils.emitLine(x2,y2,z1, x2,y1,z1, color, lw);
            }
        }
    }
}
