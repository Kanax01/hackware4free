package me.hackware.client.mixin;

import com.mojang.brigadier.suggestion.Suggestion;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.utility.Chat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.ClientAsset;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.*;

/**
 * Renders player heads next to player-name suggestions in the autocomplete popup.
 */
@Mixin(targets = "net.minecraft.client.gui.components.CommandSuggestions$SuggestionsList")
public class SuggestionsListMixin {

    @Shadow private Rect2i rect;                          // mutable via access widener
    @Shadow @Final private List<Suggestion> suggestionList;
    @Shadow private int offset;

    @Unique private static final int HACKWARE$HEAD_SIZE = 8;
    @Unique private static final int HACKWARE$HEAD_PAD  = 2;
    @Unique private static final int HACKWARE$HEAD_OFFSET = HACKWARE$HEAD_SIZE + HACKWARE$HEAD_PAD;

    @Unique private boolean hackware$hasPlayerNames;

    /** After the suggestion list is constructed, check if any entries are player names and widen the popup. */
    @Inject(
        method = "<init>(Lnet/minecraft/client/gui/components/CommandSuggestions;IIILjava/util/List;Z)V",
        at = @At("TAIL")
    )
    private void hackware$widenForHeads(CallbackInfo ci) {
        Chat bc = ModuleManager.get().getModule(Chat.class);
        if (bc == null || !bc.isEnabled() || !bc.shouldShowPlayerHeads()) return;

        hackware$hasPlayerNames = hackware$anyPlayerNameSuggestion();
        if (hackware$hasPlayerNames) {
            rect = new Rect2i(rect.getX(), rect.getY(),
                    rect.getWidth() + HACKWARE$HEAD_OFFSET, rect.getHeight());
        }
    }

    /** Shift suggestion text right to make room for head icons. */
    @ModifyArg(
        method = "render",
        at = @At(value = "INVOKE",
                 target = "Lnet/minecraft/client/gui/GuiGraphics;drawString(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)V"),
        index = 2
    )
    private int hackware$shiftTextX(int x) {
        if (hackware$hasPlayerNames) return x + HACKWARE$HEAD_OFFSET;
        return x;
    }

    /** Draw player head icons next to recognized player names. */
    @Inject(method = "render", at = @At("TAIL"))
    private void hackware$drawHeads(GuiGraphics graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (!hackware$hasPlayerNames) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return;

        int visibleCount = rect.getHeight() / 12;
        for (int n = 0; n < visibleCount && n + offset < suggestionList.size(); n++) {
            Suggestion suggestion = suggestionList.get(n + offset);
            PlayerSkin skin = hackware$findPlayerSkin(mc, suggestion.getText());
            if (skin == null) continue;

            int headX = rect.getX() + 1;
            int headY = rect.getY() + 2 + 12 * n;
            PlayerFaceRenderer.draw(graphics, skin, headX, headY, HACKWARE$HEAD_SIZE, 0xFFFFFFFF);
        }
    }

    /** Returns true if any suggestion text matches an online player name. */
    @Unique
    private boolean hackware$anyPlayerNameSuggestion() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return false;

        Set<String> onlineNames = new HashSet<>();
        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
            String name = info.getProfile().name();
            if (name != null) onlineNames.add(name.toLowerCase(Locale.ROOT));
        }
        for (Suggestion s : suggestionList) {
            if (onlineNames.contains(s.getText().toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    /** Looks up a player's skin by name from the online player list. */
    @Unique
    private static PlayerSkin hackware$findPlayerSkin(Minecraft mc, String name) {
        if (mc.getConnection() == null) return null;
        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
            if (name.equalsIgnoreCase(info.getProfile().name())) {
                PlayerSkin skin = info.getSkin();
                if (skin != null && info.getProfile().id() != null) {
                    if (!(skin.body() instanceof ClientAsset.DownloadedTexture)) {
                        PlayerSkin cached = SkinCache.get().getCached(info.getProfile().id());
                        if (cached != null) return cached;
                    }
                }
                return skin;
            }
        }
        return null;
    }
}
