package me.hackware.client.systems.modules.categories.combat;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.api.util.GrimUtils;
import me.hackware.api.util.InventoryUtil;
import me.hackware.api.util.RotationUtils;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Palantir — the all-seeing combat orchestrator.
 *
 * <p>Bundles "do the combat for me" sub-features. Elytra Dash and Chase are
 * implemented; Mace and Pearl remain placeholders.</p>
 *
 * <p><b>Rotations-only policy:</b> all steering goes through
 * {@link RotationManager#requestMotionRotation} — Palantir never mutates the
 * player's velocity. The server uses the look direction we feed it via the
 * outgoing move packet to compute elytra glide vectors, which is enough to
 * chase and arc onto a target without any movement spoofing.</p>
 */
public class Palantir extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    // Match ElytraControl's rotation type (motion) and priority (25) so dash/chase aim
    // composes the same way ElytraControl's aim does with the rest of the request stack.
    private static final String ROTATION_ID = "Palantir-Elytra";
    private static final int ROT_PRIORITY = 25;

    // ─── Singleton ───────────────────────────────────────────────

    private static Palantir INSTANCE;
    public static Palantir get() { return INSTANCE; }

    // ═══════════════════════════════════════════════════════════════
    //  Elytra
    // ═══════════════════════════════════════════════════════════════

    private final SettingGroup elytraGroup = addSettings(
            new SettingGroup("Elytra", "Wing things. Mostly chasing, occasionally launching."));

    // ─── Elytra → Launch ─────────────────────────────────────────

    /**
     * How {@link #primeLaunch} leaves the ground. The server rejects
     * {@code START_FALL_FLYING} while {@code onGround}, so something has to
     * put us in the air for at least one tick first.
     *
     * <ul>
     *   <li>{@link #JUMP} — full vanilla jump + a small velocity bump. Loud,
     *       reliable, costs you the jump's hunger.</li>
     *   <li>{@link #MICROJUMP} — nudges Y velocity just enough to leave the
     *       ground for one tick without the visible hop. Quieter, doesn't
     *       consume the jump animation.</li>
     *   <li>{@link #PACKET} — no ground handling; just spams the launch
     *       packet. Use when something else is already taking you airborne
     *       (slab/stair edge, knockback, manual jump).</li>
     * </ul>
     */
    public enum LaunchMode { JUMP, MICROJUMP, PACKET }

    private final EnumSetting<LaunchMode> launchMode = elytraGroup.addSettings(
            new EnumSetting<>("Launch Mode",
                    "How dash/mace get off the ground before the START_FALL_FLYING packet.",
                    LaunchMode.JUMP));

    // ─── Elytra → Chase ──────────────────────────────────────────

    private final SettingGroup elytraChase = elytraGroup.addSettings(
            new SettingGroup("Chase", "Glide after a target and weave around walls like you mean it.")
                    .toggleable().defaultValue(false));

    private final NumberSetting<Float> chaseRange = elytraChase.addSettings(
            new NumberSetting<>("Range", "How far to start sweating after a target.", 64.0f)
                    .min(8.0f).max(256.0f).step(1.0f));

    private final NumberSetting<Float> chaseStopDistance = elytraChase.addSettings(
            new NumberSetting<>("Stop Distance", "Quit steering when this close to the target.", 3.0f)
                    .min(0.5f).max(16.0f).step(0.5f));

    private final NumberSetting<Float> chaseDiveBias = elytraChase.addSettings(
            new NumberSetting<>("Dive Bias", "Extra dive angle (deg) when above the target — speeds up glide.", 12.0f)
                    .min(0.0f).max(45.0f).step(1.0f));

    private final NumberSetting<Float> chasePumpAmplitude = elytraChase.addSettings(
            new NumberSetting<>("Pump Amplitude", "Sin-wave pitch oscillation (deg) to milk extra speed.", 6.0f)
                    .min(0.0f).max(20.0f).step(0.5f));

    private final NumberSetting<Float> chasePumpPeriod = elytraChase.addSettings(
            new NumberSetting<>("Pump Period", "Pump cycle length in ticks.", 20.0f)
                    .min(4.0f).max(80.0f).step(1.0f));

    private final BooleanSetting chaseAvoidWalls = elytraChase.addSettings(
            new BooleanSetting("Avoid Walls", "Raise pitch when something solid is directly ahead.", true));

    private final BooleanSetting chaseAutoFireworks = elytraChase.addSettings(
            new BooleanSetting("Auto Fireworks", "Pop a rocket when speed drops below cruising.", true));

    private final NumberSetting<Float> chaseRocketSpeedFloor = elytraChase.addSettings(
            new NumberSetting<>("Rocket Speed Floor", "Horizontal speed (b/t) below which a rocket is fired.", 0.8f)
                    .min(0.1f).max(3.0f).step(0.1f));

    private final NumberSetting<Integer> chaseRocketCooldown = elytraChase.addSettings(
            new NumberSetting<>("Rocket Cooldown", "Minimum ticks between chase-stage rockets.", 20)
                    .min(5).max(200));

    // ─── Elytra → Dash ───────────────────────────────────────────

    private final SettingGroup elytraDash = elytraGroup.addSettings(
            new SettingGroup("Dash", "Equip wings, launch, and rocket-arc onto a target.")
                    .toggleable().defaultValue(false));

    private final NumberSetting<Float> dashRange = elytraDash.addSettings(
            new NumberSetting<>("Range", "Max distance the dash will commit to.", 48.0f)
                    .min(8.0f).max(128.0f).step(1.0f));

    private final NumberSetting<Float> dashArcHeight = elytraDash.addSettings(
            new NumberSetting<>("Arc Height", "Blocks of extra altitude on the arc — keep it shallow.", 4.0f)
                    .min(0.0f).max(16.0f).step(0.5f));

    private final NumberSetting<Integer> dashRocketCount = elytraDash.addSettings(
            new NumberSetting<>("Rockets", "How many fireworks to burn on the way in.", 2)
                    .min(1).max(8));

    private final NumberSetting<Integer> dashRocketSpacing = elytraDash.addSettings(
            new NumberSetting<>("Rocket Spacing", "Ticks between dash-stage rockets.", 8)
                    .min(2).max(40));

    private final BooleanSetting dashAutoEquip = elytraDash.addSettings(
            new BooleanSetting("Auto Equip", "Yoink the chestplate slot to put wings on.", true));

    private final BooleanSetting dashHandoffToChase = elytraDash.addSettings(
            new BooleanSetting("Handoff To Chase", "Once dash rockets are spent, hand control to Chase.", true));

    // ═══════════════════════════════════════════════════════════════
    //  Mace
    // ═══════════════════════════════════════════════════════════════

    private final SettingGroup maceGroup = addSettings(
            new SettingGroup("Mace", "Gravity is a free damage buff. Use it.")
                    .toggleable().defaultValue(false));

    private final NumberSetting<Float> maceTrackRange = maceGroup.addSettings(
            new NumberSetting<>("Track Range", "How far to lock onto a victim before diving.", 48.0f)
                    .min(8.0f).max(128.0f).step(1.0f));

    private final NumberSetting<Float> maceReach = maceGroup.addSettings(
            new NumberSetting<>("Reach", "Smash trigger distance (player eye \u2192 target). Vanilla server attack reach is ~3.0.", 3.0f)
                    .min(2.5f).max(4.5f).step(0.1f));

    private final NumberSetting<Float> maceMinFall = maceGroup.addSettings(
            new NumberSetting<>("Min Fall", "Minimum fall distance before a smash counts.", 6.0f)
                    .min(1.0f).max(64.0f).step(0.5f));

    private final NumberSetting<Float> maceClimbHeight = maceGroup.addSettings(
            new NumberSetting<>("Climb Height", "How high above the target to perch before the drop.", 16.0f)
                    .min(4.0f).max(64.0f).step(1.0f));

    private final BooleanSetting maceAutoElytra = maceGroup.addSettings(
            new BooleanSetting("Auto Elytra", "Strap wings on for the climb, swap back for the smash.", true));

    private final BooleanSetting maceAutoSwap = maceGroup.addSettings(
            new BooleanSetting("Auto Swap", "Silent-swap to the mace just before impact.", true));

    private final BooleanSetting maceRotate = maceGroup.addSettings(
            new BooleanSetting("Rotate", "Aim straight down at the poor soul on the way in.", true));

    private final BooleanSetting maceGrimReach = maceGroup.addSettings(
            new BooleanSetting("Grim Reach",
                    "Use Grim's multi-pose eye-height check (standing/sneaking/swimming) for the smash trigger. "
                    + "Lets the configured Reach exceed vanilla 3.0 on Grim servers; ignored elsewhere.",
                    true));

    // ═══════════════════════════════════════════════════════════════
    //  Pearl
    // ═══════════════════════════════════════════════════════════════

    private final SettingGroup pearlGroup = addSettings(
            new SettingGroup("Pearl", "Throw the glowy ball at problems."));

    // ─── Pearl → Out ─────────────────────────────────────────────

    private final SettingGroup pearlOut = pearlGroup.addSettings(
            new SettingGroup("Out", "Detect a trap and yeet yourself somewhere less lethal.")
                    .toggleable().defaultValue(false));

    private final NumberSetting<Float> pearlOutTrapRadius = pearlOut.addSettings(
            new NumberSetting<>("Trap Radius", "How tight a box around you counts as 'oh god'.", 2.5f)
                    .min(1.0f).max(6.0f).step(0.1f));

    private final NumberSetting<Float> pearlOutMinDistance = pearlOut.addSettings(
            new NumberSetting<>("Min Distance", "How far the escape pearl must land to count.", 12.0f)
                    .min(4.0f).max(64.0f).step(0.5f));

    private final BooleanSetting pearlOutPanicHealth = pearlOut.addSettings(
            new BooleanSetting("Panic Health", "Pearl out the moment HP dips into 'rude' territory.", true));

    private final NumberSetting<Float> pearlOutHealthThreshold = pearlOut.addSettings(
            new NumberSetting<>("Health Threshold", "HP value that triggers the panic.", 8.0f)
                    .min(1.0f).max(20.0f).step(0.5f));

    // ─── Pearl → To ──────────────────────────────────────────────

    private final SettingGroup pearlTo = pearlGroup.addSettings(
            new SettingGroup("To", "Aim pearl at a friend's (or enemy's) feet. Mostly enemy.")
                    .toggleable().defaultValue(false));

    private final NumberSetting<Float> pearlToRange = pearlTo.addSettings(
            new NumberSetting<>("Range", "Max distance to even attempt a pearl.", 32.0f)
                    .min(4.0f).max(96.0f).step(1.0f));

    private final BooleanSetting pearlToAimFeet = pearlTo.addSettings(
            new BooleanSetting("Aim Feet", "Target the feet so you actually land on them.", true));

    private final BooleanSetting pearlToPredict = pearlTo.addSettings(
            new BooleanSetting("Predict", "Lead the throw based on target velocity.", true));

    // ═══ JewishSpaceCannonLaserDeath — auto-throw turtle master splashes ══════════
    //
    //  Splashes a Turtle Master potion at the player's own feet whenever the
    //  buff expires. AutoXP-style feet pitch + AltSwap so the throw rides the
    //  offhand — main hand stays free to keep eating / blocking / swording.

    private final SettingGroup turtleGroup = addSettings(
            new SettingGroup("JewishSpaceCannonLaserDeath",
                    "Splash turtle master potions at your feet on cooldown via the offhand.")
                    .toggleable().defaultValue(false));

    private final BooleanSetting turtleRequireGround = turtleGroup.addSettings(
            new BooleanSetting("Require Ground",
                    "Only throw while standing on a block (so the Slowness IV doesn't drop you out of the sky).",
                    true));

    private final BooleanSetting turtleAllowLingering = turtleGroup.addSettings(
            new BooleanSetting("Allow Lingering",
                    "Use lingering turtle master potions if no splash is available.",
                    true));

    // ═══════════════════════════════════════════════════════════════
    //  Lifecycle
    // ═══════════════════════════════════════════════════════════════

    public Palantir() {
        super("Palantir", "All-seeing combat automation. Currently mostly seeing, very little doing.", Category.COMBAT);
        INSTANCE = this;
    }

    @Override
    protected void onDisable() {
        releaseRotation();
        resetElytraState();
        releaseMaceRotation();
        resetMaceState();
        resetTurtleState();
    }

    // ═══════════════════════════════════════════════════════════════
    //  Elytra state machine
    // ═══════════════════════════════════════════════════════════════

    private enum ElytraPhase {
        IDLE,     // not flying, nothing to do
        EQUIP,    // waiting for elytra to land in the chest slot
        LAUNCH,   // spamming START_FALL_FLYING until the server agrees
        ARC,      // dash burn — fire rockets while steering up the arc
        CHASE     // steady-state pursuit
    }

    private ElytraPhase phase = ElytraPhase.IDLE;
    private Player elytraTarget = null;
    private boolean rotationActive = false;
    private int phaseTicks = 0;
    private int rocketsFiredThisDash = 0;
    private int ticksSinceLastRocket = Integer.MAX_VALUE;

    /**
     * True while Palantir is actively driving the player's flight rotation
     * (elytra dash / chase aiming). Other movement modules — notably
     * {@code ElytraControl} — should defer their own rotation/glide logic
     * while this is true to avoid composing two conflicting rotation
     * requests at the same priority on the same tick.
     */
    public boolean isControllingFlightRotation() {
        return isEnabled() && rotationActive;
    }

    private void resetElytraState() {
        phase = ElytraPhase.IDLE;
        elytraTarget = null;
        phaseTicks = 0;
        rocketsFiredThisDash = 0;
        ticksSinceLastRocket = Integer.MAX_VALUE;
    }

    private void enterPhase(ElytraPhase next) {
        phase = next;
        phaseTicks = 0;
        if (next == ElytraPhase.ARC) {
            rocketsFiredThisDash = 0;
            ticksSinceLastRocket = Integer.MAX_VALUE;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Tick
    // ═══════════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(PreTickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            releaseRotation();
            resetElytraState();
            releaseMaceRotation();
            resetMaceState();
            resetTurtleState();
            return;
        }

        if (ticksSinceLastRocket < Integer.MAX_VALUE) ticksSinceLastRocket++;
        if (maceRocketCooldown > 0) maceRocketCooldown--;
        phaseTicks++;
        maceTicks++;

        // Turtle subgroup runs independently of elytra/mace — it only touches
        // the offhand and a silent feet-look, so it composes cleanly.
        if (turtleGroup.get()) {
            tickTurtle(player);
        } else {
            resetTurtleState();
        }

        // Mace owns the elytra during its sequence — when active, skip elytra logic so
        // dash/chase aim doesn't fight the climb. When mace is off or idle, elytra runs.
        if (maceGroup.get()) {
            tickMace(player);
            if (macePhase != MacePhase.IDLE) return;
        } else {
            releaseMaceRotation();
            resetMaceState();
        }

        boolean chaseOn = elytraChase.get();
        boolean dashOn  = elytraDash.get();
        if (!chaseOn && !dashOn) {
            releaseRotation();
            resetElytraState();
            return;
        }

        float maxRange = Math.max(chaseOn ? chaseRange.get() : 0f,
                                  dashOn  ? dashRange.get()  : 0f);
        elytraTarget = pickTarget(player, maxRange);
        if (elytraTarget == null) {
            releaseRotation();
            if (phase != ElytraPhase.IDLE) phase = ElytraPhase.IDLE;
            return;
        }

        switch (phase) {
            case IDLE   -> tickIdle(player, chaseOn, dashOn);
            case EQUIP  -> tickEquip(player, dashOn);
            case LAUNCH -> tickLaunch(player, dashOn);
            case ARC    -> tickArc(player, chaseOn, dashOn);
            case CHASE  -> tickChase(player, chaseOn);
        }
    }

    private void tickIdle(LocalPlayer player, boolean chaseOn, boolean dashOn) {
        // Already gliding? Skip dash, go straight to chase.
        if (player.isFallFlying()) {
            if (chaseOn) enterPhase(ElytraPhase.CHASE);
            return;
        }
        // Not flying — only dash takes us off the ground.
        if (!dashOn) return;
        if (player.distanceToSqr(elytraTarget) > dashRange.get() * dashRange.get()) return;

        boolean wearingElytra = player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
        if (!wearingElytra) {
            if (!dashAutoEquip.get()) return;
            if (!hasElytraAvailable(player)) return;
            enterPhase(ElytraPhase.EQUIP);
            return;
        }
        enterPhase(ElytraPhase.LAUNCH);
    }

    private void tickEquip(LocalPlayer player, boolean dashOn) {
        if (!dashOn) { resetElytraState(); return; }
        if (player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            enterPhase(ElytraPhase.LAUNCH);
            return;
        }
        // Rate-limit equip attempts — one every ~3 ticks while no swap is in flight.
        if (phaseTicks % 3 != 0) return;
        if (SwapManager.get().isSilentSwapActive()) return;
        InventoryUtil.silentSwapEquipElytra();
        if (phaseTicks > 30) resetElytraState();  // give up after ~1.5s
    }

    private void tickLaunch(LocalPlayer player, boolean dashOn) {
        if (!dashOn) { resetElytraState(); return; }
        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            enterPhase(ElytraPhase.EQUIP);
            return;
        }
        if (player.isFallFlying()) {
            enterPhase(ElytraPhase.ARC);
            return;
        }
        // Pre-aim the arc so the same move packet ships a usable look direction.
        applyRotationToward(player, computeArcAim(player, elytraTarget));
        primeLaunch(player);
        if (phaseTicks > 40) resetElytraState();
    }

    private void tickArc(LocalPlayer player, boolean chaseOn, boolean dashOn) {
        if (!player.isFallFlying()) {
            phase = ElytraPhase.IDLE;
            return;
        }
        applyRotationToward(player, computeArcAim(player, elytraTarget));

        if (rocketsFiredThisDash < dashRocketCount.get()
                && ticksSinceLastRocket >= dashRocketSpacing.get()) {
            if (fireRocket(player)) {
                rocketsFiredThisDash++;
                ticksSinceLastRocket = 0;
            }
        }

        boolean done = rocketsFiredThisDash >= dashRocketCount.get()
                && ticksSinceLastRocket >= dashRocketSpacing.get();
        if (done) {
            if (dashHandoffToChase.get() && chaseOn) {
                enterPhase(ElytraPhase.CHASE);
            } else {
                releaseRotation();
                phase = ElytraPhase.IDLE;
            }
        }
    }

    private void tickChase(LocalPlayer player, boolean chaseOn) {
        if (!chaseOn) { releaseRotation(); phase = ElytraPhase.IDLE; return; }
        if (!player.isFallFlying()) { releaseRotation(); phase = ElytraPhase.IDLE; return; }

        double stopSq = chaseStopDistance.get() * chaseStopDistance.get();
        if (player.distanceToSqr(elytraTarget) <= stopSq) {
            // On top of them — let aura modules take it from here.
            releaseRotation();
            return;
        }
        applyRotationToward(player, computeChaseAim(player, elytraTarget));

        if (chaseAutoFireworks.get()
                && ticksSinceLastRocket >= chaseRocketCooldown.get()
                && player.getDeltaMovement().horizontalDistance() < chaseRocketSpeedFloor.get()) {
            if (fireRocket(player)) ticksSinceLastRocket = 0;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  Aim math
    // ═══════════════════════════════════════════════════════════════

    /**
     * Chase aim: yaw at the target, pitch biased to dive (when above) with a
     * small sin-wave "pump" to milk speed via pull-out cycles, and a pitch
     * raise when there's a wall directly ahead.
     */
    private Vec3 computeChaseAim(LocalPlayer player, Player target) {
        Vec3 eye = player.getEyePosition();
        Vec3 aim = target.getEyePosition();

        // Dive bias — when above, look further below than the target eye so
        // the elytra glide speed builds up.
        if (aim.y < eye.y) {
            double dropExtra = Math.tan(Math.toRadians(chaseDiveBias.get()))
                    * Math.max(1.0, eye.distanceTo(aim));
            aim = new Vec3(aim.x, aim.y - dropExtra, aim.z);
        }

        // Pump — sinusoidal pitch oscillation around the aim line.
        if (chasePumpAmplitude.get() > 0.0f) {
            double period = Math.max(1.0, chasePumpPeriod.get());
            double phaseRad = (player.tickCount % period) / period * Math.PI * 2.0;
            double pumpDrop = Math.sin(phaseRad)
                    * Math.tan(Math.toRadians(chasePumpAmplitude.get()))
                    * Math.max(1.0, eye.distanceTo(aim));
            aim = new Vec3(aim.x, aim.y - pumpDrop, aim.z);
        }

        // Wall avoidance — cheap forward probe. If solid is right in our face,
        // lift the aim above the impact point so we pitch up.
        if (chaseAvoidWalls.get() && mc.level != null) {
            Vec3 probeEnd = eye.add(aim.subtract(eye).normalize().scale(2.5));
            var clip = mc.level.clip(new ClipContext(
                    eye, probeEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (clip.getType() == HitResult.Type.BLOCK) {
                aim = new Vec3(aim.x, Math.max(aim.y, clip.getLocation().y + 3.0), aim.z);
            }
        }
        return aim;
    }

    /** Dash arc aim: aim above the target by {@code arcHeight}; gravity finishes the job. */
    private Vec3 computeArcAim(LocalPlayer player, Player target) {
        Vec3 aim = target.getEyePosition();
        return new Vec3(aim.x, aim.y + dashArcHeight.get(), aim.z);
    }

    // ═══════════════════════════════════════════════════════════════
    //  Target selection
    // ═══════════════════════════════════════════════════════════════

    private Player pickTarget(LocalPlayer player, float range) {
        if (range <= 0.0f || mc.level == null) return null;
        double maxSq = range * range;
        Player best = null;
        double bestSq = Double.MAX_VALUE;
        for (Player p : mc.level.players()) {
            if (p == player) continue;
            if (p.isDeadOrDying() || p.getHealth() <= 0.0f) continue;
            if (RelationsConfig.get().isFriend(p)) continue;
            if (!RelationsConfig.get().shouldAttack(p)) continue;
            double d2 = p.distanceToSqr(player);
            if (d2 > maxSq) continue;
            if (d2 < bestSq) { best = p; bestSq = d2; }
        }
        return best;
    }

    // ═══════════════════════════════════════════════════════════════
    //  Rotation / rocket helpers
    // ═══════════════════════════════════════════════════════════════

    private void applyRotationToward(LocalPlayer player, Vec3 aim) {
        Vec3 eye = player.getEyePosition();
        double dx = aim.x - eye.x;
        double dy = aim.y - eye.y;
        double dz = aim.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        RotationManager.get().requestMotionRotation(ROTATION_ID, ROT_PRIORITY, yaw, pitch);
        rotationActive = true;
    }

    private void releaseRotation() {
        if (!rotationActive) return;
        RotationManager.get().release(ROTATION_ID);
        rotationActive = false;
    }

    private boolean hasElytraAvailable(LocalPlayer player) {
        if (player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return true;
        if (InventoryUtil.findInHotbar(Items.ELYTRA).found()) return true;
        return InventoryUtil.find(Items.ELYTRA).found();
    }

    /**
     * Fires a firework via offhand-swap-then-use. Same pattern as
     * {@code ElytraControl#fireRocket}, but Palantir owns its own pacing via
     * dash/chase cooldowns so we don't go through that module's rate gates.
     */
    private boolean fireRocket(LocalPlayer player) {
        if (mc.gameMode == null) return false;
        if (alreadyHasActiveRocket(player)) return false;

        if (player.getOffhandItem().is(Items.FIREWORK_ROCKET)) {
            player.connection.send(new ServerboundUseItemPacket(
                    InteractionHand.OFF_HAND, 0, player.getYRot(), player.getXRot()));
            return true;
        }

        int src = -1;
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getItem(i).is(Items.FIREWORK_ROCKET)) { src = i; break; }
        }
        if (src == -1) {
            InventoryUtil.FindItemResult inv = InventoryUtil.find(Items.FIREWORK_ROCKET);
            if (inv.found()) src = inv.slot();
        }
        if (src == -1) return false;
        if (SwapManager.get().isSlotLocked(src)) return false;

        int containerSrc = InventoryUtil.toContainerSlot(src);
        int syncId = player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, containerSrc, 40, ClickType.SWAP, player);
        player.connection.send(new ServerboundUseItemPacket(
                InteractionHand.OFF_HAND, 0, player.getYRot(), player.getXRot()));
        mc.gameMode.handleInventoryMouseClick(syncId, containerSrc, 40, ClickType.SWAP, player);
        return true;
    }

    private boolean alreadyHasActiveRocket(LocalPlayer player) {
        if (mc.level == null) return false;
        for (var e : mc.level.entitiesForRendering()) {
            if (e instanceof FireworkRocketEntity r && r.getOwner() == player) return true;
        }
        return false;
    }

    // ═══════════════════════════════════════════════════════════════
    //  AutoMace state machine
    // ═══════════════════════════════════════════════════════════════

    private static final String MACE_ROTATION_ID = "Palantir-Mace";
    private static final double MACE_ROTATION_PRIORITY = 55.0;  // beats elytra so we steer the climb
    private static final double MACE_HORIZONTAL_TOLERANCE = 1.5; // legacy column-snap tolerance (kept for findDropColumn scoring)
    private static final double MACE_DROP_TOLERANCE = 1.25;     // ballistic-impact alignment tolerance (block radius)
    private static final int MACE_ROCKET_INTERVAL_TICKS = 10;   // rocket cadence during climb
    private static final int MACE_RETRY_COOLDOWN_TICKS = 15;    // pause after a smash before re-climbing
    private static final double MACE_PREDICT_TICKS = 10.0;       // how many ticks ahead to lead the target during climb
    private static final double MACE_FALL_PREDICT_TICKS = 1.0;   // light lead during the fall to absorb packet RTT
    private static final int MACE_DROP_SPIRAL_RADIUS = 4;        // half-width of column search around target
    private static final int MACE_LAUNCH_TIMEOUT_TICKS = 100;   // give the server plenty of time to accept FALL_FLYING
    private static final float MACE_LAUNCH_ARC_HEIGHT = 6.0f;   // forward-biased upward aim while breaking ground
    /** Server-side attack reach in vanilla 1.21; the mace does NOT widen this, it only widens smash AoE. */
    private static final double VANILLA_ATTACK_REACH = 3.0;

    private enum MacePhase {
        IDLE,        // scanning for a target
        EQUIP,       // waiting for elytra in chest slot
        LAUNCH,      // spamming START_FALL_FLYING until we're gliding
        CLIMB,       // rocketing toward (target + climbHeight)
        DROP_ELYTRA, // swap chestplate back in to abort the glide
        FALL,        // free-fall, aim down, wait for smash window
        COOLDOWN     // post-smash grace period before next cycle
    }

    private MacePhase macePhase = MacePhase.IDLE;
    private Player maceTarget = null;
    private boolean maceRotationActive = false;
    private int maceTicks = 0;
    private int maceRocketCooldown = 0;
    private int maceCooldownRemaining = 0;
    /**
     * Cached planned drop spot — {@code (x, dropY, z)} where {@code dropY} is the player feet
     * altitude we want to be at when we cut the elytra. {@code null} means no viable spot was
     * found this tick (we keep flying / repositioning rather than aborting).
     */
    private Vec3 maceDropColumn = null;

    private void resetMaceState() {
        macePhase = MacePhase.IDLE;
        maceTarget = null;
        maceTicks = 0;
        maceRocketCooldown = 0;
        maceCooldownRemaining = 0;
        maceDropColumn = null;
    }

    private void enterMacePhase(MacePhase next) {
        macePhase = next;
        maceTicks = 0;
    }

    private void tickMace(LocalPlayer player) {
        // Cooldown lockout — let landing / state settle before re-targeting.
        if (macePhase == MacePhase.COOLDOWN) {
            releaseMaceRotation();
            if (maceCooldownRemaining-- <= 0) enterMacePhase(MacePhase.IDLE);
            return;
        }

        maceTarget = pickTarget(player, maceTrackRange.get());
        if (maceTarget == null) {
            releaseMaceRotation();
            macePhase = MacePhase.IDLE;
            return;
        }

        // Bail out entirely if there's no mace anywhere — no point climbing for a smash we can't deliver.
        if (!hasMaceAvailable(player)) {
            releaseMaceRotation();
            macePhase = MacePhase.IDLE;
            return;
        }

        switch (macePhase) {
            case IDLE        -> tickMaceIdle(player);
            case EQUIP       -> tickMaceEquip(player);
            case LAUNCH      -> tickMaceLaunch(player);
            case CLIMB       -> tickMaceClimb(player);
            case DROP_ELYTRA -> tickMaceDropElytra(player);
            case FALL        -> tickMaceFall(player);
            case COOLDOWN    -> { /* handled above */ }
        }
    }

    private void tickMaceIdle(LocalPlayer player) {
        // Already high above and free-falling? Skip the climb entirely.
        double heightAbove = player.getY() - maceTarget.getY();
        if (!isActuallyFlying(player) && !player.onGround() && heightAbove >= maceMinFall.get()) {
            enterMacePhase(MacePhase.FALL);
            return;
        }

        if (!maceAutoElytra.get()) return;  // user disabled the climb — only smash from existing height

        boolean wearingElytra = player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
        if (!wearingElytra) {
            if (!hasElytraAvailable(player)) return;
            enterMacePhase(MacePhase.EQUIP);
            return;
        }
        enterMacePhase(isActuallyFlying(player) ? MacePhase.CLIMB : MacePhase.LAUNCH);
    }

    private void tickMaceEquip(LocalPlayer player) {
        if (player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            enterMacePhase(MacePhase.LAUNCH);
            return;
        }
        if (maceTicks % 3 != 0) return;
        if (SwapManager.get().isSilentSwapActive()) return;
        InventoryUtil.silentSwapEquipElytra();
        if (maceTicks > 30) resetMaceState();
    }

    private void tickMaceLaunch(LocalPlayer player) {
        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            enterMacePhase(MacePhase.EQUIP);
            return;
        }
        // Pose is server-synced — isFallFlying() can lie because primeLaunch()
        // flips the client flag whether or not the server accepted.
        if (isActuallyFlying(player)) {
            enterMacePhase(MacePhase.CLIMB);
            return;
        }
        // Forward-biased aim while breaking ground — looking near-vertical at
        // the climb column stalls the glide before it starts (no horizontal
        // velocity from the elytra forward-thrust formula).
        applyMaceRotationToward(player, computeMaceLaunchAim(player, maceTarget));
        primeLaunch(player);
        if (maceTicks > MACE_LAUNCH_TIMEOUT_TICKS) resetMaceState();
    }

    private void tickMaceClimb(LocalPlayer player) {
        if (!isActuallyFlying(player)) {
            // Got bounced out of glide — go back to launch.
            enterMacePhase(MacePhase.LAUNCH);
            return;
        }

        // Re-pick the drop spot each tick; the target moves and so do we.
        maceDropColumn = findDropColumn(player, maceTarget);

        Vec3 aim = computeMaceClimbAim(player, maceTarget);
        applyMaceRotationToward(player, aim);

        // Periodic rocket boost — keep momentum while we close on the drop spot.
        if (maceRocketCooldown <= 0 && !alreadyHasActiveRocket(player)) {
            if (fireRocket(player)) maceRocketCooldown = MACE_ROCKET_INTERVAL_TICKS;
        }

        // No viable spot this tick (e.g. target is fully roofed and we can't fit anywhere
        // within reach). Per user spec: never abort — keep flying and re-evaluate next tick.
        // The climb aim is already ceiling-capped so we don't smear into a roof while waiting.
        if (maceDropColumn == null) return;

        // Drop decision is now ballistic, not column-snap: simulate the free-fall from this
        // altitude, lead the target by the simulated fall time, and only swap chestplate in
        // when we are directly above the *impact-time* target position. This delays the swap
        // until the trajectory will actually land on the target — if the target dodges or we
        // overshoot, we stay in CLIMB and keep maneuvering with the elytra.
        if (shouldDropElytraDynamic(player, maceTarget)) {
            enterMacePhase(MacePhase.DROP_ELYTRA);
        }
    }

    private void tickMaceDropElytra(LocalPlayer player) {
        // Aim at the predicted target while we wait for the chestplate to take.
        if (maceRotate.get()) {
            Vec3 lead = predictTargetPos(maceTarget, MACE_FALL_PREDICT_TICKS);
            applyMaceSilentRotationToward(player, lead.add(0, maceTarget.getEyeHeight(), 0));
        }

        if (!player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            enterMacePhase(MacePhase.FALL);
            return;
        }
        if (maceTicks % 3 != 0) return;
        if (SwapManager.get().isSilentSwapActive()) return;
        // Swap chestplate in → elytra falls out → glide ends → gravity does the rest.
        boolean swapped = InventoryUtil.silentSwapEquipChestplate();
        if (!swapped && maceTicks > 6) {
            // No chestplate to swap in — just bail to fall; we'll still smash without armor.
            enterMacePhase(MacePhase.FALL);
        }
        if (maceTicks > 30) enterMacePhase(MacePhase.FALL);
    }

    private void tickMaceFall(LocalPlayer player) {
        // Lead the target slightly so the rotation packet for the smash already points where
        // the server will see them when our attack packet arrives. SILENT so the immediate
        // PosRot packet precedes the attack packet — MOTION would only ship on next sendPosition.
        Vec3 lead = predictTargetPos(maceTarget, MACE_FALL_PREDICT_TICKS);
        Vec3 aim = lead.add(0, maceTarget.getEyeHeight(), 0);
        if (maceRotate.get()) {
            applyMaceSilentRotationToward(player, aim);
        }

        // Landed without hitting the target — bail and let cooldown gate the next attempt.
        if (player.onGround()) {
            enterMacePhase(MacePhase.COOLDOWN);
            maceCooldownRemaining = MACE_RETRY_COOLDOWN_TICKS;
            return;
        }

        // Smash trigger: eye-to-target distance must be inside the server's attack reach
        // (vanilla 3.0; mace doesn't widen attack reach, only smash AoE). The user's reach
        // setting can extend this slightly if the server is lenient.
        //
        // Grim accepts the check against ANY of {standing, sneaking, swimming} eye heights
        // (see GrimUtils) — the closest of the three is what gates the hit. When the user
        // opts in, we honour the full Reach setting and measure from the closest Grim-legal
        // eye position; otherwise we clamp to vanilla + half a block of leniency and use the
        // current eye, which is what NCP/Vulcan validate against.
        double trigger;
        double distSq;
        Vec3 targetCenter = maceTarget.position().add(0, maceTarget.getBbHeight() * 0.5, 0);
        if (maceGrimReach.get()) {
            trigger = maceReach.get();
            distSq = GrimUtils.closestEyeDistanceSqTo(player, targetCenter);
        } else {
            trigger = Math.min((double) maceReach.get(), VANILLA_ATTACK_REACH + 0.5);
            distSq = player.getEyePosition().distanceToSqr(targetCenter);
        }
        boolean inReach = distSq <= trigger * trigger;
        boolean fallEnough = player.fallDistance >= maceMinFall.get();
        if (!inReach || !fallEnough) return;

        smashMace(player, maceTarget);
        enterMacePhase(MacePhase.COOLDOWN);
        maceCooldownRemaining = MACE_RETRY_COOLDOWN_TICKS;
    }

    // ─── Mace aim / helpers ──────────────────────────────────────

    /**
     * Launch aim: aim FORWARD at the target with a small upward arc (same idea as the
     * dash arc). Used while breaking the ground — looking near-vertical (as the climb
     * aim would) prevents the elytra from generating any horizontal thrust, so the
     * glide stalls before the climb starts.
     */
    private Vec3 computeMaceLaunchAim(LocalPlayer player, Player target) {
        Vec3 aim = target.getEyePosition();
        return new Vec3(aim.x, aim.y + MACE_LAUNCH_ARC_HEIGHT, aim.z);
    }

    /**
     * Server-synced fall-flying check. {@link Player#isFallFlying()} reads the entity flag
     * which we set client-side in {@link #primeLaunch} regardless of server acceptance — it
     * lies until the server confirms. {@link Player#getPose()} only flips to FALL_FLYING
     * after the server's entity-data sync, so it's the honest source of truth.
     */
    private boolean isActuallyFlying(LocalPlayer player) {
        return player.getPose() == Pose.FALL_FLYING;
    }

    /**
     * Dynamic drop trigger.
     *
     * <p>Forward-simulates the free-fall the player would experience if we cut the elytra
     * <em>right now</em>, leads the target by that simulated fall duration, and returns
     * {@code true} only when we are within {@link #MACE_DROP_TOLERANCE} of the predicted
     * impact column. This means we keep the elytra on — trailing the target, adjusting
     * altitude — until the trajectory actually solves to a smash, rather than swapping
     * the moment we touch the planned column altitude.</p>
     *
     * <p>Additional gates:</p>
     * <ul>
     *   <li>Altitude above target must be at least {@code maceMinFall} so the smash
     *       damage multiplier triggers.</li>
     *   <li>Player must not be in a sharp ascent — swapping mid-rise wastes altitude
     *       (you'd float briefly before gravity takes over).</li>
     * </ul>
     */
    private boolean shouldDropElytraDynamic(LocalPlayer player, Player target) {
        double heightAboveFeet = player.getY() - target.getY();
        if (heightAboveFeet < maceMinFall.get()) return false;

        // Sharp ascent? Wait — we'd just rise further before falling, wasting altitude
        // and letting the target keep dodging.
        Vec3 ownVel = player.getDeltaMovement();
        if (ownVel.y > 0.3) return false;

        // Predict impact time from current altitude. Free-fall from rest reaches the
        // target's smash window (feet near target.y + ~1) after roughly:
        //   t ~ sqrt(2h/g)  for h ≲ 16  (g ≈ 0.08 b/t² with drag)
        //   t ~ 8 + (h-16)/3.92  beyond, capped by terminal velocity ~3.92 b/t
        // Initial downward velocity from elytra glide shortens this a bit — fold it in.
        double dropHeight = Math.max(0.5, heightAboveFeet - 1.0);
        double t;
        if (dropHeight <= 16.0) {
            t = 5.0 * Math.sqrt(dropHeight);
        } else {
            t = 8.0 + (dropHeight - 16.0) / 3.92;
        }
        // Subtract a tick or so for any current downward velocity (elytra dive).
        if (ownVel.y < 0) {
            t = Math.max(1.0, t + ownVel.y * 0.5);
        }

        // Lead the target by the simulated fall duration.
        Vec3 tv = target.getDeltaMovement();
        double impactX = target.getX() + tv.x * t;
        double impactZ = target.getZ() + tv.z * t;

        // Also fold our own horizontal drift during the fall (elytra is gone but we keep
        // some forward velocity; gradually decays via drag — approximate with half-decay).
        double endPlayerX = player.getX() + ownVel.x * t * 0.5;
        double endPlayerZ = player.getZ() + ownVel.z * t * 0.5;

        double ddx = endPlayerX - impactX;
        double ddz = endPlayerZ - impactZ;
        double tol = MACE_DROP_TOLERANCE;
        return (ddx * ddx + ddz * ddz) <= tol * tol;
    }

    /**
     * Climb aim point. When a drop spot is locked in, aim a few blocks above it so we keep
     * climbing until we arrive, then naturally level off. When no drop spot is currently
     * viable, aim to circle above the predicted target while staying below the local ceiling
     * so we don't infinitely fly into a roof.
     */
    private Vec3 computeMaceClimbAim(LocalPlayer player, Player target) {
        if (maceDropColumn != null) {
            return new Vec3(maceDropColumn.x, maceDropColumn.y + 2.0, maceDropColumn.z);
        }
        Vec3 predicted = predictTargetPos(target, MACE_PREDICT_TICKS);
        double ceilingY = probeCeiling(predicted.x, predicted.z, predicted.y + 1.0, predicted.y + 64.0, player);
        double aimY = Math.min(ceilingY - 2.0, predicted.y + maceClimbHeight.get());
        return new Vec3(predicted.x, aimY + 1.0, predicted.z);
    }

    /**
     * Lead the target along its current velocity. Player {@code deltaMovement} on the
     * client side is interpolated from position packets and is good enough for a few-tick
     * lead during climb &mdash; mace AoE is several blocks, so small lead error is harmless.
     */
    private Vec3 predictTargetPos(Player target, double ticksAhead) {
        Vec3 v = target.getDeltaMovement();
        return new Vec3(
                target.getX() + v.x * ticksAhead,
                target.getY() + v.y * ticksAhead,
                target.getZ() + v.z * ticksAhead);
    }

    /**
     * Cast straight up from {@code (cx, fromY, cz)} to {@code (cx, toY, cz)}; return the
     * Y of the first solid block hit, or {@code toY} if the column is open all the way.
     * Used both for selecting drop spots and for capping the climb aim altitude.
     */
    private double probeCeiling(double cx, double cz, double fromY, double toY, LocalPlayer player) {
        if (mc.level == null) return toY;
        var clip = mc.level.clip(new ClipContext(
                new Vec3(cx, fromY, cz), new Vec3(cx, toY, cz),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return clip.getType() == HitResult.Type.BLOCK ? clip.getLocation().y : toY;
    }

    /**
     * Pick the best mid-air smash position around the (predicted) target.
     *
     * <p>Returns the player feet position we want when the elytra is cut. The mace's smash
     * AoE means we don't need to actually land on anything &mdash; falling within reach is
     * enough. We exploit this aggressively:</p>
     *
     * <ul>
     *   <li>Walls between us and the target are fine &mdash; reach is checked as 3D
     *       distance only, no LOS requirement.</li>
     *   <li>Each candidate column is capped by its local ceiling so we never plan a drop
     *       that would force the climb through a roof (root cause of the "infinite fly up"
     *       and "slams down on ceiling" bugs).</li>
     *   <li>Spots are scored on ring radius (prefer directly above) and altitude (prefer
     *       the highest legal drop so {@code fallDistance} accumulates plenty).</li>
     *   <li>Returns {@code null} when no column within reach has enough vertical clearance
     *       to produce a valid smash. Callers must NOT abort &mdash; just hold position and
     *       re-probe; the target may move and unblock the opportunity.</li>
     * </ul>
     */
    private Vec3 findDropColumn(LocalPlayer player, Player target) {
        if (mc.level == null) return null;
        double reach = maceReach.get();
        double minFall = maceMinFall.get();
        double desiredClimb = maceClimbHeight.get();

        Vec3 predicted = predictTargetPos(target, MACE_PREDICT_TICKS);
        double tx = predicted.x, ty = predicted.y, tz = predicted.z;

        // Smash-window altitude: when the player's feet are here, 3D distance to target
        // center is roughly (reach - 1), comfortably inside reach.
        double smashY = ty + Math.max(0.0, reach - 1.0);

        Vec3 best = null;
        double bestScore = Double.MAX_VALUE;

        for (int ix = -MACE_DROP_SPIRAL_RADIUS; ix <= MACE_DROP_SPIRAL_RADIUS; ix++) {
            for (int iz = -MACE_DROP_SPIRAL_RADIUS; iz <= MACE_DROP_SPIRAL_RADIUS; iz++) {
                // Horizontal distance from this column to target must already be inside
                // reach (a smash at any altitude here will still 3D-distance ≤ reach to
                // target center).
                double horizSq = ix * ix + iz * iz;
                if (horizSq > reach * reach) continue;

                double cx = tx + ix;
                double cz = tz + iz;

                double ceilingY = probeCeiling(cx, cz, ty + 1.0, ty + 64.0, player);
                // Highest legal drop altitude (player feet) at this column: must clear the
                // ceiling (−~2 for player height) and respect the configured climb cap.
                double maxDropY = Math.min(ceilingY - 2.0, ty + desiredClimb);

                // Must have enough vertical room above the smash window to actually build
                // fallDistance. Allow tiny slack (0.5 * minFall) since velocity stacks fast.
                if (maxDropY <= smashY + minFall * 0.5) continue;

                int ring = Math.max(Math.abs(ix), Math.abs(iz));
                double altReward = maxDropY - smashY;
                double score = ring * 2.0 - altReward * 0.1;
                if (score < bestScore) {
                    bestScore = score;
                    best = new Vec3(cx, maxDropY, cz);
                }
            }
        }
        return best;
    }

    /**
     * Two-tick launch primitive shared by Dash and Mace: on the ground, jump and bump up; in the
     * air, send {@code START_FALL_FLYING}. This is the pattern ElytraControl uses — without the
     * explicit jump the server never sees us leave the ground and the launch packet is rejected.
     */
    private void primeLaunch(LocalPlayer player) {
        if (player.isFallFlying()) return;
        if (player.isPassenger() || player.isInWater()) return;

        if (player.onGround()) {
            switch (launchMode.get()) {
                case JUMP -> {
                    // Full vanilla jump + tiny extra bump so the next-tick
                    // packet definitely ships with onGround=false.
                    player.jumpFromGround();
                    Vec3 vel = player.getDeltaMovement();
                    player.setDeltaMovement(vel.x, vel.y + 0.1, vel.z);
                    return;
                }
                case MICROJUMP -> {
                    // ~1 tick of upward velocity — leaves the ground without
                    // the visible hop or hunger cost.
                    Vec3 vel = player.getDeltaMovement();
                    player.setDeltaMovement(vel.x, Math.max(vel.y, 0.0625), vel.z);
                    return;
                }
                case PACKET -> {
                    // Skip ground handling entirely; fall through to the
                    // packet send. The server will reject it while we're
                    // still on ground, but it's harmless and saves a tick
                    // when something else is about to lift us.
                }
            }
        }

        mc.getConnection().send(new ServerboundPlayerCommandPacket(
                player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        player.startFallFlying();
    }

    private void applyMaceRotationToward(LocalPlayer player, Vec3 aim) {
        float[] yp = yawPitchToward(player, aim);
        RotationManager.get().requestMotionRotation(MACE_ROTATION_ID, MACE_ROTATION_PRIORITY, yp[0], yp[1]);
        maceRotationActive = true;
    }

    /**
     * Silent rotation — immediately ships a PosRot packet so a subsequent action packet
     * (e.g. the mace attack) is validated by the server against the spoofed angles
     * instead of the last-sent vanilla rotation. Used for the smash window.
     */
    private void applyMaceSilentRotationToward(LocalPlayer player, Vec3 aim) {
        float[] yp = yawPitchToward(player, aim);
        RotationManager.get().requestSilentRotation(MACE_ROTATION_ID, MACE_ROTATION_PRIORITY, yp[0], yp[1]);
        maceRotationActive = true;
    }

    private float[] yawPitchToward(LocalPlayer player, Vec3 aim) {
        Vec3 eye = player.getEyePosition();
        double dx = aim.x - eye.x;
        double dy = aim.y - eye.y;
        double dz = aim.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        return new float[] { yaw, pitch };
    }

    private void releaseMaceRotation() {
        if (!maceRotationActive) return;
        RotationManager.get().release(MACE_ROTATION_ID);
        maceRotationActive = false;
    }

    private boolean hasMaceAvailable(LocalPlayer player) {
        if (player.getMainHandItem().is(Items.MACE)) return true;
        if (player.getOffhandItem().is(Items.MACE)) return true;
        if (InventoryUtil.findInHotbar(Items.MACE).found()) return true;
        return InventoryUtil.find(Items.MACE).found();
    }

    /**
     * Silent-swap to the mace, send an attack packet at the target, restore inventory.
     * Uses SwapManager so we play nicely with other modules' swap locks.
     */
    private void smashMace(LocalPlayer player, Player target) {
        if (mc.getConnection() == null) return;

        boolean alreadyHolding = player.getMainHandItem().is(Items.MACE);
        boolean swapBegan = false;
        try {
            if (!alreadyHolding && maceAutoSwap.get()) {
                swapBegan = SwapManager.get().beginSwap(Items.MACE, true);
                if (!swapBegan && !alreadyHolding) {
                    // Could not swap and we're not holding it — abort the smash.
                    return;
                }
            } else if (!alreadyHolding) {
                // User disabled auto-swap and the mace isn't in hand — nothing to do.
                return;
            }

            mc.getConnection().send(
                    ServerboundInteractPacket.createAttackPacket(target, player.isShiftKeyDown()));
            player.swing(InteractionHand.MAIN_HAND);
            player.resetAttackStrengthTicker();
        } finally {
            if (swapBegan) SwapManager.get().endSwap(true);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  JewishSpaceCannonLaserDeath — auto-throw turtle master at feet
    // ═══════════════════════════════════════════════════════════════

    private static final String TURTLE_ROTATION_ID = "Palantir-Turtle";
    private static final int TURTLE_ROT_PRIORITY = 90;
    /** Hotbar button (slot 40) = offhand for ClickType.SWAP. */
    private static final int OFFHAND_SWAP_BUTTON = 40;
    /**
     * Ticks between throw attempts — the splash effect lands a few ticks
     * after the projectile spawns, so we wait a beat before re-checking
     * hasTurtleEffect to avoid double-throwing.
     */
    private static final int TURTLE_THROW_COOLDOWN_TICKS = 10;

    /** > 0 = cooldown ticks remaining after a throw. */
    private int turtleThrowCooldown = 0;

    private void resetTurtleState() {
        turtleThrowCooldown = 0;
        RotationManager.get().release(TURTLE_ROTATION_ID);
    }

    private void tickTurtle(LocalPlayer player) {
        if (turtleThrowCooldown > 0) {
            turtleThrowCooldown--;
            return;
        }

        // Already buffed — nothing to do until it wears off.
        if (hasTurtleEffect(player)) return;

        // Ground gate — Slowness IV mid-air drops you straight down.
        if (turtleRequireGround.get() && !player.onGround()) return;

        int potionSlot = findTurtleSplashSlot(player);
        if (potionSlot == -1) return;
        if (SwapManager.get().isSlotLocked(potionSlot)) return;

        // Don't fight an active offhand use (food, shield, other potion).
        if (player.isUsingItem() && player.getUsedItemHand() == InteractionHand.OFF_HAND) return;
        if (mc.gameMode == null || mc.getConnection() == null) return;

        // AutoXP-style feet pitch — silent so the camera stays put.
        float yaw = player.getYRot();
        float pitch = getFeetPitch(player);
        RotationManager.get().requestSilentRotation(TURTLE_ROTATION_ID, TURTLE_ROT_PRIORITY, yaw, pitch);

        // AltSwap: potion → offhand, throw (instant), swap back same tick.
        // Splash/lingering potions launch on Use — no drink window to wait through.
        int containerSlot = InventoryUtil.toContainerSlot(potionSlot);
        int syncId = player.inventoryMenu.containerId;
        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, player);

        mc.getConnection().send(new ServerboundUseItemPacket(InteractionHand.OFF_HAND, 0, yaw, pitch));

        mc.gameMode.handleInventoryMouseClick(syncId, containerSlot, OFFHAND_SWAP_BUTTON, ClickType.SWAP, player);

        RotationManager.get().release(TURTLE_ROTATION_ID);
        turtleThrowCooldown = TURTLE_THROW_COOLDOWN_TICKS;
    }

    /**
     * First splash (or, optionally, lingering) Turtle Master potion in the
     * player's inventory — hotbar first. Inventory index 0–35; -1 if none.
     */
    private int findTurtleSplashSlot(LocalPlayer player) {
        var inv = player.getInventory();
        for (int i = 0; i < 9; i++) {
            if (isTurtleThrowable(inv.getItem(i))) return i;
        }
        for (int i = 9; i < 36; i++) {
            if (isTurtleThrowable(inv.getItem(i))) return i;
        }
        return -1;
    }

    private boolean isTurtleThrowable(ItemStack stack) {
        if (stack.isEmpty()) return false;
        boolean splash = stack.is(Items.SPLASH_POTION);
        boolean lingering = stack.is(Items.LINGERING_POTION);
        if (!splash && !(lingering && turtleAllowLingering.get())) return false;
        PotionContents pc = stack.get(DataComponents.POTION_CONTENTS);
        if (pc == null) return false;
        return pc.is(Potions.TURTLE_MASTER)
                || pc.is(Potions.LONG_TURTLE_MASTER)
                || pc.is(Potions.STRONG_TURTLE_MASTER);
    }

    /**
     * Turtle Master always applies Resistance + Slowness — treat both being
     * present as "buff still active". Long / strong variants only change
     * amplifier and duration, so the signature pair still holds.
     */
    private boolean hasTurtleEffect(LocalPlayer player) {
        return player.getEffect(MobEffects.RESISTANCE) != null
                && player.getEffect(MobEffects.SLOWNESS) != null;
    }

    private float getFeetPitch(LocalPlayer player) {
        Vec3 eye = player.getEyePosition();
        Vec3 feet = player.position();
        return RotationUtils.getXRotToVec(eye, feet);
    }
}
