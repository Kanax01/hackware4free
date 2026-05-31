package me.hackware.client.systems.auth;

import com.mojang.authlib.minecraft.UserApiService;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import me.hackware.client.HackwareClient;
import me.hackware.client.systems.cache.SkinCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.screens.social.PlayerSocialManager;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import net.minecraft.client.multiplayer.chat.report.ReportEnvironment;
import net.minecraft.client.multiplayer.chat.report.ReportingContext;
import net.minecraft.client.renderer.texture.SkinTextureDownloader;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.server.Services;
import net.minecraft.util.Util;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * Handles full session switching, replicating Meteor Client's approach.
 * <p>
 * Simply setting {@code mc.user} is not enough — the game caches profile keys,
 * API services, skin provider, etc. from the old session. Without resetting those,
 * servers reject the connection with an "invalid signature" error.
 * <p>
 * This class resets all session-dependent subsystems so the new account works
 * immediately without restarting.
 */
public final class SessionSwitcher {

    private SessionSwitcher() {}

    /**
     * Switches the active Minecraft session to a new user.
     * <p>
     * <b>Must be called on the main render thread</b> (e.g. via {@code mc.execute(...)}).
     *
     * @param user the new User to switch to
     */
    public static void switchSession(User user) {
        Minecraft mc = Minecraft.getInstance();

        // 1. Set the new user (session)
        mc.user = user;

        // 2. Rebuild authentication service for the new account
        YggdrasilAuthenticationService authService =
            new YggdrasilAuthenticationService(mc.getProxy());

        // 3. Rebuild API services (session service, profile repository, etc.)
        mc.services = Services.create(authService, mc.gameDirectory);

        // 4. Create new UserApiService for this session's access token
        UserApiService apiService =
            authService.createUserApiService(user.getAccessToken());
        mc.userApiService = apiService;

        // 5. Reset social interactions manager
        mc.playerSocialManager = new PlayerSocialManager(mc, apiService);

        // 6. Reset profile key pair manager (critical for server signature validation)
        mc.profileKeyPairManager = ProfileKeyPairManager.create(
            apiService, user, mc.gameDirectory.toPath()
        );

        // 7. Reset chat reporting context
        mc.reportingContext = ReportingContext.create(
            ReportEnvironment.local(), apiService
        );

        // 8. Rebuild skin manager so skins resolve through the new services
        Path skinCachePath = mc.getSkinManager().skinTextures.root;
        SkinTextureDownloader skinDownloader = new SkinTextureDownloader(
            mc.getProxy(), mc.getTextureManager(), mc
        );
        mc.skinManager = new SkinManager(skinCachePath, mc.services(), skinDownloader, mc);

        // 9. Re-fetch game profile for the new user (includes skin textures)
        mc.profileFuture = CompletableFuture.supplyAsync(
            () -> mc.services().sessionService().fetchProfile(
                mc.getUser().getProfileId(), true
            ),
            Util.ioPool()
        );

        // Invalidate skin cache for the new account so it re-fetches
        SkinCache.get().invalidate(user.getProfileId());

        HackwareClient.LOGGER.info("Session switched to {}", user.getName());
    }
}
