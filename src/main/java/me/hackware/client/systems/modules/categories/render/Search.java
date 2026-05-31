package me.hackware.client.systems.modules.categories.render;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.render.EspShaderCollector;
import me.hackware.client.render.postprocess.BlockOutlineShader;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.MapSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.groups.BoxSettings;
import me.hackware.client.systems.modules.settings.groups.ShaderSettings;
import me.hackware.client.systems.modules.settings.groups.TracerSettings;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public class Search extends Module {

    public enum Mode { BOX, SHADER }

    // Block settings
    private final SettingGroup block = addSettings(new SettingGroup("Blocks", "Settings for block highlighting.").toggleable().defaultValue(true));
    private final ListSetting<Block> blockNames = block.addSettings(new ListSetting<Block>("Targets", "Which types of blocks to highlight.")
        .options(new ArrayList<>(BuiltInRegistries.BLOCK.stream().toList()))
        .nameMapper(b -> b.getName().getString())
        .idMapper(b -> BuiltInRegistries.BLOCK.getKey(b).toString()));
    private final MapSetting<Block, Integer> blockColorOverrides = block.addSettings(new MapSetting<Block, Integer>("Color Overrides", "Override the auto-detected color for specific blocks.")
        .options(() -> new ArrayList<>(blockNames.getSelected()))
        .nameMapper(b -> b.getName().getString())
        .idMapper(b -> BuiltInRegistries.BLOCK.getKey(b).toString())
        .valueType(MapSetting.MapValueType.COLOR)
        .defaultEntryValue(0xFFFFFF));
    { blockNames.onSelectionChanged(blockColorOverrides::refreshOptions); }
    private final BooleanSetting blockTracer = block.addSettings(new BooleanSetting("Tracers", "Whether to draw tracers to highlighted blocks.", true));

    // Entity settings
    private final SettingGroup entity = addSettings(new SettingGroup("Entities", "Settings for entity highlighting.").toggleable().defaultValue(true));
    private final ColorSetting entityColor = entity.addSettings(new ColorSetting("Color", "The color to highlight entities with.", 0x00AAFF));
    private final ListSetting<EntityType<?>> entityTypes = entity.addSettings(new ListSetting<EntityType<?>>("Targets", "Which types of entities to highlight.")
        .options(new ArrayList<>(BuiltInRegistries.ENTITY_TYPE.stream().toList()))
        .nameMapper(entityType -> entityType.getDescription().getString())
        .idMapper(entityType -> BuiltInRegistries.ENTITY_TYPE.getKey(entityType).toString()));
    private final BooleanSetting entityTracer = entity.addSettings(new BooleanSetting("Tracers", "Whether to draw tracers to highlighted entities.", true));

    // General settings
    private final NumberSetting<Integer> range = addSettings(new NumberSetting<Integer>("Range", "The maximum distance to search for", 384).min(16).max(512).step(16));
    private final EnumSetting<Mode> renderMode = addSettings(new EnumSetting<Mode>("Render Mode", "How to render highlighted blocks and entities.", Mode.SHADER));
    private final BoxSettings box = addSettings(new BoxSettings().visible(() -> renderMode.get() == Mode.BOX));
    private final ShaderSettings shader = addSettings(new ShaderSettings().visible(() -> renderMode.get() == Mode.SHADER));
    private final TracerSettings tracers = addSettings(new TracerSettings().visible(() -> (entity.get() && entityTracer.get()) || (block.get() && blockTracer.get())));

    /** Near-plane distance for manual tracer line clipping. */
    private static final float NEAR_PLANE = 0.05f;
    /** Distance along the bobbed forward direction to place the tracer start. */
    private static final float START_DIST = 0.5f;
    /** How often (in ticks) to rescan blocks. */
    private static final int RESCAN_INTERVAL = 10;

    /** A cluster of face-adjacent blocks of the same type. */
    private static class BlockCluster {
        final Block block;
        final List<BlockPos> positions;
        final AABB bounds;

        BlockCluster(Block block, List<BlockPos> positions) {
            this.block = block;
            this.positions = positions;
            AABB aabb = new AABB(positions.get(0));
            for (int i = 1; i < positions.size(); i++) {
                aabb = aabb.minmax(new AABB(positions.get(i)));
            }
            this.bounds = aabb;
        }

        /** Center of the merged bounding box. */
        Vec3 center() {
            return bounds.getCenter();
        }
    }

    private final List<BlockCluster> cachedClusters = new ArrayList<>();
    private final Map<Block, Integer> sampledColors = new HashMap<>();
    private int rescanTimer = 0;

    public Search() {
        super("Search", "Highlights selected blocks and entities in the world", Category.RENDER);
    }

    @Override
    public void onEnable() {
        cachedClusters.clear();
        sampledColors.clear();
        rescanTimer = 0;
    }

    @Override
    public void onDisable() {
        cachedClusters.clear();
        sampledColors.clear();
    }

    // ═══════════════════════════════════════════════════════════
    //  Block scanning (tick-based cache)
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (!block.get()) {
            cachedClusters.clear();
            return;
        }
        if (--rescanTimer > 0) return;
        rescanTimer = RESCAN_INTERVAL;
        rescanBlocks();
    }

    private void rescanBlocks() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            cachedClusters.clear();
            return;
        }

        Set<Block> targets = new HashSet<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            if (blockNames.isSelected(b)) targets.add(b);
        }
        if (targets.isEmpty()) {
            cachedClusters.clear();
            return;
        }

        // Collect all matching positions, grouped by block type
        Map<Block, List<BlockPos>> byType = new HashMap<>();
        Vec3 camPos = mc.player.getEyePosition();
        double maxRange = range.get();
        double maxRangeSq = maxRange * maxRange;

        int playerChunkX = mc.player.chunkPosition().x;
        int playerChunkZ = mc.player.chunkPosition().z;
        int chunkRange = (int) Math.ceil(maxRange / 16.0);

        for (int cx = playerChunkX - chunkRange; cx <= playerChunkX + chunkRange; cx++) {
            for (int cz = playerChunkZ - chunkRange; cz <= playerChunkZ + chunkRange; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;

                LevelChunkSection[] sections = chunk.getSections();
                for (int si = 0; si < sections.length; si++) {
                    LevelChunkSection section = sections[si];
                    if (section == null || section.hasOnlyAir()) continue;

                    // Quick palette check — skip section if none of our targets exist
                    if (!section.getStates().maybeHas(state -> targets.contains(state.getBlock()))) continue;

                    int baseX = cx << 4;
                    int baseY = level.getMinY() + (si << 4);
                    int baseZ = cz << 4;

                    for (int x = 0; x < 16; x++) {
                        for (int y = 0; y < 16; y++) {
                            for (int z = 0; z < 16; z++) {
                                BlockState state = section.getBlockState(x, y, z);
                                if (!targets.contains(state.getBlock())) continue;

                                int bx = baseX + x;
                                int by = baseY + y;
                                int bz = baseZ + z;
                                double distSq = camPos.distanceToSqr(bx + 0.5, by + 0.5, bz + 0.5);
                                if (distSq > maxRangeSq) continue;

                                byType.computeIfAbsent(state.getBlock(), k -> new ArrayList<>())
                                      .add(new BlockPos(bx, by, bz));
                            }
                        }
                    }
                }
            }
        }

        // Flood-fill cluster each block type
        List<BlockCluster> clusters = new ArrayList<>();
        for (Map.Entry<Block, List<BlockPos>> entry : byType.entrySet()) {
            Block block = entry.getKey();
            Set<BlockPos> remaining = new HashSet<>(entry.getValue());
            while (!remaining.isEmpty()) {
                BlockPos seed = remaining.iterator().next();
                remaining.remove(seed);
                List<BlockPos> cluster = new ArrayList<>();
                ArrayDeque<BlockPos> queue = new ArrayDeque<>();
                queue.add(seed);
                cluster.add(seed);
                while (!queue.isEmpty()) {
                    BlockPos cur = queue.poll();
                    for (Direction dir : Direction.values()) {
                        BlockPos neighbor = cur.relative(dir);
                        if (remaining.remove(neighbor)) {
                            cluster.add(neighbor);
                            queue.add(neighbor);
                        }
                    }
                }
                clusters.add(new BlockCluster(block, cluster));
            }
        }

        cachedClusters.clear();
        cachedClusters.addAll(clusters);
    }

    // ═══════════════════════════════════════════════════════════
    //  Render dispatch
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        if (renderMode.get() == Mode.BOX) {
            renderBoxMode(event, mc, level);
        } else {
            renderShaderMode(event, mc, level);
        }

        renderTracers(event, mc, level);
    }

    // ═══════════════════════════════════════════════════════════
    //  Box-mode rendering
    // ═══════════════════════════════════════════════════════════

    private void renderBoxMode(Render3DEvent event, Minecraft mc, ClientLevel level) {
        int fillAlpha = box.boxFillAlpha.get();
        int lineAlpha = box.boxLineAlpha.get();
        float lw = box.lineWidth.get();
        if (fillAlpha <= 0 && lineAlpha <= 0) return;

        Vec3 camPos = event.getCamera().position();

        // Blocks — one merged box per cluster
        if (block.get()) {
            for (BlockCluster cluster : cachedClusters) {
                if (!RenderUtils.isInFrustum(cluster.bounds)) continue;

                int color = getBlockColor(cluster.block);
                if (fillAlpha > 0) {
                    RenderUtils.drawBoxFill(cluster.bounds, RenderUtils.withAlpha(color, fillAlpha));
                }
                if (lineAlpha > 0) {
                    RenderUtils.drawBoxOutline(cluster.bounds, RenderUtils.withAlpha(color, lineAlpha), lw);
                }
            }
        }

        // Entities
        if (entity.get()) {
            int color = entityColor.toARGB();
            double maxRangeSq = (double) range.get() * range.get();

            for (Entity e : level.entitiesForRendering()) {
                if (e == mc.player) continue;
                if (e.isInvisible()) continue;
                if (!entityTypes.isSelected(e.getType())) continue;

                double distSq = e.distanceToSqr(camPos);
                if (distSq > maxRangeSq) continue;

                AABB aabb = e.getBoundingBox();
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

    // ═══════════════════════════════════════════════════════════
    //  Shader-mode rendering
    // ═══════════════════════════════════════════════════════════

    private void renderShaderMode(Render3DEvent event, Minecraft mc, ClientLevel level) {
        BlockOutlineShader blockShader = BlockOutlineShader.get();
        blockShader.ensureInitialized();
        blockShader.beginFrame();

        Vec3 camPos = event.getCamera().position();
        double maxRangeSq = (double) range.get() * range.get();

        // Blocks — render via addBox (individual blocks for accurate shapes)
        if (block.get()) {
            for (BlockCluster cluster : cachedClusters) {
                int color = getBlockColor(cluster.block);
                for (BlockPos pos : cluster.positions) {
                    if (!RenderUtils.isInFrustum(new AABB(pos))) continue;

                    BlockState state = level.getBlockState(pos);
                    VoxelShape shape = state.getShape(level, pos);
                    if (shape.isEmpty()) shape = Shapes.block();

                    double bx = pos.getX();
                    double by = pos.getY();
                    double bz = pos.getZ();
                    for (AABB aabb : shape.toAabbs()) {
                        blockShader.addBox(
                            (float) (bx + aabb.minX - camPos.x), (float) (by + aabb.minY - camPos.y), (float) (bz + aabb.minZ - camPos.z),
                            (float) (bx + aabb.maxX - camPos.x), (float) (by + aabb.maxY - camPos.y), (float) (bz + aabb.maxZ - camPos.z),
                            color);
                    }
                }
            }
        }

        // Entities — render via model submission (silhouette) with addBox fallback
        if (entity.get()) {
            int color = entityColor.toARGB();
            float pt = event.getPartialTick();
            Camera cam = event.getCamera();

            CameraRenderState cameraState = new CameraRenderState();
            cameraState.pos = camPos;
            cameraState.blockPos = cam.blockPosition();
            cameraState.orientation = cam.rotation();
            cameraState.initialized = true;
            cameraState.entityPos = camPos;

            OutlineBufferSource outlineBuf = new OutlineBufferSource();
            EspShaderCollector collector = new EspShaderCollector(outlineBuf);
            PoseStack worldPoseStack = event.getPoseStack();

            blockShader.bindFbo();
            try {
                for (Entity e : level.entitiesForRendering()) {
                    if (e == mc.player) continue;
                    if (e.isInvisible()) continue;
                    if (!entityTypes.isSelected(e.getType())) continue;

                    double distSq = e.distanceToSqr(camPos);
                    if (distSq > maxRangeSq) continue;
                    if (!RenderUtils.isInFrustum(e.getBoundingBox())) continue;

                    EntityRenderer renderer = mc.getEntityRenderDispatcher().getRenderer(e);

                    EntityRenderState state;
                    try {
                        state = (EntityRenderState) renderer.createRenderState(e, pt);
                    } catch (Exception ex) { continue; }

                    collector.setColor(color);

                    Vec3 offset;
                    try {
                        offset = renderer.getRenderOffset(state);
                    } catch (Exception ex) {
                        offset = Vec3.ZERO;
                    }

                    worldPoseStack.pushPose();
                    worldPoseStack.translate(
                        state.x + offset.x - camPos.x,
                        state.y + offset.y - camPos.y,
                        state.z + offset.z - camPos.z
                    );

                    try {
                        renderer.submit(state, worldPoseStack, collector, cameraState);
                    } catch (Exception ex) {
                        AABB aabb = e.getBoundingBox();
                        blockShader.addBox(
                            (float) (aabb.minX - camPos.x), (float) (aabb.minY - camPos.y), (float) (aabb.minZ - camPos.z),
                            (float) (aabb.maxX - camPos.x), (float) (aabb.maxY - camPos.y), (float) (aabb.maxZ - camPos.z),
                            color);
                    }

                    worldPoseStack.popPose();
                }

                collector.flush();
            } finally {
                blockShader.unbindFbo();
            }
        }

        blockShader.flushBoxes();

        float fillOpacity = shader.fillAlpha.get() / 255.0f;
        float outlineWidth = shader.lineWidth.get();
        blockShader.requestRender(outlineWidth, fillOpacity, 1.0f);
    }

    // ═══════════════════════════════════════════════════════════
    //  Tracers
    // ═══════════════════════════════════════════════════════════

    private void renderTracers(Render3DEvent event, Minecraft mc, ClientLevel level) {
        if (!tracers.get()) return;
        int alpha = tracers.tracerOpacity.get();
        if (alpha <= 0) return;

        float lw = tracers.tracerWidth.get();
        Vec3 camPos = event.getCamera().position();
        double maxRangeSq = (double) tracers.tracerRange.get() * tracers.tracerRange.get();

        Matrix4f invPose = new Matrix4f(event.getPoseStack().last().pose()).invert();
        Vector3f fwd = invPose.transformDirection(new Vector3f(0, 0, -1)).normalize();

        float tanHalfFov = (float) Math.tan(Math.toRadians(RenderUtils.lastFov * 0.5));
        int screenH = mc.getWindow().getHeight();
        float pxToWorld = 2.0f * tanHalfFov / Math.max(screenH, 1);

        Vector3f start = invPose.transformPosition(new Vector3f(0, 0, -START_DIST));
        float sx = start.x;
        float sy = start.y;
        float sz = start.z;

        // Block tracers — one per cluster (XZ distance)
        if (block.get() && blockTracer.get()) {
            for (BlockCluster cluster : cachedClusters) {
                Vec3 center = cluster.center();
                double dx = center.x - camPos.x;
                double dz = center.z - camPos.z;
                if (dx * dx + dz * dz > maxRangeSq) continue;

                int color = RenderUtils.withAlpha(getBlockColor(cluster.block), alpha);

                float ex = (float) (center.x - camPos.x);
                float ey = (float) (center.y - camPos.y);
                float ez = (float) (center.z - camPos.z);

                emitClippedStrip(sx, sy, sz, ex, ey, ez, fwd, color, lw, pxToWorld);
            }
        }

        // Entity tracers (XZ distance)
        if (entity.get() && entityTracer.get()) {
            int color = RenderUtils.withAlpha(entityColor.toARGB(), alpha);
            float pt = event.getPartialTick();

            for (Entity e : level.entitiesForRendering()) {
                if (e == mc.player) continue;
                if (e.isInvisible()) continue;
                if (!entityTypes.isSelected(e.getType())) continue;

                double dx = e.getX() - camPos.x;
                double dz = e.getZ() - camPos.z;
                if (dx * dx + dz * dz > maxRangeSq) continue;

                double interpX = e.xOld + (e.getX() - e.xOld) * pt;
                double interpY = e.yOld + (e.getY() - e.yOld) * pt;
                double interpZ = e.zOld + (e.getZ() - e.zOld) * pt;

                float entityHeight = e.getBbHeight();
                float ex = (float) (interpX - camPos.x);
                float ey = (float) (interpY + entityHeight / 2.0 - camPos.y);
                float ez = (float) (interpZ - camPos.z);

                emitClippedStrip(sx, sy, sz, ex, ey, ez, fwd, color, lw, pxToWorld);
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Block color resolution
    // ═══════════════════════════════════════════════════════════

    /**
     * Returns the ARGB colour for a block — first checks manual overrides,
     * then falls back to a cached alpha-weighted average of the block's
     * particle texture.
     */
    private int getBlockColor(Block block) {
        Integer override = blockColorOverrides.getEntry(block);
        if (override != null) return 0xFF000000 | override;
        return sampleBlockColor(block);
    }

    private int sampleBlockColor(Block block) {
        Integer cached = sampledColors.get(block);
        if (cached != null) return cached;

        int color = 0xFFFFFFFF; // fallback white
        try {
            Minecraft mc = Minecraft.getInstance();
            BlockModelShaper shaper = mc.getBlockRenderer().getBlockModelShaper();
            TextureAtlasSprite sprite = shaper.getParticleIcon(block.defaultBlockState());
            if (sprite != null) {
                SpriteContents contents = sprite.contents();
                Identifier spriteId = contents.name();
                Identifier textureId = Identifier.fromNamespaceAndPath(
                        spriteId.getNamespace(), "textures/" + spriteId.getPath() + ".png");

                var optional = mc.getResourceManager().getResource(textureId);
                if (optional.isPresent()) {
                    try (InputStream stream = optional.get().open();
                         NativeImage image = NativeImage.read(stream)) {
                        long r = 0, g = 0, b = 0, alphaSum = 0;
                        for (int y = 0; y < image.getHeight(); y++) {
                            for (int x = 0; x < image.getWidth(); x++) {
                                int pixel = image.getPixel(x, y);
                                int a = (pixel >>> 24) & 0xFF;
                                if (a == 0) continue;
                                r += (long) ((pixel >> 16) & 0xFF) * a;
                                g += (long) ((pixel >> 8) & 0xFF) * a;
                                b += (long) (pixel & 0xFF) * a;
                                alphaSum += a;
                            }
                        }
                        if (alphaSum > 0) {
                            color = 0xFF000000
                                    | ((int) (r / alphaSum) << 16)
                                    | ((int) (g / alphaSum) << 8)
                                    | (int) (b / alphaSum);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        sampledColors.put(block, color);
        return color;
    }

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

        float px = dy * fwd.z - dz * fwd.y;
        float py = dz * fwd.x - dx * fwd.z;
        float pz = dx * fwd.y - dy * fwd.x;
        float pLen = (float) Math.sqrt(px * px + py * py + pz * pz);

        if (pLen < 1e-6f) {
            px = dz; py = 0; pz = -dx;
            pLen = (float) Math.sqrt(px * px + pz * pz);
            if (pLen < 1e-6f) {
                px = 1; py = 0; pz = 0; pLen = 1;
            }
        }
        float inv = 1.0f / pLen;
        px *= inv; py *= inv; pz *= inv;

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
}
