package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.client.Rotations;
import me.hackware.client.systems.modules.categories.movement.ElytraBounce;
import me.hackware.client.systems.modules.categories.movement.ElytraControl;
import me.hackware.client.systems.modules.categories.movement.Velocity;
import me.hackware.api.util.ILivingEntity;
import me.hackware.client.systems.modules.categories.render.NoRender;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.movement.Sprint;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Move-fix mixin: when the Rotations module has "Move Fix" enabled and a
 * rotation is active, the player's {@code travel()} method uses the spoofed
 * yaw/pitch so that WASD movement follows the server-side rotation.
 * Also redirects {@code getYRot()} inside {@code jumpFromGround()} so that
 * sprint-jump boost goes in the spoofed direction.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin extends Entity implements ILivingEntity {

    @Unique private float hackware$originalYRot;
    @Unique private float hackware$originalXRot;
    /** Tracks whether travelPre actually swapped rotations, so travelPost knows to restore. */
    @Unique private boolean hackware$travelRotSwapped = false;
    /** Saved player velocity before melee knockback, for Velocity Grim mode. */
    @Unique private Vec3 hackware$preMeleeKBVel = null;

    // ─── Server-side dead tracking ───────────────────────────────

    @Unique private boolean hackware$serverSideDead = false;

    @Override
    public void hackware$setServerSideDead(boolean value) {
        this.hackware$serverSideDead = value;
    }

    @Override
    public boolean hackware$isServerSideDead() {
        return hackware$serverSideDead;
    }

    // Required by "extends Entity"
    public LivingEntityMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    // ─── Sprint state lock ──────────────────────────────────────
    //
    // When Sprint Rotate is active, vanilla LocalPlayer.aiStep() can
    // momentarily call setSprinting(false) on minor edge cases (brief
    // collision while backing into terrain, transient input mismatch,
    // food-edge tick).  travel() then runs at WALK speed for that one
    // tick.  Grim v3 had already simulated this tick at sprint speed
    // (sprint state derived from the cached input packet's sprint() field).
    // Result: ~0.04 block per-tick mismatch that accumulates into Grim
    // violations and eventually a setback.
    //
    // Fix: prevent setSprinting(false) at its source whenever Sprint wants
    // to be sprinting.  Client physics then uses sprint speed too, matching
    // the server's prediction exactly.  Player must be the local client
    // player; never affect remote players or other living entities.
    @Inject(method = "setSprinting", at = @At("HEAD"), cancellable = true)
    private void hackware$lockSprintState(boolean sprinting, CallbackInfo ci) {
        if (sprinting) return; // only block setSprinting(false)
        if ((Object) this != Minecraft.getInstance().player) return;
        Sprint sprint = Sprint.get();
        if (sprint != null && sprint.shouldForceSprint()) {
            ci.cancel();
        }
    }

    // ─── travel() move fix ───────────────────────────────────────

    @Inject(method = "travel", at = @At("HEAD"))
    private void hackware$travelPre(Vec3 movementInput, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != (Object) this) return;

        hackware$travelRotSwapped = false;

        // ── ElytraControl direct override (bypasses moveFix + rotation manager) ──
        // Reads desired rotation straight from ElytraControl so elytra flight
        // physics always match what's sent to the server, regardless of moveFix
        // setting or rotation system tick ordering.
        ElytraControl ec = ElytraControl.get();
        if (ec != null && ec.isEnabled() && ec.isFlightControlActive() && mc.player.isFallFlying()) {
            hackware$originalYRot = super.getYRot();
            hackware$originalXRot = super.getXRot();
            this.setYRot(ec.getDesiredYaw());
            this.setXRot(ec.getDesiredPitch());
            hackware$travelRotSwapped = true;
            return;
        }

        // ── ElytraBounce direct override (same pattern as ElytraControl) ──
        ElytraBounce eb = ElytraBounce.get();
        if (eb != null && eb.isEnabled() && eb.isFlightControlActive() && mc.player.isFallFlying()) {
            hackware$originalYRot = super.getYRot();
            hackware$originalXRot = super.getXRot();
            this.setYRot(eb.getDesiredYaw());
            this.setXRot(eb.getDesiredPitch());
            hackware$travelRotSwapped = true;
            return;
        }

        // ── Generic move-fix path (for non-elytra rotation spoofing) ──
        Rotations cfg = hackware$getRotationsConfig();
        RotationManager rm = RotationManager.get();
        // SILENT rotations must never reach travel() — by definition they are
        // invisible to movement physics. Only MOTION rotations may swap the
        // travel-frame yaw. Without this gate, a silent QuickPearl/PearlPhase/
        // SwordAura request while the player is e.g. ElytraControlling would
        // re-project WASD onto the silent target and shove the player in that
        // direction.
        if (rm == null || !rm.isMotionActive()) return;

        // Force yaw swap when Move Fix is enabled globally, or when Sprint
        // Rotate is the active rotation — its forward-only key rewrite
        // requires travel() to use the spoofed yaw for correct movement.
        boolean moveFixEnabled = cfg != null && cfg.isMoveFixEnabled();
        if (!moveFixEnabled) {
            String activeId = rm.getActiveId();
            if (!Sprint.REQUEST_ID.equals(activeId)) return;
        }

        hackware$originalYRot = super.getYRot();
        hackware$originalXRot = super.getXRot();

        this.setYRot(rm.getYaw());
        this.setXRot(rm.getPitch());
        hackware$travelRotSwapped = true;
    }

    @Inject(method = "travel", at = @At("TAIL"))
    private void hackware$travelPost(Vec3 movementInput, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != (Object) this) return;

        if (!hackware$travelRotSwapped) return;
        hackware$travelRotSwapped = false;

        this.setYRot(hackware$originalYRot);
        this.setXRot(hackware$originalXRot);
    }

    // ─── jumpFromGround yaw fix ──────────────────────────────────

    @WrapOperation(method = "jumpFromGround",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/world/entity/LivingEntity;getYRot()F"))
    private float hackware$jumpFixYRot(LivingEntity self, Operation<Float> original) {
        Minecraft mc = Minecraft.getInstance();
        if ((Object) self != mc.player) return original.call(self);

        RotationManager rm = RotationManager.get();
        // SILENT rotations must not influence sprint-jump boost direction —
        // same reasoning as the travel() gate above.
        if (rm == null || !rm.isMotionActive()) return original.call(self);

        // Use the CURRENT tick's rotation target — the same yaw that travel()
        // and sendPosition() will use.  Grim v3 sets the simulated player's
        // yRot to the packet yaw BEFORE running aiStep, so jumpFromGround in
        // its prediction uses the current packet yaw.  Using rotationYRot here
        // ensures the client's sprint-jump boost direction matches Grim's
        // prediction exactly, preventing deltaMovement divergence.
        //
        // Note: the vanilla server never re-simulates jumpFromGround for
        // players (xxa/zza are always ~0 server-side), so this value choice
        // has no vanilla-server implications — only anti-cheat.
        Rotations cfg = hackware$getRotationsConfig();
        boolean moveFixEnabled = cfg != null && cfg.isMoveFixEnabled();
        if (!moveFixEnabled) {
            String activeId = rm.getActiveId();
            if (!Sprint.REQUEST_ID.equals(activeId)) return original.call(self);
        }

        return rm.getYaw();
    }

    // ─── Velocity: cancel melee knockback ────────────────────

    @Inject(method = "knockback", at = @At("HEAD"), cancellable = true)
    private void hackware$cancelKnockback(double strength, double x, double z, CallbackInfo ci) {
        if ((Object) this != Minecraft.getInstance().player) return;

        Velocity v = Velocity.get();
        if (v == null || !v.isEnabled() || !v.shouldCancelLivingEntityKnockback()) {
            hackware$preMeleeKBVel = null;
            return;
        }

        if (v.mode.get() == Velocity.VelocityMode.Grim) {
            // Grim: let the method run, fix velocity in TAIL
            hackware$preMeleeKBVel = Minecraft.getInstance().player.getDeltaMovement();
        } else if (v.mode.get() == Velocity.VelocityMode.GrimV3) {
            // GrimV3: cancel if phased or colliding with entities
            if (v.isPlayerPhased() || v.isCollidingWithEntities()) {
                ci.cancel();
            }
            hackware$preMeleeKBVel = null;
        } else if (v.isFullCancel()) {
            ci.cancel();
        } else {
            // Cancel/NCP with partial percentages — save and modify in TAIL
            hackware$preMeleeKBVel = Minecraft.getInstance().player.getDeltaMovement();
        }
    }

    @Inject(method = "knockback", at = @At("TAIL"))
    private void hackware$afterKnockback(double strength, double x, double z, CallbackInfo ci) {
        if (hackware$preMeleeKBVel == null) return;
        if ((Object) this != Minecraft.getInstance().player) { hackware$preMeleeKBVel = null; return; }

        Velocity v = Velocity.get();
        if (v == null) { hackware$preMeleeKBVel = null; return; }

        Vec3 pre = hackware$preMeleeKBVel;
        Vec3 post = ((Entity) (Object) this).getDeltaMovement();
        double hMul = v.getHorizontalMultiplier();
        double vMul = v.getVerticalMultiplier();

        double dx = (post.x() - pre.x()) * hMul;
        double dy = (post.y() - pre.y()) * vMul;
        double dz = (post.z() - pre.z()) * hMul;
        ((Entity) (Object) this).setDeltaMovement(pre.x() + dx, pre.y() + dy, pre.z() + dz);

        hackware$preMeleeKBVel = null;
    }

    // ─── NoRender: eat particles ──────────────────────────────

    @Inject(method = "spawnItemParticles", at = @At("HEAD"), cancellable = true)
    private void hackware$noEatParticles(ItemStack stack, int count, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noEatParticles()) ci.cancel();
    }

    // ─── ViewModel: Swing speed ───────────────────────────────

    @ModifyReturnValue(method = "getCurrentSwingDuration", at = @At("RETURN"))
    private int hackware$swingSpeed(int original) {
        if ((Object) this != Minecraft.getInstance().player) return original;
        me.hackware.client.systems.modules.categories.render.ViewModel vm =
                me.hackware.client.systems.modules.categories.render.ViewModel.get();
        if (vm == null || !vm.swingEnabled()) return original;
        float speed = vm.swingSpeed();
        if (speed <= 0f || speed == 1f) return original;
        return Math.max(1, Math.round(original / speed));
    }

    // ─── Helpers ─────────────────────────────────────────────────

    @Unique
    private Rotations hackware$getRotationsConfig() {
        return ModuleManager.get().getModule("Rotations")
                .map(m -> (Rotations) m)
                .orElse(null);
    }
}
