package me.hackware.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import me.hackware.api.manager.RotationManager;
import me.hackware.client.systems.modules.categories.movement.ElytraBounce;
import me.hackware.client.systems.modules.categories.movement.Freecam;
import me.hackware.client.systems.modules.categories.movement.Sprint;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

/**
 * Drives Sprint's rotation state, move-fix input compensation,
 * and sprint key fixup — all from {@code KeyboardInput.tick()} so
 * they take effect <b>before</b> vanilla's sprint logic,
 * {@code travel()}, and {@code sendPosition()} within the same tick.
 *
 * <p><b>Must target {@link KeyboardInput}</b>, not {@link ClientInput},
 * because {@code KeyboardInput} overrides {@code tick()} without
 * calling {@code super.tick()}.  An inject on the parent's empty
 * {@code tick()} would never fire.
 *
 * <p>Fields {@code keyPresses} and {@code moveVector} live on the
 * parent {@link ClientInput}, so we access them via a cast instead of
 * {@code @Shadow} (Mixin only resolves shadows declared in the target).
 */
@Mixin(KeyboardInput.class)
public class ClientInputMixin {

    /** Convenience cast to access inherited {@link ClientInput} fields. */
    @Unique
    private ClientInput hackware$self() {
        return (ClientInput) (Object) this;
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void hackware$postTick(CallbackInfo ci) {
        ClientInput self = hackware$self();

        Freecam freecam = Freecam.get();
        if (freecam != null && freecam.isActive()) {
            // Don't zero input if ElytraBounce is running — it needs
            // sprint/jump keys and its rotation state to keep working.
            ElytraBounce eb = ElytraBounce.get();
            if (eb == null || !eb.isEnabled()) {
                self.keyPresses = Input.EMPTY;
                self.moveVector = Vec2.ZERO;
                return;
            }
        }

        // 1) Sprint rotation — compute yaw and write rotation state instantly.
        Sprint sprint = Sprint.get();
        if (sprint != null) {
            sprint.updateRotationState();
        }

        // 2) Move-fix input compensation is now handled by RotationTickHandler
        //    using Nami's sector-based approach (runs at PreTickEvent LOWEST).

        // 3) Sprint key + forward fixup — tell vanilla the forward and sprint
        //    keys are "held" so aiStep()'s sprint logic doesn't cancel sprint.
        //    hasForwardImpulse() checks moveVector.y > 1e-5 (satisfied by
        //    the compensated moveVector above).  keyPresses.sprint() triggers
        //    the sprint start path in vanilla's aiStep.
        //
        //    Skip during elytra flight — ElytraControl handles its own rotation
        //    and the move-fix input compensation can cause hasForwardImpulse()
        //    to differ between client and server.  Injecting sprint=true would
        //    cause a sprint-state mismatch → position divergence → rubberband.
        LocalPlayer hackware$player = Minecraft.getInstance().player;
        boolean fallFlying = hackware$player != null && hackware$player.isFallFlying();
        if (sprint != null && sprint.isEnabled() && sprint.rotate.get() && !fallFlying) {
            Input kp = self.keyPresses;

            if (sprint.hasDesiredRotation()) {
                // Sprint is rotating the yaw (backward / pure-strafe movement).
                // Rewrite directional keys to forward-only because the yaw
                // already encodes the full movement direction.
                boolean sprintOwnsRotation = Sprint.REQUEST_ID.equals(RotationManager.get().getActiveId());

                if (sprintOwnsRotation) {
                    // Forward-only: the yaw IS the movement direction.
                    //
                    // Settling: when the yaw has just changed significantly
                    // (e.g. starting backward sprint), use a tiny forward
                    // value so the tick sends the new yaw with ~zero position
                    // change.  This lets Grim register the yaw change before
                    // seeing movement in that direction, preventing desync.
                    //
                    // Vertical swim exception: suppress forward to avoid
                    // horizontal drift (see below).
                    boolean swimVert = sprint.isSwimmingVertical();
                    boolean settle = sprint.isSettling();
                    self.keyPresses = new Input(
                            !swimVert && !settle, // forward: false during settle/swim
                            false,            // backward
                            false,            // left
                            false,            // right
                            kp.jump(),
                            kp.shift(),
                            true              // sprint
                    );
                    // During settling, use minimal forward so hasForwardImpulse()
                    // keeps sprint alive but travel() produces negligible movement.
                    float fwd = settle ? 0.001f : (swimVert ? 0.001f : 1f);
                    self.moveVector = new Vec2(0, fwd);
                } else {
                    // Another module owns rotation — keep original directional
                    // keys, just ensure sprint is set.
                    self.keyPresses = new Input(
                            kp.forward(),
                            kp.backward(),
                            kp.left(),
                            kp.right(),
                            kp.jump(),
                            kp.shift(),
                            true    // sprint
                    );
                }
            } else {
                // No rotation needed (forward+strafe) — vanilla sprint works
                // with diagonal input at the camera yaw.  Just inject sprint key.
                self.keyPresses = new Input(
                        kp.forward(),
                        kp.backward(),
                        kp.left(),
                        kp.right(),
                        kp.jump(),
                        kp.shift(),
                        true    // sprint
                );
            }

            // Ensure moveVector has forward component to maintain sprint.
            // Use a tiny value (just above hasForwardImpulse threshold of 1e-5)
            // so moveRelative() produces negligible horizontal drift (~0.00002 blocks/tick)
            // instead of the full 0.02 from moveVector.y=1.0.
            if (sprint.isSwimmingVertical() && self.moveVector.y < 1e-5f) {
                self.moveVector = new Vec2(self.moveVector.x, 0.001f);
            }
        }

        // ElytraBounce: inject forward + sprint so the autorun persists
        // through travel() and sendPosition().  Must happen HERE (after
        // vanilla's keyboard read) rather than in PreTickEvent which fires
        // before KeyboardInput.tick() and gets overwritten.
        //
        // Skip while eating — the server won't start sprint during
        // isUsingItem(), so injecting sprint=true here causes a
        // sprint-state mismatch → position desync → rubberband.
        ElytraBounce elytraBounce = ElytraBounce.get();
        boolean usingItem = hackware$player != null && hackware$player.isUsingItem();
        if (elytraBounce != null && elytraBounce.isEnabled() && !usingItem) {
            Input kp = self.keyPresses;
            self.keyPresses = new Input(
                    true,           // forward
                    kp.backward(),
                    kp.left(),
                    kp.right(),
                    kp.jump(),
                    kp.shift(),
                    true            // sprint
            );
            if (self.moveVector.y < 1f) {
                self.moveVector = new Vec2(self.moveVector.x, 1f);
            }
        }
    }

}
