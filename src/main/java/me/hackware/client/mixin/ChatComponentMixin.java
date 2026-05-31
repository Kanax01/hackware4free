package me.hackware.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.hackware.api.util.IChatComponent;
import me.hackware.api.util.IGuiMessage;
import me.hackware.api.util.IGuiMessageLine;
import me.hackware.api.util.NameMatch;
import me.hackware.api.util.NotificationSound;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.utility.Chat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.GuiMessageTag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ComponentRenderUtils;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.PlayerSkin;
import org.joml.Matrix3x2fStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.ref.WeakReference;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Mixin(net.minecraft.client.gui.components.ChatComponent.class)
public abstract class ChatComponentMixin implements IChatComponent {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private List<GuiMessage> allMessages;
    @Shadow @Final private List<GuiMessage.Line> trimmedMessages;

    @Shadow public abstract void addMessage(Component message);
    @Shadow public abstract void addMessage(Component message, @Nullable MessageSignature signature, @Nullable GuiMessageTag tag);
    @Shadow private void refreshTrimmedMessages() { throw new AssertionError(); }
    @Shadow public abstract double getScale();
    @Shadow public abstract int getWidth();
    @Shadow public abstract int getLinesPerPage();
    @Shadow private int chatScrollbarPos;

    @Unique private Chat betterChat;
    @Unique private int nextId;
    @Unique private boolean skipOnAddMessage;
    @Unique private long currentTimestamp;
    @Unique private int hackware$headSpacePixels;

    // ── Combine duplicates: O(1) index keyed by normalized base text ──
    // WeakReference values auto-clear once vanilla trims allMessages, so the map
    // self-evicts without needing to hook every mutation point. We periodically
    // sweep cleared entries to keep the map's key set bounded.
    @Unique private LinkedHashMap<String, WeakReference<GuiMessage>> hackware$dupeIndex;
    @Unique private int hackware$dupeIndexAddsSinceSweep;
    @Unique private String hackware$pendingDupeBase;
    @Unique private GuiMessage hackware$pendingDupePrev;

    @Unique
    private LinkedHashMap<String, WeakReference<GuiMessage>> hackware$getDupeIndex() {
        if (hackware$dupeIndex == null) hackware$dupeIndex = new LinkedHashMap<>(256, 0.75f, true);
        return hackware$dupeIndex;
    }

    @Unique private static final DateTimeFormatter TIMESTAMP_FMT =
            DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US);
    @Unique private static final ZoneId ZONE = ZoneId.systemDefault();

    // ── Player head render cache ──
    @Unique private int hackware$chatVersion;
    @Unique private int hackware$headCacheVer = -1;
    @Unique private int hackware$headCacheScroll = -1;
    @Unique private int hackware$headCacheLines = -1;
    @Unique private int hackware$headCacheSettings = -1;
    @Unique private int hackware$cachedHeadCount;
    @Unique private int[] hackware$cachedHeadX;
    @Unique private int[] hackware$cachedHeadK;
    @Unique private PlayerSkin[] hackware$cachedHeadSkins;
    @Unique private ConcurrentHashMap<String, PlayerSkin> hackware$skinCache;

    @Unique
    private ConcurrentHashMap<String, PlayerSkin> hackware$getSkinCache() {
        if (hackware$skinCache == null) hackware$skinCache = new ConcurrentHashMap<>();
        return hackware$skinCache;
    }

    // ── Cached online player names (avoids iterating PlayerInfo on hot paths) ──
    @Unique private volatile List<String> hackware$cachedOnlineNames;
    @Unique private volatile long hackware$lastNameRefreshTime = 0;
    @Unique private long hackware$lastSkinPopulationTime = 0;
    @Unique private int hackware$skinPopulationVersion = 0;

    // ── forEachLine snapshot to prevent IndexOutOfBoundsException from concurrent modification ──
    @Unique private List<GuiMessage.Line> hackware$trimmedSnapshot = Collections.emptyList();

    // ── IChatComponent ──

    @Override
    public void hackware$addMessage(Component message, int id) {
        nextId = id;
        currentTimestamp = System.currentTimeMillis();
        // Remove any existing message with this ID so the new one replaces it
        // (used by debug-info overlays like autocrystal that update in-place).
        if (id != 0) removeById(id);
        addMessage(message);
        nextId = 0;
    }

    // ── Combine duplicates ──

    @ModifyVariable(
        method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/GuiMessageTag;)V",
        at = @At("HEAD"),
        argsOnly = true
    )
    private Component hackware$combineDuplicates(Component message) {
        if (message == null || skipOnAddMessage) return message;
        // ID'd messages replace in-place (removeById already ran); don't combine them.
        if (nextId != 0) return message;
        Chat bc = getBetterChat();
        if (bc == null || !bc.isEnabled() || !bc.combineDuplicates()) return message;

        String raw = message.getString();
        if (raw == null || raw.isBlank()) return message;

        String base = bc.combineOthers()
            ? bc.normalizeCrossAuthorBase(raw)
            : bc.normalizeDuplicateBase(raw);
        if (base == null || base.isBlank()) return message;

        // O(1) lookup of the previous entry sharing this base text.
        // Stale weak refs are skipped (and removed) here.
        GuiMessage prev = null;
        WeakReference<GuiMessage> ref = hackware$getDupeIndex().get(base);
        if (ref != null) {
            prev = ref.get();
            if (prev == null) hackware$getDupeIndex().remove(base);
        }

        hackware$pendingDupeBase = base;
        hackware$pendingDupePrev = prev;
        return message;
    }

    // ── Deferred duplicate combine (runs after message is added) ──

    @Inject(
        method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/GuiMessageTag;)V",
        at = @At("TAIL")
    )
    private void hackware$afterAddMessage(Component message, @Nullable MessageSignature sig, @Nullable GuiMessageTag tag, CallbackInfo ci) {
        String base = hackware$pendingDupeBase;
        GuiMessage prev = hackware$pendingDupePrev;
        hackware$pendingDupeBase = null;
        hackware$pendingDupePrev = null;
        if (base == null) return;

        // The just-added message is at allMessages[0] (vanilla inserts newest at front).
        GuiMessage newest = allMessages.isEmpty() ? null : allMessages.get(0);
        if (newest == null) return;

        // Always (re)point the index to the newest entry so subsequent dups find it in O(1).
        hackware$getDupeIndex().put(base, new WeakReference<>(newest));

        // Periodic sweep of cleared weak refs to keep the key set bounded under churn.
        if (++hackware$dupeIndexAddsSinceSweep >= 256) {
            hackware$dupeIndexAddsSinceSweep = 0;
            hackware$getDupeIndex().values().removeIf(r -> r.get() == null);
        }

        // Hard size cap: evict oldest (insertion-order head) entries when the index exceeds the limit.
        Chat bc0 = getBetterChat();
        if (bc0 != null) {
            int maxSize = bc0.getCombineDuplicatesMaxSize();
            LinkedHashMap<String, WeakReference<GuiMessage>> idx = hackware$getDupeIndex();
            while (idx.size() > maxSize) {
                Iterator<String> it = idx.keySet().iterator();
                if (it.hasNext()) { it.next(); it.remove(); } else break;
            }
        }

        if (prev == null || prev == newest) return;

        // Merge: increment the previous count by 1 (the just-added message), drop the
        // old entry, and stamp the combined counter onto the newest entry.
        Chat bc = getBetterChat();
        if (bc == null) return;
        int prevCount = bc.extractDuplicateCount(prev.content().getString());
        int totalCount = prevCount + 1;

        int savedScroll = chatScrollbarPos;
        allMessages.remove(prev);

        if (bc.combineOthers()) {
            String newestRaw = newest.content().getString();
            String prevRaw = prev.content().getString();
            String newAuthor = bc.extractChatAuthor(newestRaw);
            String prevAuthor = bc.extractChatAuthor(prevRaw);
            int prevOtherCount = bc.extractOtherAuthorCount(prevRaw);

            int otherCount = prevOtherCount;
            if (newAuthor != null && prevAuthor != null && !newAuthor.equals(prevAuthor)) {
                otherCount++;
            }

            if (otherCount > 0 && newAuthor != null) {
                // Cross-author combine: rebuild as <Author +N> body (xM)
                // xM only counts same-message duplicates, not the +N other authors
                int messageCount = totalCount - otherCount;
                String body = bc.extractMessageBody(newestRaw);
                MutableComponent combined = Component.empty();
                combined.append(Component.literal("<" + newAuthor + " "));
                combined.append(Component.literal("+" + otherCount).withStyle(ChatFormatting.GRAY));
                combined.append(Component.literal("> "));
                combined.append(Component.literal(body));
                if (messageCount > 1) {
                    combined.append(Component.literal(" "));
                    combined.append(Component.literal("(x" + messageCount + ")").withStyle(ChatFormatting.GRAY));
                }
                ((IGuiMessage) (Object) newest).hackware$setContent(combined);
            } else {
                // Same author or no <Author> prefix — standard (xN)
                MutableComponent combined = newest.content().copy();
                combined.append(Component.literal(" "));
                combined.append(Component.literal("(x" + totalCount + ")").withStyle(ChatFormatting.GRAY));
                ((IGuiMessage) (Object) newest).hackware$setContent(combined);
            }
        } else {
            MutableComponent combined = newest.content().copy();
            combined.append(Component.literal(" "));
            combined.append(Component.literal("(x" + totalCount + ")").withStyle(ChatFormatting.GRAY));
            ((IGuiMessage) (Object) newest).hackware$setContent(combined);
        }

        refreshTrimmedMessages();
        int maxScroll = Math.max(0, trimmedMessages.size() - getLinesPerPage());
        chatScrollbarPos = Math.min(savedScroll, maxScroll);
    }

    // ── Message modifications (antispam strip, green text fix) ──
    //    Timestamps are NOT baked here — they are rendered dynamically.

    @Inject(
        method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/GuiMessageTag;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void hackware$modifyMessage(Component message, @Nullable MessageSignature sig, @Nullable GuiMessageTag tag, CallbackInfo ci) {
        if (skipOnAddMessage) return;
        if (currentTimestamp == 0L) currentTimestamp = System.currentTimeMillis();

        Chat bc = getBetterChat();
        if (bc == null || !bc.isEnabled()) {
            currentTimestamp = 0L;
            return;
        }

        Component result = message;
        boolean modified = false;

        // Hide antispam suffix
        if (bc.shouldHideAntispam()) {
            Component cleaned = bc.stripAntispamSuffix(result);
            if (cleaned != null) { result = cleaned; modified = true; }
        }

        // Green text fix
        if (bc.shouldFixGreenText()) {
            Component cleaned = bc.fixGreenText(result);
            if (cleaned != null) { result = cleaned; modified = true; }
        }

        if (modified) {
            ci.cancel();
            skipOnAddMessage = true;
            addMessage(result, sig, tag);
            skipOnAddMessage = false;
        }
        currentTimestamp = 0L;
    }

    // ── Attach metadata to new GuiMessage ──

    @Inject(method = "addMessageToQueue", at = @At("HEAD"))
    private void hackware$onAddToQueue(GuiMessage message, CallbackInfo ci) {
        IGuiMessage meta = (IGuiMessage) (Object) message;
        if (meta.hackware$getTimestamp() == 0L) {
            long ts = currentTimestamp != 0L ? currentTimestamp : System.currentTimeMillis();
            meta.hackware$setTimestamp(ts);
            meta.hackware$setId(nextId);
        }

        // Play mention sounds for player names found in this message
        Chat bc = getBetterChat();
        if (bc != null && bc.isEnabled() && bc.shouldHighlightMentions()) {
            String text = message.content().getString();
            if (text != null && !text.isEmpty()) {
                List<NameMatch> names = hackware$findAllPlayerNames(text);
                NotificationSound bestSound = null;
                for (NameMatch match : names) {
                    NotificationSound sound = bc.getMentionSound(match.name());
                    if (sound != null && sound != NotificationSound.NONE) {
                        bestSound = sound;
                        break; // first match wins (self > friend > enemy by getMentionSound priority)
                    }
                }
                if (bestSound != null) {
                    bestSound.play(minecraft.player);
                }
            }
        }
    }

    // ── Tag + wrap new GuiMessage.Line objects ──

    @Inject(method = "addMessageToQueue", at = @At("TAIL"))
    private void hackware$tagNewLines(GuiMessage message, CallbackInfo ci) {
        IGuiMessage msgMeta = (IGuiMessage) (Object) message;
        long ts = msgMeta.hackware$getTimestamp();
        if (ts == 0L) ts = System.currentTimeMillis();
        int id = msgMeta.hackware$getId();

        // Collect all new (untagged) lines — they're at the front of trimmedMessages
        List<Integer> newIndices = new ArrayList<>();
        for (int i = 0; i < trimmedMessages.size(); i++) {
            GuiMessage.Line line = trimmedMessages.get(i);
            IGuiMessageLine lineMeta = (IGuiMessageLine) (Object) line;
            if (lineMeta.hackware$getTimestamp() != 0L) break;
            lineMeta.hackware$setTimestamp(ts);
            lineMeta.hackware$setId(id);
            lineMeta.hackware$setOriginalContent(line.content());
            newIndices.add(i);
        }

        // Last index = top visual line (vanilla adds bottom-line first at index 0)
        for (int j = 0; j < newIndices.size(); j++) {
            int idx = newIndices.get(j);
            GuiMessage.Line line = trimmedMessages.get(idx);
            IGuiMessageLine lineMeta = (IGuiMessageLine) (Object) line;
            boolean isTopLine = (j == newIndices.size() - 1);
            lineMeta.hackware$setStartOfEntry(isTopLine);
            hackware$wrapLineContent(line, lineMeta, isTopLine);
        }
        hackware$chatVersion++;
    }

    // ── Also re-wrap after refreshTrimmedMessages rebuilds lines ──

    @Inject(method = "refreshTrimmedMessages", at = @At("TAIL"))
    private void hackware$rewrapAfterRefresh(CallbackInfo ci) {
        hackware$refreshOnlinePlayerNames();
        Font font = minecraft.font;
        int baseChatWidth = Mth.floor((double) getWidth() / getScale());

        // Reduce wrap width for timestamp prefix to match addMessageToDisplayQueue hook
        Chat bc = getBetterChat();
        if (bc != null && bc.isEnabled() && bc.shouldShowTimestamps()) {
            int tsPixelWidth = hackware$getTimestampPixelWidth(font, System.currentTimeMillis());
            baseChatWidth -= tsPixelWidth;
        }

        boolean showHeads = bc != null && bc.isEnabled() && bc.shouldShowPlayerHeads();

        int lineIdx = 0;
        for (int msgIdx = 0; msgIdx < allMessages.size() && lineIdx < trimmedMessages.size(); msgIdx++) {
            GuiMessage msg = allMessages.get(msgIdx);
            IGuiMessage msgMeta = (IGuiMessage) (Object) msg;
            long ts = msgMeta.hackware$getTimestamp();
            if (ts == 0L) ts = System.currentTimeMillis();
            int id = msgMeta.hackware$getId();

            // Per-message width reduction for player head spaces (cached per message)
            int msgChatWidth = baseChatWidth;
            if (showHeads) {
                IGuiMessage msgIface = (IGuiMessage) (Object) msg;
                int headSpace = msgIface.hackware$getCachedHeadSpace();
                if (headSpace < 0) {
                    headSpace = hackware$computeHeadSpaceForMessage(msg);
                    msgIface.hackware$setCachedHeadSpace(headSpace);
                }
                msgChatWidth -= headSpace;
                if (msgChatWidth < 40) msgChatWidth = 40; // safety floor
            }

            List<FormattedCharSequence> split = ComponentRenderUtils.wrapComponents(
                    msg.content(), msgChatWidth, font);
            int lineCount = Math.max(1, split.size());

            for (int j = 0; j < lineCount && lineIdx < trimmedMessages.size(); j++) {
                GuiMessage.Line line = trimmedMessages.get(lineIdx);
                IGuiMessageLine lineMeta = (IGuiMessageLine) (Object) line;
                boolean isTopLine = (j == lineCount - 1);
                lineMeta.hackware$setTimestamp(ts);
                lineMeta.hackware$setId(id);
                lineMeta.hackware$setStartOfEntry(isTopLine);
                if (lineMeta.hackware$getOriginalContent() == null) {
                    lineMeta.hackware$setOriginalContent(line.content());
                }
                hackware$wrapLineContent(line, lineMeta, isTopLine);
                lineIdx++;
            }
        }
        hackware$chatVersion++;
    }

    /**
     * Replaces a Line's {@code content} field with a dynamic FormattedCharSequence
     * that prepends timestamps, inserts inline player-head spaces before every
     * player name, and applies mention highlight styles — all evaluated at render
     * time so toggling settings instantly affects existing messages.
     */
    @Unique
    private void hackware$wrapLineContent(GuiMessage.Line line, IGuiMessageLine meta,
                                           boolean startOfEntry) {
        FormattedCharSequence original = meta.hackware$getOriginalContent();
        if (original == null) original = line.content();

        final FormattedCharSequence base = original;
        final long timestamp = meta.hackware$getTimestamp();

        // Pre-compute name matches once at wrap time (captured in closure)
        final List<NameMatch> precomputedNames = hackware$findAllPlayerNames(hackware$extractText(base));

        // Dynamic wrapper — checks settings at render time
        line.content = (sink) -> {
            Chat bc = getBetterChat();
            boolean tsEnabled = bc != null && bc.isEnabled() && bc.shouldShowTimestamps()
                    && timestamp > 0;
            boolean showTs = tsEnabled && startOfEntry;
            boolean indent = tsEnabled && !startOfEntry;
            boolean showHeads = bc != null && bc.isEnabled() && bc.shouldShowPlayerHeads();
            boolean showMentions = bc != null && bc.isEnabled() && bc.shouldHighlightMentions();

            int[] outIdx = {0};

            // 1. Prepend timestamp (first line) or indent (continuation lines)
            if (showTs) {
                int result = hackware$emitTimestamp(sink, outIdx[0], timestamp);
                if (result < 0) return false;
                outIdx[0] = result;
            } else if (indent) {
                Font font = Minecraft.getInstance().font;
                int numSpaces = hackware$getIndentCharCount(font, timestamp);
                for (int i = 0; i < numSpaces; i++) {
                    if (!sink.accept(outIdx[0]++, Style.EMPTY, ' ')) return false;
                }
            }

            // 2. If neither heads nor mentions, simple pass-through
            if ((!showHeads && !showMentions) || precomputedNames.isEmpty()) {
                return hackware$emitWithOffset(sink, base, outIdx);
            }

            // 3. Walk original content, inserting head-spaces and mention styles
            int[] charPos = {0};
            boolean[] ok = {true};

            base.accept((index, style, codePoint) -> {
                if (!ok[0]) return false;
                int pos = charPos[0]++;

                // Insert 3 space chars before each player name that has a cached skin
                // (8px head + 4px right padding = 12px = 3 spaces)
                if (showHeads) {
                    for (NameMatch match : precomputedNames) {
                        if (pos == match.start() && hackware$getSkinCache().containsKey(match.name().toLowerCase(Locale.ROOT))) {
                            if (!sink.accept(outIdx[0]++, Style.EMPTY, ' ')) { ok[0] = false; return false; }
                            if (!sink.accept(outIdx[0]++, Style.EMPTY, ' ')) { ok[0] = false; return false; }
                            if (!sink.accept(outIdx[0]++, Style.EMPTY, ' ')) { ok[0] = false; return false; }
                            break;
                        }
                    }
                }

                // Apply mention highlight style if char is part of a player name
                Style effectiveStyle = style;
                if (showMentions) {
                    for (NameMatch match : precomputedNames) {
                        if (pos >= match.start() && pos < match.end()) {
                            Style mentionStyle = bc.getMentionStyle(match.name());
                            if (mentionStyle != null) {
                                effectiveStyle = mentionStyle.applyTo(style);
                            }
                            break;
                        }
                    }
                }

                ok[0] = sink.accept(outIdx[0]++, effectiveStyle, codePoint);
                return ok[0];
            });
            return ok[0];
        };
    }

    /** Emits remaining base content with the current output index offset. */
    @Unique
    private static boolean hackware$emitWithOffset(FormattedCharSink sink, FormattedCharSequence base, int[] outIdx) {
        boolean[] ok = {true};
        base.accept((index, style, codePoint) -> {
            if (!ok[0]) return false;
            ok[0] = sink.accept(outIdx[0]++, style, codePoint);
            return ok[0];
        });
        return ok[0];
    }

    /** Emits timestamp characters "[HH:MM:SS AM] " into the sink, returning next index or -1 on abort. */
    @Unique
    private static int hackware$emitTimestamp(FormattedCharSink sink, int idx, long epochMillis) {
        LocalDateTime time = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZONE);
        String formatted = TIMESTAMP_FMT.format(time).toUpperCase(Locale.US);

        Style dark = Style.EMPTY.withColor(ChatFormatting.DARK_GRAY);
        Style gray = Style.EMPTY.withColor(ChatFormatting.GRAY);

        if (!sink.accept(idx++, dark, '[')) return -1;
        for (int i = 0; i < formatted.length(); i++) {
            if (!sink.accept(idx++, gray, formatted.charAt(i))) return -1;
        }
        if (!sink.accept(idx++, dark, ']')) return -1;
        if (!sink.accept(idx++, dark, ' ')) return -1;
        return idx;
    }

    /** Returns the number of characters a timestamp prefix would emit for the given epoch millis. */
    @Unique
    private static int hackware$getTimestampCharCount(long epochMillis) {
        LocalDateTime time = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZONE);
        String formatted = TIMESTAMP_FMT.format(time).toUpperCase(Locale.US);
        return 1 + formatted.length() + 1 + 1; // '[' + time + ']' + ' '
    }

    /** Measures the pixel width of a timestamp prefix for a given epoch millis. */
    @Unique
    private static int hackware$getTimestampPixelWidth(Font font, long epochMillis) {
        FormattedCharSequence tsSeq = (sink) -> hackware$emitTimestamp(sink, 0, epochMillis) >= 0;
        return font.width(tsSeq);
    }

    /** Returns the number of space characters needed to indent to the same width as a timestamp. */
    @Unique
    private static int hackware$getIndentCharCount(Font font, long epochMillis) {
        int tsPixelWidth = hackware$getTimestampPixelWidth(font, epochMillis);
        int spaceWidth = font.width(" ");
        if (spaceWidth <= 0) return 0;
        return (tsPixelWidth + spaceWidth / 2) / spaceWidth;
    }

    // ── Snapshot trimmedMessages inside forEachLine to prevent IndexOutOfBoundsException ──
    //    The list can be cleared by refreshTrimmedMessages() on another thread or via
    //    a reentrant call between the .size() and .get() reads in the vanilla loop.
    //    Redirecting both calls to a snapshot taken at .size() time guarantees a
    //    consistent view for the entire iteration.

    @Redirect(method = "forEachLine",
            at = @At(value = "INVOKE", target = "Ljava/util/List;size()I"))
    private int hackware$snapshotTrimmedSize(List<GuiMessage.Line> list) {
        hackware$trimmedSnapshot = new ArrayList<>(list);
        return hackware$trimmedSnapshot.size();
    }

    @Redirect(method = "forEachLine",
            at = @At(value = "INVOKE", target = "Ljava/util/List;get(I)Ljava/lang/Object;"))
    private Object hackware$snapshotTrimmedGet(List<GuiMessage.Line> list, int index) {
        List<GuiMessage.Line> snapshot = hackware$trimmedSnapshot;
        if (index >= 0 && index < snapshot.size()) {
            return snapshot.get(index);
        }
        // Should never happen, but fall back to real list with bounds check
        if (index >= 0 && index < list.size()) {
            return list.get(index);
        }
        return list.getFirst(); // last-resort: return any valid Line to avoid NPE
    }

    // ── Defensive scroll clamp before render ──

    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/gui/Font;IIIZZ)V",
            at = @At("HEAD"))
    private void hackware$clampScrollBeforeRender(GuiGraphics graphics, Font font, int tickCount,
                                                   int mouseX, int mouseY, boolean focused,
                                                   boolean changeCursorOnInsertions, CallbackInfo ci) {
        int size = trimmedMessages.size();
        if (chatScrollbarPos < 0) {
            chatScrollbarPos = 0;
        } else if (size > 0) {
            int maxScroll = Math.max(0, size - getLinesPerPage());
            if (chatScrollbarPos > maxScroll) {
                chatScrollbarPos = maxScroll;
            }
        } else if (chatScrollbarPos > 0) {
            chatScrollbarPos = 0;
        }
    }

    // ── Chat module: CustomFont + Animation wrappers around chat render ──

    @Unique private long hackware$lastMessageAddedMs;
    @Unique private boolean hackware$animMatrixPushed;
    @Unique private boolean hackware$customFontPushed;

    @Inject(method = "addMessageToQueue", at = @At("HEAD"))
    private void hackware$stampLastAddTime(GuiMessage message, CallbackInfo ci) {
        hackware$lastMessageAddedMs = System.currentTimeMillis();
    }

    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/gui/Font;IIIZZ)V",
            at = @At("HEAD"))
    private void hackware$animAndFontPush(GuiGraphics graphics, Font font, int tickCount,
                                           int mouseX, int mouseY, boolean focused,
                                           boolean changeCursorOnInsertions, CallbackInfo ci) {
        Chat bc = getBetterChat();
        if (bc == null) return;

        if (bc.shouldUseCustomFont()) {
            me.hackware.client.systems.modules.categories.client.Fonts.beginForceActive();
            hackware$customFontPushed = true;
        }

        if (bc.isAnimationEnabled()) {
            long elapsed = System.currentTimeMillis() - hackware$lastMessageAddedMs;
            int duration = bc.getAnimationDurationMs();
            if (elapsed >= 0 && elapsed < duration) {
                float t = elapsed / (float) duration;
                // ease-out cubic
                float eased = 1f - (float) Math.pow(1f - t, 3.0);
                int slide = bc.getAnimationSlidePx();
                float dx = (1f - eased) * slide;
                if (dx != 0f) {
                    Matrix3x2fStack ms = graphics.pose();
                    ms.pushMatrix();
                    ms.translate(-dx, 0f);
                    hackware$animMatrixPushed = true;
                }
            }
        }
    }

    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/gui/Font;IIIZZ)V",
            at = @At("RETURN"))
    private void hackware$animAndFontPop(GuiGraphics graphics, Font font, int tickCount,
                                          int mouseX, int mouseY, boolean focused,
                                          boolean changeCursorOnInsertions, CallbackInfo ci) {
        if (hackware$animMatrixPushed) {
            graphics.pose().popMatrix();
            hackware$animMatrixPushed = false;
        }
        if (hackware$customFontPushed) {
            me.hackware.client.systems.modules.categories.client.Fonts.endForceActive();
            hackware$customFontPushed = false;
        }
    }

    // ── Render hook for inline player head textures (cached) ──

    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/gui/Font;IIIZZ)V",
            at = @At("TAIL"))
    private void hackware$renderPlayerHeads(GuiGraphics graphics, Font font, int tickCount, int mouseX,
                                             int mouseY, boolean focused, boolean changeCursorOnInsertions,
                                             CallbackInfo ci) {
        Chat bc = getBetterChat();
        if (bc == null || !bc.isEnabled() || !bc.shouldShowPlayerHeads()) return;
        if (trimmedMessages.isEmpty()) return;

        float scale = (float) getScale();
        if (scale <= 0) return;

        double chatLineSpacing = minecraft.options.chatLineSpacing().get();
        int guiHeight = minecraft.getWindow().getGuiScaledHeight();
        int chatBottom = Mth.floor((guiHeight - 40) / scale);
        int entryHeight = (int)(9.0 * (chatLineSpacing + 1.0));
        int linesPerPage = getLinesPerPage();
        int visibleCount = Math.min(trimmedMessages.size() - chatScrollbarPos, linesPerPage);
        int chatTop = chatBottom - linesPerPage * entryHeight;

        // Check if head position cache needs rebuilding
        int settingsHash = Objects.hash(bc.shouldShowTimestamps(), chatLineSpacing, guiHeight, scale,
                hackware$skinPopulationVersion);
        if (hackware$headCacheVer != hackware$chatVersion
                || hackware$headCacheScroll != chatScrollbarPos
                || hackware$headCacheLines != trimmedMessages.size()
                || hackware$headCacheSettings != settingsHash) {
            hackware$rebuildHeadCache(bc, font, visibleCount, chatBottom, entryHeight, chatTop);
            hackware$headCacheVer = hackware$chatVersion;
            hackware$headCacheScroll = chatScrollbarPos;
            hackware$headCacheLines = trimmedMessages.size();
            hackware$headCacheSettings = settingsHash;
        }

        if (hackware$cachedHeadCount == 0) return;

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(scale, scale);
        pose.translate(4.0F, 0.0F);

        for (int h = 0; h < hackware$cachedHeadCount; h++) {
            int k = hackware$cachedHeadK[h];
            int idx = k + chatScrollbarPos;
            if (idx >= trimmedMessages.size()) continue;

            float alpha = hackware$calculateFade(tickCount, trimmedMessages.get(idx).addedTime(), focused);
            if (alpha < 0.003F) continue;

            int argb = ((int)(alpha * 255) & 0xFF) << 24 | 0xFFFFFF;
            int headY = chatBottom - k * entryHeight - entryHeight + 1;

            PlayerFaceRenderer.draw(graphics, hackware$cachedHeadSkins[h],
                    hackware$cachedHeadX[h], headY, 8, argb);
        }

        pose.popMatrix();
    }

    /** Rebuilds the cached head pixel-X positions and skins for all visible lines. */
    @Unique
    private void hackware$rebuildHeadCache(Chat bc, Font font, int visibleCount,
                                            int chatBottom, int entryHeight, int chatTop) {
        // Refresh cached online player names (cheap main-thread operation)
        hackware$refreshOnlinePlayerNames();

        // Populate skin cache from online players — throttled to every 2s since
        // skins rarely change and iterating all PlayerInfo is the expensive part.
        hackware$populateSkinCacheThrottled();

        int h = 0;
        for (int k = 0; k < visibleCount; k++) {
            int idx = k + chatScrollbarPos;
            if (idx >= trimmedMessages.size()) continue;
            GuiMessage.Line line = trimmedMessages.get(idx);
            IGuiMessageLine meta = (IGuiMessageLine) (Object) line;

            int headY = chatBottom - k * entryHeight - entryHeight + 1;
            if (headY < chatTop || headY + 8 > chatBottom) continue;

            FormattedCharSequence original = meta.hackware$getOriginalContent();
            if (original == null) continue;

            String plainText = hackware$extractText(original);
            List<NameMatch> names = hackware$findAllPlayerNames(plainText);
            if (names.isEmpty()) continue;

            int prefixCharCount = 0;
            if (bc.shouldShowTimestamps() && meta.hackware$getTimestamp() > 0) {
                if (meta.hackware$isStartOfEntry()) {
                    prefixCharCount = hackware$getTimestampCharCount(meta.hackware$getTimestamp());
                } else {
                    prefixCharCount = hackware$getIndentCharCount(font, meta.hackware$getTimestamp());
                }
            }

            int headsSoFar = 0;
            for (NameMatch match : names) {
                PlayerSkin skin = hackware$getSkinCache().get(match.name().toLowerCase(Locale.ROOT));
                if (skin == null) continue;

                int headCharIdx = prefixCharCount + match.start() + 3 * headsSoFar;
                headsSoFar++;

                // Grow arrays if needed
                if (hackware$cachedHeadX == null || h >= hackware$cachedHeadX.length) {
                    int oldLen = hackware$cachedHeadX == null ? 0 : hackware$cachedHeadX.length;
                    int newCap = Math.max(16, oldLen * 2);
                    hackware$cachedHeadX = hackware$cachedHeadX == null ? new int[newCap] : Arrays.copyOf(hackware$cachedHeadX, newCap);
                    hackware$cachedHeadK = hackware$cachedHeadK == null ? new int[newCap] : Arrays.copyOf(hackware$cachedHeadK, newCap);
                    hackware$cachedHeadSkins = hackware$cachedHeadSkins == null ? new PlayerSkin[newCap] : Arrays.copyOf(hackware$cachedHeadSkins, newCap);
                }

                hackware$cachedHeadX[h] = hackware$measureWidthToChar(font, line.content(), headCharIdx) + 2;
                hackware$cachedHeadK[h] = k;
                hackware$cachedHeadSkins[h] = skin;
                h++;
            }
        }
        hackware$cachedHeadCount = h;
    }

    /**
     * Cheaply refreshes the cached online player name list on the main thread.
     * Only rebuilds when enough time has passed (≥500ms) to avoid redundant iteration.
     */
    @Unique
    private void hackware$refreshOnlinePlayerNames() {
        long now = System.currentTimeMillis();
        if (now - hackware$lastNameRefreshTime < 500 && hackware$cachedOnlineNames != null && !hackware$cachedOnlineNames.isEmpty()) return;
        hackware$lastNameRefreshTime = now;

        if (minecraft.getConnection() == null) {
            hackware$cachedOnlineNames = Collections.emptyList();
            return;
        }
        List<String> names = new ArrayList<>();
        for (PlayerInfo info : minecraft.getConnection().getOnlinePlayers()) {
            String name = info.getProfile().name();
            if (name != null && name.length() >= 2) {
                names.add(name);
            }
        }
        hackware$cachedOnlineNames = names;
    }

    /**
     * Populates the skin cache from online players on the main thread, but at
     * most once every 2 seconds. {@code info.getSkin()} is a cheap field read;
     * the cost is iterating the full player list + {@code SkinCache.getCached()}
     * per player.  Throttling ensures this work doesn't run on every chat message.
     * If brand-new skins are found, bumps {@code hackware$skinPopulationVersion}
     * so the head-position cache is rebuilt on the next frame.
     */
    @Unique
    private void hackware$populateSkinCacheThrottled() {
        long now = System.currentTimeMillis();
        if (now - hackware$lastSkinPopulationTime < 2000) return;
        hackware$lastSkinPopulationTime = now;

        if (minecraft.getConnection() == null) return;

        boolean addedNew = false;
        for (PlayerInfo info : minecraft.getConnection().getOnlinePlayers()) {
            String name = info.getProfile().name();
            if (name == null) continue;
            String key = name.toLowerCase(Locale.ROOT);
            // Skip players whose real skin (DownloadedTexture) is already cached.
            // Players with a default/placeholder skin are re-resolved each tick
            // until their real skin loads.
            PlayerSkin existing = hackware$getSkinCache().get(key);
            if (existing != null && existing.body() instanceof ClientAsset.DownloadedTexture) continue;
            PlayerSkin resolved = hackware$resolvePreferredSkin(info);
            if (resolved != null) {
                // Only count as new if we're replacing null or upgrading from default
                if (existing == null || (!(existing.body() instanceof ClientAsset.DownloadedTexture)
                        && resolved.body() instanceof ClientAsset.DownloadedTexture)) {
                    addedNew = true;
                }
                hackware$getSkinCache().put(key, resolved);
            }
        }
        if (addedNew) {
            hackware$skinPopulationVersion++;
            // Invalidate cached head space on all messages so rewrap picks up new skins
            for (GuiMessage msg : allMessages) {
                ((IGuiMessage) (Object) msg).hackware$setCachedHeadSpace(-1);
            }
        }
    }

    /** Calculates the fade alpha matching vanilla ChatComponent exactly. */
    @Unique
    private float hackware$calculateFade(int tickCount, int addedTime, boolean focused) {
        if (focused) return 1.0F;
        double age = tickCount - addedTime;
        double d = age / 200.0;
        d = 1.0 - d;
        d *= 10.0;
        d = Mth.clamp(d, 0.0, 1.0);
        d *= d;
        float chatOpacity = (float)(minecraft.options.chatOpacity().get() * 0.9 + 0.1);
        return (float) d * chatOpacity;
    }

    /** Measures the pixel width of the first {@code charCount} characters of a FormattedCharSequence. */
    @Unique
    private static int hackware$measureWidthToChar(Font font, FormattedCharSequence seq, int charCount) {
        if (charCount <= 0) return 0;
        FormattedCharSequence truncated = (sink) -> {
            int[] c = {0};
            return seq.accept((index, style, codePoint) -> {
                if (c[0]++ >= charCount) return false;
                return sink.accept(index, style, codePoint);
            });
        };
        return font.width(truncated);
    }

    // ── Compute per-message head space for wrap width ──

    @Inject(method = "addMessageToDisplayQueue", at = @At("HEAD"))
    private void hackware$computeHeadSpace(GuiMessage guiMessage, CallbackInfo ci) {
        hackware$headSpacePixels = 0;
        Chat bc = getBetterChat();
        if (bc == null || !bc.isEnabled() || !bc.shouldShowPlayerHeads()) return;
        hackware$refreshOnlinePlayerNames();
        int headSpace = hackware$computeHeadSpaceForMessage(guiMessage);
        ((IGuiMessage) (Object) guiMessage).hackware$setCachedHeadSpace(headSpace);
        hackware$headSpacePixels = headSpace;
    }

    /** Returns the total pixel width of head spaces (3 spaces per head) for all player names with cached skins in the message. */
    @Unique
    private int hackware$computeHeadSpaceForMessage(GuiMessage msg) {
        String text = msg.content().getString();
        if (text == null || text.isEmpty()) return 0;
        List<NameMatch> names = hackware$findAllPlayerNames(text);
        int headCount = 0;
        for (NameMatch match : names) {
            if (hackware$getSkinCache().containsKey(match.name().toLowerCase(Locale.ROOT))) {
                headCount++;
            }
        }
        if (headCount <= 0) return 0;
        int spaceWidth = minecraft.font.width(" ");
        return headCount * 3 * spaceWidth;
    }

    // ── Reduce wrap width for timestamp prefix + player heads ──

    @ModifyExpressionValue(
        method = "addMessageToDisplayQueue",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;getWidth()I")
    )
    private int hackware$narrowWrapWidth(int originalWidth) {
        Chat bc = getBetterChat();
        if (bc == null || !bc.isEnabled()) return originalWidth;
        int fontPixelReduction = hackware$headSpacePixels;
        if (bc.shouldShowTimestamps()) {
            fontPixelReduction += hackware$getTimestampPixelWidth(minecraft.font, System.currentTimeMillis());
        }
        if (fontPixelReduction > 0) {
            return originalWidth - (int)(fontPixelReduction * getScale());
        }
        return originalWidth;
    }

    // ── Player name detection ──

    /** Extracts the plain text from a FormattedCharSequence. */
    @Unique
    private static String hackware$extractText(FormattedCharSequence seq) {
        StringBuilder sb = new StringBuilder();
        seq.accept((index, style, codePoint) -> {
            sb.appendCodePoint(codePoint);
            return true;
        });
        return sb.toString();
    }

    /**
     * Finds all non-overlapping occurrences of player names (online + offline
     * friends/enemies) in the given text. Online matches are flagged for head
     * rendering; offline relation matches are included for mention highlighting.
     */
    @Unique
    private List<NameMatch> hackware$findAllPlayerNames(String text) {
        if (text == null || text.isEmpty()) return Collections.emptyList();

        List<NameMatch> matches = new ArrayList<>();
        Set<String> processedNames = new HashSet<>();

        // Pre-lowercase once for this call. addNameMatches reuses textLower
        // for every candidate name, avoiding O(names * text.length) repeated work.
        final String textLower = text.toLowerCase(Locale.ROOT);

        // Online players — use cached name list to avoid iterating PlayerInfo on hot paths
        for (String name : (hackware$cachedOnlineNames != null ? hackware$cachedOnlineNames : Collections.<String>emptyList())) {
            String nameLower = hackware$lowerName(name);
            if (!processedNames.add(nameLower)) continue;
            hackware$addNameMatches(matches, text, textLower, name, nameLower, true);
        }

        // Offline friends/enemies from RelationsConfig — for mentions only
        for (RelationsConfig.RelationEntry entry : RelationsConfig.get().getAll()) {
            for (String username : entry.getUsernames()) {
                if (username == null || username.length() < 2) continue;
                String nameLower = hackware$lowerName(username);
                if (!processedNames.add(nameLower)) continue;
                hackware$addNameMatches(matches, text, textLower, username, nameLower, false);
            }
        }

        if (matches.isEmpty()) return Collections.emptyList();

        // Sort by start, then longest first for overlaps
        matches.sort(Comparator.comparingInt((NameMatch m) -> m.start())
                .thenComparing(Comparator.comparingInt((NameMatch m) -> m.end() - m.start()).reversed()));

        // Remove overlapping matches
        List<NameMatch> filtered = new ArrayList<>();
        int lastEnd = -1;
        for (NameMatch m : matches) {
            if (m.start() >= lastEnd) {
                filtered.add(m);
                lastEnd = m.end();
            }
        }
        return filtered;
    }

    /** Adds all occurrences of {@code name} in {@code text} to the matches list (case-insensitive, word-boundary). */
    @Unique
    private static void hackware$addNameMatches(List<NameMatch> matches, String text, String textLower, String name, String nameLower, boolean online) {
        // Fast reject: skip the indexOf scan entirely if the name's chars aren't present at all.
        if (textLower.length() < nameLower.length()) return;
        int fromIndex = 0;
        while (true) {
            int idx = textLower.indexOf(nameLower, fromIndex);
            if (idx < 0) break;
            int end = idx + name.length();
            // Only match at word boundaries (non-alphanumeric or string edges)
            boolean leftOk  = idx == 0 || !hackware$isWordChar(text.charAt(idx - 1));
            boolean rightOk = end >= text.length() || !hackware$isWordChar(text.charAt(end));
            if (leftOk && rightOk) {
                matches.add(new NameMatch(idx, end, name, online));
            }
            fromIndex = idx + 1;
        }
    }

    // Cached lowercased name lookup — avoids re-allocating a lowercase String per
    // name on every wrap. Bounded sweep keeps the map small even with churn.
    @Unique private HashMap<String, String> hackware$nameLowerCache;

    @Unique
    private String hackware$lowerName(String name) {
        HashMap<String, String> cache = hackware$nameLowerCache;
        if (cache == null) {
            cache = new HashMap<>();
            hackware$nameLowerCache = cache;
        }
        String lower = cache.get(name);
        if (lower != null) return lower;
        lower = name.toLowerCase(Locale.ROOT);
        if (cache.size() > 4096) cache.clear();
        cache.put(name, lower);
        return lower;
    }

    /** Returns true if the character is alphanumeric or underscore (i.e. part of a player name). */
    @Unique
    private static boolean hackware$isWordChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || c == '_';
    }

    @Unique
    private @Nullable PlayerSkin hackware$lookupSkin(String playerName) {
        // Check online players first (freshest data)
        if (minecraft.getConnection() != null) {
            for (PlayerInfo info : minecraft.getConnection().getOnlinePlayers()) {
                if (playerName.equalsIgnoreCase(info.getProfile().name())) {
                    PlayerSkin skin = hackware$resolvePreferredSkin(info);
                    if (skin == null) continue;
                    hackware$getSkinCache().put(playerName.toLowerCase(Locale.ROOT), skin);
                    return skin;
                }
            }
        }
        // Fall back to persistent cache for logged-out players
        return hackware$getSkinCache().get(playerName.toLowerCase(Locale.ROOT));
    }

    @Unique
    private static @Nullable PlayerSkin hackware$resolvePreferredSkin(PlayerInfo info) {
        PlayerSkin skin = info.getSkin();
        UUID uuid = info.getProfile().id();
        if (skin == null || uuid == null) return skin;

        if (!(skin.body() instanceof ClientAsset.DownloadedTexture)) {
            PlayerSkin cached = SkinCache.get().getCached(uuid);
            if (cached != null) return cached;
        }

        return skin;
    }

    // ── Keep history ──

    @Inject(method = "clearMessages", at = @At("HEAD"), cancellable = true)
    private void hackware$onClear(boolean clearSentHistory, CallbackInfo ci) {
        Chat bc = getBetterChat();
        if (bc != null && bc.keepHistory()) {
            ci.cancel();
            return;
        }
        hackware$getSkinCache().clear();
        hackware$cachedOnlineNames = Collections.emptyList();
        hackware$lastNameRefreshTime = 0;
        hackware$lastSkinPopulationTime = 0;
        hackware$getDupeIndex().clear();
        hackware$dupeIndexAddsSinceSweep = 0;
    }

    // ── Longer chat history ──

    @ModifyExpressionValue(
        method = "addMessageToQueue",
        at = @At(value = "CONSTANT", args = "intValue=100")
    )
    private int hackware$maxQueueSize(int original) {
        Chat bc = getBetterChat();
        if (bc == null || !bc.isLongerChat()) return original;
        return original + bc.getExtraChatLines();
    }

    @ModifyExpressionValue(
        method = "addMessageToDisplayQueue",
        at = @At(value = "CONSTANT", args = "intValue=100")
    )
    private int hackware$maxDisplaySize(int original) {
        Chat bc = getBetterChat();
        if (bc == null || !bc.isLongerChat()) return original;
        return original + bc.getExtraChatLines();
    }

    @Unique
    private void removeById(int id) {
        if (id == 0) return;
        allMessages.removeIf(msg -> ((IGuiMessage) (Object) msg).hackware$getId() == id);
        trimmedMessages.removeIf(line -> ((IGuiMessageLine) (Object) line).hackware$getId() == id);
    }

    @Unique
    private Chat getBetterChat() {
        if (betterChat == null) {
            betterChat = ModuleManager.get().getModule(Chat.class);
        }
        return betterChat;
    }
}
