package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.categories.player.RotationLock;
import me.hackware.client.systems.modules.categories.render.FreeLook;
import me.hackware.client.systems.modules.categories.render.SmoothCamera;
import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overrides the camera position, rotation, and detached state when
 * {@link Freecam} is active so the view-port follows the free-flying
 * camera and the player body renders at the saved position.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Shadow protected abstract void setPosition(double x, double y, double z);
    @Shadow protected abstract void setRotation(float yRot, float xRot);
    @Shadow protected abstract void move(float f, float g, float h);
    @Shadow private boolean detached;
    @Shadow private float yRot;
    @Shadow private float xRot;
    @Shadow private Vec3 position;
    @Shadow private float eyeHeight;
    @Shadow private float eyeHeightOld;
    @Shadow private Entity entity;

    @Inject(method = "setup", at = @At("TAIL"))
    private void hackware$freecamOverride(Level level, Entity entity, boolean detached,
                                          boolean mirrored, float partialTick, CallbackInfo ci) {
        Freecam freecam = Freecam.get();
        if (freecam == null || !freecam.isActive()) return;

        // Capture any mouse rotation delta the mouse handler wrote to the
        // entity since the last tick/frame, then freeze entity rotation so
        // the rendered player body stays still.
        freecam.captureRotationDelta(entity);
        freecam.freezeEntityRotation(entity);

        // Interpolate camera position between ticks for smooth movement
        double x = freecam.getPrevCamX() + (freecam.getCamX() - freecam.getPrevCamX()) * partialTick;
        double y = freecam.getPrevCamY() + (freecam.getCamY() - freecam.getPrevCamY()) * partialTick;
        double z = freecam.getPrevCamZ() + (freecam.getCamZ() - freecam.getPrevCamZ()) * partialTick;

        setPosition(x, y, z);
        setRotation(freecam.getCamYaw(), freecam.getCamPitch());
        this.detached = true;
    }

    /**
     * When the Rotation module has freelook (unlock camera) active,
     * override the camera angles with the module's independent
     * cameraYaw / cameraPitch so the view can look around freely
     * while the player body stays at the locked rotation.
     */
    @Inject(method = "setup", at = @At("TAIL"))
    private void hackware$rotationFreelook(Level level, Entity entity, boolean detached,
                                           boolean mirrored, float partialTick, CallbackInfo ci) {
        RotationLock rotation = RotationLock.get();
        if (rotation != null && rotation.cameraUnlocked()) {
            setRotation(rotation.cameraYaw, rotation.cameraPitch);
        }
    }

    /**
     * When FreeLook is in Player mode, reposition and re-orient the camera
     * to orbit around the player using the module's independent angles,
     * keeping the player centred in view.
     */
    @Inject(method = "setup", at = @At("TAIL"))
    private void hackware$freeLook(Level level, Entity entity, boolean detached,
                                   boolean mirrored, float partialTick, CallbackInfo ci) {
        FreeLook freeLook = FreeLook.get();
        if (freeLook == null || !freeLook.playerMode()) return;

        // Reset position to entity eye pos (same calc vanilla uses)
        double ex = Mth.lerp(partialTick, entity.xo, entity.getX());
        double ey = Mth.lerp(partialTick, entity.yo, entity.getY()) + Mth.lerp(partialTick, this.eyeHeightOld, this.eyeHeight);
        double ez = Mth.lerp(partialTick, entity.zo, entity.getZ());
        setPosition(ex, ey, ez);

        // Apply FreeLook rotation (updates internal quaternion + forwards vector)
        setRotation(freeLook.cameraYaw, freeLook.cameraPitch);

        // Compute total camera distance (vanilla base + scroll extra)
        float baseDist = 4.0F;
        if (entity instanceof LivingEntity living) {
            baseDist = (float) living.getAttributeValue(Attributes.CAMERA_DISTANCE) * living.getScale();
        }
        float totalDist = baseDist + freeLook.extraDistance;

        // Apply wall-clip unless noClip is enabled
        float dist = freeLook.noClip.get() ? totalDist : hackware$getClippedDistance(level, totalDist);
        move(-dist, 0.0F, 0.0F);
    }

    /**
     * Raytrace backward from current position to determine the max camera
     * distance before hitting a wall — same 8-corner approach as vanilla.
     */
    @Unique
    private float hackware$getClippedDistance(Level level, float maxDist) {
        for (int i = 0; i < 8; i++) {
            float offX = ((i & 1) * 2 - 1) * 0.1F;
            float offY = ((i >> 1 & 1) * 2 - 1) * 0.1F;
            float offZ = ((i >> 2 & 1) * 2 - 1) * 0.1F;

            Vec3 start = this.position.add(offX, offY, offZ);
            // Compute backward direction from current rotation
            float yawRad = (float) Math.toRadians(this.yRot);
            float pitchRad = (float) Math.toRadians(this.xRot);
            double dx = -Mth.sin(yawRad) * Mth.cos(pitchRad);
            double dy = Mth.sin(pitchRad);
            double dz = Mth.cos(yawRad) * Mth.cos(pitchRad);
            Vec3 end = start.add(-dx * maxDist, dy * maxDist, -dz * maxDist);

            HitResult hit = level.clip(new ClipContext(start, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, this.entity));
            if (hit.getType() != HitResult.Type.MISS) {
                float d = (float) Math.sqrt(hit.getLocation().distanceToSqr(this.position));
                if (d < maxDist) {
                    maxDist = d;
                }
            }
        }
        return maxDist;
    }

    /**
     * SmoothCamera. Runs LAST in our setup chain so the smoothed angles operate on
     * whatever yaw/pitch the other handlers have settled on. Skipped while Freecam
     * is active (SmoothCamera guards on it internally).
     */
    @Inject(method = "setup", at = @At("TAIL"))
    private void hackware$smoothCamera(Level level, Entity entity, boolean detached,
                                       boolean mirrored, float partialTick, CallbackInfo ci) {
        SmoothCamera amb = SmoothCamera.get();
        if (amb == null) return;

        if (amb.applySmoothCamera(this.yRot, this.xRot)) {
            setRotation(amb.getSmoothYaw(), amb.getSmoothPitch());
        }

        net.minecraft.world.phys.Vec3 raw = this.position;
        if (amb.applySmoothPosition(raw.x, raw.y, raw.z)) {
            net.minecraft.world.phys.Vec3 s = amb.getSmoothPos();
            setPosition(s.x, s.y, s.z);
        }
    }
}
