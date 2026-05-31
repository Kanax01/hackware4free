package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.player.PlayerMoveEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.MovementUtils;
import me.hackware.api.util.TimerUtils;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector2d;

/**
 * Speed — makes the player move faster with various bypass modes.
 */
public class Speed extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private static Speed INSTANCE;
    public static Speed get() { return INSTANCE; }

    public enum Mode { Vanilla, Strafe, StrafeStrict, Grim }

    private final EnumSetting<Mode> mode = addSettings(
            new EnumSetting<>("Mode", "Speed method.", Mode.Strafe)
    );

    private final NumberSetting<Double> vanillaSpeed = addSettings(
            new NumberSetting<>("VanillaSpeed", "Speed multiplier for Vanilla mode.", 10.0)
                    .min(0.0).max(20.0).step(0.1)
                    .visible(() -> mode.get() == Mode.Vanilla)
    );

    private final BooleanSetting vanillaOnGround = addSettings(
            new BooleanSetting("VanillaOnGround", "Only apply speed on ground (Vanilla).", false)
                    .visible(() -> mode.get() == Mode.Vanilla)
    );

    private final BooleanSetting useTimer = addSettings(
            new BooleanSetting("UseTimer", "Add a timer multiplier when strafing.", false)
                    .visible(() -> mode.get() == Mode.Strafe || mode.get() == Mode.StrafeStrict)
    );

    private final BooleanSetting timerBypass = addSettings(
            new BooleanSetting("Bypass", "Allows timer on certain servers.", true)
                    .visible(() -> useTimer.get())
    );

    private final NumberSetting<Integer> bypassThreshold = addSettings(
            new NumberSetting<>("Threshold", "Timer bypass threshold.", 25)
                    .min(15).max(30).step(1)
                    .visible(() -> timerBypass.get())
    );

    private final NumberSetting<Float> timerMultiplier = addSettings(
            new NumberSetting<>("TimerMultiplier", "Timer speed multiplier.", 1.08f)
                    .min(1.0f).max(1.2f).step(0.01f)
                    .visible(() -> useTimer.get())
    );

    private final BooleanSetting speedInWater = addSettings(
            new BooleanSetting("SpeedInWater", "Increase speed in water.", false)
                    .visible(() -> mode.get() == Mode.Strafe || mode.get() == Mode.StrafeStrict)
    );

    private final BooleanSetting autoJump = addSettings(
            new BooleanSetting("AutoJump", "Automatically jumps on ground (Grim).", false)
                    .visible(() -> mode.get() == Mode.Grim)
    );

    private double distance, speed;
    private float forward;
    private int stage, ticks;
    private boolean pressed = false;

    public Speed() {
        super("Speed", "Makes you move faster than normal", Category.MOVEMENT);
        INSTANCE = this;
    }

    @Override
    protected void onEnable() {
        stage = 1;
        ticks = 0;
    }

    @Override
    protected void onDisable() {
        TimerUtils.reset();
        if (pressed && mc.options.keyJump != null) {
            mc.options.keyJump.setDown(false);
            pressed = false;
        }
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        Mode m = mode.get();

        if (m == Mode.Strafe || m == Mode.StrafeStrict) {
            distance = Math.sqrt(Mth.square(player.getX() - player.xOld)
                    + Mth.square(player.getZ() - player.zOld));
            boolean flag = MovementUtils.isMoving() && !player.isCrouching()
                    && !player.isInWater() && !player.isInLava() && player.fallDistance < 5.0f;
            TimerUtils.setMultiplier(
                    useTimer.get() && flag && (ticks > bypassThreshold.get() || !timerBypass.get())
                            ? timerMultiplier.get() : 1.0f
            );
        }

        if (m == Mode.Grim) {
            if (autoJump.get() && MovementUtils.isMoving() && player.onGround() && !pressed) {
                mc.options.keyJump.setDown(true);
                pressed = true;
            }

            if (!player.onGround() && pressed) {
                mc.options.keyJump.setDown(false);
                pressed = false;
            }

            int collisions = 0;
            for (Entity entity : mc.level.entitiesForRendering()) {
                if (entity != null && entity != player && entity instanceof LivingEntity
                        && !(entity instanceof ArmorStand)
                        && Mth.sqrt((float) player.distanceToSqr(entity)) <= 1.5) {
                    collisions++;
                }
            }

            if (collisions > 0) {
                Vector2d push = MovementUtils.forward(0.08 * collisions);
                Vec3 vel = player.getDeltaMovement();
                player.setDeltaMovement(vel.x + push.x, vel.y, vel.z + push.y);
            }
        }
    }

    @SubscribeEvent
    private void onPlayerMove(PlayerMoveEvent event) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        Mode m = mode.get();

        if (m == Mode.Vanilla) {
            if (vanillaOnGround.get() && !player.onGround()) return;
            Vector2d vel = MovementUtils.forward(vanillaSpeed.get());
            event.setMovement(new Vec3(vel.x, event.getY(), vel.y));
            event.cancel();
            return;
        }

        if (m == Mode.Strafe || m == Mode.StrafeStrict) {
            // Skip when HoleSnap is active
            HoleSnap hs = HoleSnap.get();
            if (hs != null && hs.isEnabled() && hs.isSnapping()) return;

            if (player.fallDistance >= 5.0f || player.isCrouching() || player.onClimbable()
                    || mc.level.getBlockState(player.blockPosition()).getBlock() == Blocks.COBWEB
                    || player.getAbilities().flying
                    || ((player.isInWater() || player.isInLava()) && !speedInWater.get())) {
                return;
            }

            speed = MovementUtils.getPotionSpeed(MovementUtils.DEFAULT_SPEED)
                    * (player.input.moveVector.y <= 0 && forward > 0 ? 0.66 : 1);

            if (stage == 1 && MovementUtils.isMoving() && player.verticalCollision) {
                Vec3 vel = player.getDeltaMovement();
                player.setDeltaMovement(vel.x, MovementUtils.getPotionJump(0.3999999463558197), vel.z);
                event.setY(player.getDeltaMovement().y);
                speed *= 2.149;
                stage = 2;
            } else if (stage == 2) {
                speed = distance - (0.66 * (distance - MovementUtils.getPotionSpeed(MovementUtils.DEFAULT_SPEED)));
                stage = 3;
            } else {
                if (!mc.level.noCollision(player, player.getBoundingBox().move(0, player.getDeltaMovement().y, 0))
                        || player.verticalCollision) {
                    stage = 1;
                }
                speed = distance - distance / 159.0;
            }

            speed = Math.max(speed, MovementUtils.getPotionSpeed(MovementUtils.DEFAULT_SPEED));

            double ncp = MovementUtils.getPotionSpeed(
                    m == Mode.StrafeStrict || player.input.moveVector.y < 1 ? 0.465 : 0.576
            );
            double bypass = MovementUtils.getPotionSpeed(
                    m == Mode.StrafeStrict || player.input.moveVector.y < 1 ? 0.44 : 0.57
            );

            speed = Math.min(speed, ticks > 25 ? ncp : bypass);

            if (ticks++ > 50) ticks = 0;

            Vector2d velocity = MovementUtils.forward(speed);
            event.setMovement(new Vec3(velocity.x, event.getY(), velocity.y));
            forward = player.input.moveVector.y;

            event.cancel();
        }
    }
}
