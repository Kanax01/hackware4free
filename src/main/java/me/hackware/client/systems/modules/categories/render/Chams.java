package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EndCrystalRenderer;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;

import java.util.ArrayList;

/**
 * Chams module — renders entity models through walls (behind-walls-only).
 * <p>
 * When an entity is visible normally it renders with vanilla shading.
 * When occluded by terrain/walls the chams pass (GREATER depth test)
 * makes it visible with the configured color.
 */
public class Chams extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    /* ─── singleton accessor (used by mixins) ─── */
    private static Chams INSTANCE;

    public static Chams get() {
        return INSTANCE;
    }

    public final SettingGroup crystalGroup = addSettings(new SettingGroup("Crystals", "End crystal render settings").toggleable().defaultValue(false));
    public final NumberSetting<Float> crystalRotationSpeed = crystalGroup.addSettings(new NumberSetting<>("Rotation Speed", "Crystal rotation speed multiplier", 0.3f).min(0.0f).max(10.0f).step(0.05f));
    public final NumberSetting<Float> crystalBounceSpeed = crystalGroup.addSettings(new NumberSetting<>("Bounce Speed", "Crystal bounce speed multiplier", 0.6f).min(0.0f).max(10.0f).step(0.05f));
    public final NumberSetting<Float> crystalBounceDistance = crystalGroup.addSettings(new NumberSetting<>("Bounce Distance", "Crystal bounce distance multiplier", 1.0f).min(0.0f).max(5.0f).step(0.05f));
    public final NumberSetting<Float> crystalScale = crystalGroup.addSettings(new NumberSetting<>("Scale", "Crystal render scale", 0.6f).min(0.1f).max(3.0f).step(0.05f));
    public final EnumSetting<CrystalModel> crystalModel = crystalGroup.addSettings(new EnumSetting<>("Model", "Custom crystal shape (replaces the vanilla cube + base + beam)", CrystalModel.Vanilla));
    public final ColorSetting crystalCustomColor = crystalGroup.addSettings(new ColorSetting("Custom Color", "Wireframe color for the custom model", 0xC9A0FF).alpha()
        .visible(() -> crystalModel.get() != CrystalModel.Vanilla));
    public final NumberSetting<Float> crystalCustomLineWidth = crystalGroup.addSettings(new NumberSetting<Float>("Custom Line Width", "Wireframe line width for the custom model", 1.5f)
        .min(0.5f).max(8.0f).step(0.1f)
        .visible(() -> crystalModel.get() != CrystalModel.Vanilla));
    public final NumberSetting<Integer> crystalRingCount = crystalGroup.addSettings(new NumberSetting<Integer>("Ring Count", "How many vanilla-style frame rings", 2)
        .min(1).max(5).step(1)
        .visible(() -> crystalModel.get() == CrystalModel.RingedDecahedron));
    public final NumberSetting<Float> crystalRingRadius = crystalGroup.addSettings(new NumberSetting<Float>("Ring Radius", "Ring frame radius as a multiple of the crystal scale", 1.5f)
        .min(0.5f).max(4.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.RingedDecahedron));
    public final NumberSetting<Float> crystalRingSpinSpeed = crystalGroup.addSettings(new NumberSetting<Float>("Ring Spin Speed", "Ring spin speed multiplier", 1.0f)
        .min(0.0f).max(10.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.RingedDecahedron));

    public final NumberSetting<Integer> hectoRingCount = crystalGroup.addSettings(new NumberSetting<Integer>("Hecto Ring Count", "How many orbital rings around the d100", 3)
        .min(0).max(8).step(1)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron));
    public final NumberSetting<Float> hectoScale = crystalGroup.addSettings(new NumberSetting<Float>("Hecto Scale", "Extra size multiplier for the d100 sphere", 2.0f)
        .min(0.5f).max(5.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron));
    public final NumberSetting<Float> hectoRingRadius = crystalGroup.addSettings(new NumberSetting<Float>("Hecto Ring Radius", "Hectohedron ring radius as a multiple of the crystal scale", 1.5f)
        .min(0.5f).max(4.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron));
    public final NumberSetting<Float> hectoRingSpinSpeed = crystalGroup.addSettings(new NumberSetting<Float>("Hecto Ring Spin Speed", "Hectohedron ring spin speed multiplier", 1.0f)
        .min(0.0f).max(10.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron));
    public final NumberSetting<Float> hectoSpinSpeed = crystalGroup.addSettings(new NumberSetting<Float>("Hecto Spin Speed", "Spin speed of the d100 sphere itself", 0.6f)
        .min(0.0f).max(10.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron));
    public final NumberSetting<Float> hectoSpinTilt = crystalGroup.addSettings(new NumberSetting<Float>("Hecto Spin Tilt", "Tilt of the d100's spin axis (degrees from vertical)", 20.0f)
        .min(0.0f).max(90.0f).step(1.0f)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron));
    public final BooleanSetting hectoFill = crystalGroup.addSettings(new BooleanSetting("Hecto Face Fill", "Fill the d100's hex/pent faces", false)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron));
    public final NumberSetting<Integer> hectoFillAlpha = crystalGroup.addSettings(new NumberSetting<Integer>("Hecto Fill Alpha", "Fill opacity (0-255)", 60)
        .min(0).max(255).step(1)
        .visible(() -> crystalModel.get() == CrystalModel.Hectohedron && hectoFill.get()));

    public final NumberSetting<Float> cell24Scale = crystalGroup.addSettings(new NumberSetting<Float>("24-Cell Scale", "Size multiplier for the unfolding 24-cell", 2.0f)
        .min(0.5f).max(5.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Cell24));
    public final NumberSetting<Float> cell24SpinSpeed = crystalGroup.addSettings(new NumberSetting<Float>("24-Cell 4D Spin Speed", "Speed of the 4D rotation that causes the polytope to unfold", 0.4f)
        .min(0.0f).max(5.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Cell24));
    public final NumberSetting<Float> cell24YawSpeed = crystalGroup.addSettings(new NumberSetting<Float>("24-Cell 3D Spin Speed", "Speed of the 3D yaw of the projected polytope", 0.3f)
        .min(0.0f).max(5.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Cell24));
    public final NumberSetting<Float> cell24Perspective = crystalGroup.addSettings(new NumberSetting<Float>("24-Cell Perspective", "4D camera distance (higher = flatter Schlegel projection)", 2.5f)
        .min(1.2f).max(6.0f).step(0.05f)
        .visible(() -> crystalModel.get() == CrystalModel.Cell24));

    public enum CrystalModel { Vanilla, RingedDecahedron, Icosahedron, Hectohedron, Cell24 }

    private final SettingGroup thruWalls = addSettings(new SettingGroup("Through Walls", "Render things through walls").toggleable());
    private final BooleanSetting lighting = thruWalls.addSettings(new BooleanSetting("Apply Lighting", "Apply lighting to chams", true));
    private final NumberSetting<Float> range = thruWalls.addSettings(new NumberSetting<>("Range", "Maximum render-through-walls range", 100.0f).min(10.0f).max(200.0f).step(1.0f));
    public final ListSetting<ParticleType<?>> particles = thruWalls.addSettings(new ListSetting<ParticleType<?>>("Particles", "Which particle types to render through walls")
        .options(new ArrayList<>(BuiltInRegistries.PARTICLE_TYPE.stream().toList()))
        .nameMapper(pt -> BuiltInRegistries.PARTICLE_TYPE.getKey(pt).getPath().replace('_', ' '))
        .idMapper(pt -> BuiltInRegistries.PARTICLE_TYPE.getKey(pt).toString()));
    private final SettingGroup targets = thruWalls.addSettings(new SettingGroup("Targets", "Which entity types to render through walls"));
    public final BooleanSetting crystals = targets.addSettings(new BooleanSetting("Crystals", "Render chams on end crystals", true));
    public final BooleanSetting players = targets.addSettings(new BooleanSetting("Players", "Chams for player entities", true));
    private final SettingGroup mobs = targets.addSettings(new SettingGroup("Mobs", "Render chams on mobs").toggleable());
    public final BooleanSetting animals = mobs.addSettings(new BooleanSetting("Animals", "Render chams on animals"));
    public final BooleanSetting monsters = mobs.addSettings(new BooleanSetting("Monsters", "Render chams on monsters"));
    public final BooleanSetting ambient = mobs.addSettings(new BooleanSetting("Neutral", "Render chams on neutral mobs"));
    private final ListSetting<EntityType<?>> other = targets.addSettings(new ListSetting<EntityType<?>>("Others", "Other entity types to render with chams, if in range")
        .options(new ArrayList<>(BuiltInRegistries.ENTITY_TYPE.stream().toList()))
        .nameMapper(et -> BuiltInRegistries.ENTITY_TYPE.getKey(et).getPath().replace('_', ' '))
        .idMapper(et -> BuiltInRegistries.ENTITY_TYPE.getKey(et).toString()));

    /* ─── constructor ─── */

    public Chams() {
        super("Chams", "Renders entity models through walls", Category.RENDER);
        INSTANCE = this;
    }

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        renderCustomCrystals(event);
    }

    /**
     * Emit the configured custom crystal shape for every loaded end-crystal entity.
     * Runs every frame (when a non-Vanilla model is selected), driven by
     * {@code tickCount} plus the partial tick for smooth bounce/rotation.
     */
    private void renderCustomCrystals(Render3DEvent event) {
        if (mc.level == null) return;
        CrystalModel model = getActiveCrystalModel();
        if (model == CrystalModel.Vanilla) return;
        if (RenderUtils.isIrisShadowPass()) return;

        // If ESP's wireframe pass will render crystals this frame, let it handle
        // the custom shape so it gets ESP's bloom wrap automatically.
        ESP esp = ESP.get();
        boolean espWillDraw = esp != null && esp.isWireframeActive() && esp.crystals.get();
        if (espWillDraw) return;

        float partial = event.getPartialTick();
        int color = crystalCustomColor.toARGB();
        float lineWidth = crystalCustomLineWidth.get();
        float scale = crystalScale.get() * 0.6f; // shrink to roughly match the vanilla cube footprint
        float rotSpeedMul = crystalRotationSpeed.get();
        float bounceSpeedMul = crystalBounceSpeed.get();
        float bounceDistMul = crystalBounceDistance.get();

        int ringCount = crystalRingCount.get();
        float ringRadiusMul = crystalRingRadius.get();
        float ringSpinSpeed = crystalRingSpinSpeed.get();

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof EndCrystal crystal)) continue;
            emitCustomCrystalInternal(crystal, partial, model, color, lineWidth,
                    rotSpeedMul, bounceSpeedMul, bounceDistMul,
                    ringCount, ringRadiusMul, ringSpinSpeed);
        }
    }

    /**
     * Emits the configured custom shape for a single crystal — called by
     * {@code EspWireframeRenderer.renderCrystal} during the ESP wireframe pass
     * so that ESP's bloom capture window catches the line emits. The {@code esp}
     * parameter pre-applies any ESP-side color/alpha for the crystal.
     */
    public void emitCustomCrystal(EndCrystal crystal, float partialTick, int espColorArgb) {
        if (mc.level == null) return;
        CrystalModel model = getActiveCrystalModel();
        if (model == CrystalModel.Vanilla) return;
        if (RenderUtils.isIrisShadowPass()) return;

        emitCustomCrystalInternal(crystal, partialTick, model,
                espColorArgb,
                crystalCustomLineWidth.get(),
                crystalRotationSpeed.get(),
                crystalBounceSpeed.get(),
                crystalBounceDistance.get(),
                crystalRingCount.get(),
                crystalRingRadius.get(),
                crystalRingSpinSpeed.get());
    }

    private void emitCustomCrystalInternal(EndCrystal crystal, float partial, CrystalModel model,
                                            int color, float lineWidth,
                                            float rotSpeedMul, float bounceSpeedMul, float bounceDistMul,
                                            int ringCount, float ringRadiusMul, float ringSpinSpeed) {
        double x = Mth.lerp(partial, crystal.xOld, crystal.getX());
        double y = Mth.lerp(partial, crystal.yOld, crystal.getY());
        double z = Mth.lerp(partial, crystal.zOld, crystal.getZ());

        float scale = crystalScale.get() * 0.6f;
        // Random phase offset per crystal so they don't all start at spin=0 bounce=0
        float ageTicks = crystal.tickCount + partial + phaseOffset(crystal.getId());
        float baseY    = EndCrystalRenderer.getY(0f);
        float bouncedY = EndCrystalRenderer.getY(ageTicks * bounceSpeedMul);
        double centreY = y + 0.5 + (bouncedY - baseY) * bounceDistMul;

        float yawDeg = ageTicks * 3.0f * rotSpeedMul;

        switch (model) {
            case Icosahedron -> CrystalModels.renderIcosahedron(
                    x, centreY, z, scale, yawDeg, color, lineWidth);
            case Hectohedron -> {
                float hectoSize  = scale * hectoScale.get();
                float spinDeg    = ageTicks * 3.0f * hectoSpinSpeed.get();
                float tiltDeg    = hectoSpinTilt.get();
                int   fillAlpha  = hectoFill.get() ? hectoFillAlpha.get() : 0;
                int   fillColor  = (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, fillAlpha)) << 24);
                CrystalModels.renderHectohedron(
                        x, centreY, z, hectoSize,
                        spinDeg, tiltDeg,
                        color, lineWidth,
                        hectoFill.get(), fillColor);
                CrystalModels.renderHectohedronRings(
                        x, centreY, z, hectoSize, color, lineWidth,
                        hectoRingCount.get(),
                        hectoRingRadius.get(),
                        ageTicks * 3.0f * hectoRingSpinSpeed.get());
            }
            case RingedDecahedron -> CrystalModels.renderRingedDecahedron(
                    x, centreY, z, scale, yawDeg, color, lineWidth,
                    ringCount, ringRadiusMul, ageTicks * 3.0f * ringSpinSpeed);
            case Cell24 -> CrystalModels.renderCell24(
                    x, centreY, z,
                    scale * cell24Scale.get(),
                    ageTicks * 3.0f * cell24SpinSpeed.get(),
                    ageTicks * 3.0f * cell24YawSpeed.get(),
                    cell24Perspective.get(),
                    color, lineWidth);
            default -> { /* Vanilla handled by callers */ }
        }
    }

    /* ─── helpers (called by LivingEntityRendererMixin) ─── */

    /**
     * Deterministic pseudo-random phase offset derived from an entity ID so
     * each crystal starts mid-spin/mid-bounce (matches vanilla visual variance).
     */
    public static float phaseOffset(int entityId) {
        return (float) ((entityId * 493286711L) & 0x3FFL); // 0-1023 ticks
    }

    /**
     * Compute the squared horizontal (XZ) distance between two points.
     */
    public static double xzDistSq(double x1, double z1, double x2, double z2) {
        double dx = x1 - x2;
        double dz = z1 - z2;
        return dx * dx + dz * dz;
    }

    /**
     * Checks whether chams should apply based on render-state information.
     * <p>
     * Handles all three Iris scenarios:
     * <ol>
     *   <li><b>Iris absent</b> — vanilla pipeline with {@code NO_DEPTH_TEST}.</li>
     *   <li><b>Iris installed, shaders off</b> — Iris is loaded but inactive;
     *       our pipelines are registered via {@link IrisCompat#assignPipeline}
     *       and vanilla depth state is respected.</li>
     *   <li><b>Iris active</b> — shaders are rendering; our chams pipelines
     *       are assigned to {@code IrisProgram.ENTITIES} so Iris honours the
     *       {@code NO_DEPTH_TEST} depth function.  Shadow-pass rendering is
     *       skipped to prevent artefacts in the shadow map.</li>
     * </ol>
     *
     * @param entityType            the entity's type
     * @param distanceToCameraSq  squared XZ distance from the camera
     * @return {@code true} if chams should override the render type
     */
    public boolean shouldApply(EntityType<?> entityType, double distanceToCameraSq) {
        if (!isEnabled() || !thruWalls.get()) return false;
        // Iris shadow pass — skip chams to avoid shadow-map artefacts
        if (RenderUtils.isIrisShadowPass()) return false;

        double maxRange = range.get();
        if (distanceToCameraSq > maxRange * maxRange) return false;

        if (entityType == EntityType.PLAYER) return players.get();

        // Mob categories — gated by the "Mobs" group toggle
        if (mobs.get()) {
            MobCategory category = entityType.getCategory();
            if (category == MobCategory.MONSTER) return monsters.get();
            if (category == MobCategory.AMBIENT
                    || category == MobCategory.WATER_AMBIENT) {
                return ambient.get();
            }
            if (category == MobCategory.CREATURE
                    || category == MobCategory.WATER_CREATURE
                    || category == MobCategory.UNDERGROUND_WATER_CREATURE
                    || category == MobCategory.AXOLOTLS) {
                return animals.get();
            }
        }

        // Fallback: user-selected entity types from the "Others" list
        return other.isSelected(entityType);
    }

    /**
     * Whether lighting should be applied to through-walls rendering.
     * When {@code false}, fullbright (max light) is used instead.
     */
    public boolean isLightingEnabled() {
        return lighting.get();
    }

    /**
     * Checks whether crystal chams should apply.
     *
     * @param xzDistanceToCameraSq squared XZ distance from the camera
     * @return {@code true} if crystal chams is enabled and in range
     */
    public boolean shouldApplyCrystal(double xzDistanceToCameraSq) {
        if (!isEnabled() || !thruWalls.get() || !crystals.get()) return false;
        if (RenderUtils.isIrisShadowPass()) return false;
        double maxRange = range.get();
        return xzDistanceToCameraSq <= maxRange * maxRange;
    }

    /**
     * Checks whether the crystal visual-modification settings (rotation speed,
     * bounce speed, scale, etc.) should be applied.
     */
    public boolean shouldModifyCrystal() {
        return isEnabled() && crystalGroup.get();
    }

    /**
     * Returns the currently active custom crystal shape, or {@link CrystalModel#Vanilla}
     * when the crystal group is disabled (so the vanilla cube/base/beam render
     * normally). Consumed by {@code EndCrystalRendererMixin} and {@code EspWireframeRenderer}
     * to suppress the vanilla model when a custom shape is selected.
     */
    public CrystalModel getActiveCrystalModel() {
        if (!shouldModifyCrystal()) return CrystalModel.Vanilla;
        return crystalModel.get();
    }

    /**
     * Checks whether a given particle type should render through walls.
     *
     * @param type                  the particle type
     * @param xzDistanceToCameraSq  squared XZ distance from the camera
     * @return {@code true} if the particle type is selected and in range
     */
    public boolean shouldApplyParticle(ParticleType<?> type, double xzDistanceToCameraSq) {
        if (!isEnabled() || !thruWalls.get()) return false;
        if (RenderUtils.isIrisShadowPass()) return false;
        double maxRange = range.get();
        if (xzDistanceToCameraSq > maxRange * maxRange) return false;
        return particles.isSelected(type);
    }

    /**
     * Returns {@code true} when particle through-walls rendering
     * should be active (module enabled, thruWalls on, at least one
     * particle type selected).
     */
    public boolean isParticleChamsActive() {
        return isEnabled() && thruWalls.get()
                && !particles.getSelected().isEmpty();
    }
}
