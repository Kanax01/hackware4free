package me.hackware.client.systems.modules.categories.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;

/**
 * ViewModel — transforms the first-person hand/item rendering.
 * Applies scale, position, and rotation to the PoseStack used by
 * {@code ItemInHandRenderer.renderHandsWithItems}.
 */
public class ViewModel extends Module {

    private static ViewModel INSTANCE;

    public static ViewModel get() { return INSTANCE; }

    // ─── Enums ───────────────────────────────────────────────────

    public enum AnimationMode {
        None, Float, Orbit, Punch, Jelly, Wave
    }

    // ─── Settings ────────────────────────────────────────────────

    private final BooleanSetting noSway = addSettings(
            new BooleanSetting("No Sway", "Stops held items from swaying when you turn the camera.", false));

    private final BooleanSetting oldAnimations = addSettings(
            new BooleanSetting("Old Animations", "Keeps the swing rotation but removes the newer hand bob/slide.", false));

    private final BooleanSetting showSwapping = addSettings(
            new BooleanSetting("Show Swapping", "Show the equip animation when switching items.", true));

    // ─── Swing ───

    private final SettingGroup swingGroup = addSettings(new SettingGroup("Swing", "Customize the arm-swing animation.").toggleable());

    private final NumberSetting<Double> swingSpeed = swingGroup.addSettings(
            new NumberSetting<Double>("Speed", "Multiplier for swing animation speed (>1 = faster).", 1.0)
                    .min(0.1).max(5.0).step(0.1));

    private final NumberSetting<Double> swingRotation = swingGroup.addSettings(
            new NumberSetting<Double>("Rotation", "Multiplier for the arm rotation arc during a swing (1.0 = vanilla, 0 = none).", 1.0)
                    .min(0.0).max(3.0).step(0.05));

    private final NumberSetting<Double> swingYOffset = swingGroup.addSettings(
            new NumberSetting<Double>("Y Offset", "Vertical offset added to the swinging hand (blocks).", 0.0)
                    .min(-0.5).max(0.5).step(0.01));

    private final NumberSetting<Double> swingZOffset = swingGroup.addSettings(
            new NumberSetting<Double>("Z Offset", "Depth offset added to the swinging hand (blocks).", 0.0)
                    .min(-0.5).max(0.5).step(0.01));

    // ─── Transform ───

    private final SettingGroup transformGroup = addSettings(new SettingGroup("Transform", "Position, rotation, and scale of held items."));

    private final NumberSetting<Double> scaleX = transformGroup.addSettings(
            new NumberSetting<Double>("Scale X", "Horizontal scale.", 1.0).min(0.1).max(3.0).step(0.05));
    private final NumberSetting<Double> scaleY = transformGroup.addSettings(
            new NumberSetting<Double>("Scale Y", "Vertical scale.", 1.0).min(0.1).max(3.0).step(0.05));
    private final NumberSetting<Double> scaleZ = transformGroup.addSettings(
            new NumberSetting<Double>("Scale Z", "Depth scale.", 1.0).min(0.1).max(3.0).step(0.05));

    private final NumberSetting<Double> posX = transformGroup.addSettings(
            new NumberSetting<Double>("Pos X", "Horizontal offset.", 0.0).min(-2.0).max(2.0).step(0.05));
    private final NumberSetting<Double> posY = transformGroup.addSettings(
            new NumberSetting<Double>("Pos Y", "Vertical offset.", 0.0).min(-2.0).max(2.0).step(0.05));
    private final NumberSetting<Double> posZ = transformGroup.addSettings(
            new NumberSetting<Double>("Pos Z", "Depth offset.", 0.0).min(-2.0).max(2.0).step(0.05));

    private final NumberSetting<Double> rotX = transformGroup.addSettings(
            new NumberSetting<Double>("Rot X", "Pitch rotation (degrees).", 0.0).min(-180.0).max(180.0).step(1.0));
    private final NumberSetting<Double> rotY = transformGroup.addSettings(
            new NumberSetting<Double>("Rot Y", "Yaw rotation (degrees).", 0.0).min(-180.0).max(180.0).step(1.0));
    private final NumberSetting<Double> rotZ = transformGroup.addSettings(
            new NumberSetting<Double>("Rot Z", "Roll rotation (degrees).", 0.0).min(-180.0).max(180.0).step(1.0));

    // ─── Animation ───

    private final SettingGroup animGroup = addSettings(new SettingGroup("Animation", "Animated hand effects.").toggleable());

    private final EnumSetting<AnimationMode> animMode = animGroup.addSettings(
            new EnumSetting<>("Mode", "Animation style for idle hands.", AnimationMode.None));

    private final NumberSetting<Double> animSpeed = animGroup.addSettings(
            new NumberSetting<Double>("Speed", "Animation playback speed.", 1.0).min(0.1).max(5.0).step(0.1));

    private final NumberSetting<Double> animAmount = animGroup.addSettings(
            new NumberSetting<Double>("Amount", "Animation intensity.", 0.25).min(0.0).max(2.0).step(0.05));

    // ─── State ───────────────────────────────────────────────────

    private static final Minecraft mc = Minecraft.getInstance();
    private int ticks;

    // ─── Constructor ─────────────────────────────────────────────

    public ViewModel() {
        super("ViewModel", "Customizes first-person hand rendering.", Category.RENDER);
        INSTANCE = this;
    }

    // ─── Lifecycle ───────────────────────────────────────────────

    @Override
    protected void onEnable() {
        ticks = 0;
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        ticks++;
    }

    // ─── Transform Application ───────────────────────────────────

    /**
     * Called by {@link me.hackware.client.mixin.ItemInHandRendererMixin} at
     * the HEAD of {@code renderHandsWithItems} to apply transforms.
     */
    public void applyTransforms(PoseStack poseStack, float partialTick) {
        // Static transforms (X is applied per-hand in the mixin)
        float animPx = 0f;
        float py = posY.get().floatValue();
        float pz = posZ.get().floatValue();

        float rx = rotX.get().floatValue();
        float ry = rotY.get().floatValue();
        float rz = rotZ.get().floatValue();

        float sx = scaleX.get().floatValue();
        float sy = scaleY.get().floatValue();
        float sz = scaleZ.get().floatValue();

        // Animation offsets
        if (animGroup.get() && animMode.get() != AnimationMode.None) {
            float time = (ticks + partialTick) * animSpeed.get().floatValue();
            float amt = animAmount.get().floatValue();

            switch (animMode.get()) {
                case Float -> {
                    py += (float) Math.sin(time * 0.1) * amt * 0.1f;
                }
                case Orbit -> {
                    animPx += (float) Math.sin(time * 0.08) * amt * 0.15f;
                    py += (float) Math.cos(time * 0.08) * amt * 0.1f;
                }
                case Punch -> {
                    float punch = (float) Math.max(0, Math.sin(time * 0.15)) * amt;
                    pz -= punch * 0.2f;
                    rx += punch * 10f;
                }
                case Jelly -> {
                    float jx = (float) Math.sin(time * 0.12) * amt * 0.1f;
                    float jy = (float) Math.cos(time * 0.1) * amt * 0.1f;
                    sx += jx;
                    sy += jy;
                }
                case Wave -> {
                    rz += (float) Math.sin(time * 0.1) * amt * 15f;
                }
                default -> {}
            }
        }

        // Apply transforms: translate → rotate → scale
        // Note: static posX is applied per-hand in the mixin (negated for offhand)
        if (animPx != 0 || py != 0 || pz != 0) {
            poseStack.translate(animPx, py, pz);
        }
        if (rx != 0) poseStack.mulPose(Axis.XP.rotationDegrees(rx));
        if (ry != 0) poseStack.mulPose(Axis.YP.rotationDegrees(ry));
        if (rz != 0) poseStack.mulPose(Axis.ZP.rotationDegrees(rz));
        if (sx != 1 || sy != 1 || sz != 1) {
            poseStack.scale(sx, sy, sz);
        }
    }

    // ─── Public API for Mixin ────────────────────────────────────

    /** X translation value (applied per-hand with sign flip for offhand). */
    public float getPosX() { return posX.get().floatValue(); }

        /** Whether camera-turn hand sway should be suppressed. */
    public boolean noSway() { return isEnabled() && noSway.get(); }

        /** Whether to use old-style swings without the newer hand bob translation. */
    public boolean oldAnimations() { return isEnabled() && oldAnimations.get(); }

    /** Whether to show equip animation when item stacks change. */
    public boolean showSwapping() { return isEnabled() && showSwapping.get(); }

    /** Whether the held-item swap animation should be bypassed. */
    public boolean hideSwapping() { return isEnabled() && !showSwapping.get(); }

    /** Whether the Swing subcategory is active. */
    public boolean swingEnabled() { return isEnabled() && swingGroup.get(); }

    /** Swing speed multiplier (1.0 = normal, >1 = faster). */
    public float swingSpeed() { return swingEnabled() ? swingSpeed.get().floatValue() : 1.0f; }

    /** Multiplier applied to swing rotation angles. */
    public float swingRotation() { return swingEnabled() ? swingRotation.get().floatValue() : 1.0f; }

    /** Extra Y translation applied during the swing transform. */
    public float swingYOffset() { return swingEnabled() ? swingYOffset.get().floatValue() : 0.0f; }

    /** Extra Z translation applied during the swing transform. */
    public float swingZOffset() { return swingEnabled() ? swingZOffset.get().floatValue() : 0.0f; }
}
