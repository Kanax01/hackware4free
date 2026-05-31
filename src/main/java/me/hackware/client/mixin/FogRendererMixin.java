package me.hackware.client.mixin;

import me.hackware.client.HackwareClient;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import me.hackware.client.systems.modules.categories.render.Ambience;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/**
 * Hooks for {@link NoRender}: suppress all fog (environmental, render-distance,
 * sky, cloud) by intercepting {@code getBuffer} to return the empty buffer
 * (vanilla path) and overriding Sodium's stored {@code FogParameters} with a
 * "no fog" instance so Sodium's chunk-shader fog pipeline also sees no fog.
 * <p>
 * Priority 1100 ensures our {@code setupFog} TAIL runs <b>after</b> Sodium's
 * own TAIL inject (which stores fog parameters at default priority 1000).
 * <p>
 * <b>Note:</b> We cannot use {@code FogParameters.NONE} because its start/end
 * values are inverted (MAX_VALUE, -MAX_VALUE) which causes undefined
 * {@code smoothstep} behavior in the GLSL shader, producing garbled terrain.
 * Instead, we construct a proper instance with the real fog color but with
 * unreachable (far-away) start/end distances.
 */
@Mixin(value = FogRenderer.class, priority = 1100)
public abstract class FogRendererMixin {

    @Shadow @Final
    private GpuBuffer emptyBuffer;

    @Shadow @Final
    private static int FOG_UBO_SIZE;

    @Shadow
    private static boolean fogEnabled;

    // ─── Sodium fog-parameter reflection (lazy-init) ─────────────

    /** Distance far beyond any render distance — keeps smoothstep well-defined. */
    @Unique private static final float FAR = 1e30f;

    @Unique private static boolean            hackware$sodiumChecked;
    @Unique private static Field              hackware$sodiumParamsField;
    @Unique private static Constructor<?>     hackware$sodiumParamsCtor;

    @Unique
    private static void hackware$initSodiumCompat() {
        hackware$sodiumChecked = true;
        try {
            Class<?> fpClass = Class.forName(
                    "net.caffeinemc.mods.sodium.client.util.FogParameters");
            hackware$sodiumParamsCtor = fpClass.getDeclaredConstructor(
                    float.class, float.class, float.class, float.class,
                    float.class, float.class, float.class, float.class);
            hackware$sodiumParamsField = FogRenderer.class
                    .getDeclaredField("parameters");
            hackware$sodiumParamsField.setAccessible(true);
        } catch (ClassNotFoundException | NoSuchFieldException
                 | NoSuchMethodException ignored) {
            // Sodium not present — ignore
            hackware$sodiumParamsField = null;
        }
    }

    // ─── Vanilla fog suppression ─────────────────────────────────

    /**
     * Intercept getBuffer to always return the empty (Float.MAX_VALUE) buffer.
     * This is the vanilla-path kill-switch for all fog types.
     */
    @Inject(method = "getBuffer", at = @At("HEAD"), cancellable = true)
    private void hackware$noFog(FogRenderer.FogMode mode,
                                CallbackInfoReturnable<GpuBufferSlice> cir) {
        // Ambience fog overrides NoRender: let vanilla return the real buffer
        // (our WrapOperation on updateBuffer has filled it with custom values).
        Ambience amb = Ambience.get();
        if (amb != null && amb.fogEnabled()) return;

        NoRender nr = NoRender.get();
        if (nr != null && nr.noFog()) {
            cir.setReturnValue(emptyBuffer.slice(0L, (long) FOG_UBO_SIZE));
        }
    }

    // ─── Sodium fog suppression + fogEnabled restoration ─────────

    /**
     * After setupFog completes:
     * <ul>
     *   <li>When noFog is <b>active</b>: override the {@code parameters} field
     *       that Sodium's mixin just stored with a proper "no fog" instance
     *       that keeps the real fog color but moves start/end to unreachable
     *       distances.  This keeps Sodium's shader {@code smoothstep} well-
     *       defined while ensuring zero fog contribution.</li>
     *   <li>When noFog is <b>inactive</b>: restore {@code fogEnabled = true}
     *       in case a previous activation left it stuck {@code false}.</li>
     * </ul>
     */
    @Inject(method = "setupFog", at = @At("TAIL"))
    private void hackware$handleFogState(Camera camera, int viewDistance,
                                         DeltaTracker delta, float darken,
                                         ClientLevel level,
                                         CallbackInfoReturnable<Vector4f> cir) {
        Ambience amb = Ambience.get();
        boolean ambFog = amb != null && amb.fogEnabled();

        NoRender nr = NoRender.get();
        // Ambience fog takes priority over NoRender's no-fog handling.
        if (!ambFog && nr != null && nr.noFog()) {
            // — Sodium compat: replace stored FogParameters with "no fog" ——
            if (!hackware$sodiumChecked) hackware$initSodiumCompat();
            if (hackware$sodiumParamsField != null && hackware$sodiumParamsCtor != null) {
                try {
                    Vector4f fogColor = cir.getReturnValue();
                    Object noFogParams = hackware$sodiumParamsCtor.newInstance(
                            fogColor.x, fogColor.y, fogColor.z, fogColor.w,
                            FAR, FAR,   // environmental start/end — unreachable
                            FAR, FAR    // render start/end — unreachable
                    );
                    hackware$sodiumParamsField.set(this, noFogParams);
                } catch (Exception e) { HackwareClient.LOGGER.debug("Sodium fog compat reflection failed", e); }
            }
        } else {
            // — Restoration: ensure fogEnabled is true when we're not active ——
            fogEnabled = true;
        }

        // — Ambience fog color override: tint the returned fog color ——
        if (ambFog) {
            int rgb = amb.getFogColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >>  8) & 0xFF) / 255.0f;
            float b = ( rgb        & 0xFF) / 255.0f;
            Vector4f current = cir.getReturnValue();
            current.x = r;
            current.y = g;
            current.z = b;

            // Sodium compat: write our custom fog params so Sodium's chunk
            // shader uses ambience color + start/end too.
            if (!hackware$sodiumChecked) hackware$initSodiumCompat();
            if (hackware$sodiumParamsField != null && hackware$sodiumParamsCtor != null) {
                try {
                    float fStart = amb.getFogStart();
                    float fEnd   = Math.max(amb.getFogEnd(), fStart + 0.1f);
                    Object ambParams = hackware$sodiumParamsCtor.newInstance(
                            r, g, b, current.w,
                            fStart, fEnd,
                            fStart, fEnd
                    );
                    hackware$sodiumParamsField.set(this, ambParams);
                } catch (Exception e) { HackwareClient.LOGGER.debug("Sodium fog compat (ambience) reflection failed", e); }
            }
        } else if (amb != null && amb.skyEnabled()) {
            // — Ambience sky-only override: tint the returned fog color to
            //   the sky color. This propagates through GameRenderer to
            //   LevelRenderer.renderLevel where it's used for the
            //   framebuffer clear and the loading-chunk fog rendering,
            //   so unloaded chunk regions also match the chosen sky color.
            int rgb = amb.getSkyColor();
            Vector4f current = cir.getReturnValue();
            current.x = ((rgb >> 16) & 0xFF) / 255.0f;
            current.y = ((rgb >>  8) & 0xFF) / 255.0f;
            current.z = ( rgb        & 0xFF) / 255.0f;
        }
    }

    /**
     * Intercept the private {@code updateBuffer} call inside {@code setupFog}
     * to substitute custom fog start/end distances and color when the
     * Ambience module's fog group is active.
     * <p>
     * Signature: {@code updateBuffer(ByteBuffer buf, int offset, Vector4f color,
     *                                float start, float end,
     *                                float skyStart, float skyEnd,
     *                                float cloudStart, float cloudEnd)}
     */
    @WrapOperation(
            method = "setupFog",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/client/renderer/fog/FogRenderer;updateBuffer(Ljava/nio/ByteBuffer;ILorg/joml/Vector4f;FFFFFF)V")
    )
    private void hackware$ambienceUpdateBuffer(FogRenderer self,
                                                java.nio.ByteBuffer buf, int offset, Vector4f color,
                                                float start, float end,
                                                float skyStart, float skyEnd,
                                                float cloudStart, float cloudEnd,
                                                Operation<Void> original) {
        Ambience amb = Ambience.get();
        if (amb != null && amb.fogEnabled()) {
            int rgb = amb.getFogColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >>  8) & 0xFF) / 255.0f;
            float b = ( rgb        & 0xFF) / 255.0f;
            color = new Vector4f(r, g, b, color.w);
            float fStart = amb.getFogStart();
            float fEnd   = Math.max(amb.getFogEnd(), fStart + 0.1f);
            start = fStart;
            end = fEnd;
            skyStart = fStart;
            skyEnd = fEnd;
            cloudStart = fStart;
            cloudEnd = fEnd;
        } else if (amb != null && amb.skyEnabled()) {
            // Sky-only override: replace the fog color so the framebuffer
            // clear (visible in the horizon gap between the top sky disc
            // and the bottom dark disc) matches the user's sky color.
            // Leave fog distances untouched.
            int rgb = amb.getSkyColor();
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >>  8) & 0xFF) / 255.0f;
            float b = ( rgb        & 0xFF) / 255.0f;
            color = new Vector4f(r, g, b, color.w);
        }
        original.call(self, buf, offset, color, start, end, skyStart, skyEnd, cloudStart, cloudEnd);
    }
}
