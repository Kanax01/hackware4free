package me.hackware.client.mixin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.config.RelationsConfig.RelationEntry;
import me.hackware.client.systems.config.RelationsConfig.RelationType;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.categories.client.IRC;
import me.hackware.client.systems.modules.categories.utility.Tablist;
import me.hackware.client.systems.modules.categories.utility.Tablist.PingMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/**
 * Hooks into the tab-list overlay to apply Tablist module filtering and coloring.
 */
@Mixin(PlayerTabOverlay.class)
public class PlayerTabOverlayMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private static Comparator<PlayerInfo> PLAYER_COMPARATOR;

    /**
     * Replaces the vanilla getPlayerInfos() to:
     * 1. Retrieve ALL online players (no vanilla 80-cap)
     * 2. Apply whitelist filtering on the full list
     * 3. Apply the custom size limit
     * 4. Update IRC extra width for tab overlay rendering
     *
     * @author Hackware
     * @reason Custom tab list filtering and size
     */
    @Overwrite
    private List<PlayerInfo> getPlayerInfos() {
        Tablist tablist = Tablist.get();
        boolean active = tablist != null && tablist.isEnabled();
        int limit = active ? tablist.size.get() : 80;

        Stream<PlayerInfo> stream = minecraft.player.connection
                .getListedOnlinePlayers().stream()
                .sorted(PLAYER_COMPARATOR);

        List<PlayerInfo> sorted = stream.toList();

        // Always ensure self is in the list (handles server unlisting or removing self)
        UUID selfUuid = minecraft.player.getUUID();
        PlayerInfo selfInfo = minecraft.player.connection.getPlayerInfo(selfUuid);
        if (selfInfo != null) {
            boolean selfFound = false;
            for (PlayerInfo info : sorted) {
                if (info.getProfile().id().equals(selfUuid)) {
                    selfFound = true;
                    break;
                }
            }
            if (!selfFound) {
                List<PlayerInfo> withSelf = new ArrayList<>(sorted.size() + 1);
                withSelf.add(selfInfo);
                withSelf.addAll(sorted);
                sorted = withSelf;
            }
        }

        // Apply filtering if enabled
        if (active && tablist.filtering.get() && minecraft.level != null) {
            List<PlayerInfo> filtered = new ArrayList<>(sorted.size());

            for (PlayerInfo info : sorted) {
                UUID uuid = info.getProfile().id();

                // Always keep self
                if (uuid.equals(selfUuid)) {
                    filtered.add(info);
                    continue;
                }

                // Whitelist OR logic: include if ANY checked category matches
                RelationEntry entry = RelationsConfig.get().get(info);
                boolean isFriend = entry != null && entry.getType() == RelationType.FRIEND;
                boolean isEnemy  = entry != null && entry.getType() == RelationType.ENEMY;
                boolean inVisualRange = minecraft.level.getPlayerByUUID(uuid) != null;

                boolean keep = false;
                if (tablist.filterFriends.get() && isFriend) keep = true;
                if (tablist.filterEnemies.get() && isEnemy)  keep = true;
                if (tablist.filterIrc.get() && IRC.hasPresence(info.getProfile().name())) keep = true;
                if (tablist.visualRange.get() && inVisualRange) keep = true;

                if (keep) filtered.add(info);
            }

            sorted = filtered;
        }

        // Apply size limit
        if (sorted.size() > limit) {
            sorted = sorted.subList(0, limit);
        }

        // Update IRC extra width cache for this frame's player list
        if (active) {
            tablist.updateIrcExtraWidth(sorted);
        }

        return sorted;
    }

    /**
     * Widen column width to accommodate IRC presence info (icon + health + totems).
     * Redirects the first Font.width(FormattedText) call in render(), which is the
     * per-entry name width used for maxNameWidth in the column width formula.
     */
    @Redirect(method = "render",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/client/gui/Font;width(Lnet/minecraft/network/chat/FormattedText;)I",
                       ordinal = 0))
    private int hackware$widenForIrc(Font font, FormattedText text) {
        int nameWidth = font.width(text);
        Tablist tablist = Tablist.get();
        if (tablist != null && tablist.isEnabled()) {
            nameWidth += tablist.getIrcExtraWidth();
        }
        return nameWidth;
    }

    /**
     * Hooks into renderPingIcon to:
     * 1. Render IRC presence info (logo, health, totems) next to connected players.
     * 2. Replace the vanilla ping bars with numeric text or hide them entirely.
     *
     * Vanilla params: renderPingIcon(GuiGraphics, int columnWidth, int entryX, int entryY, PlayerInfo)
     */
    @Inject(method = "renderPingIcon", at = @At("HEAD"), cancellable = true)
    private void hackware$renderPingAndIrc(GuiGraphics graphics, int columnWidth,
                                           int entryX, int entryY,
                                           PlayerInfo playerInfo,
                                           CallbackInfo ci) {
        Tablist tablist = Tablist.get();
        if (tablist == null || !tablist.isEnabled()) return;

        PingMode mode = tablist.pingMode.get();

        // Determine how much space ping occupies at the right edge
        int pingWidth = 0;
        if (mode == PingMode.BARS) {
            pingWidth = 11; // vanilla ping bars are 11px wide
        } else if (mode == PingMode.NUMERIC) {
            Font font = minecraft.font;
            pingWidth = font.width(playerInfo.getLatency() + "ms");
        }
        // NONE = 0 width

        // Render IRC info to the left of the ping area
        tablist.renderIrcInfo(graphics, playerInfo, columnWidth, entryX, entryY, pingWidth);

        // Render totem pops for non-IRC players
        tablist.renderPopInfo(graphics, playerInfo, columnWidth, entryX, entryY, pingWidth);

        if (mode == PingMode.BARS) return; // let vanilla draw the default ping bars

        if (mode == PingMode.NONE) {
            ci.cancel();
            return;
        }

        // NUMERIC mode — draw "Xms" text right-aligned in the column
        int latency = playerInfo.getLatency();
        String text = latency + "ms";
        Font font = minecraft.font;
        int textWidth = font.width(text);

        int color;
        if (latency < 0)        color = 0xFFAAAAAA;
        else if (latency < 150) color = 0xFF00FF00;
        else if (latency < 300) color = 0xFFFFFF00;
        else if (latency < 600) color = 0xFFFF8800;
        else                    color = 0xFFFF0000;

        int drawX = entryX + columnWidth - textWidth;
        graphics.drawString(font, text, drawX, entryY, color);

        ci.cancel();
    }

    /**
     * Forces the hat layer on all player heads when Show Layers is enabled.
     */
    @Redirect(method = "render",
             at = @At(value = "INVOKE",
                      target = "Lnet/minecraft/client/multiplayer/PlayerInfo;showHat()Z"))
    private boolean hackware$forceShowHat(PlayerInfo info) {
        Tablist tablist = Tablist.get();
        if (tablist != null && tablist.isEnabled() && tablist.showLayers.get()) {
            return true;
        }
        return info.showHat();
    }

    /**
     * Applies friend / enemy / self coloring to the display name returned by
     * {@code getNameForDisplay(PlayerInfo)}.
     */
    @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true)
    private void hackware$colorPlayerName(PlayerInfo playerInfo,
                                          CallbackInfoReturnable<Component> cir) {
        Tablist tablist = Tablist.get();
        if (tablist == null || !tablist.isEnabled()) return;
        Colors colors = Colors.get();
        if (colors == null) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        UUID uuid = playerInfo.getProfile().id();
        Integer color = null;

        if (uuid.equals(mc.player.getUUID())) {
            color = colors.selfColor.get();
        } else {
            RelationEntry entry = RelationsConfig.get().get(playerInfo);
            if (entry != null) {
                if (entry.getType() == RelationType.FRIEND) {
                    color = colors.friendColor.get();
                } else if (entry.getType() == RelationType.ENEMY) {
                    color = colors.enemyColor.get();
                }
            }
        }

        if (color != null) {
            MutableComponent colored = cir.getReturnValue().copy()
                    .withStyle(Style.EMPTY.withColor(TextColor.fromRgb(color)));
            cir.setReturnValue(colored);
        }
    }
}
