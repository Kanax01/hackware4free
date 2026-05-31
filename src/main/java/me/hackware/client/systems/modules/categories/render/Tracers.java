package me.hackware.client.systems.modules.categories.render;

import java.util.ArrayList;
import java.util.Set;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.util.MobHostility;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

public class Tracers extends Module {

    /* ─── singleton accessor (used by mixins) ─── */
    private static Tracers INSTANCE;
    public static Tracers get() { return INSTANCE; }

    public final BooleanSetting dynamicColor = addSettings(new BooleanSetting("Dynamic Color", "Use dynamic colors based on entity distance", true));
    public final NumberSetting<Integer> opacity = addSettings(new NumberSetting<Integer>("Opacity", "The transparency of the tracer lines", 100).min(0).max(255));
    public final NumberSetting<Integer> range = addSettings(new NumberSetting<Integer>("Range", "The maximum distance to draw tracers", 128).min(1).max(256));
    public final BooleanSetting spine = addSettings(new BooleanSetting("Spine", "Draw a vertical line through the entity's center", false));
    public final NumberSetting<Float> lineWidth = addSettings(new NumberSetting<Float>("Width", "The width of the tracer lines", 1.5f).min(0.5f).max(5.0f).step(0.5f));

    // Targets
    private final SettingGroup targets = addSettings(new SettingGroup("Targets", "Entities to draw tracers to"));
    public final SettingGroup players = targets.addSettings(new SettingGroup("Players", "Tracers for players").toggleable().defaultValue(true));
    public final BooleanSetting self = players.addSettings(new BooleanSetting("Self", "Show tracers to yourself", false));
    public final BooleanSetting friends = players.addSettings(new BooleanSetting("Friends", "Show tracers to friends", true));
    public final BooleanSetting enemies = players.addSettings(new BooleanSetting("Enemies", "Show tracers to enemies", true));
    public final BooleanSetting ignoreNakeds = players.addSettings(new BooleanSetting("Ignore Nakeds", "Skip players with no armor equipped", false));
    public final BooleanSetting otherPlayers = players.addSettings(new BooleanSetting("Others", "Show tracers to other players", true));
    public final SettingGroup mobs = targets.addSettings(new SettingGroup("Mobs", "Tracers for mobs").toggleable().defaultValue(false));
    public final BooleanSetting hostile = mobs.addSettings(new BooleanSetting("Hostile", "Show hostile mobs", false));
    public final BooleanSetting passive = mobs.addSettings(new BooleanSetting("Passive", "Show passive mobs", false));
    public final BooleanSetting items = targets.addSettings(new BooleanSetting("Items", "Show dropped items", false));
    public final BooleanSetting crystals = targets.addSettings(new BooleanSetting("Crystals", "Show end crystals", false));
    public final BooleanSetting misc = targets.addSettings(new BooleanSetting("Other", "Show projectiles and other entities", false));
    public final ListSetting<EntityType<?>> excludedEntities = targets.addSettings(new ListSetting<EntityType<?>>("Excluded", "Entity types to exclude from tracers")
        .options(new ArrayList<>(BuiltInRegistries.ENTITY_TYPE.stream().toList()))
        .nameMapper(et -> et.getDescription().getString())
        .idMapper(et -> BuiltInRegistries.ENTITY_TYPE.getKey(et).toString())
        .defaultValue(Set.of(EntityType.FIREWORK_ROCKET, EntityType.EXPERIENCE_ORB, EntityType.LEASH_KNOT, EntityType.EXPERIENCE_BOTTLE, EntityType.AREA_EFFECT_CLOUD)));

    /** Near-plane distance for manual line clipping (matches vanilla). */
    private static final float NEAR_PLANE = 0.05f;

    /**
     * How far along the bobbed forward direction to place the tracer start.
     * Must be greater than {@link #NEAR_PLANE} so the start vertex is clearly
     * in front of the clip plane — this prevents degenerate zero-length lines
     * when an entity is behind the camera.
     */
    private static final float START_DIST = 0.5f;

    public Tracers() {
        super("Tracers", "Draws lines to entities.", Category.RENDER);
        INSTANCE = this;
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        Vec3 camPos = event.getCamera().position();
        float partialTick = event.getPartialTick();
        double maxRangeSq = (double) range.get() * range.get();
        int alpha = opacity.get();
        float lw = lineWidth.get();
        boolean drawSpine = spine.get();
        boolean useDynamic = dynamicColor.get();

        if (alpha <= 0) return;

        // activePose = bobMatrix * camRotConj transforms camera-relative world
        // coords into view space.  Inverting it lets us go view → world.
        Matrix4f invPose = new Matrix4f(event.getPoseStack().last().pose()).invert();

        // Camera forward (direction only — bob rotation included, translation ignored).
        // Used for near-plane dot-product clipping and the perpendicular cross product.
        Vector3f fwd = invPose.transformDirection(new Vector3f(0, 0, -1)).normalize();

        // Pre-compute the pixel-to-world scale factor for constant-width strips.
        // For a perspective projection: worldSize = pixelWidth * depth * 2·tan(fov/2) / screenHeight
        float tanHalfFov = (float) Math.tan(Math.toRadians(RenderUtils.lastFov * 0.5));
        int screenH = mc.getWindow().getHeight();
        float pxToWorld = 2.0f * tanHalfFov / Math.max(screenH, 1);

        // Tracer start: the camera-relative world point that maps to (0,0,-START_DIST)
        // in view space — i.e. the crosshair.  Using transformPosition (not
        // transformDirection) ensures the bob TRANSLATION is included, so the
        // start sticks to the crosshair even during the walk-bob animation.
        Vector3f start = invPose.transformPosition(new Vector3f(0, 0, -START_DIST));
        float sx = start.x;
        float sy = start.y;
        float sz = start.z;

        double colorMaxRange = 64.0;
        double colorMaxRangeSq = colorMaxRange * colorMaxRange;

        for (Entity entity : level.entitiesForRendering()) {
            if (entity == mc.player) {
                if (!self.get()) continue;
                // In first person without freecam, self tracer makes no sense
                Freecam freecam = Freecam.get();
                if (freecam == null || !freecam.isEnabled()) {
                    if (mc.options.getCameraType() == CameraType.FIRST_PERSON) continue;
                }
            }
            if (entity instanceof ArmorStand) continue;
            if (entity.isInvisible()) continue;

            // XZ-only distance for tracer visibility
            double dxEntity = entity.getX() - camPos.x;
            double dzEntity = entity.getZ() - camPos.z;
            double distXZSq = dxEntity * dxEntity + dzEntity * dzEntity;
            if (distXZSq > maxRangeSq) continue;

            int color = getEntityColor(entity);
            if (color == 0) continue;

            // Dynamic color: green (far) → red (close) using full XYZ distance, capped at 64
            if (useDynamic && shouldUseDynamicColor(entity)) {
                double distSq = entity.distanceToSqr(camPos);
                color = getDistanceColor(distSq, colorMaxRangeSq, alpha);
            } else {
                color = RenderUtils.withAlpha(color, alpha);
            }

            // Interpolate entity position for smooth rendering
            double interpX = entity.xOld + (entity.getX() - entity.xOld) * partialTick;
            double interpY = entity.yOld + (entity.getY() - entity.yOld) * partialTick;
            double interpZ = entity.zOld + (entity.getZ() - entity.zOld) * partialTick;

            // Camera-relative coordinates for the entity center
            float entityHeight = entity.getBbHeight();
            float ex = (float)(interpX - camPos.x);
            float ey = (float)(interpY + entityHeight / 2.0 - camPos.y);
            float ez = (float)(interpZ - camPos.z);

            // Draw tracer line from crosshair to entity center, clipping
            // against the near plane so entities behind the camera still
            // show correctly instead of the line vanishing.
            emitClippedStrip(sx, sy, sz, ex, ey, ez, fwd, color, lw, pxToWorld);

            // Spine: vertical line from entity feet to head
            if (drawSpine) {
                float footY = (float)(interpY - camPos.y);
                float headY = (float)(interpY + entityHeight - camPos.y);
                emitClippedStrip(ex, footY, ez, ex, headY, ez, fwd, color, lw, pxToWorld);
            }
        }
    }

    /**
     * Emits a camera-facing filled quad strip with constant screen-pixel
     * width, after clipping the segment against the near plane.
     * <p>
     * Unlike the MC line shader (which computes width from the normal's
     * screen projection and degenerates when the line is view-aligned),
     * this builds explicit billboard geometry whose width is derived from
     * depth, guaranteeing constant rasterised width at any angle.
     *
     * @param fwd       unit camera-forward direction (camera-relative)
     * @param pxWidth   desired width in screen pixels
     * @param pxToWorld pre-computed {@code 2·tan(fov/2) / screenHeight}
     */
    private static void emitClippedStrip(float sx, float sy, float sz,
                                          float ex, float ey, float ez,
                                          Vector3f fwd, int color,
                                          float pxWidth, float pxToWorld) {
        // ── Near-plane clip ─────────────────────────────────────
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

        // ── Line direction ──────────────────────────────────────
        float dx = cex - csx, dy = cey - csy, dz = cez - csz;
        float lineLen = dx * dx + dy * dy + dz * dz;
        if (lineLen < 1e-8f) return;

        // ── Camera-facing perpendicular ─────────────────────────
        // cross(lineDir, viewDir) where viewDir ≈ fwd (camera forward).
        // Using fwd instead of per-vertex view direction avoids twist
        // and is accurate for the near-zero parallax of thin strips.
        float px = dy * fwd.z - dz * fwd.y;
        float py = dz * fwd.x - dx * fwd.z;
        float pz = dx * fwd.y - dy * fwd.x;
        float pLen = (float) Math.sqrt(px * px + py * py + pz * pz);

        if (pLen < 1e-6f) {
            // Line nearly parallel to view — use world-up fallback
            // cross(lineDir, (0,1,0)) = (dz, 0, -dx)
            px = dz; py = 0; pz = -dx;
            pLen = (float) Math.sqrt(px * px + pz * pz);
            if (pLen < 1e-6f) {
                // lineDir ≈ ±Y — use world-right
                px = 1; py = 0; pz = 0; pLen = 1;
            }
        }
        // Normalise perpendicular
        float inv = 1.0f / pLen;
        px *= inv; py *= inv; pz *= inv;

        // ── Depth-adjusted half-widths ──────────────────────────
        // worldHalf = pixelWidth * depth * tan(halfFov) / screenHeight
        //           = pixelWidth * depth * (pxToWorld / 2)
        float depthS = Math.max(dotS, NEAR_PLANE);
        float depthE = Math.max(dotE, NEAR_PLANE);
        float hwS = pxWidth * 0.5f * depthS * pxToWorld;
        float hwE = pxWidth * 0.5f * depthE * pxToWorld;

        // ── Emit quad (camera-relative coordinates) ─────────────
        RenderUtils.emitFillQuadRelative(
                csx + px * hwS, csy + py * hwS, csz + pz * hwS,
                csx - px * hwS, csy - py * hwS, csz - pz * hwS,
                cex - px * hwE, cey - py * hwE, cez - pz * hwE,
                cex + px * hwE, cey + py * hwE, cez + pz * hwE,
                color);
    }

    /**
     * Whether this entity should use the dynamic distance-based color gradient.
     * Only mobs and non-friended players qualify.
     */
    private boolean shouldUseDynamicColor(Entity entity) {
        if (entity instanceof Player player) {
            return !RelationsConfig.get().isFriend(player);
        }
        // All LivingEntity mobs (hostile, passive, neutral)
        if (entity instanceof LivingEntity && !(entity instanceof Player)) {
            return true;
        }
        return false;
    }

    /**
     * Returns an ARGB color interpolated from green (far) to red (close).
     * Uses HSV hue from 120° (green) down to 0° (red) through yellow/orange.
     */
    private static int getDistanceColor(double distSq, double maxRangeSq, int alpha) {
        float ratio = (float) Math.min(Math.sqrt(distSq / maxRangeSq), 1.0);
        // ratio: 0 = on top of entity (red), 1 = at max range (green)
        float hue = ratio * 120f; // 0..120 degrees
        int r, g;
        if (hue <= 60f) {
            r = 255;
            g = (int) (255f * hue / 60f);
        } else {
            r = (int) (255f * (120f - hue) / 60f);
            g = 255;
        }
        return (alpha << 24) | (r << 16) | (g << 8);
    }

    /**
     * Returns the ARGB color for this entity, or 0 if tracers should skip it.
     */
    private int getEntityColor(Entity entity) {
        if (excludedEntities.isSelected(entity.getType())) return 0;

        Colors colors = Colors.get();

        if (entity instanceof Player player) {
            if (!players.get()) return 0;
            Minecraft mc = Minecraft.getInstance();
            if (player == mc.player) {
                return self.get() ? colors.selfColor.toARGB() : 0;
            }
            // Per-entity-type color override takes priority over relation colors
            Integer override = colors.entityTypeOverrides.getEntry(entity.getType());
            if (override != null) return 0xFF000000 | override;
            RelationsConfig relations = RelationsConfig.get();
            if (relations.isFriend(player) && friends.get()) return ignoreNakeds.get() && player.getArmorValue() <= 0 ? 0 : colors.friendColor.toARGB();
            if (relations.isEnemy(player) && enemies.get()) return ignoreNakeds.get() && player.getArmorValue() <= 0 ? 0 : colors.enemyColor.toARGB();
            if (otherPlayers.get()) return ignoreNakeds.get() && player.getArmorValue() <= 0 ? 0 : colors.playerColor.toARGB();
            return 0;
        }

        if (entity instanceof ItemEntity) {
            if (!items.get()) return 0;
            Integer override = colors.entityTypeOverrides.getEntry(entity.getType());
            return override != null ? 0xFF000000 | override : colors.itemColor.toARGB();
        }

        if (entity instanceof EndCrystal) {
            if (!crystals.get()) return 0;
            Integer override = colors.entityTypeOverrides.getEntry(entity.getType());
            return override != null ? 0xFF000000 | override : colors.crystalColor.toARGB();
        }

        if (entity instanceof LivingEntity) {
            if (!mobs.get()) return 0;
            Integer override = colors.entityTypeOverrides.getEntry(entity.getType());
            if (override != null) return 0xFF000000 | override;
            MobHostility.HostilityState hostility = MobHostility.getHostility(entity);
            return switch (hostility) {
                case AGGRESSIVE -> hostile.get() ? colors.hostileMobColor.toARGB() : 0;
                case NEUTRAL    -> passive.get() ? colors.neutralMobColor.toARGB() : 0;
                case PASSIVE    -> passive.get() ? colors.passiveMobColor.toARGB() : 0;
            };
        }

        // Non-living entities (projectiles like ender pearls, etc.)
        if (!misc.get()) return 0;
        Integer override = colors.entityTypeOverrides.getEntry(entity.getType());
        return override != null ? 0xFF000000 | override : colors.vehicleColor.toARGB();
    }
}
