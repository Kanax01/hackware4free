package me.hackware.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.player.PlayerMoveEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import me.hackware.client.systems.modules.categories.movement.ElytraBounce;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.categories.movement.Velocity;
import me.hackware.client.systems.modules.categories.player.RotationLock;
import me.hackware.client.systems.modules.categories.render.FreeLook;
import me.hackware.client.systems.modules.categories.render.NoRender;

/**
 * Overrides {@link Entity#getLookAngle()} for the local player so that
 * block placement, interactions, etc. use the spoofed rotation instead
 * of the real camera rotation while the rotation system is active.
 * Also hooks {@code isCurrentlyGlowing()} for {@link NoRender} and
 * {@code turn()} for {@link RotationLock} freelook.
 */
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Inject(method = "getLookAngle", at = @At("HEAD"), cancellable = true)
    private void hackware$onGetLookAngle(CallbackInfoReturnable<Vec3> cir) {
        Minecraft mc = Minecraft.getInstance();
        if ((Object) this != mc.player) return;

        RotationManager rm = RotationManager.get();
        if (!rm.isRotating()) return;

        cir.setReturnValue(((Entity) (Object) this).calculateViewVector(rm.getPitch(), rm.getYaw()));
    }

    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void hackware$noGlowing(CallbackInfoReturnable<Boolean> cir) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noGlowing()) cir.setReturnValue(false);
    }

    // ─── PlayerMoveEvent: fire before Entity.move() ────────────

    @Unique private boolean hackware$modifyingMove = false;

    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void hackware$onMove(MoverType type, Vec3 movement, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if ((Object) this != mc.player) return;
        if (hackware$modifyingMove) return;

        PlayerMoveEvent event = EventBus.get().post(new PlayerMoveEvent(type, movement));
        Vec3 modified = event.getMovement();
        if (!modified.equals(movement)) {
            ci.cancel();
            hackware$modifyingMove = true;
            ((Entity) (Object) this).move(type, modified);
            hackware$modifyingMove = false;
        }
    }

    // ─── FakePlayer: keep client-side damage amount ─────────────

    @Inject(method = "hurtOrSimulate", at = @At("HEAD"), cancellable = true)
    private void hackware$fakePlayerHurtOrSimulate(DamageSource source, float amount,
                                                   CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof FakePlayerEntity fakePlayer) {
            cir.setReturnValue(fakePlayer.simulateDamage(source, amount));
        }
    }

    // ─── Velocity: cancel entity push ────────────────────────────

    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void hackware$cancelEntityPush(Entity other, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Entity self = (Entity) (Object) this;
        if (self != mc.player && other != mc.player) return;

        Velocity v = Velocity.get();
        if (v != null && v.isEnabled() && v.shouldCancelEntityPush()) {
            ci.cancel();
        }
    }

    // ─── Velocity: cancel liquid flow push ───────────────────────

    @ModifyExpressionValue(
            method = "updateFluidHeightAndDoFluidPushing",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/level/material/FluidState;getFlow(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hackware$cancelLiquidPush(Vec3 flow) {
        if ((Object) this != Minecraft.getInstance().player) return flow;

        Velocity v = Velocity.get();
        if (v != null && v.isEnabled() && v.shouldCancelLiquids()) {
            return Vec3.ZERO;
        }
        return flow;
    }

    /**
     * When the Rotation module has freelook (unlock camera) active,
     * redirect mouse look deltas into the module's cameraYaw/cameraPitch
     * instead of rotating the player entity.
     */
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void hackware$onTurn(double cursorDeltaX, double cursorDeltaY, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if ((Object) this != mc.player) return;

        // Freecam: apply mouse delta directly to the freecam angles. We must
        // bypass entity.turn() entirely — vanilla clamps entity.xRot to [-90, 90]
        // after adding the delta, so if the saved playerPitch is non-zero (e.g.
        // user activated freecam while looking down) any per-tick delta that
        // pushes past the clamp is silently lost, capping freecam's pitch range.
        Freecam freecam = Freecam.get();
        if (freecam != null && freecam.isActive()) {
            freecam.applyMouseDelta((float) (cursorDeltaX * 0.15), (float) (cursorDeltaY * 0.15));
            ci.cancel();
            return;
        }

        FreeLook freeLook = FreeLook.get();
        if (freeLook != null && freeLook.playerMode()) {
            freeLook.cameraYaw += (float) (cursorDeltaX * 0.15);
            freeLook.cameraPitch += (float) (cursorDeltaY * 0.15);
            freeLook.cameraPitch = Mth.clamp(freeLook.cameraPitch, -90.0f, 90.0f);
            ci.cancel();
            return;
        }

        RotationLock rotation = RotationLock.get();
        if (rotation != null && rotation.cameraUnlocked()) {
            rotation.cameraYaw += (float) (cursorDeltaX * 0.15);
            rotation.cameraPitch += (float) (cursorDeltaY * 0.15);
            rotation.cameraPitch = Mth.clamp(rotation.cameraPitch, -90.0f, 90.0f);
            ci.cancel();
        }
    }

    // ─── ElytraBounce: force standing pose while bouncing ────────

    @Unique private boolean hackware$overridingPose = false;

    @Inject(method = "setPose", at = @At("HEAD"), cancellable = true)
    private void hackware$overrideFallFlyingPose(Pose pose, CallbackInfo ci) {
        if (pose != Pose.FALL_FLYING) return;
        if (hackware$overridingPose) return;
        if ((Object) this != Minecraft.getInstance().player) return;

        ElytraBounce eb = ElytraBounce.get();
        if (eb != null && eb.isEnabled()) {
            hackware$overridingPose = true;
            ((Entity) (Object) this).setPose(Pose.STANDING);
            hackware$overridingPose = false;
            ci.cancel();
        }
    }
}
