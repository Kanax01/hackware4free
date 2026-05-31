package me.hackware.client.mixin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.network.ChatSendEvent;
import me.hackware.api.util.command.CommandHandler;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.utility.Chat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.StringUtil;
import net.minecraft.world.entity.player.PlayerSkin;

/**
 * Intercepts chat input to fire {@link ChatSendEvent} and dispatch
 * hackware commands before messages reach the server.
 * Also renders inline player heads in the text input.
 */
@Mixin(ChatScreen.class)
public class ChatScreenMixin {

    @Shadow protected EditBox input;

    /**
     * Fires the event and handles commands. When the event is cancelled, a
     * command is dispatched, or decorators modify the message, we cancel the
     * vanilla call entirely and handle it ourselves. For modified messages the
     * original (clean) text is saved to recent chat history while the decorated
     * version is sent to the server.
     */
    @Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
    private void hackware$interceptCommand(String message, boolean addToHistory, CallbackInfo ci) {
        ChatSendEvent event = EventBus.get().post(new ChatSendEvent(message));

        if (event.isCancelled()) {
            if (addToHistory) {
                Minecraft.getInstance().gui.getChat().addRecentChat(message);
            }
            ci.cancel();
            return;
        }

        // Dispatch hackware commands (prefix-based)
        if (CommandHandler.get().dispatch(event.getMessage())) {
            if (addToHistory) {
                Minecraft.getInstance().gui.getChat().addRecentChat(message);
            }
            ci.cancel();
            return;
        }

        String modified = event.getMessage();

        // If decorators modified the message, save the ORIGINAL to recent chat
        // and send the modified version to the server ourselves.
        if (!modified.equals(message)) {
            if (addToHistory) {
                Minecraft.getInstance().gui.getChat().addRecentChat(message);
            }
            String normalized = StringUtil.filterText(modified);
            if (!normalized.isEmpty()) {
                if (normalized.startsWith("/")) {
                    Minecraft.getInstance().player.connection.sendCommand(normalized.substring(1));
                } else {
                    Minecraft.getInstance().player.connection.sendChat(normalized);
                }
            }
            ci.cancel();
            return;
        }

        // Message unchanged — let vanilla handle it normally
    }

    // ─── Inline player heads in the chat text input ───

    @Unique private static final int HACKWARE$HEAD_SIZE = 8;

    /**
     * After the ChatScreen's EditBox is created, wrap its existing formatters
     * so that 3 space characters (12 px) are visually inserted before each
     * recognised player name — making room for the 8 px head icon drawn later
     * in the render TAIL.
     */
    @Inject(method = "init", at = @At("TAIL"))
    private void hackware$wrapFormatterForHeads(CallbackInfo ci) {
        List<EditBox.TextFormatter> formatters =
                ((EditBoxAccessor) input).hackware$getFormatters();

        // Capture the vanilla formatters (e.g. command-syntax highlighting)
        List<EditBox.TextFormatter> originals = new ArrayList<>(formatters);
        formatters.clear();

        // Add a single combined formatter that applies the originals first,
        // then inserts spaces before player names when heads are enabled.
        input.addFormatter((substring, firstCharIndex) -> {
            // Run original formatters to get the base styled sequence
            FormattedCharSequence base = null;
            for (EditBox.TextFormatter orig : originals) {
                base = orig.format(substring, firstCharIndex);
                if (base != null) break;
            }
            if (base == null) base = FormattedCharSequence.forward(substring, Style.EMPTY);

            Chat chat = ModuleManager.get().getModule(Chat.class);
            if (chat == null || !chat.isEnabled() || !chat.shouldShowPlayerHeads()) return base;

            // Find player names in the FULL input value, then keep only those
            // whose start falls inside this substring's range.
            List<int[]> relevant = hackware$findRelevantHeads(
                    input.getValue(), firstCharIndex, substring.length());
            if (relevant.isEmpty()) return base;

            // Build a new sequence that inserts 3 spaces before each matched name
            final FormattedCharSequence styled = base;
            return (sink) -> {
                int[] charPos = {0};
                int[] outIdx  = {0};
                boolean[] ok  = {true};
                int[] nameIdx = {0};

                styled.accept((index, style, codePoint) -> {
                    if (!ok[0]) return false;
                    int pos = charPos[0]++;

                    if (nameIdx[0] < relevant.size() && pos == relevant.get(nameIdx[0])[0]) {
                        for (int s = 0; s < 3; s++) {
                            if (!sink.accept(outIdx[0]++, Style.EMPTY, ' ')) {
                                ok[0] = false; return false;
                            }
                        }
                        nameIdx[0]++;
                    }

                    ok[0] = sink.accept(outIdx[0]++, style, codePoint);
                    return ok[0];
                });
                return ok[0];
            };
        });
    }

    /**
     * After the EditBox and suggestions overlay are drawn, render player-head
     * icons at each recognised player name in the visible input text.
     */
    @Inject(method = "render", at = @At("TAIL"))
    private void hackware$renderInputHeads(GuiGraphics graphics, int mouseX, int mouseY,
                                            float partialTick, CallbackInfo ci) {
        Chat bc = ModuleManager.get().getModule(Chat.class);
        if (bc == null || !bc.isEnabled() || !bc.shouldShowPlayerHeads()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return;

        String value = input.getValue();
        if (value.isEmpty()) return;

        int displayPos = ((EditBoxAccessor) input).hackware$getDisplayPos();
        String visible = mc.font.plainSubstrByWidth(
                value.substring(displayPos), input.getInnerWidth());
        if (visible.isEmpty()) return;

        // Find names in the visible substring
        List<int[]> heads = hackware$findRelevantHeads(value, displayPos, visible.length());
        if (heads.isEmpty()) return;

        // Non-bordered EditBox: textX = getX(), textY = getY()
        int textX = input.getX();
        int textY = input.getY();
        int spaceWidth = mc.font.width("   "); // width of the 3 inserted spaces

        int headsSoFar = 0;
        for (int[] head : heads) {
            int localIdx = head[0]; // position relative to visible substring
            String nameText = value.substring(displayPos + localIdx,
                    displayPos + localIdx + head[1]);

            PlayerSkin skin = hackware$findPlayerSkin(mc, nameText);
            if (skin == null) { headsSoFar++; continue; }

            int pixelX = textX
                    + mc.font.width(visible.substring(0, localIdx))
                    + headsSoFar * spaceWidth
                    + 1; // 1 px left padding
            PlayerFaceRenderer.draw(graphics, skin, pixelX, textY,
                    HACKWARE$HEAD_SIZE, 0xFFFFFFFF);
            headsSoFar++;
        }
    }

    // ─── Head helpers ───

    /**
     * Finds non-overlapping online-player-name occurrences in {@code fullText}
     * whose start index falls within [{@code rangeStart}, {@code rangeStart + rangeLen}).
     * Returns a list of {@code int[]{localIndex, nameLength}} sorted by localIndex,
     * where localIndex is relative to rangeStart.
     */
    @Unique
    private List<int[]> hackware$findRelevantHeads(String fullText, int rangeStart, int rangeLen) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return Collections.emptyList();

        String fullLower = fullText.toLowerCase(Locale.ROOT);
        List<int[]> all = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
            String name = info.getProfile().name();
            if (name == null || name.length() < 2) continue;
            if (!seen.add(name.toLowerCase(Locale.ROOT))) continue;

            String nameLower = name.toLowerCase(Locale.ROOT);
            int from = 0;
            while (true) {
                int idx = fullLower.indexOf(nameLower, from);
                if (idx < 0) break;
                int end = idx + name.length();
                // Only match at word boundaries (non-alphanumeric or string edges)
                boolean leftOk  = idx == 0 || !hackware$isWordChar(fullText.charAt(idx - 1));
                boolean rightOk = end >= fullText.length() || !hackware$isWordChar(fullText.charAt(end));
                if (leftOk && rightOk) {
                    all.add(new int[]{idx, name.length()});
                }
                from = idx + 1;
            }
        }
        if (all.isEmpty()) return Collections.emptyList();

        // Sort by position, longest first for overlaps
        all.sort(Comparator.comparingInt((int[] a) -> a[0])
                .thenComparing(Comparator.comparingInt((int[] a) -> a[1]).reversed()));

        // Remove overlaps and filter to the requested range
        List<int[]> result = new ArrayList<>();
        int lastEnd = -1;
        int rangeEnd = rangeStart + rangeLen;
        for (int[] m : all) {
            if (m[0] < lastEnd) continue; // overlapping
            lastEnd = m[0] + m[1];
            if (m[0] >= rangeStart && m[0] < rangeEnd) {
                result.add(new int[]{m[0] - rangeStart, m[1]}); // local index
            }
        }
        return result;
    }

    /** Returns true if the character is alphanumeric or underscore (i.e. part of a player name). */
    @Unique
    private static boolean hackware$isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || c == '_';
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
