package me.hackware.client.mixin;

import com.mojang.authlib.GameProfile;

import me.hackware.client.systems.cache.SkinCache;
import net.minecraft.core.ClientAsset;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Wraps ALL {@link SkinManager#createLookup} calls to use our disk-backed
 * {@link SkinCache}. This gives universal coverage — tab list, in-game
 * rendering, our custom menus, and any other code path that resolves skins.
 * <p>
 * While vanilla's async skin fetch is in progress (returning the default
 * Steve/Alex skin), this mixin substitutes our last-known cached skin instead.
 * Once vanilla resolves the real skin, we save it to the cache for next launch.
 */
@Mixin(SkinManager.class)
public class SkinManagerMixin {

    @Inject(method = "createLookup", at = @At("RETURN"), cancellable = true)
    private void hackware$wrapWithCache(GameProfile profile, boolean param,
                                        CallbackInfoReturnable<Supplier<PlayerSkin>> cir) {
        SkinCache cache = SkinCache.get();
        if (!cache.isInitialized()) return;

        UUID uuid = profile.id();
        if (uuid == null) return;

        Supplier<PlayerSkin> vanillaSupplier = cir.getReturnValue();

        cir.setReturnValue(new Supplier<>() {
            private volatile boolean vanillaResolved = false;

            @Override
            public PlayerSkin get() {
                PlayerSkin vanilla = vanillaSupplier.get();

                // Detect when vanilla resolves to a real downloaded skin
                // (default skins use ResourceTexture, resolved skins use DownloadedTexture)
                if (!vanillaResolved
                        && vanilla != null
                        && vanilla.body() instanceof ClientAsset.DownloadedTexture) {
                    vanillaResolved = true;
                    // Save the resolved skin to disk for future launches
                    cache.cacheResolved(uuid, vanilla);
                }

                // Once vanilla has the real skin, always use it
                if (vanillaResolved) return vanilla;

                // While vanilla is still loading, show our disk-cached version
                PlayerSkin cached = cache.getCached(uuid);
                if (cached != null) return cached;

                // No cache available — fall back to vanilla's current (default) skin
                return vanilla;
            }
        });
    }
}
