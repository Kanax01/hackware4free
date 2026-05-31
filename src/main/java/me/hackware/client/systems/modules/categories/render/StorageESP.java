package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.render.postprocess.BlockOutlineShader;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.TrappedChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public class StorageESP extends Module {

    private static StorageESP INSTANCE;
    public static StorageESP get() { return INSTANCE; }

    public enum Mode { BOX, SHADER }

    // Settings
    public final EnumSetting<Mode> mode = addSettings(new EnumSetting<Mode>("Mode", "The rendering mode for storage ESP", Mode.SHADER));
    public final NumberSetting<Integer> range = addSettings(new NumberSetting<Integer>("Range", "The maximum distance to render storage ESP", 384).min(16).max(512).step(16));

    // Box settings
    private final SettingGroup box = addSettings(new SettingGroup("Box", "Settings for box rendering").visible(() -> mode.get() == Mode.BOX));
    public final NumberSetting<Integer> boxFillAlpha = box.addSettings(new NumberSetting<Integer>("Fill Opacity", "The transparency of the box fill", 60).min(0).max(255));
    public final NumberSetting<Integer> boxLineAlpha = box.addSettings(new NumberSetting<Integer>("Line Opacity", "The transparency of the box outline", 255).min(0).max(255));
    public final NumberSetting<Float> boxLineWidth = box.addSettings(new NumberSetting<Float>("Line Width", "The width of the box outline", 1.5f).min(0.5f).max(5.0f).step(0.5f));

    // Shader settings
    private final SettingGroup shader = addSettings(new SettingGroup("Shader", "Settings for shader ESP").visible(() -> mode.get() == Mode.SHADER));
    public final NumberSetting<Integer> shaderFillAlpha = shader.addSettings(new NumberSetting<Integer>("Opacity", "The transparency of the shader fill", 60).min(0).max(255));
    public final NumberSetting<Float> shaderLineWidth = shader.addSettings(new NumberSetting<Float>("Outline Width", "The width of the box outline", 1.0f).min(0.0f).max(5.0f).step(0.5f));

    // Tracer settings
    private final SettingGroup tracer = addSettings(new SettingGroup("Tracers", "Settings for storage ESP tracers").toggleable());
    public final NumberSetting<Integer> tracerOpacity = tracer.addSettings(new NumberSetting<Integer>("Opacity", "The transparency of the tracer lines", 40).min(0).max(255));
    public final NumberSetting<Float> tracerWidth = tracer.addSettings(new NumberSetting<Float>("Width", "The width of the tracer lines", 1.5f).min(0.5f).max(5.0f).step(0.5f));
    public final NumberSetting<Integer> tracerRange = tracer.addSettings(new NumberSetting<Integer>("Range", "The maximum distance to draw tracers", 128).min(1).max(256));

    // Targets
    private final SettingGroup targets = addSettings(new SettingGroup("Targets", "Storage types to highlight"));
    public final BooleanSetting chests = targets.addSettings(new BooleanSetting("Chests", "Highlight chests", true));
    public final BooleanSetting trappedChests = targets.addSettings(new BooleanSetting("Trapped Chests", "Highlight trapped chests", true));
    public final BooleanSetting enderChests = targets.addSettings(new BooleanSetting("Ender Chests", "Highlight ender chests", true));
    public final BooleanSetting shulkers = targets.addSettings(new BooleanSetting("Shulkers", "Highlight shulker boxes", true));
    public final BooleanSetting barrels = targets.addSettings(new BooleanSetting("Barrels", "Highlight barrels", true));
    public final BooleanSetting otherStorage = targets.addSettings(new BooleanSetting("Other", "Highlight hoppers, dispensers, droppers, etc.", true));

    /** Near-plane distance for manual line clipping (matches vanilla). */
    private static final float NEAR_PLANE = 0.05f;

    /** Distance along the bobbed forward to place the tracer start (past the near plane). */
    private static final float START_DIST = 0.5f;

    public StorageESP() {
        super("StorageESP", "See storage containers through walls", Category.RENDER);
        INSTANCE = this;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    private void onRender3D(Render3DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        if (mode.get() == Mode.SHADER) {
            renderShaderEsp(event, mc, level);
        } else if (mode.get() == Mode.BOX) {
            renderBoxEsp(event, mc, level);
        }

        if (tracerOpacity.get() > 0 && tracer.get()) {
            renderTracers(event, mc, level);
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Box-mode rendering
    // ═══════════════════════════════════════════════════════════

    private void renderBoxEsp(Render3DEvent event, Minecraft mc, ClientLevel level) {
        Vec3 camPos = event.getCamera().position();
        double maxRange = range.get();
        double maxRangeSq = maxRange * maxRange;
        int fillAlpha = boxFillAlpha.get();
        int lineAlpha = boxLineAlpha.get();
        float lw = boxLineWidth.get();

        int playerChunkX = mc.player.chunkPosition().x;
        int playerChunkZ = mc.player.chunkPosition().z;
        int chunkRange = (int) Math.ceil(maxRange / 16.0);

        for (int cx = playerChunkX - chunkRange; cx <= playerChunkX + chunkRange; cx++) {
            for (int cz = playerChunkZ - chunkRange; cz <= playerChunkZ + chunkRange; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;

                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getBlockPos();
                    double distSq = camPos.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (distSq > maxRangeSq) continue;

                    int color = getStorageColor(be);
                    if (color == 0) continue;

                    AABB aabb = getStorageAABB(be);
                    if (aabb == null) continue;

                    if (!RenderUtils.isInFrustum(aabb)) continue;

                    if (fillAlpha > 0) {
                        RenderUtils.drawBoxFill(aabb, RenderUtils.withAlpha(color, fillAlpha));
                    }
                    if (lineAlpha > 0) {
                        RenderUtils.drawBoxOutline(aabb, RenderUtils.withAlpha(color, lineAlpha), lw);
                    }
                }
            }
        }
    }

    /**
     * Returns the ARGB color for the given block entity, or 0 if it should be skipped.
     */
    private int getStorageColor(BlockEntity be) {
        Colors colors = Colors.get();

        // TrappedChestBlockEntity extends ChestBlockEntity, so check it first
        if (be instanceof TrappedChestBlockEntity) {
            return trappedChests.get() ? colors.trappedChestColor.toARGB() : 0;
        }
        if (be instanceof ChestBlockEntity) {
            return chests.get() ? colors.chestColor.toARGB() : 0;
        }
        if (be instanceof EnderChestBlockEntity) {
            return enderChests.get() ? colors.enderChestColor.toARGB() : 0;
        }
        if (be instanceof ShulkerBoxBlockEntity) {
            return shulkers.get() ? colors.shulkerColor.toARGB() : 0;
        }
        if (be instanceof BarrelBlockEntity) {
            return barrels.get() ? colors.barrelColor.toARGB() : 0;
        }
        if (be instanceof DispenserBlockEntity || be instanceof HopperBlockEntity) {
            return otherStorage.get() ? colors.otherStorageColor.toARGB() : 0;
        }

        return 0;
    }

    /**
     * Returns the render AABB for the given block entity, using accurate partial-block
     * shapes for chests and ender chests. Returns {@code null} for the RIGHT half of
     * double chests (rendered as a single box from the LEFT half).
     */
    private AABB getStorageAABB(BlockEntity be) {
        BlockPos pos = be.getBlockPos();

        if (be instanceof ChestBlockEntity) {
            BlockState state = be.getBlockState();
            ChestType type = state.getValue(ChestBlock.TYPE);

            if (type == ChestType.RIGHT) return null; // rendered from LEFT half

            AABB base = chestAABB(pos);

            if (type == ChestType.LEFT) {
                Direction facing = state.getValue(ChestBlock.FACING);
                BlockPos otherPos = pos.relative(facing.getClockWise());
                base = base.minmax(chestAABB(otherPos));
            }

            return base;
        }

        if (be instanceof EnderChestBlockEntity) {
            return chestAABB(pos);
        }

        // Full block for everything else (barrels, shulkers, hoppers, dispensers, etc.)
        return new AABB(pos);
    }

    /**
     * Returns the accurate chest-shaped AABB for the given block position.
     * Chest model: 1/16 inset on X/Z, 14/16 tall.
     */
    private static AABB chestAABB(BlockPos pos) {
        return new AABB(
            pos.getX() + 0.0625, pos.getY(),         pos.getZ() + 0.0625,
            pos.getX() + 0.9375, pos.getY() + 0.875, pos.getZ() + 0.9375
        );
    }

    // ═══════════════════════════════════════════════════════════
    //  Tracers
    // ═══════════════════════════════════════════════════════════

    /**
     * Draws constant-width tracer strips from the crosshair to each visible
     * storage block entity, using the same billboard-quad approach as
     * {@link Tracers}.
     */
    private void renderTracers(Render3DEvent event, Minecraft mc, ClientLevel level) {
        int alpha = tracerOpacity.get();
        if (alpha <= 0) return;

        float lw = tracerWidth.get();
        Vec3 camPos = event.getCamera().position();
        double maxRangeSq = (double) tracerRange.get() * tracerRange.get();

        // Bob-aware crosshair start and forward direction
        Matrix4f invPose = new Matrix4f(event.getPoseStack().last().pose()).invert();
        Vector3f fwd = invPose.transformDirection(new Vector3f(0, 0, -1)).normalize();

        float tanHalfFov = (float) Math.tan(Math.toRadians(RenderUtils.lastFov * 0.5));
        int screenH = mc.getWindow().getHeight();
        float pxToWorld = 2.0f * tanHalfFov / Math.max(screenH, 1);

        Vector3f start = invPose.transformPosition(new Vector3f(0, 0, -START_DIST));
        float sx = start.x;
        float sy = start.y;
        float sz = start.z;

        int playerChunkX = mc.player.chunkPosition().x;
        int playerChunkZ = mc.player.chunkPosition().z;
        int chunkRange = (int) Math.ceil((double) tracerRange.get() / 16.0);

        for (int cx = playerChunkX - chunkRange; cx <= playerChunkX + chunkRange; cx++) {
            for (int cz = playerChunkZ - chunkRange; cz <= playerChunkZ + chunkRange; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;

                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getBlockPos();

                    int color = getStorageColor(be);
                    if (color == 0) continue;

                    // Reuse getStorageAABB to merge double chests and skip RIGHT halves
                    AABB aabb = getStorageAABB(be);
                    if (aabb == null) continue;

                    // XZ distance check
                    double dx = pos.getX() + 0.5 - camPos.x;
                    double dz = pos.getZ() + 0.5 - camPos.z;
                    if (dx * dx + dz * dz > maxRangeSq) continue;

                    color = RenderUtils.withAlpha(color, alpha);

                    Vec3 center = aabb.getCenter();
                    float ex = (float) (center.x - camPos.x);
                    float ey = (float) (center.y - camPos.y);
                    float ez = (float) (center.z - camPos.z);

                    emitClippedStrip(sx, sy, sz, ex, ey, ez, fwd, color, lw, pxToWorld);
                }
            }
        }
    }

    /**
     * Emits a camera-facing filled quad strip with constant screen-pixel
     * width, after clipping the segment against the near plane.
     */
    private static void emitClippedStrip(float sx, float sy, float sz,
                                          float ex, float ey, float ez,
                                          Vector3f fwd, int color,
                                          float pxWidth, float pxToWorld) {
        float dotS = fwd.x * sx + fwd.y * sy + fwd.z * sz;
        float dotE = fwd.x * ex + fwd.y * ey + fwd.z * ez;

        boolean sBehind = dotS < NEAR_PLANE;
        boolean eBehind = dotE < NEAR_PLANE;
        if (sBehind && eBehind) return;

        float csx = sx, csy = sy, csz = sz;
        float cex = ex, cey = ey, cez = ez;

        if (sBehind) {
            float t = (NEAR_PLANE - dotS) / (dotE - dotS);
            csx = sx + (ex - sx) * t;
            csy = sy + (ey - sy) * t;
            csz = sz + (ez - sz) * t;
            dotS = NEAR_PLANE;
        }
        if (eBehind) {
            float t = (NEAR_PLANE - dotS) / (dotE - dotS);
            cex = sx + (ex - sx) * t;
            cey = sy + (ey - sy) * t;
            cez = sz + (ez - sz) * t;
            dotE = NEAR_PLANE;
        }

        float dx = cex - csx, dy = cey - csy, dz = cez - csz;
        if (dx * dx + dy * dy + dz * dz < 1e-8f) return;

        // Camera-facing perpendicular: cross(lineDir, fwd)
        float px = dy * fwd.z - dz * fwd.y;
        float py = dz * fwd.x - dx * fwd.z;
        float pz = dx * fwd.y - dy * fwd.x;
        float pLen = (float) Math.sqrt(px * px + py * py + pz * pz);

        if (pLen < 1e-6f) {
            // View-aligned fallback: cross(lineDir, up)
            px = dz; py = 0; pz = -dx;
            pLen = (float) Math.sqrt(px * px + pz * pz);
            if (pLen < 1e-6f) {
                px = 1; py = 0; pz = 0; pLen = 1;
            }
        }
        float inv = 1.0f / pLen;
        px *= inv; py *= inv; pz *= inv;

        // Depth-adjusted half-widths for constant screen-pixel size
        float depthS = Math.max(dotS, NEAR_PLANE);
        float depthE = Math.max(dotE, NEAR_PLANE);
        float hwS = pxWidth * 0.5f * depthS * pxToWorld;
        float hwE = pxWidth * 0.5f * depthE * pxToWorld;

        RenderUtils.emitFillQuadRelative(
                csx + px * hwS, csy + py * hwS, csz + pz * hwS,
                csx - px * hwS, csy - py * hwS, csz - pz * hwS,
                cex - px * hwE, cey - py * hwE, cez - pz * hwE,
                cex + px * hwE, cey + py * hwE, cez + pz * hwE,
                color);
    }

    // ═══════════════════════════════════════════════════════════
    //  Shader-mode rendering
    // ═══════════════════════════════════════════════════════════

    /**
     * Renders all storage containers via the post-process outline shader.
     * Solid-colour silhouettes are drawn to an offscreen FBO, then a
     * fullscreen pass detects edges and composites fill + outline onto
     * the main framebuffer.
     */
    private void renderShaderEsp(Render3DEvent event, Minecraft mc, ClientLevel level) {
        BlockOutlineShader shader = BlockOutlineShader.get();
        shader.ensureInitialized();
        shader.beginFrame();

        Vec3 camPos = event.getCamera().position();
        double maxRange = range.get();
        double maxRangeSq = maxRange * maxRange;

        int playerChunkX = mc.player.chunkPosition().x;
        int playerChunkZ = mc.player.chunkPosition().z;
        int chunkRange = (int) Math.ceil(maxRange / 16.0);

        for (int cx = playerChunkX - chunkRange; cx <= playerChunkX + chunkRange; cx++) {
            for (int cz = playerChunkZ - chunkRange; cz <= playerChunkZ + chunkRange; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;

                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getBlockPos();
                    double distSq = camPos.distanceToSqr(
                            pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    if (distSq > maxRangeSq) continue;

                    int color = getStorageColor(be);
                    if (color == 0) continue;

                    // Double chests: skip RIGHT half, render merged box from LEFT.
                    if (be instanceof ChestBlockEntity) {
                        BlockState state = be.getBlockState();
                        ChestType type = state.getValue(ChestBlock.TYPE);
                        if (type == ChestType.RIGHT) continue;

                        AABB aabb = chestAABB(pos);
                        if (type == ChestType.LEFT) {
                            Direction facing = state.getValue(ChestBlock.FACING);
                            BlockPos otherPos = pos.relative(facing.getClockWise());
                            aabb = aabb.minmax(chestAABB(otherPos));
                        }
                        if (!RenderUtils.isInFrustum(aabb)) continue;

                        shader.addBox(
                                (float) (aabb.minX - camPos.x), (float) (aabb.minY - camPos.y), (float) (aabb.minZ - camPos.z),
                                (float) (aabb.maxX - camPos.x), (float) (aabb.maxY - camPos.y), (float) (aabb.maxZ - camPos.z),
                                color);
                        continue;
                    }

                    // All other blocks: use VoxelShape for accurate geometry.
                    BlockState state = be.getBlockState();
                    VoxelShape shape = state.getShape(level, pos);
                    if (shape.isEmpty()) {
                        // Fallback to full block if shape is empty
                        shape = net.minecraft.world.phys.shapes.Shapes.block();
                    }

                    if (!RenderUtils.isInFrustum(new AABB(pos))) continue;

                    double bx = pos.getX();
                    double by = pos.getY();
                    double bz = pos.getZ();
                    for (AABB box : shape.toAabbs()) {
                        shader.addBox(
                                (float) (bx + box.minX - camPos.x), (float) (by + box.minY - camPos.y), (float) (bz + box.minZ - camPos.z),
                                (float) (bx + box.maxX - camPos.x), (float) (by + box.maxY - camPos.y), (float) (bz + box.maxZ - camPos.z),
                                color);
                    }
                }
            }
        }

        // Flush boxes to FBO immediately so that entity ESP (which fires
        // at NORMAL priority, i.e. after this HIGH handler) can render
        // entity silhouettes on top of storage silhouettes.
        shader.flushBoxes();

        float fillOpacity = shaderFillAlpha.get() / 255.0f;
        float outlineWidth = shaderLineWidth.get();
        shader.requestRender(outlineWidth, fillOpacity, 1.0f);
    }
}
