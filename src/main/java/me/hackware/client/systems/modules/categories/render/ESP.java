package me.hackware.client.systems.modules.categories.render;

import java.util.ArrayList;
import java.util.Set;

import com.mojang.blaze3d.vertex.PoseStack;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.util.MobHostility;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.render.EspShaderCollector;
import me.hackware.client.render.EspWireframeRenderer;
import me.hackware.client.render.postprocess.BlockOutlineShader;
import me.hackware.client.render.postprocess.WireframeBloom;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.OutlineBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public class ESP extends Module {

    /* ─── singleton accessor (used by mixins) ─── */
    private static ESP INSTANCE;
    public static ESP get() { return INSTANCE; }

    public enum Mode { HITBOX, WIREFRAME, SHADER }

    // Settings
    public final EnumSetting<Mode> mode = addSettings(new EnumSetting<Mode>("Mode", "The ESP rendering mode", Mode.SHADER));
    public final NumberSetting<Integer> range = addSettings(new NumberSetting<Integer>("Range", "The maximum distance to ESP entities", 100).min(1).max(128));

    // Box settings
    private final SettingGroup box = addSettings(new SettingGroup("Box", "Settings for box ESP").visible(() -> mode.get() != Mode.SHADER));
    public final NumberSetting<Integer> boxFillAlpha = box.addSettings(new NumberSetting<Integer>("Fill Opacity", "The transparency of the box fill", 60).min(0).max(255));
    public final NumberSetting<Integer> boxLineAlpha = box.addSettings(new NumberSetting<Integer>("Line Opacity", "The transparency of the box outline", 255).min(0).max(255));
    public final NumberSetting<Float> lineWidth = box.addSettings(new NumberSetting<Float>("Line Width", "The width of the box outline", 1.5f).min(0.5f).max(5.0f).step(0.5f));

    // Wireframe bloom (real post-process: captures lines into FBO, gaussian-ish radial bloom + additive composite)
    private final SettingGroup bloomGroup = box.addSettings(new SettingGroup("Bloom",
            "Shader-based soft glow halo around wireframe lines.")
            .toggleable().defaultValue(false)
            .visible(() -> mode.get() == Mode.WIREFRAME));
    public final NumberSetting<Float> bloomRadius = bloomGroup.addSettings(new NumberSetting<Float>(
            "Radius", "Halo radius in screen pixels.", 12.0f).min(1.0f).max(64.0f).step(1.0f));
    public final NumberSetting<Float> bloomIntensity = bloomGroup.addSettings(new NumberSetting<Float>(
            "Intensity", "Halo brightness multiplier.", 1.5f).min(0.1f).max(4.0f).step(0.1f));
    public final NumberSetting<Float> bloomFalloff = bloomGroup.addSettings(new NumberSetting<Float>(
            "Falloff", "Higher = tighter halo (gaussian sharpness).", 3.0f).min(0.5f).max(8.0f).step(0.5f));

    // Shader settings
    private final SettingGroup shader = addSettings(new SettingGroup("Shader", "Settings for shader ESP").visible(() -> mode.get() == Mode.SHADER));
    public final NumberSetting<Integer> shaderFillAlpha = shader.addSettings(new NumberSetting<Integer>("Opacity", "The transparency of the shader fill", 60).min(0).max(255));
    public final NumberSetting<Float> shaderLineWidth = shader.addSettings(new NumberSetting<Float>("Outline Width", "The width of the shader outline", 1.0f).min(0.0f).max(5.0f).step(0.5f));

    // Targets
    private final SettingGroup targets = addSettings(new SettingGroup("Targets", "Entities to target for ESP"));
    public final SettingGroup players = targets.addSettings(new SettingGroup("Players", "ESP for players").toggleable());
    public final BooleanSetting friends = players.addSettings(new BooleanSetting("Friends", "Show ESP on friends", true));
    public final BooleanSetting enemies = players.addSettings(new BooleanSetting("Enemies", "Show ESP on enemies", true));
    public final BooleanSetting self = players.addSettings(new BooleanSetting("Self", "Show ESP on yourself", false));
    public final BooleanSetting otherPlayers = players.addSettings(new BooleanSetting("Others", "Show ESP on other players", true));

    public final SettingGroup mobs = targets.addSettings(new SettingGroup("Mobs", "ESP for mobs").toggleable().defaultValue(true));
    public final BooleanSetting hostile = mobs.addSettings(new BooleanSetting("Hostile", "Show hostile mobs", true));
    public final BooleanSetting passive = mobs.addSettings(new BooleanSetting("Passive", "Show passive mobs", true));

    public final BooleanSetting items = targets.addSettings(new BooleanSetting("Items", "Show dropped items", true));
    public final BooleanSetting crystals = targets.addSettings(new BooleanSetting("Crystals", "Show end crystals", true));
    public final BooleanSetting misc = targets.addSettings(new BooleanSetting("Other", "Show projectiles and other entities", true));

    public final ListSetting<EntityType<?>> excludedEntities = targets.addSettings(new ListSetting<EntityType<?>>("Excluded", "Entity types to exclude from ESP")
        .options(new ArrayList<>(BuiltInRegistries.ENTITY_TYPE.stream().toList()))
        .nameMapper(et -> et.getDescription().getString())
        .idMapper(et -> BuiltInRegistries.ENTITY_TYPE.getKey(et).toString())
        .defaultValue(Set.of(EntityType.FIREWORK_ROCKET, EntityType.EXPERIENCE_ORB, EntityType.LEASH_KNOT, EntityType.EXPERIENCE_BOTTLE, EntityType.AREA_EFFECT_CLOUD)));

    public ESP() {
        super("ESP", "See entities through walls", Category.RENDER);
        INSTANCE = this;
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {

        if (mode.get() == Mode.WIREFRAME) {
            renderWireframeEsp(event);
            return;
        }

        if (mode.get() == Mode.SHADER) {
            renderShaderEsp(event);
            return;
        }

        if (mode.get() != Mode.HITBOX) return;

        renderHitboxEsp(event);
    }

    private void renderWireframeEsp(Render3DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        Vec3 camPos = event.getCamera().position();
        float partialTick = event.getPartialTick();
        double maxRangeSq = (double) range.get() * range.get();
        int fill = boxFillAlpha.get();
        int line = boxLineAlpha.get();
        float lw = lineWidth.get();

        boolean bloom = bloomGroup.get();
        if (bloom) {
            // Drain any previously-queued no-depth batches to main FBO
            // before redirecting to the bloom FBO.
            RenderUtils.flushPendingBatches();
            WireframeBloom.get().begin();
        }

        EspWireframeRenderer.beginFrame(lw);

        for (Entity entity : level.entitiesForRendering()) {
            if (entity == mc.player && !self.get()) continue;
            if (entity.isInvisible()) continue;

            double distSq = entity.distanceToSqr(camPos);
            if (distSq > maxRangeSq) continue;

            int color = getEntityColor(entity);
            if (color == 0) continue;

            // Wireframe only works for LivingEntity; end crystals have dedicated support
            if (entity instanceof LivingEntity) {
                if (!RenderUtils.isInFrustum(entity.getBoundingBox())) continue;
                EspWireframeRenderer.render(entity, partialTick, color, fill, line);
            } else if (entity instanceof EndCrystal) {
                if (!RenderUtils.isInFrustum(entity.getBoundingBox())) continue;
                EspWireframeRenderer.renderCrystal(entity, partialTick, color, fill, line);
            } else {
                renderBoundingBox(entity, partialTick, color, fill, line, lw);
            }
        }

        EspWireframeRenderer.endFrame();

        if (bloom) {
            // Force draws to flush against the bloom FBO before we unbind it.
            RenderUtils.flushPendingBatches();
            WireframeBloom.get().end();
            WireframeBloom.get().requestComposite(
                    bloomRadius.get(),
                    bloomIntensity.get(),
                    bloomFalloff.get());
        }
    }

    private void renderHitboxEsp(Render3DEvent event) {

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        Camera camera = event.getCamera();
        Vec3 camPos = camera.position();
        float partialTick = event.getPartialTick();
        double maxRange = range.get();
        double maxRangeSq = maxRange * maxRange;

        for (Entity entity : level.entitiesForRendering()) {
            if (entity == mc.player && !self.get()) continue;
            if (entity.isInvisible()) continue;

            double distSq = entity.distanceToSqr(camPos);
            if (distSq > maxRangeSq) continue;

            int color = getEntityColor(entity);
            if (color == 0) continue;

            // Interpolate entity position and build world-space AABB
            double interpX = entity.xOld + (entity.getX() - entity.xOld) * partialTick;
            double interpY = entity.yOld + (entity.getY() - entity.yOld) * partialTick;
            double interpZ = entity.zOld + (entity.getZ() - entity.zOld) * partialTick;

            AABB box = entity.getBoundingBox().move(
                    interpX - entity.getX(),
                    interpY - entity.getY(),
                    interpZ - entity.getZ()
            );

            if (!RenderUtils.isInFrustum(box)) continue;

            int lineAlpha = boxLineAlpha.get();
            int fillAlpha = boxFillAlpha.get();

            if (fillAlpha > 0) {
                int fillColor = RenderUtils.withAlpha(color, fillAlpha);
                RenderUtils.drawBoxFill(box, fillColor);
            }

            if (lineAlpha > 0) {
                int lineColor = RenderUtils.withAlpha(color, lineAlpha);
                RenderUtils.drawBoxOutline(box, lineColor, lineWidth.get());
            }
        }
    }

    /**
     * Renders an entity's bounding box (used as fallback when wireframe is unavailable).
     */
    private void renderBoundingBox(Entity entity, float partialTick, int color,
                                    int fillAlpha, int lineAlpha, float lw) {
        double interpX = entity.xOld + (entity.getX() - entity.xOld) * partialTick;
        double interpY = entity.yOld + (entity.getY() - entity.yOld) * partialTick;
        double interpZ = entity.zOld + (entity.getZ() - entity.zOld) * partialTick;

        AABB box = entity.getBoundingBox().move(
                interpX - entity.getX(),
                interpY - entity.getY(),
                interpZ - entity.getZ()
        );

        if (!RenderUtils.isInFrustum(box)) return;

        if (fillAlpha > 0) {
            RenderUtils.drawBoxFill(box, RenderUtils.withAlpha(color, fillAlpha));
        }
        if (lineAlpha > 0) {
            RenderUtils.drawBoxOutline(box, RenderUtils.withAlpha(color, lineAlpha), lw);
        }
    }

    public boolean isWireframeActive() {
        return isEnabled() && mode.get() == Mode.WIREFRAME;
    }

    public boolean isShaderActive() {
        return isEnabled() && mode.get() == Mode.SHADER;
    }

    // ═══════════════════════════════════════════════════════════
    //  Shader-mode rendering
    // ═══════════════════════════════════════════════════════════

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void renderShaderEsp(Render3DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        BlockOutlineShader shader = BlockOutlineShader.get();
        shader.ensureInitialized();
        shader.beginFrame();

        Camera cam = event.getCamera();
        Vec3 camPos = cam.position();
        float pt = event.getPartialTick();
        double maxRangeSq = (double) range.get() * range.get();

        // Build camera state for renderer.submit()
        CameraRenderState cameraState = new CameraRenderState();
        cameraState.pos = camPos;
        cameraState.blockPos = cam.blockPosition();
        cameraState.orientation = cam.rotation();
        cameraState.initialized = true;
        cameraState.entityPos = camPos;

        // Use an OutlineBufferSource to render flat-colour silhouettes
        // that preserve texture alpha (armor cutouts, item shapes, etc.)
        OutlineBufferSource outlineBuf = new OutlineBufferSource();
        EspShaderCollector collector = new EspShaderCollector(outlineBuf);

        // Use event's PoseStack which already contains camera rotation + bob.
        PoseStack worldPoseStack = event.getPoseStack();

        // Bind the offscreen FBO so all outline draws land there
        shader.bindFbo();

        try {
            for (Entity entity : level.entitiesForRendering()) {
                if (entity == mc.player && !self.get()) continue;
                if (entity.isInvisible()) continue;

                double distSq = entity.distanceToSqr(camPos);
                if (distSq > maxRangeSq) continue;

                int color = getEntityColor(entity);
                if (color == 0) continue;
                if (!RenderUtils.isInFrustum(entity.getBoundingBox())) continue;

                if (isShaderBoxFallbackEntity(entity)) {
                    AABB box = entity.getBoundingBox();
                    shader.addBox(
                            (float) (box.minX - camPos.x),
                            (float) (box.minY - camPos.y),
                            (float) (box.minZ - camPos.z),
                            (float) (box.maxX - camPos.x),
                            (float) (box.maxY - camPos.y),
                            (float) (box.maxZ - camPos.z),
                            color);
                    continue;
                }

                EntityRenderer renderer = mc.getEntityRenderDispatcher().getRenderer(entity);

                EntityRenderState state;
                try {
                    state = (EntityRenderState) renderer.createRenderState(entity, pt);
                } catch (Exception e) { continue; }

                collector.setColor(color);

                Vec3 offset;
                try {
                    offset = renderer.getRenderOffset(state);
                } catch (Exception e) {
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
                } catch (Exception e) {
                    // Fall back to hitbox for entities whose renderer fails
                    AABB box = entity.getBoundingBox();
                    float x1 = (float) (box.minX - camPos.x);
                    float y1 = (float) (box.minY - camPos.y);
                    float z1 = (float) (box.minZ - camPos.z);
                    float x2 = (float) (box.maxX - camPos.x);
                    float y2 = (float) (box.maxY - camPos.y);
                    float z2 = (float) (box.maxZ - camPos.z);
                    shader.addBox(x1, y1, z1, x2, y2, z2, color);
                }

                worldPoseStack.popPose();
            }

            // Flush all outline geometry to the currently-bound FBO
            collector.flush();
        } finally {
            shader.unbindFbo();
        }

        float fillOpacity = shaderFillAlpha.get() / 255.0f;
        float outlineWidth = shaderLineWidth.get();
        shader.requestRender(outlineWidth, fillOpacity, 1.0f);
    }

    private static boolean isShaderBoxFallbackEntity(Entity entity) {
        EntityType<?> type = entity.getType();
        return type == EntityType.ITEM_FRAME
                || type == EntityType.GLOW_ITEM_FRAME;
    }

    public int getWireframeColor(EntityType<?> entityType) {
        // Check exclusion list
        if (entityType != null && excludedEntities.isSelected(entityType)) return 0;

        // Skip entities hidden by NoRender
        NoRender nr = NoRender.get();
        if (nr != null && entityType != null && nr.shouldHideEntity(entityType)) return 0;

        Colors colors = Colors.get();

        // Per-entity-type color override takes priority
        if (entityType != null) {
            Integer override = colors.entityTypeOverrides.getEntry(entityType);
            if (override != null) return 0xFF000000 | override;
        }

        if (entityType == null) {
            if (otherPlayers.get()) return colors.playerColor.toARGB();
            if (hostile.get()) return colors.hostileMobColor.toARGB();
            if (passive.get()) return colors.passiveMobColor.toARGB();
            if (items.get()) return colors.itemColor.toARGB();
            if (crystals.get()) return colors.crystalColor.toARGB();
            return 0;
        }

        if (entityType == EntityType.PLAYER) {
            if (!players.get()) return 0;
            if (otherPlayers.get()) return colors.playerColor.toARGB();
            return 0;
        }

        if (entityType == EntityType.ITEM) {
            return items.get() ? colors.itemColor.toARGB() : 0;
        }

        if (entityType == EntityType.END_CRYSTAL) {
            return crystals.get() ? colors.crystalColor.toARGB() : 0;
        }

        MobCategory category = entityType.getCategory();
        if (!mobs.get()) return 0;
        // Static classification only — no entity instance for runtime anger check
        if (category == MobCategory.MONSTER) {
            return hostile.get() ? colors.hostileMobColor.toARGB() : 0;
        }
        return passive.get() ? colors.passiveMobColor.toARGB() : 0;
    }

    /**
     * Returns the ARGB color for this entity, or 0 if ESP should skip it.
     */
    private int getEntityColor(Entity entity) {
        // Check exclusion list
        if (excludedEntities.isSelected(entity.getType())) return 0;

        // Skip entities hidden by NoRender
        NoRender nr = NoRender.get();
        if (nr != null && nr.shouldHideEntity(entity.getType())) return 0;

        Colors colors = Colors.get();

        // Per-entity-type color override takes priority
        Integer override = colors.entityTypeOverrides.getEntry(entity.getType());
        if (override != null) return 0xFF000000 | override;

        if (entity instanceof Player player) {
            if (!players.get()) return 0;
            Minecraft mc = Minecraft.getInstance();
            if (player == mc.player) {
                if (!self.get()) return 0;
                Freecam freecam = Freecam.get();
                if (freecam == null || !freecam.isEnabled()) {
                    if (mc.options.getCameraType() == CameraType.FIRST_PERSON) return 0;
                }
                return colors.selfColor.toARGB();
            }
            RelationsConfig relations = RelationsConfig.get();
            if (relations.isFriend(player) && friends.get()) return colors.friendColor.toARGB();
            if (relations.isEnemy(player) && enemies.get()) return colors.enemyColor.toARGB();
            if (otherPlayers.get()) return colors.playerColor.toARGB();
            return 0;
        }

        if (entity instanceof ItemEntity) {
            return items.get() ? colors.itemColor.toARGB() : 0;
        }

        if (entity instanceof EndCrystal) {
            return crystals.get() ? colors.crystalColor.toARGB() : 0;
        }

        if (entity instanceof LivingEntity) {
            if (!mobs.get()) return 0;
            MobHostility.HostilityState hostility = MobHostility.getHostility(entity);
            return switch (hostility) {
                case AGGRESSIVE -> hostile.get() ? colors.hostileMobColor.toARGB() : 0;
                case NEUTRAL    -> passive.get() ? colors.neutralMobColor.toARGB() : 0;
                case PASSIVE    -> passive.get() ? colors.passiveMobColor.toARGB() : 0;
            };
        }

        // Non-living entities (projectiles like ender pearls, etc.)
        return misc.get() ? colors.vehicleColor.toARGB() : 0;
    }

}
