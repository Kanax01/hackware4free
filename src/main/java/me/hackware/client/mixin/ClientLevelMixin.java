package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.local.PlaySoundEvent;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CancellationException;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/**
 * Hooks {@link ClientLevel} for NoRender features:
 * <ul>
 *   <li>Block break particles — cancel destroy/breaking particle effects</li>
 *   <li>End crystal fire — prevent fire blocks placed by server under end crystals</li>
 *   <li>Firework explosions — cancel firework particle/sound creation</li>
 *   <li>Skylight updates — suppress skylight update processing</li>
 *   <li>Weather suppression — zero out rain/thunder levels each tick</li>
 * </ul>
 */
@Mixin(ClientLevel.class)
public class ClientLevelMixin {

    // ─── Block break particles ───────────────────────────────────

    @Inject(method = "addDestroyBlockEffect", at = @At("HEAD"), cancellable = true)
    private void hackware$noDestroyParticles(BlockPos pos, BlockState state, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noBlockBreakParticles()) {
            ci.cancel();
        }
    }

    @Inject(method = "addBreakingBlockEffect", at = @At("HEAD"), cancellable = true)
    private void hackware$noBreakingParticles(BlockPos pos, Direction direction, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noBlockBreakParticles()) {
            ci.cancel();
        }
    }

    // ─── End crystal fire block suppression ──────────────────────

    /**
     * Intercepts server-authoritative block updates. When a fire block is
     * being placed and an end crystal entity exists at the same block
     * position, replace the fire with air to hide the fire under crystals.
     */
    @Inject(method = "setServerVerifiedBlockState", at = @At("HEAD"), cancellable = true)
    private void hackware$noEndCrystalFire(BlockPos pos, BlockState state, int flags, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr == null || !nr.noEndCrystalFire()) return;
        if (!(state.getBlock() instanceof BaseFireBlock)) return;

        try (ClientLevel self = (ClientLevel) (Object) this) {
            AABB box = new AABB(pos).inflate(0.0, 1.0, 0.0);
            if (!self.getEntitiesOfClass(EndCrystal.class, box).isEmpty()) {
                // Close prediction handler before setBlock to prevent storing
                // predictions that trigger absSnapTo when mining ACKs flush.
                self.getBlockStatePredictionHandler().close();
                // Replace the fire block with air instead
                self.setBlock(pos, Blocks.AIR.defaultBlockState(), flags | 512);
                ci.cancel();
            }
        } catch (CancellationException | IOException e) {
            e.printStackTrace();
        }
    }

    // ─── Weather state suppression ───────────────────────────────

    /**
     * Tracks whether we were suppressing weather last tick so we can
     * snap-restore the correct weather state when the user disables noWeather.
     */
    @Unique private static boolean hackware$wasSuppressing;

    /**
     * After the world ticks (which updates weather state), zero out
     * rain/thunder levels when NoRender weather suppression is active.
     * This prevents sky darkening, rain sounds, and rain particles.
     * <p>
     * When suppression is turned <b>off</b>, the weather levels are snapped
     * to their correct target (1 or 0) based on the current server weather
     * flags, so the player doesn't need to relog.
     */
    @Inject(method = "tick", at = @At("TAIL"))
    private void hackware$zeroWeatherState(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        try (Level level = (Level) (Object) this) {
            boolean suppress = nr != null && nr.noWeather();

            if (suppress) {
                hackware$wasSuppressing = true;
                level.rainLevel   = 0;
                level.oRainLevel  = 0;
                level.thunderLevel  = 0;
                level.oThunderLevel = 0;
            } else if (hackware$wasSuppressing) {
                // Transition from suppressed → normal: snap to the correct state
                // so there's no 5-second interpolation from zero.
                hackware$wasSuppressing = false;
                boolean raining    = level.getLevelData().isRaining();
                boolean thundering = level.getLevelData().isThundering();
                level.rainLevel     = raining ? 1.0f : 0.0f;
                level.oRainLevel    = raining ? 1.0f : 0.0f;
                level.thunderLevel  = thundering ? 1.0f : 0.0f;
                level.oThunderLevel = thundering ? 1.0f : 0.0f;
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    // ─── Firework explosion suppression ──────────────────────────

    @Inject(method = "createFireworks", at = @At("HEAD"), cancellable = true)
    private void hackware$noFireworkExplosions(double x, double y, double z,
                                               double xSpeed, double ySpeed, double zSpeed,
                                               java.util.List<?> explosions, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noFireworkExplosions()) {
            ci.cancel();
        }
    }

    // ─── Skylight update suppression ─────────────────────────────

    /**
     * Suppresses skylight updates when NoRender's noSkylightUpdates is active.
     * Prevents the light engine from processing queued skylight changes.
     */
    @Inject(method = "queueLightUpdate", at = @At("HEAD"), cancellable = true)
    private void hackware$noSkylightUpdates(Runnable task, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr != null && nr.noSkylightUpdates()) {
            ci.cancel();
        }
    }

    // ─── Sound blocking ──────────────────────────────────────────

    @Inject(method = "playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V",
            at = @At("HEAD"), cancellable = true)
    private void hackware$onPlayLocalSound(double x, double y, double z, SoundEvent sound, SoundSource source,
                                           float volume, float pitch, boolean distanceDelay, CallbackInfo ci) {
        PlaySoundEvent event = new PlaySoundEvent(sound, source, x, y, z, volume, pitch);
        EventBus.get().post(event);
        if (event.isCancelled()) ci.cancel();
    }

    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
            at = @At("HEAD"), cancellable = true)
    private void hackware$onPlaySeededSound(@Nullable Entity entity, double x, double y, double z,
                                            Holder<SoundEvent> sound, SoundSource source,
                                            float volume, float pitch, long seed, CallbackInfo ci) {
        PlaySoundEvent event = new PlaySoundEvent(sound.value(), source, x, y, z, volume, pitch);
        EventBus.get().post(event);
        if (event.isCancelled()) ci.cancel();
    }

    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
            at = @At("HEAD"), cancellable = true)
    private void hackware$onPlaySeededSoundEntity(@Nullable Entity sourceEntity, Entity entity,
                                                  Holder<SoundEvent> sound, SoundSource source,
                                                  float volume, float pitch, long seed, CallbackInfo ci) {
        PlaySoundEvent event = new PlaySoundEvent(sound.value(), source, entity.getX(), entity.getY(), entity.getZ(), volume, pitch);
        EventBus.get().post(event);
        if (event.isCancelled()) ci.cancel();
    }
}
