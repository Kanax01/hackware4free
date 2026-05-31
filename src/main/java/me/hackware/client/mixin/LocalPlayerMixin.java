package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.local.ItemUseSlowEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.movement.ElytraBounce;
import me.hackware.client.systems.modules.categories.movement.ElytraControl;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.categories.movement.Sprint;
import me.hackware.client.systems.modules.categories.movement.Velocity;
import me.hackware.client.systems.modules.categories.player.AntiAFK;
import me.hackware.client.systems.modules.categories.player.ChestSwap;
import me.hackware.client.systems.modules.categories.player.Portals;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Spoofs outgoing rotation packets when {@link RotationManager} has an
 * active rotation, then restores the real client-side angles afterwards.
 * Also handles the SILENT rotation sync trick.
 */
@Mixin(value = LocalPlayer.class, priority = Integer.MAX_VALUE)
public abstract class LocalPlayerMixin implements me.hackware.api.player.IHackwareLocalPlayer {

    @Shadow private float xRotLast;
    @Shadow private float yRotLast;
    @Shadow private boolean wasFallFlying;
    @Shadow private boolean wasSprinting;
    @Unique private float hackware$originalYRot;
    @Unique private float hackware$originalXRot;

    @Override
    public void hackware$setLastRot(float yaw, float pitch) {
        this.xRotLast = pitch;
        this.yRotLast = yaw;
    }

    // ─── Freecam: freeze rotation + cancel input BEFORE vanilla ──

    @Inject(method = "tick", at = @At("HEAD"))
    private void hackware$freecamTickHead(CallbackInfo ci) {
        Freecam freecam = Freecam.get();
        if (freecam == null || !freecam.isActive()) return;

        LocalPlayer self = (LocalPlayer) (Object) this;
        // Grab the mouse delta the mouse handler wrote, then freeze rotation
        // so sendPosition and every other tick-phase code sees the frozen angles.
        freecam.captureRotationDelta(self);
        freecam.freezeEntityRotation(self);

        // Skip the body-state snap when modules need vanilla physics to keep
        // running on the player. snapBodyState zeroes deltaMovement (to stop
        // residual sliding / step particles), which would kill elytra lift
        // and drop the player out of the sky.
        ElytraControl ec = ElytraControl.get();
        if (ec != null && ec.isEnabled() && self.isFallFlying()) return;
        ElytraBounce eb = ElytraBounce.get();
        if (eb != null && eb.isEnabled()) return;

        // Atomic per-tick body freeze — snaps interpolation/walk/motion fields
        // back to a stationary state. Catches velocity from knockback, fluid
        // flow, lerp packets, etc. before vanilla tick logic observes it, so
        // the rendered body doesn't slide / play step particles / animate legs.
        freecam.hackware$snapBodyState(self);
    }

    /**
     * Re-apply AntiAFK spin body/head rotation AFTER vanilla's
     * {@code baseTick → tickHeadTurn} sequence has finished.
     * <p>
     * Vanilla's {@code tickHeadTurn} (inside {@code LivingEntity.tick()},
     * called after {@code aiStep}) pulls {@code yBodyRot} back toward
     * the real look direction ({@code yRot}), overwriting anything we
     * set in PreTickEvent.  Setting the rotation here — at TAIL, after
     * all vanilla rotation logic — gives the renderer clean interpolation
     * values so the body spins smoothly instead of twitching.
     */
    @Inject(method = "tick", at = @At("TAIL"))
    private void hackware$applySpinRotation(CallbackInfo ci) {
        AntiAFK antiAFK = AntiAFK.get();
        if (antiAFK == null || !antiAFK.isSpinning()) return;

        LocalPlayer self = (LocalPlayer) (Object) this;
        self.yBodyRotO = antiAFK.getPreviousSpinYaw();
        self.yBodyRot  = antiAFK.getSpinYaw();
        self.yHeadRotO = antiAFK.getPreviousSpinYaw();
        self.yHeadRot  = antiAFK.getSpinYaw();
    }

    /**
     * Suppresses spurious {@code STOP_SPRINTING} packets during sustained
     * Sprint Rotate use (especially backward sprint).  Vanilla {@code aiStep}
     * can momentarily call {@code setSprinting(false)} earlier in the tick
     * (minor horizontal collision while backing into terrain, brief input
     * mismatch, food edge cases).  By the time {@code sendIsSprintingIfNeeded}
     * runs, isSprinting()=false but Sprint module wanted sprint — vanilla
     * would send STOP_SPRINTING and Sprint's TickEvent backup would re-set
     * sprint=true locally one tick later (without a packet), leaving the
     * server in walk-mode for one tick while the client used sprint speed.
     * That per-tick speed mismatch accumulates into Grim setbacks.
     *
     * <p>Re-asserting sprint here keeps client + server attribute states
     * synchronized, and vanilla's wasSprinting==isSprinting check then
     * naturally suppresses the STOP_SPRINTING packet.
     */
    @Inject(method = "sendIsSprintingIfNeeded", at = @At("HEAD"))
    private void hackware$forceSprintBeforeSync(CallbackInfo ci) {
        Sprint sprint = Sprint.get();
        if (sprint == null || !sprint.shouldForceSprint()) return;
        LocalPlayer self = (LocalPlayer) (Object) this;
        if (!self.isSprinting()) self.setSprinting(true);
    }

    @Inject(method = "aiStep", at = @At("HEAD"), cancellable = true)
    private void hackware$freecamAiStepHead(CallbackInfo ci) {
        Freecam freecam = Freecam.get();
        if (freecam == null || !freecam.isActive()) return;

        LocalPlayer self = (LocalPlayer) (Object) this;

        // Freeze rotation so the body doesn't turn
        freecam.freezeEntityRotation(self);

        // Re-apply AntiAFK spin body/head rotation values.
        // Vanilla LivingEntity.tick() (which runs between tick-HEAD and aiStep)
        // copies yBodyRot → yBodyRotO, destroying the previousYaw that AntiAFK
        // set in PreTickEvent. Reapply here so the renderer can interpolate
        // smoothly between previousYaw and currentYaw.
        AntiAFK antiAFK = AntiAFK.get();
        if (antiAFK != null && antiAFK.isSpinning()) {
            self.yBodyRotO = antiAFK.getPreviousSpinYaw();
            self.yBodyRot  = antiAFK.getSpinYaw();
            self.yHeadRotO = antiAFK.getPreviousSpinYaw();
            self.yHeadRot  = antiAFK.getSpinYaw();
        }

        // If ElytraControl is active and we're fall-flying, let aiStep run
        // so that travel() executes and elytra physics keep working.
        // ElytraControl's rotation override in LivingEntityMixin.travelPre
        // will temporarily swap in the spoofed rotation for the physics.
        ElytraControl ec = ElytraControl.get();
        if (ec != null && ec.isEnabled() && self.isFallFlying()) {
            return; // don't cancel — vanilla aiStep (and travel()) will run
        }

        // Same for ElytraBounce — it needs aiStep/travel() to keep the
        // bounce cycle going (jump → elytra activate → travel physics).
        // Must check BEFORE zeroing input/sprint so ElytraBounce's tick
        // handler can still drive the player.
        ElytraBounce eb = ElytraBounce.get();
        if (eb != null && eb.isEnabled()) {
            return; // don't cancel — ElytraBounce drives movement via events
        }

        // Zero all input
        self.input.keyPresses = Input.EMPTY;
        self.setJumping(false);
        self.setSprinting(false);

        // Sync sprint state with the server immediately.
        // sendIsSprintingIfNeeded() never runs because we cancel aiStep,
        // so manually send the stop-sprint packet if the server still
        // thinks we're sprinting.
        if (this.wasSprinting) {
            self.connection.send(new ServerboundPlayerCommandPacket(
                    self, ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
            this.wasSprinting = false;
        }

        // Stop walk animation
        self.walkAnimation.stop();

        // Tick swing animation — updateSwingTime() normally runs inside
        // aiStep but we cancel it, so inline the logic here so the
        // arm-swing animation plays in real-time.
        int swingDur = ((LivingEntityAccessor) self).invokeGetCurrentSwingDuration();
        if (swingDur < 1) swingDur = 1;
        if (self.swinging) {
            ++self.swingTime;
            if (self.swingTime >= swingDur) {
                self.swingTime = 0;
                self.swinging = false;
            }
        } else {
            self.swingTime = 0;
        }
        self.attackAnim = (float) self.swingTime / (float) swingDur;

        // Apply physics to the body while freecam is active.
        // If the player is in creative/spectator flight, freeze them in
        // place so they don't fall out of the sky.  Otherwise apply
        // gravity so they still fall naturally.
        if (self.getAbilities().flying) {
            self.setDeltaMovement(Vec3.ZERO);
        } else {
            Vec3 vel = self.getDeltaMovement();
            if (!self.onGround()) {
                // Standard MC gravity (-0.08) + air drag (0.98)
                self.setDeltaMovement(0, (vel.y - 0.08) * 0.98, 0);
            } else {
                self.setDeltaMovement(Vec3.ZERO);
                self.resetFallDistance();
            }
        }
        self.move(MoverType.SELF, self.getDeltaMovement());

        // Cancel the entire vanilla aiStep — nothing else in it should run.
        ci.cancel();
    }

    // ─── Normal rotation spoofing ────────────────────────────────

    @Inject(method = "sendPosition", at = @At("HEAD"))
    private void hackware$preSendPosition(CallbackInfo ci) {
        RotationManager rm = RotationManager.get();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        // MOTION rotation: spoof the packet to the request target. Save the
        // current visible yaw / pitch so postSendPosition can restore.
        if (rm.isMotionActive()) {
            hackware$originalYRot = mc.player.getYRot();
            hackware$originalXRot = mc.player.getXRot();

            mc.player.setYRot(rm.getYaw());
            mc.player.setXRot(rm.getPitch());

            // No xRotLast nudge: let vanilla's natural change-detection skip
            // rotation in the packet when the spoofed yaw/pitch are unchanged
            // from the previous send. Holding a steady spoofed rotation is
            // valid — re-asserting it every tick floods the server with
            // duplicate look packets that anticheats flag as rotation spam.
            return;
        }

        // AntiAFK spin — server-only yaw spoof
        AntiAFK antiAFK = AntiAFK.get();
        if (antiAFK != null && antiAFK.isSpinning()) {
            hackware$originalYRot = mc.player.getYRot();
            hackware$originalXRot = mc.player.getXRot();
            mc.player.setYRot(antiAFK.getSpinYaw());
        }
    }

    @Inject(method = "sendPosition", at = @At("TAIL"))
    private void hackware$postSendPosition(CallbackInfo ci) {
        RotationManager rm = RotationManager.get();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        if (rm.isMotionActive()) {
            mc.player.setYRot(hackware$originalYRot);
            mc.player.setXRot(hackware$originalXRot);
            return;
        }

        AntiAFK antiAFK = AntiAFK.get();
        if (antiAFK != null && antiAFK.isSpinning()) {
            mc.player.setYRot(hackware$originalYRot);
            mc.player.setXRot(hackware$originalXRot);
        }
    }

    // ─── Velocity: cancel block push ─────────────────────────────
    // LocalPlayer has a private moveTowardsClosestSpace(double, double) called
    // from aiStep() — this is the one that actually pushes the player out of
    // blocks on the client.  Entity's 3-arg protected version is never called.

    @Inject(method = "moveTowardsClosestSpace", at = @At("HEAD"), cancellable = true)
    private void hackware$cancelBlockPush(double x, double z, CallbackInfo ci) {
        Velocity v = Velocity.get();
        if (v != null && v.isEnabled() && v.shouldCancelBlockPush()) {
            ci.cancel();
        }
    }

    // ─── NoSlow: crawl movement-speed bypass ─────────────────────

    @Inject(method = "isMovingSlowly", at = @At("HEAD"), cancellable = true)
    private void hackware$noCrawlSlow(CallbackInfoReturnable<Boolean> cir) {
        LocalPlayer self = (LocalPlayer) (Object) this;
        me.hackware.client.systems.modules.categories.movement.NoSlow noSlow =
            (me.hackware.client.systems.modules.categories.movement.NoSlow)
                ModuleManager.get().getModule("NoSlow").orElse(null);
        if (noSlow == null) return;

        // Crawling bypass — but if shift is held while crawling, allow normal
        // slowdown so the server and client stay in sync (prevents rubberband).
        if (self.isVisuallyCrawling() && noSlow.crawling() && !self.isShiftKeyDown()) {
            cir.setReturnValue(false);
        }
    }

    // ─── NoSlow: item use slowdown bypass ────────────────────────

    @Inject(method = "isSlowDueToUsingItem", at = @At("HEAD"), cancellable = true)
    private void hackware$noItemUseSlow(CallbackInfoReturnable<Boolean> cir) {
        ItemUseSlowEvent event = EventBus.get().post(new ItemUseSlowEvent());
        if (event.isCancelled()) {
            cir.setReturnValue(false);
        }
    }

    // ─── NoSlow: item use speed multiplier bypass ────────────────
    // In 1.21.11, the actual movement slowdown is applied in modifyInput()
    // via itemUseSpeedMultiplier(). Returning 1.0f removes the slowdown.

    @Inject(method = "itemUseSpeedMultiplier", at = @At("HEAD"), cancellable = true)
    private void hackware$noItemUseSpeedSlow(CallbackInfoReturnable<Float> cir) {
        ItemUseSlowEvent event = EventBus.get().post(new ItemUseSlowEvent());
        if (event.isCancelled()) {
            cir.setReturnValue(1.0f);
        }
    }

    // ─── ChestSwap: auto-swap elytra check ───────────────────────
    // In 1.21.11, LocalPlayer.aiStep() calls tryToStartFallFlying().
    // The bytecode references the method as LocalPlayer.tryToStartFallFlying()
    // (not Player), so the INVOKE target owner must be LocalPlayer.
    // Hook right before tryToStartFallFlying() to swap gear in time.

    @Inject(method = "aiStep",
            at = @At(value = "INVOKE", shift = At.Shift.BEFORE,
                     target = "Lnet/minecraft/client/player/LocalPlayer;tryToStartFallFlying()Z"))
    private void hackware$onFallFlyingCheckChestSlot(CallbackInfo ci) {
        ChestSwap chestSwap = (ChestSwap) ModuleManager.get()
                .getModule("ChestSwap").orElse(null);
        if (chestSwap != null) chestSwap.onFallFlyingCheckChestSlot();
    }

    // ─── ChestSwap: stop flying detection ────────────────────────

    @Inject(method = "onSyncedDataUpdated", at = @At("RETURN"))
    private void hackware$onStopFlying(EntityDataAccessor<?> data, CallbackInfo ci) {
        if (!Entity.DATA_SHARED_FLAGS_ID.equals(data)) return;
        if (!this.wasFallFlying) return;
        ChestSwap chestSwap = (ChestSwap) ModuleManager.get()
                .getModule("ChestSwap").orElse(null);
        if (chestSwap != null) chestSwap.onStopFlying();
    }

    // ─── Portals: allow GUIs while in Nether Portal ──────────────

    @Redirect(method = "handlePortalTransitionEffect",
              at = @At(value = "FIELD",
                       target = "Lnet/minecraft/client/Minecraft;screen:Lnet/minecraft/client/gui/screens/Screen;",
                       ordinal = 0))
    private Screen hackware$portalsRedirectScreen(Minecraft mc) {
        Portals portals = (Portals) ModuleManager.get()
                .getModule("Portals").orElse(null);
        if (portals != null && portals.isEnabled()) return null;
        return mc.screen;
    }
}
