package me.hackware.client.systems.modules.categories.player;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

/**
 * Performs different actions to prevent getting kicked while AFK.
 * Ported from Meteor Client's AntiAFK module, adapted to Hackware's API.
 */
public class AntiAFK extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── General ─────────────────────────────────────────────────

    private final NumberSetting<Integer> idleSeconds = addSettings(
            new NumberSetting<>("Idle Seconds", "Seconds of no movement required for idle-based actions.", 30)
                    .min(1).max(600).step(1));

    private final BooleanSetting startImmediatelyUnfocused = addSettings(
            new BooleanSetting("Start Immediately", "When an action is set to tabbed-out activation, start it as soon as focus is lost.", true));

    // ─── Swing ───────────────────────────────────────────────────

    private final SettingGroup swingGroup = addSettings(new SettingGroup("Swing", "Swings your hand at a fixed interval.").toggleable().defaultValue(true));

    private final EnumSetting<ActionCondition> swingCondition = swingGroup.addSettings(
            new EnumSetting<>("Activation", "When swinging should be allowed.", ActionCondition.Either));

    private final NumberSetting<Integer> swingDelay = swingGroup.addSettings(
            new NumberSetting<>("Delay", "Delay between swings in seconds.", 300)
                    .min(1).max(300).step(1));

    // ─── Sneak ───────────────────────────────────────────────────

    private final SettingGroup sneakGroup = addSettings(new SettingGroup("Sneak", "Sneaks at a fixed interval.").toggleable());

    private final EnumSetting<ActionCondition> sneakCondition = sneakGroup.addSettings(
            new EnumSetting<>("Activation", "When sneaking should be allowed.", ActionCondition.Idle));

    private final NumberSetting<Integer> sneakDelay = sneakGroup.addSettings(
            new NumberSetting<>("Delay", "Delay between sneaks in seconds.", 120)
                    .min(0).max(120).step(1));

    private final NumberSetting<Integer> sneakDuration = sneakGroup.addSettings(
            new NumberSetting<>("Duration", "How long to stay sneaking in seconds.", 2)
                    .min(0).max(120).step(1));

    // ─── Spin ────────────────────────────────────────────────────

    private final SettingGroup spinGroup = addSettings(new SettingGroup("Spin", "Spins the player in place.").toggleable().defaultValue(true));

    private final EnumSetting<ActionCondition> spinCondition = spinGroup.addSettings(
            new EnumSetting<>("Activation", "When spinning should be allowed.", ActionCondition.TabbedOut));

    private final BooleanSetting spinDisableWhileFlying = spinGroup.addSettings(
            new BooleanSetting("Disable While Flying", "Disables spinning while flying or elytra to avoid movement drift.", true));

    private final NumberSetting<Double> spinSpeed = spinGroup.addSettings(
            new NumberSetting<>("Speed", "Spin speed in degrees per tick.", 7.0)
                    .min(0.1).max(30.0).step(0.1));

    private final EnumSetting<SpinDirection> spinDirection = spinGroup.addSettings(
            new EnumSetting<>("Direction", "Direction to spin.", SpinDirection.Clockwise));

    // ─── Singleton (for mixin access) ────────────────────────────

    private static AntiAFK INSTANCE;

    public static AntiAFK get() {
        return INSTANCE;
    }

    // ─── State ───────────────────────────────────────────────────

    private int swingTimer;
    private int sneakDelayTimer;
    private int sneakDurationTimer;
    private boolean sneaking;
    private Vec3 lastPos;
    private int idleTicks;
    private boolean wasWindowFocused;
    private float currentYaw;
    private float previousYaw;
    private boolean spinning;

    // ═════════════════════════════════════════════════════════════
    //  Constructor / lifecycle
    // ═════════════════════════════════════════════════════════════

    public AntiAFK() {
        super("AntiAFK", "Performs different actions to prevent getting kicked while AFK.", Category.PLAYER);
        INSTANCE = this;
    }

    @Override
    protected void onEnable() {
        LocalPlayer player = mc.player;
        if (player == null) return;

        swingTimer = secondsToTicks(swingDelay.get());
        sneakDelayTimer = secondsToTicks(sneakDelay.get());
        sneakDurationTimer = 0;
        setSneakKey(false);
        lastPos = player.position();
        idleTicks = 0;
        wasWindowFocused = mc.isWindowActive();
        currentYaw = player.getYRot();
        previousYaw = currentYaw;

        if (!wasWindowFocused && startImmediatelyUnfocused.get()) {
            primeTabbedOutActions();
        }
    }

    @Override
    protected void onDisable() {
        setSneakKey(false);
        spinning = false;
    }

    // ═════════════════════════════════════════════════════════════
    //  Tick handler
    // ═════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null) return;

        updateIdleTimer();
        updateFocusState();

        boolean allowSwing = shouldRunAction(swingCondition.get());
        boolean allowSneak = shouldRunAction(sneakCondition.get());
        boolean allowSpin = shouldRunAction(spinCondition.get());

        handleSwing(allowSwing);
        handleSneak(allowSneak);
        handleSpin(allowSpin);
    }

    // ─── Swing ───────────────────────────────────────────────────

    private void handleSwing(boolean allow) {
        if (!swingGroup.get()) return;

        if (swingTimer > 0) swingTimer--;
        if (!allow || swingTimer > 0) return;

        mc.player.swing(InteractionHand.MAIN_HAND);
        swingTimer = secondsToTicks(swingDelay.get());
    }

    // ─── Sneak ───────────────────────────────────────────────────

    private void handleSneak(boolean allow) {
        if (!sneakGroup.get()) {
            setSneakKey(false);
            return;
        }

        if (sneakDurationTimer > 0) {
            if (allow) setSneakKey(true);
            else setSneakKey(false);

            sneakDurationTimer--;
            if (sneakDurationTimer == 0) {
                setSneakKey(false);
                sneakDelayTimer = secondsToTicks(sneakDelay.get());
            }
            return;
        }

        if (sneakDelayTimer > 0) {
            sneakDelayTimer--;
            return;
        }

        if (!allow) return;

        sneakDurationTimer = Math.max(1, secondsToTicks(sneakDuration.get()));
        setSneakKey(true);
    }

    // ─── Spin ────────────────────────────────────────────────────

    private void handleSpin(boolean allow) {
        if (!spinGroup.get() || !allow) {
            spinning = false;
            return;
        }

        LocalPlayer player = mc.player;
        if (player == null) {
            spinning = false;
            return;
        }

        if (spinDisableWhileFlying.get()
                && (player.getAbilities().flying || player.isFallFlying())) {
            spinning = false;
            return;
        }

        double dir = spinDirection.get() == SpinDirection.Clockwise ? 1.0 : -1.0;
        previousYaw = currentYaw;
        currentYaw += (float) (dir * spinSpeed.get());
        currentYaw = wrapYaw(currentYaw);
        spinning = true;

        // Body/head rotation fields are applied in LocalPlayerMixin at TAIL of
        // tick(), AFTER vanilla's tickHeadTurn has finished.  Setting them here
        // would be ineffective — baseTick copies yBodyRot → yBodyRotO (destroying
        // our previousYaw), then tickHeadTurn overwrites yBodyRot entirely.
    }

    // ─── Public accessors for mixin ──────────────────────────────

    /**
     * Whether the spin is currently active and wants to spoof the yaw
     * in the next movement packet.
     */
    public boolean isSpinning() {
        return isEnabled() && spinning;
    }

    /**
     * Returns the current spin yaw to send to the server.
     */
    public float getSpinYaw() {
        return currentYaw;
    }

    /**
     * Returns the previous tick's spin yaw (for interpolation).
     */
    public float getPreviousSpinYaw() {
        return previousYaw;
    }

    // ─── Helpers ─────────────────────────────────────────────────

    private void updateIdleTimer() {
        LocalPlayer player = mc.player;
        if (player == null) return;

        Vec3 currentPos = player.position();
        if (lastPos == null || currentPos.distanceToSqr(lastPos) > 1.0E-4) {
            lastPos = currentPos;
            idleTicks = 0;
        } else {
            idleTicks++;
        }
    }

    private void updateFocusState() {
        boolean focused = mc.isWindowActive();
        if (focused == wasWindowFocused) return;

        wasWindowFocused = focused;

        if (!focused && startImmediatelyUnfocused.get()) {
            primeTabbedOutActions();
        }
    }

    private void primeTabbedOutActions() {
        if (requiresTabbedOut(swingCondition.get())) swingTimer = 0;

        if (requiresTabbedOut(sneakCondition.get())) {
            sneakDelayTimer = 0;
            sneakDurationTimer = 0;
            setSneakKey(false);
        }

        if (requiresTabbedOut(spinCondition.get()) && mc.player != null) {
            currentYaw = mc.player.getYRot();
        }
    }

    private boolean shouldRunAction(ActionCondition condition) {
        return switch (condition) {
            case Always -> true;
            case TabbedOut -> !mc.isWindowActive();
            case Idle -> idleTicks >= secondsToTicks(idleSeconds.get());
            case Both -> !mc.isWindowActive() && idleTicks >= secondsToTicks(idleSeconds.get());
            case Either -> !mc.isWindowActive() || idleTicks >= secondsToTicks(idleSeconds.get());
        };
    }

    private boolean requiresTabbedOut(ActionCondition condition) {
        return condition == ActionCondition.TabbedOut
                || condition == ActionCondition.Both
                || condition == ActionCondition.Either;
    }

    private void setSneakKey(boolean pressed) {
        if (sneaking == pressed) return;
        mc.options.keyShift.setDown(pressed);
        sneaking = pressed;
    }

    private float wrapYaw(float yaw) {
        float wrapped = yaw;
        while (wrapped > 180.0f) wrapped -= 360.0f;
        while (wrapped < -180.0f) wrapped += 360.0f;
        return wrapped;
    }

    private int secondsToTicks(int seconds) {
        return Math.max(1, seconds * 20);
    }

    // ═════════════════════════════════════════════════════════════
    //  Enums
    // ═════════════════════════════════════════════════════════════

    public enum SpinDirection {
        Clockwise,
        CounterClockwise
    }

    public enum ActionCondition {
        Always,
        TabbedOut,
        Idle,
        Both,
        Either
    }
}
