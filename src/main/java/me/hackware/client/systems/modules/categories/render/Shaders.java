package me.hackware.client.systems.modules.categories.render;

import com.mojang.blaze3d.vertex.PoseStack;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render3DEvent;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.HackwareClient;
import me.hackware.client.render.EspShaderCollector;
import me.hackware.client.render.postprocess.EntityShader;
import me.hackware.client.render.postprocess.EntityShader.ChannelId;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

public class Shaders extends Module {

    enum Mode {

        DEFAULT(false, false, false, 1.0, false),
        MARBLE(true, true, true, 0.75, false),
        GALAXY(true, true, true, 0.1, false),
        WHIRL(true, true, true, 0.6, false),
        TRIPPY(true, true, true, 0.8, false),
        FLOW(true, true, true, 0.5, false),
        SQUARES(true, true, true, 0.5, false),
        PIXEL_RAIN(true, true, true, 0.5, false),
        ZEBRA(true, true, true, 0.5, false),
        HIVE(true, true, true, 0.5, false),
        BLOCKS(true, true, true, 0.5, false),
        VORONOI(true, true, true, 0.5, false),
        STARS(true, true, true, 0.5, false),
        FIREWORKS(true, true, true, 0.5, false),
        SMOKE(true, true, true, 0.5, false),
        TRUCHET(true, true, true, 0.5, false),
        PLASMA(true, true, true, 0.5, false),
        WAVES(true, true, true, 0.5, false),
        VEINS(true, true, true, 0.5, false),
        WATER(true, true, true, 0.5, true),
        MARBLE2(true, true, true, 0.5, true),
        SMOKE2(true, true, true, 0.5, true),
        BALATRO(true, true, true, 0.5, true),
        FIBER(true, true, true, 0.5, true),
        PHANTOM(true, true, true, 0.5, true),
        RAYMARCH(true, true, true, 0.5, true),
        SIGMOIDS(true, true, true, 0.5, true),
        CONTOUR(true, true, true, 0.5, true),
        VORONOI2(true, true, true, 0.5, true),
        WEIRD(true, true, true, 0.5, true),
        WARP(true, true, true, 0.5, true),
        TILING(true, true, true, 0.5, true),
        NEBULA(true, true, true, 0.5, true),
        GRADIENT(false, true, true, 0.5, false);

        private final boolean canContrast;
        private final boolean canScale;
        private final boolean canSpeed;
        private final double timeScaleBase;
        private final boolean defaultColors;
        Mode(boolean canContrast, boolean canScale, boolean canSpeed, double timeScaleBase, boolean defaultColors) {
            this.canContrast = canContrast;
            this.canScale = canScale;
            this.canSpeed = canSpeed;
            this.timeScaleBase = timeScaleBase;
            this.defaultColors = defaultColors;
        }
        public boolean canContrast() { return canContrast; }
        public boolean canScale() { return canScale; }
        public boolean canSpeed() { return canSpeed; }
        public double timeScaleBase() { return timeScaleBase; }
        public boolean hasDefaultColors() { return defaultColors; }
    }

    /* ─── singleton accessor (used by mixins) ─── */
    private static Shaders INSTANCE;
    public static Shaders get() { return INSTANCE; }

    private final EnumSetting<Mode> mode = addSettings(new EnumSetting<Mode>("Mode", "Shader pattern to apply to entities.", Mode.DEFAULT));
    private final NumberSetting<Double> contrast = addSettings(new NumberSetting<Double>("Contrast", "Adjusts the contrast of the shader patterns.", 1.0).max(3.0).min(0.25).step(0.01).visible(() -> mode.get().canContrast()));
    private final NumberSetting<Double> scale = addSettings(new NumberSetting<Double>("Scale", "Scales the shader pattern across modes.", 1.0).max(4.0).min(0.25).step(0.01).visible(() -> mode.get().canScale()));
    private final NumberSetting<Double> speed = addSettings(new NumberSetting<Double>("Speed", "Speed multiplier for animated shader patterns.", 1.0).max(3.0).min(0.05).step(0.01).visible(() -> mode.get().canSpeed()));
    private final BooleanSetting grayscale = addSettings(new BooleanSetting("Grayscale", "Convert the shader's native colors to grayscale tinted by your chosen color.", false).visible(() -> mode.get().hasDefaultColors()));

    /* ─── Global Glow ─── */
    public enum GlowMode { SOFT, PULSE, NEON, RING, SPIKE, ELECTRIC }
    public enum GlowQuality { LOW, MEDIUM, HIGH, ULTRA }

    /** Hidden master toggle for advanced/debug settings. Persists via config.
     *  Flip from chat: {@code .shaders showDebug toggle}. */
    private final BooleanSetting showDebug = addSettings(new BooleanSetting("Show Debug", "Reveal advanced/experimental shader tuning sliders. Toggle via .shaders showDebug toggle.", false).visible(() -> false));

    private final SettingGroup glow = addSettings(new SettingGroup("Glow", "Global soft bloom/glow applied around every shader outline.").defaultValue(false).toggleable());
    private final EnumSetting<GlowMode> glowMode = glow.addSettings(new EnumSetting<GlowMode>("Style", "Glow rendering variant. SOFT is the classic bloom; PULSE breathes; NEON has a hot core; RING is annular; SPIKE forms a star pattern; ELECTRIC flickers.", GlowMode.SOFT));
    private final NumberSetting<Double> glowWidth = glow.addSettings(new NumberSetting<Double>("Width", "Radius of the global shader glow in pixels.", 10.0).max(48.0).min(0.5).step(0.5));
    private final NumberSetting<Integer> glowAlpha = glow.addSettings(new NumberSetting<Integer>("Alpha", "Opacity of the global shader glow.", 200).max(255).min(0).step(1));
    private final NumberSetting<Double> glowFalloff = glow.addSettings(new NumberSetting<Double>("Falloff", "How quickly the glow fades from the outline edge.", 1.2).max(6.0).min(0.1).step(0.05));
    private final NumberSetting<Double> glowInward = glow.addSettings(new NumberSetting<Double>("Inward", "How far the glow bleeds INWARD from the outline (as a multiple of Width). 0 = outward only.", 0.0).max(5.0).min(0.0).step(0.05));

    /* ─── Glow — Advanced (hidden behind showDebug) ─── */
    private final BooleanSetting glowAdditive = glow.addSettings(new BooleanSetting("Additive", "Accumulate donor contributions across all samples instead of taking only the strongest one. Eliminates the discrete 'ghost/clone' silhouettes that appear at large Width.", true).visible(() -> showDebug.get()));
    private final EnumSetting<GlowQuality> glowQuality = glow.addSettings(new EnumSetting<GlowQuality>("Quality", "Sample density of the radial scan. Higher = smoother glow at large Width, at GPU cost. LOW=8x4, MEDIUM=16x6, HIGH=24x8, ULTRA=32x12.", GlowQuality.MEDIUM).visible(() -> showDebug.get()));
    private final NumberSetting<Double> glowThreshold = glow.addSettings(new NumberSetting<Double>("Threshold", "Minimum donor alpha to count toward the glow. Raise to clean up faint contributors at the cost of edge softness.", 0.0).max(1.0).min(0.0).step(0.01).visible(() -> showDebug.get()));
    private final BooleanSetting glowSmooth = glow.addSettings(new BooleanSetting("Smoothstep", "Apply a Hermite smoothstep curve to the glow intensity for a softer, more gradual fade (see thebookofshaders.com/glossary/?search=smoothstep).", false).visible(() -> showDebug.get()));

    /* ─── Gradient mode settings (flat — appear inline when mode == GRADIENT) ─── */
    private final ColorSetting gradientColorA = addSettings(new ColorSetting("Color A", "First gradient color.").defaultValue(0xFF00FF).visible(() -> mode.get() == Mode.GRADIENT));
    private final ColorSetting gradientColorB = addSettings(new ColorSetting("Color B", "Second gradient color.").defaultValue(0x00FFFF).visible(() -> mode.get() == Mode.GRADIENT));
    private final NumberSetting<Integer> gradientSteps = addSettings(new NumberSetting<Integer>("Steps", "Number of discrete bands (0 or 1 = smooth gradient).", 0).max(32).min(0).step(1).visible(() -> mode.get() == Mode.GRADIENT));
    private final NumberSetting<Double> gradientAngle = addSettings(new NumberSetting<Double>("Angle", "Direction of the gradient in degrees.", 90.0).max(360.0).min(0.0).step(1.0).visible(() -> mode.get() == Mode.GRADIENT));
    private final NumberSetting<Double> gradientWavelength = addSettings(new NumberSetting<Double>("Wavelength", "Distance in pixels for one full gradient cycle.", 200.0).max(1000.0).min(20.0).step(5.0).visible(() -> mode.get() == Mode.GRADIENT));

    /* ─── Hands ─── */
    private final SettingGroup hands = addSettings(new SettingGroup("Hands", "Settings for hand shaders.").toggleable());
    private final ColorSetting handColor = hands.addSettings(new ColorSetting("Color", "Color of the shader effect on hands.").defaultValue(0x00FFFF));
    private final SettingGroup handsFill = hands.addSettings(new SettingGroup("Fill", "Settings for hand shader fill.").defaultValue(true).toggleable());
    private final NumberSetting<Integer> handFillAlpha = handsFill.addSettings(new NumberSetting<Integer>("Alpha", "Alpha value for hand shader fill.", 60).max(255).min(0).step(1));
    private final SettingGroup handsOutline = hands.addSettings(new SettingGroup("Outline", "Settings for hand shader outline.").defaultValue(true).toggleable());
    private final NumberSetting<Double> handOutlineWidth = handsOutline.addSettings(new NumberSetting<Double>("Width", "Width of the hand shader outline.", 2.0).max(6.0).min(0.25).step(0.25));

    /* ─── Players ─── */
    private final SettingGroup players = addSettings(new SettingGroup("Players", "Settings for player shaders.").toggleable());
    private final NumberSetting<Integer> playerRange = players.addSettings(new NumberSetting<Integer>("Range", "Maximum distance to render shaders on players.", 64).max(256).min(0).step(16));
    private final BooleanSetting ignoreSelf = players.addSettings(new BooleanSetting("Ignore Self", "Exclude yourself from the shader effect.", false).visible(() -> players.get()));
    private final ColorSetting playerSelfColor = players.addSettings(new ColorSetting("Self Color", "Color of the shader effect on yourself.").defaultValue(0xFF55FF).visible(() -> players.get() && !ignoreSelf.get()));
    private final ColorSetting playerFriendColor = players.addSettings(new ColorSetting("Friend Color", "Color of the shader effect on friends.").defaultValue(0x00FFFF).visible(() -> players.get()));
    private final ColorSetting playerEnemyColor = players.addSettings(new ColorSetting("Enemy Color", "Color of the shader effect on enemies.").defaultValue(0xFF0000).visible(() -> players.get()));
    private final ColorSetting playerOtherColor = players.addSettings(new ColorSetting("Other Color", "Color of the shader effect on other players.").defaultValue(0xFFFFFF).visible(() -> players.get()));
    private final SettingGroup playersOutline = players.addSettings(new SettingGroup("Outline", "Settings for player shader outline.").defaultValue(true).toggleable());
    private final NumberSetting<Double> playerOutlineWidth = playersOutline.addSettings(new NumberSetting<Double>("Width", "Width of the player shader outline.", 2.0).max(6.0).min(0.25).step(0.25));
    private final SettingGroup playersFill = players.addSettings(new SettingGroup("Fill", "Settings for player shader fill.").defaultValue(true).toggleable());
    private final NumberSetting<Integer> playerFillAlpha = playersFill.addSettings(new NumberSetting<Integer>("Alpha", "Alpha value for player shader fill.", 80).max(255).min(0).step(1));

    /* ─── Crystals ─── */
    private final SettingGroup crystals = addSettings(new SettingGroup("Crystals", "Settings for end crystal shaders.").toggleable());
    private final NumberSetting<Integer> crystalRange = crystals.addSettings(new NumberSetting<Integer>("Range", "Maximum distance to render shaders on crystals.", 64).max(256).min(0).step(16));
    private final ColorSetting crystalColor = crystals.addSettings(new ColorSetting("Color", "Color of the shader effect on end crystals.").defaultValue(0xFF0080).visible(() -> crystals.get()));
    private final SettingGroup crystalsOutline = crystals.addSettings(new SettingGroup("Outline", "Settings for crystal shader outline.").defaultValue(true).toggleable());
    private final NumberSetting<Double> crystalOutlineWidth = crystalsOutline.addSettings(new NumberSetting<Double>("Width", "Width of the crystal shader outline.", 2.0).max(6.0).min(0.25).step(0.25));
    private final SettingGroup crystalsFill = crystals.addSettings(new SettingGroup("Fill", "Settings for crystal shader fill.").defaultValue(true).toggleable());
    private final NumberSetting<Integer> crystalFillAlpha = crystalsFill.addSettings(new NumberSetting<Integer>("Alpha", "Alpha value for crystal shader fill.", 80).max(255).min(0).step(1));

    /* ─── Mobs ─── */
    private final SettingGroup mobs = addSettings(new SettingGroup("Mobs", "Settings for mob shaders.").toggleable());
    private final NumberSetting<Integer> mobRange = mobs.addSettings(new NumberSetting<Integer>("Range", "Maximum distance to render shaders on mobs.", 64).max(256).min(0).step(16));
    private final BooleanSetting mobHostile = mobs.addSettings(new BooleanSetting("Hostile", "Apply shaders to hostile mobs.", true).visible(() -> mobs.get()));
    private final ColorSetting mobHostileColor = mobs.addSettings(new ColorSetting("Hostile Color", "Color of the shader effect on hostile mobs.").defaultValue(0xFF5555).visible(() -> mobs.get() && mobHostile.get()));
    private final BooleanSetting mobPassive = mobs.addSettings(new BooleanSetting("Passive", "Apply shaders to passive mobs.", true).visible(() -> mobs.get()));
    private final ColorSetting mobPassiveColor = mobs.addSettings(new ColorSetting("Passive Color", "Color of the shader effect on passive mobs.").defaultValue(0x55FF55).visible(() -> mobs.get() && mobPassive.get()));
    private final SettingGroup mobsOutline = mobs.addSettings(new SettingGroup("Outline", "Settings for mob shader outline.").defaultValue(true).toggleable());
    private final NumberSetting<Double> mobOutlineWidth = mobsOutline.addSettings(new NumberSetting<Double>("Width", "Width of the mob shader outline.", 2.0).max(6.0).min(0.25).step(0.25));
    private final SettingGroup mobsFill = mobs.addSettings(new SettingGroup("Fill", "Settings for mob shader fill.").defaultValue(true).toggleable());
    private final NumberSetting<Integer> mobFillAlpha = mobsFill.addSettings(new NumberSetting<Integer>("Alpha", "Alpha value for mob shader fill.", 80).max(255).min(0).step(1));

    public Shaders() {
        super("Shaders", "Renders entities with shaders.", Category.RENDER);
        INSTANCE = this;
    }

    // ═══════════════════════════════════════════════════════════
    //  Entity shader rendering (players / crystals)
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onRender3D(Render3DEvent event) {
        boolean doPlayers = isPlayerShadersEnabled();
        boolean doCrystals = isCrystalShadersEnabled();
        boolean doMobs = isMobShadersEnabled();
        if (!doPlayers && !doCrystals && !doMobs) return;

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;

        EntityShader entityShader = EntityShader.get();
        entityShader.ensureInitialized();
        if (!entityShader.isReady()) return;

        Camera cam = event.getCamera();
        Vec3 camPos = cam.position();
        float pt = event.getPartialTick();

        CameraRenderState cameraState = new CameraRenderState();
        cameraState.pos = camPos;
        cameraState.blockPos = cam.blockPosition();
        cameraState.orientation = cam.rotation();
        cameraState.initialized = true;
        cameraState.entityPos = camPos;

        PoseStack worldPoseStack = event.getPoseStack();

        double playerRangeSq = (double) playerRange.get() * playerRange.get();
        double crystalRangeSq = (double) crystalRange.get() * crystalRange.get();
        double mobRangeSq = (double) mobRange.get() * mobRange.get();

        int modeOrdinal = getMode();
        double contrastVal = getContrast();
        double scaleVal = getScale();
        double timeScaleVal = getTimeScale();

        // ── Pass 1: Players ──
        if (doPlayers) {
            renderChannel(entityShader, ChannelId.PLAYERS, level, mc, camPos, pt,
                    cameraState, worldPoseStack, playerRangeSq,
                    modeOrdinal, contrastVal, scaleVal, timeScaleVal,
                    (float) getPlayerOutlineWidth(), getPlayerFillAlpha() / 255.0f,
                    isPlayerOutlineEnabled(), isPlayerFillEnabled());
        }

        // ── Pass 2: Crystals ──
        if (doCrystals) {
            renderChannel(entityShader, ChannelId.CRYSTALS, level, mc, camPos, pt,
                    cameraState, worldPoseStack, crystalRangeSq,
                    modeOrdinal, contrastVal, scaleVal, timeScaleVal,
                    (float) getCrystalOutlineWidth(), getCrystalFillAlpha() / 255.0f,
                    isCrystalOutlineEnabled(), isCrystalFillEnabled());
        }

        // ── Pass 3: Mobs ──
        if (doMobs) {
            renderChannel(entityShader, ChannelId.MOBS, level, mc, camPos, pt,
                    cameraState, worldPoseStack, mobRangeSq,
                    modeOrdinal, contrastVal, scaleVal, timeScaleVal,
                    (float) getMobOutlineWidth(), getMobFillAlpha() / 255.0f,
                    isMobOutlineEnabled(), isMobFillEnabled());
        }
    }

    /**
     * Renders a single category of entities into its dedicated channel FBO
     * and requests a deferred composite with per-category parameters.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void renderChannel(EntityShader entityShader, ChannelId channelId,
                               ClientLevel level, Minecraft mc, Vec3 camPos, float pt,
                               CameraRenderState cameraState, PoseStack worldPoseStack,
                               double maxRangeSq,
                               int modeOrdinal, double contrast, double scale, double timeScale,
                               float outlineWidth, float fillOpacity,
                               boolean outlineEnabled, boolean fillEnabled) {
        entityShader.beginFrame(channelId);

        OutlineBufferSource outlineBuf = new OutlineBufferSource();
        EspShaderCollector collector = new EspShaderCollector(outlineBuf);

        boolean hasContent = false;
        entityShader.bindFbo(channelId);

        try {
            for (Entity entity : level.entitiesForRendering()) {
                int color = 0;

                switch (channelId) {
                    case PLAYERS -> {
                        if (!(entity instanceof Player player)) continue;
                        if (player == mc.player) {
                            if (ignoreSelf.get()) continue;
                            Freecam freecam = Freecam.get();
                            if (freecam == null || !freecam.isEnabled()) {
                                if (mc.options.getCameraType() == CameraType.FIRST_PERSON) continue;
                            }
                        }
                        color = getPlayerColor((Player) entity);
                    }
                    case CRYSTALS -> {
                        if (!(entity instanceof EndCrystal)) continue;
                        color = getCrystalColor();
                    }
                    case MOBS -> {
                        if (!(entity instanceof LivingEntity) || entity instanceof Player) continue;
                        color = getMobColor(entity);
                    }
                }

                if (color == 0) continue;
                if (entity.isInvisible()) continue;

                double distSq = entity.distanceToSqr(camPos);
                if (distSq > maxRangeSq) continue;
                if (!RenderUtils.isInFrustum(entity.getBoundingBox())) continue;

                int argbColor = color | 0xFF000000;

                EntityRenderer renderer = mc.getEntityRenderDispatcher().getRenderer(entity);
                EntityRenderState state;
                try {
                    state = (EntityRenderState) renderer.createRenderState(entity, pt);
                } catch (Exception e) { continue; }

                collector.setColor(argbColor);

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
                    hasContent = true;
                } catch (Exception e) { HackwareClient.LOGGER.trace("Shader entity submit failed", e); }

                worldPoseStack.popPose();
            }

            collector.flush();
        } finally {
            entityShader.unbindFbo(channelId);
        }

        if (hasContent) {
            entityShader.requestComposite(
                channelId,
                outlineWidth,
                fillOpacity,
                outlineEnabled ? 1.0f : 0.0f,
                fillEnabled,
                outlineEnabled,
                modeOrdinal,
                contrast,
                scale,
                timeScale,
                isGrayscale(),
                isGlowEnabled(),
                (float) getGlowWidth(),
                getGlowAlpha() / 255.0f,
                (float) getGlowFalloff(),
                getGlowMode().ordinal(),
                (float) getGlowInward(),
                isGlowSmooth(),
                isGlowAdditive(),
                getGlowDirCount(),
                getGlowStepCount(),
                getGlowThreshold()
            );
        }
    }

    /* ─── Public accessors — Hands ─── */

    /** Whether hand shaders should be rendered. */
    public boolean isHandShadersEnabled() {
        return isEnabled() && hands.get();
    }

    /** 0 = DEFAULT, 1 = MARBLE, etc. */
    public int getMode() {
        return mode.get().ordinal();
    }

    public int getHandColor() {
        return handColor.toARGB() & 0xFFFFFF;
    }

    public boolean isHandFillEnabled() {
        return handsFill.get();
    }

    public int getHandFillAlpha() {
        return handFillAlpha.get();
    }

    public boolean isHandOutlineEnabled() {
        return handsOutline.get();
    }

    public double getHandOutlineWidth() {
        return handOutlineWidth.get();
    }

    /* ─── Public accessors — Global Glow ─── */

    public boolean isGlowEnabled() {
        return isEnabled() && glow.get();
    }

    public double getGlowWidth() {
        return glowWidth.get();
    }

    public int getGlowAlpha() {
        return glowAlpha.get();
    }

    public double getGlowFalloff() {
        return glowFalloff.get();
    }

    public GlowMode getGlowMode() {
        return glowMode.get();
    }

    public double getGlowInward() {
        return glowInward.get();
    }

    public boolean isGlowSmooth() {
        return glowSmooth.get();
    }

    public boolean isGlowAdditive() {
        return glowAdditive.get();
    }

    public float getGlowThreshold() {
        return glowThreshold.get().floatValue();
    }

    /** Returns the radial scan sample density as a (directions, steps) pair encoded in two ints. */
    public int getGlowDirCount() {
        switch (glowQuality.get()) {
            case LOW:    return 8;
            case HIGH:   return 24;
            case ULTRA:  return 32;
            case MEDIUM:
            default:     return 16;
        }
    }

    public int getGlowStepCount() {
        switch (glowQuality.get()) {
            case LOW:    return 4;
            case HIGH:   return 8;
            case ULTRA:  return 12;
            case MEDIUM:
            default:     return 6;
        }
    }

    /* ─── Public accessors — Gradient ─── */

    public int getGradientColorA() {
        return gradientColorA.toARGB() & 0xFFFFFF;
    }

    public int getGradientColorB() {
        return gradientColorB.toARGB() & 0xFFFFFF;
    }

    public int getGradientSteps() {
        return gradientSteps.get();
    }

    public double getGradientAngle() {
        return gradientAngle.get();
    }

    public double getGradientWavelength() {
        return gradientWavelength.get();
    }

    /* ─── Public accessors — Players ─── */

    /** Whether player shaders should be rendered. */
    public boolean isPlayerShadersEnabled() {
        return isEnabled() && players.get();
    }

    /** Whether the local player should be excluded from shaders. */
    public boolean isIgnoreSelf() {
        return ignoreSelf.get();
    }

    /**
     * Returns the shader color for the given player based on relationship,
     * or 0 if the player should be skipped.
     */
    public int getPlayerColor(Player player) {
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player) {
            return ignoreSelf.get() ? 0 : (playerSelfColor.toARGB() & 0xFFFFFF);
        }
        RelationsConfig relations = RelationsConfig.get();
        if (relations.isFriend(player)) return playerFriendColor.toARGB() & 0xFFFFFF;
        if (relations.isEnemy(player)) return playerEnemyColor.toARGB() & 0xFFFFFF;
        return playerOtherColor.toARGB() & 0xFFFFFF;
    }

    public boolean isPlayerOutlineEnabled() {
        return playersOutline.get();
    }

    public double getPlayerOutlineWidth() {
        return playerOutlineWidth.get();
    }

    public boolean isPlayerFillEnabled() {
        return playersFill.get();
    }

    public int getPlayerFillAlpha() {
        return playerFillAlpha.get();
    }

    /* ─── Public accessors — Crystals ─── */

    /** Whether crystal shaders should be rendered. */
    public boolean isCrystalShadersEnabled() {
        return isEnabled() && crystals.get();
    }

    public int getCrystalColor() {
        return crystalColor.toARGB() & 0xFFFFFF;
    }

    public boolean isCrystalOutlineEnabled() {
        return crystalsOutline.get();
    }

    public double getCrystalOutlineWidth() {
        return crystalOutlineWidth.get();
    }

    public boolean isCrystalFillEnabled() {
        return crystalsFill.get();
    }

    public int getCrystalFillAlpha() {
        return crystalFillAlpha.get();
    }

    /* ─── Public accessors — Mobs ─── */

    /** Whether mob shaders should be rendered. */
    public boolean isMobShadersEnabled() {
        return isEnabled() && mobs.get();
    }

    /**
     * Returns the shader color for the given mob entity based on its category,
     * or 0 if it should be skipped.
     */
    public int getMobColor(Entity entity) {
        MobCategory category = entity.getType().getCategory();
        if (category == MobCategory.MONSTER) {
            return mobHostile.get() ? (mobHostileColor.toARGB() & 0xFFFFFF) : 0;
        }
        // Everything else is treated as passive
        return mobPassive.get() ? (mobPassiveColor.toARGB() & 0xFFFFFF) : 0;
    }

    public boolean isMobOutlineEnabled() {
        return mobsOutline.get();
    }

    public double getMobOutlineWidth() {
        return mobOutlineWidth.get();
    }

    public boolean isMobFillEnabled() {
        return mobsFill.get();
    }

    public int getMobFillAlpha() {
        return mobFillAlpha.get();
    }

    /* ─── Public accessors — Global ─── */

    public double getContrast() {
        return contrast.get();
    }

    public double getScale() {
        return scale.get();
    }

    public double getSpeed() {
        return speed.get();
    }

    /** Effective time-scale for the current mode (speed * mode base). */
    public double getTimeScale() {
        return speed.get() * mode.get().timeScaleBase();
    }

    /** Whether the current mode should be converted to grayscale + tinted. */
    public boolean isGrayscale() {
        return grayscale.get();
    }

}
