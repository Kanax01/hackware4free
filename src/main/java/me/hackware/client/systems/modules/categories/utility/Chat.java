package me.hackware.client.systems.modules.categories.utility;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.ChatReceiveEvent;
import me.hackware.api.event.impl.network.ChatSendEvent;
import me.hackware.api.util.NotificationSound;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.client.Colors;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.PlainTextContents;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Consolidated chat improvements: anti-spam, timestamps, combine duplicates,
 * filtering, prefix/suffix, and friend alerts.
 */
public class Chat extends Module {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US);
    private static final Pattern ANTI_SPAM_SUFFIX = Pattern.compile("\\s*\\[[0-9a-fA-F]{6,16}\\]\\s*$");
    private static final Pattern DUPLICATE_COUNTER = Pattern.compile(" \\(x(\\d+)\\)$");
    private static final Pattern CHAT_AUTHOR_PREFIX = Pattern.compile("^<([A-Za-z0-9_]{1,16})(?: \\+(\\d+))?>\\s*");
    private static final ZoneId ZONE_ID = ZoneId.systemDefault();

    private final SettingGroup antispam = addSettings(new SettingGroup("Antispam","Appends a random 12 digit hex code in brackets to each message.").toggleable());
    private final BooleanSetting betterGreenText = addSettings(new BooleanSetting("Fix Green Text", "If a green message starts with '>', remove the prefix and keep it green."));
    private final BooleanSetting hideAntispamSuffix = antispam.addSettings(new BooleanSetting("Hide Others", "Hide antispam client side.", true));
    private final SettingGroup combineDuplicatesSetting = addSettings(new SettingGroup("Combine Duplicates", "Removes repeated messages and shows a duplicate counter instead.").toggleable().defaultValue(true));
    private final BooleanSetting combineOthersSetting = combineDuplicatesSetting.addSettings(new BooleanSetting("Combine Others", "Also combines the same message sent by different players.", true));
    private final NumberSetting<Integer> combineDuplicatesMaxSize = combineDuplicatesSetting.addSettings(new NumberSetting<Integer>("Max Entries", "Maximum duplicate index size before old entries are purged.", 5000).min(100).max(50000).step(100));
    private final NumberSetting<Integer> length = addSettings(new NumberSetting<>("Length","Total chat history length. Default vanilla is 100.", 1000).min(100).max(16384).step(1));
    private final BooleanSetting playerHeads = addSettings(new BooleanSetting("Player Heads", "Prefixes mentioned player names with their head in chat and suggestions."));
    private final BooleanSetting preserve = addSettings(new BooleanSetting("Preserve", "Prevents HUD clears from wiping your chat history."));
    private final BooleanSetting timestamps = addSettings(new BooleanSetting("Timestamps", "Prefixes chat messages with the current time."));

    private final SettingGroup filtering = addSettings(new SettingGroup("Filtering", "Enables chat message filtering.").toggleable());
    private final ListSetting<String> filteringPatterns = filtering.addSettings(new ListSetting<String>("Patterns", "Regex patterns; matching incoming messages are hidden.").editable(s -> s).onListChanged(this::markFilterPatternsDirty));
    private final ListSetting<String> filteringUrls = filtering.addSettings(new ListSetting<String>("Blocklists", "URLs containing wordlists/regex (one per line) to merge into the filter.").defaultValue(Set.of("https://gist.githubusercontent.com/TehPicix/5bafb060a5e80b71a2fcd54427b5034a/raw/blocklist.txt")).editable(s -> s).onListChanged(this::refreshFilterUrls));
    private final BooleanSetting filteringCaseInsensitive = filtering.addSettings(new BooleanSetting("Case Insensitive", "Treat filter patterns as case-insensitive.", true));
    private final BooleanSetting filteringLogBlocked = filtering.addSettings(new BooleanSetting("Log Blocked", "Log filtered messages and the matching pattern to console."));

    private final SettingGroup friends = addSettings(new SettingGroup("Friends", "Whisper players when you add them as friends.").toggleable().defaultValue(true));
    private final BooleanSetting friendsAntispam = friends.addSettings(new BooleanSetting("Antispam", "Append a random hex tag to friend alert whispers.").defaultValue(true));
    private final StringSetting friendsMessage = friends.addSettings(new StringSetting("Message", "Message sent with /w when a friend is added.").defaultValue("I just added you on Hackware!"));

    private final SettingGroup mentions = addSettings(new SettingGroup("Mentions", "Highlights and plays sounds when players appear in chat.").toggleable().defaultValue(true));
    private final SettingGroup mentionsFriends = mentions.addSettings(new SettingGroup("Friends", "Highlight and alert for friends.").toggleable().defaultValue(true));
    private final SettingGroup mentionsFriendsFormat = mentionsFriends.addSettings(new SettingGroup("Format", "Customization for friend mention highlights and alerts."));
    private final BooleanSetting mentionsFriendsFormatBold = mentionsFriendsFormat.addSettings(new BooleanSetting("Bold", "Bold font for friend mentions."));
    private final BooleanSetting mentionsFriendsFormatItalic = mentionsFriendsFormat.addSettings(new BooleanSetting("Italic", "Italic font for friend mentions."));
    private final BooleanSetting mentionsFriendsFormatUnderline = mentionsFriendsFormat.addSettings(new BooleanSetting("Underline", "Underline font for friend mentions."));
    private final BooleanSetting mentionsFriendsFormatStrikethrough = mentionsFriendsFormat.addSettings(new BooleanSetting("Strikethough", "Strikethough font for friend mentions."));
    private final BooleanSetting mentionsFriendsFormatObfuscated = mentionsFriendsFormat.addSettings(new BooleanSetting("Obfuscated", "Obfuscated font for friend mentions."));
    private final EnumSetting<NotificationSound> mentionsFriendsSound = mentionsFriends.addSettings(
        new EnumSetting<NotificationSound>("Sound", "Sound to play when a friend is mentioned in chat.")
            .defaultValue(NotificationSound.NONE));

    private final SettingGroup mentionsEnemies = mentions.addSettings(new SettingGroup("Enemies", "Highlight and alert for non-friends.").toggleable().defaultValue(true));
    private final SettingGroup mentionsEnemiesFormat = mentionsEnemies.addSettings(new SettingGroup("Format", "Customization for non-friend mention highlights and alerts."));
    private final BooleanSetting mentionsEnemiesFormatBold = mentionsEnemiesFormat.addSettings(new BooleanSetting("Bold", "Bold font for non-friend mentions."));
    private final BooleanSetting mentionsEnemiesFormatItalic = mentionsEnemiesFormat.addSettings(new BooleanSetting("Italic", "Italic font for non-friend mentions."));
    private final BooleanSetting mentionsEnemiesFormatUnderline = mentionsEnemiesFormat.addSettings(new BooleanSetting("Underline", "Underline font for non-friend mentions."));
    private final BooleanSetting mentionsEnemiesFormatStrikethrough = mentionsEnemiesFormat.addSettings(new BooleanSetting("Strikethough", "Strikethough font for non-friend mentions."));
    private final BooleanSetting mentionsEnemiesFormatObfuscated = mentionsEnemiesFormat.addSettings(new BooleanSetting("Obfuscated", "Obfuscated font for non-friend mentions."));
    private final EnumSetting<NotificationSound> mentionsEnemiesSound = mentionsEnemies.addSettings(
        new EnumSetting<NotificationSound>("Sound", "Sound to play when an enemy is mentioned in chat.")
            .defaultValue(NotificationSound.NONE));

    private final SettingGroup mentionSelf = mentions.addSettings(new SettingGroup("Self", "Highlight and alert when your own name appears in chat.").toggleable().defaultValue(true));
    private final SettingGroup mentionSelfFormat = mentionSelf.addSettings(new SettingGroup("Format", "Customization for self mention highlights and alerts."));
    private final BooleanSetting mentionSelfFormatBold = mentionSelfFormat.addSettings(new BooleanSetting("Bold", "Bold font for self mentions."));
    private final BooleanSetting mentionSelfFormatItalic = mentionSelfFormat.addSettings(new BooleanSetting("Italic", "Italic font for self mentions."));
    private final BooleanSetting mentionSelfFormatUnderline = mentionSelfFormat.addSettings(new BooleanSetting("Underline", "Underline font for self mentions."));
    private final BooleanSetting mentionSelfFormatStrikethrough = mentionSelfFormat.addSettings(new BooleanSetting("Strikethough", "Strikethough font for self mentions."));
    private final BooleanSetting mentionSelfFormatObfuscated = mentionSelfFormat.addSettings(new BooleanSetting("Obfuscated", "Obfuscated font for self mentions."));
    private final EnumSetting<NotificationSound> mentionSelfSound = mentionSelf.addSettings(
        new EnumSetting<NotificationSound>("Sound", "Sound to play when your name appears in chat.")
            .defaultValue(NotificationSound.NONE));

    private final SettingGroup prefix = addSettings(new SettingGroup("Prefix", "Adds custom text before your messages").toggleable());
    private final StringSetting prefixText = prefix.addSettings(new StringSetting("Text", "Text to prepend to chat messages.").defaultValue("> "));
    private final StringSetting prefixIgnoreRegex = prefix.addSettings(new StringSetting("Ignore", "Skip adding the prefix when your message matches this pattern.").defaultValue("^[#./;*!>].*"));

    private final SettingGroup suffix = addSettings(new SettingGroup("Suffix", "Adds custom text after your messages").toggleable());
    private final StringSetting suffixText = suffix.addSettings(new StringSetting("Text", "Text to append to chat messages.").defaultValue(" | Hackware"));
    private final StringSetting suffixIgnoreRegex = suffix.addSettings(new StringSetting("Ignore", "Skip adding the suffix when your message matches this pattern (whitelisted commands still allow suffix/antispam).").defaultValue("^[#./;*!>].*"));

    private final BooleanSetting customFont = addSettings(new BooleanSetting("Custom Font", "Render chat with the Fonts module's TrueType renderer (works even if Fonts > Global is off)."));

    private final SettingGroup animation = addSettings(new SettingGroup("Animation", "Slide-in animation for incoming chat messages.").toggleable().defaultValue(false));
    private final NumberSetting<Integer> animationDuration = animation.addSettings(new NumberSetting<Integer>("Duration", "Animation length in milliseconds.", 250).min(50).max(1500).step(10));
    private final NumberSetting<Integer> animationSlide = animation.addSettings(new NumberSetting<Integer>("Slide", "Horizontal slide distance in pixels.", 12).min(0).max(80));
    private final NumberSetting<Integer> animationFade = animation.addSettings(new NumberSetting<Integer>("Fade", "Fade-in opacity at start (0\u2013100).", 0).min(0).max(100));

    // ═══════════════════════════════════════════════════
    //  Internal state
    // ═══════════════════════════════════════════════════

    private final List<String> cachedFilterPatterns = new ArrayList<>();
    private final List<PatternEntry> compiledFilterPatternsSensitive = new ArrayList<>();
    private final List<PatternEntry> compiledFilterPatternsInsensitive = new ArrayList<>();
    private boolean filterPatternsDirty = true;
    private boolean filterHasWildcard;

    private static final ExecutorService FILTER_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hackware-chat-filter");
        t.setDaemon(true);
        return t;
    });

    private String prefixIgnorePatternRaw;
    private Pattern prefixIgnorePatternCompiled;
    private String suffixIgnorePatternRaw;
    private Pattern suffixIgnorePatternCompiled;

    // ═══════════════════════════════════════════════════
    //  Constructor / lifecycle
    // ═══════════════════════════════════════════════════

    public Chat() {
        super("Chat", "Chat quality improvements such as timestamps and player heads.", Category.UTILITY);
    }

    @Override
    protected void onEnable() {
        CompletableFuture.runAsync(this::refreshFilterUrls, FILTER_EXECUTOR);
    }

    // ═══════════════════════════════════════════════════
    //  Public API (called by ChatComponentMixin)
    // ═══════════════════════════════════════════════════

    public boolean isLongerChat() {
        return isEnabled() && length.get() > 100;
    }

    public int getExtraChatLines() {
        int target = Math.max(100, length.get());
        return Math.max(0, target - 100);
    }

    public boolean keepHistory() {
        return isEnabled() && preserve.get();
    }

    public boolean combineDuplicates() {
        return isEnabled() && combineDuplicatesSetting.get();
    }

    public boolean combineOthers() {
        return combineDuplicates() && combineOthersSetting.get();
    }

    public int getCombineDuplicatesMaxSize() {
        return combineDuplicatesMaxSize.get();
    }

    public boolean shouldShowTimestamps() {
        return isEnabled() && timestamps.get();
    }

    public boolean shouldHideAntispam() {
        return isEnabled() && hideAntispamSuffix.get();
    }

    public boolean isAntispamEnabled() {
        return isEnabled() && antispam.get();
    }

    public String getAntiSpamTag() {
        return buildAntiSpamTag();
    }

    public boolean shouldFixGreenText() {
        return isEnabled() && betterGreenText.get();
    }

    public boolean shouldShowPlayerHeads() {
        return isEnabled() && playerHeads.get();
    }

    public boolean shouldUseCustomFont() {
        return isEnabled() && customFont.get();
    }

    public boolean isAnimationEnabled() {
        return isEnabled() && animation.get();
    }

    public int getAnimationDurationMs() { return animationDuration.get(); }
    public int getAnimationSlidePx() { return animationSlide.get(); }
    public float getAnimationStartAlpha() { return animationFade.get() / 100f; }

    public boolean shouldHighlightMentions() {
        return isEnabled() && mentions.get();
    }

    /**
     * Returns the mention highlight style for the given player name, or {@code null}
     * if no highlighting should be applied. Checks self, friends, and enemies.
     * Evaluated at render time so changing settings instantly updates existing messages.
     */
    public net.minecraft.network.chat.Style getMentionStyle(String playerName) {
        if (!shouldHighlightMentions()) return null;

        // Self mention
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mentionSelf.get()) {
            String selfName = mc.player.getName().getString();
            if (selfName != null && selfName.equalsIgnoreCase(playerName)) {
                return buildMentionStyle(Colors.get().selfColor.get(),
                        mentionSelfFormatBold.get(), mentionSelfFormatItalic.get(),
                        mentionSelfFormatUnderline.get(), mentionSelfFormatStrikethrough.get(),
                        mentionSelfFormatObfuscated.get());
            }
        }

        // Friend / enemy mention
        me.hackware.client.systems.config.RelationsConfig.RelationEntry entry =
                me.hackware.client.systems.config.RelationsConfig.get().get(playerName);
        if (entry != null) {
            if (entry.getType() == me.hackware.client.systems.config.RelationsConfig.RelationType.FRIEND
                    && mentionsFriends.get()) {
                return buildMentionStyle(Colors.get().friendColor.get(),
                        mentionsFriendsFormatBold.get(), mentionsFriendsFormatItalic.get(),
                        mentionsFriendsFormatUnderline.get(), mentionsFriendsFormatStrikethrough.get(),
                        mentionsFriendsFormatObfuscated.get());
            }
            if (entry.getType() == me.hackware.client.systems.config.RelationsConfig.RelationType.ENEMY
                    && mentionsEnemies.get()) {
                return buildMentionStyle(Colors.get().enemyColor.get(),
                        mentionsEnemiesFormatBold.get(), mentionsEnemiesFormatItalic.get(),
                        mentionsEnemiesFormatUnderline.get(), mentionsEnemiesFormatStrikethrough.get(),
                        mentionsEnemiesFormatObfuscated.get());
            }
        }

        return null;
    }

    /**
     * Returns the {@link NotificationSound} for the given player name, or {@code null}
     * if no sound should play. Priority: self > friend > enemy.
     */
    public NotificationSound getMentionSound(String playerName) {
        if (!shouldHighlightMentions()) return null;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mentionSelf.get()) {
            String selfName = mc.player.getName().getString();
            if (selfName != null && selfName.equalsIgnoreCase(playerName)) {
                return mentionSelfSound.get();
            }
        }

        me.hackware.client.systems.config.RelationsConfig.RelationEntry entry =
                me.hackware.client.systems.config.RelationsConfig.get().get(playerName);
        if (entry != null) {
            if (entry.getType() == me.hackware.client.systems.config.RelationsConfig.RelationType.FRIEND
                    && mentionsFriends.get()) {
                return mentionsFriendsSound.get();
            }
            if (entry.getType() == me.hackware.client.systems.config.RelationsConfig.RelationType.ENEMY
                    && mentionsEnemies.get()) {
                return mentionsEnemiesSound.get();
            }
        }

        return null;
    }

    private net.minecraft.network.chat.Style buildMentionStyle(int color, boolean bold, boolean italic,
                                                                boolean underline, boolean strikethrough,
                                                                boolean obfuscated) {
        return net.minecraft.network.chat.Style.EMPTY
                .withColor(TextColor.fromRgb(color))
                .withBold(bold ? true : null)
                .withItalic(italic ? true : null)
                .withUnderlined(underline ? true : null)
                .withStrikethrough(strikethrough ? true : null)
                .withObfuscated(obfuscated ? true : null);
    }

    // ─── Combine duplicates helpers ───

    /**
     * Strips {@code (xN)} duplicate counter and anti-spam suffixes to get the
     * base text used for duplicate comparison.
     */
    public String normalizeDuplicateBase(String raw) {
        if (raw == null) return null;
        String result = DUPLICATE_COUNTER.matcher(raw).replaceFirst("");
        result = ANTI_SPAM_SUFFIX.matcher(result).replaceFirst("");
        return result.strip();
    }

    /**
     * Extracts the duplicate count from a message string.
     * Returns 1 if no {@code (xN)} counter is found.
     */
    public int extractDuplicateCount(String raw) {
        if (raw == null) return 1;
        Matcher m = DUPLICATE_COUNTER.matcher(raw);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                return 1;
            }
        }
        return 1;
    }

    // ─── Cross-author combine helpers ───

    /**
     * Like {@link #normalizeDuplicateBase} but also strips the {@code <Username>}
     * or {@code <Username +N>} prefix so messages from different authors match.
     */
    public String normalizeCrossAuthorBase(String raw) {
        if (raw == null) return null;
        String result = normalizeDuplicateBase(raw);
        if (result == null) return null;
        result = CHAT_AUTHOR_PREFIX.matcher(result).replaceFirst("");
        return result.strip();
    }

    /** Extracts the author name from a {@code <Username>} or {@code <Username +N>} prefix, or null. */
    public String extractChatAuthor(String raw) {
        if (raw == null) return null;
        // Strip (xN) first so it doesn't interfere
        String clean = DUPLICATE_COUNTER.matcher(raw).replaceFirst("");
        Matcher m = CHAT_AUTHOR_PREFIX.matcher(clean);
        return m.find() ? m.group(1) : null;
    }

    /** Extracts the +N other-author count from a {@code <Username +N>} prefix, or 0. */
    public int extractOtherAuthorCount(String raw) {
        if (raw == null) return 0;
        String clean = DUPLICATE_COUNTER.matcher(raw).replaceFirst("");
        Matcher m = CHAT_AUTHOR_PREFIX.matcher(clean);
        if (m.find() && m.group(2) != null) {
            try { return Integer.parseInt(m.group(2)); } catch (NumberFormatException e) { return 0; }
        }
        return 0;
    }

    /** Extracts the message body after stripping author prefix, (xN), and antispam. */
    public String extractMessageBody(String raw) {
        if (raw == null) return "";
        String result = DUPLICATE_COUNTER.matcher(raw).replaceFirst("");
        result = ANTI_SPAM_SUFFIX.matcher(result).replaceFirst("");
        result = CHAT_AUTHOR_PREFIX.matcher(result).replaceFirst("");
        return result.strip();
    }

    // ─── Timestamp ───

    /**
     * Prepends a formatted timestamp to the given message Component.
     */
    public Component prependTimestamp(Component message) {
        MutableComponent timestamp = buildTimestampText(System.currentTimeMillis());
        return Component.empty().append(timestamp).append(message);
    }

    private MutableComponent buildTimestampText(long epochMillis) {
        long resolved = epochMillis > 0 ? epochMillis : System.currentTimeMillis();
        LocalDateTime time = LocalDateTime.ofInstant(Instant.ofEpochMilli(resolved), ZONE_ID);
        String formatted = FORMATTER.format(time).toUpperCase(Locale.ROOT);

        return Component.empty()
            .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(formatted).withStyle(ChatFormatting.GRAY))
            .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY));
    }

    // ─── Antispam suffix stripping ───

    /**
     * Strips trailing anti-spam hex tags from the message Component tree.
     * Returns {@code null} if the message was not modified.
     */
    public Component stripAntispamSuffix(Component message) {
        return rewriteFirstLiteral(message, value -> {
            String stripped = ANTI_SPAM_SUFFIX.matcher(value).replaceFirst("");
            return stripped.equals(value) ? null : stripped;
        });
    }

    // ─── Green text fix ───

    /**
     * Removes the leading '>' from green-colored text.
     * Returns {@code null} if the message was not modified.
     */
    public Component fixGreenText(Component message) {
        return rewriteFirstGreenArrow(message);
    }

    // ═══════════════════════════════════════════════════
    //  Event handlers
    // ═══════════════════════════════════════════════════

    @SubscribeEvent
    private void onChatReceive(ChatReceiveEvent event) {
        if (!isEnabled()) return;
        if (!filtering.get()) return;

        Component msg = event.getMessage();
        if (msg == null) return;
        String raw = msg.getString();
        if (raw == null || raw.isEmpty()) return;

        boolean caseInsensitive = filteringCaseInsensitive.get();
        boolean logBlocked = filteringLogBlocked.get();

        ensureFilterPatternsCompiled();

        if (filterHasWildcard) {
            if (logBlocked) {
                System.out.println("[BetterChat] Blocked message via pattern '*' :: " + raw);
            }
            event.cancel();
            return;
        }

        List<PatternEntry> patterns = caseInsensitive
            ? compiledFilterPatternsInsensitive
            : compiledFilterPatternsSensitive;

        for (PatternEntry entry : patterns) {
            if (entry.pattern.matcher(raw).find()) {
                if (logBlocked) {
                    System.out.println("[BetterChat] Blocked message via pattern '" + entry.source + "' :: " + raw);
                }
                event.cancel();
                return;
            }
        }
    }

    @SubscribeEvent
    private void onChatSend(ChatSendEvent event) {
        if (!isEnabled()) return;
        if (!decoratorsEnabled()) return;

        String message = event.getMessage();
        if (message == null || message.isEmpty()) return;
        if (message.startsWith("*")) return;

        String trimmed = message.stripLeading();
        boolean isCommand = trimmed.startsWith("/");

        boolean applyPrefix = prefix.get() && !matchesPrefixIgnore(trimmed);
        String prefixValue = applyPrefix ? prefixText.get() : "";

        boolean ignoreSuffix = matchesSuffixIgnore(trimmed);

        boolean applySuffix = suffix.get() && !isCommand && !ignoreSuffix;
        boolean applyAntiSpam = antispam.get() && !isCommand && !ignoreSuffix;
        String suffixValue = applySuffix ? suffixText.get() : "";

        StringBuilder builder = new StringBuilder();
        if (applyPrefix) builder.append(prefixValue);
        builder.append(message);
        if (applySuffix) builder.append(suffixValue);
        if (applyAntiSpam) {
            if (!builder.isEmpty() && builder.charAt(builder.length() - 1) != ' ') {
                builder.append(' ');
            }
            builder.append(buildAntiSpamTag());
        }

        event.setMessage(builder.toString());
    }

    // ═══════════════════════════════════════════════════
    //  Filtering helpers
    // ═══════════════════════════════════════════════════

    private void refreshFilterUrls() {
        cachedFilterPatterns.clear();
        for (String entry : filteringUrls.getEntries()) {
            if (entry == null || entry.isEmpty()) continue;
            String url = entry.trim();
            if (url.isEmpty()) continue;
            if (url.startsWith("http://") || url.startsWith("https://")) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
                    conn.setConnectTimeout(5_000);
                    conn.setReadTimeout(5_000);
                    conn.setRequestMethod("GET");
                    try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            line = line.trim();
                            if (line.isEmpty() || line.startsWith("#")) continue;
                            cachedFilterPatterns.add(line);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            } else {
                cachedFilterPatterns.add(url);
            }
        }
        markFilterPatternsDirty();
    }

    private boolean decoratorsEnabled() {
        return prefix.get() || suffix.get() || antispam.get();
    }

    private boolean matchesPrefixIgnore(String value) {
        return matchesCachedPattern(prefixIgnoreRegex.get(), value, true);
    }

    private boolean matchesSuffixIgnore(String value) {
        return matchesCachedPattern(suffixIgnoreRegex.get(), value, false);
    }

    private boolean matchesCachedPattern(String pattern, String value, boolean prefix) {
        if (pattern == null || pattern.isEmpty() || value == null) return false;
        Pattern compiled = getCachedPattern(pattern, prefix);
        if (compiled == null) return false;
        return compiled.matcher(value).find();
    }

    private Pattern getCachedPattern(String pattern, boolean prefix) {
        if (prefix) {
            if (!pattern.equals(prefixIgnorePatternRaw)) {
                prefixIgnorePatternRaw = pattern;
                prefixIgnorePatternCompiled = tryCompilePattern(pattern, 0);
            }
            return prefixIgnorePatternCompiled;
        }
        if (!pattern.equals(suffixIgnorePatternRaw)) {
            suffixIgnorePatternRaw = pattern;
            suffixIgnorePatternCompiled = tryCompilePattern(pattern, 0);
        }
        return suffixIgnorePatternCompiled;
    }

    private Pattern tryCompilePattern(String pattern, int flags) {
        try {
            return Pattern.compile(pattern, flags);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void markFilterPatternsDirty() {
        filterPatternsDirty = true;
    }

    private void ensureFilterPatternsCompiled() {
        if (!filterPatternsDirty) return;
        filterPatternsDirty = false;
        filterHasWildcard = false;

        compiledFilterPatternsSensitive.clear();
        compiledFilterPatternsInsensitive.clear();

        for (String pattern : filteringPatterns.getEntries()) {
            addCompiledFilterPattern(pattern);
        }
        for (String pattern : cachedFilterPatterns) {
            addCompiledFilterPattern(pattern);
        }
    }

    private void addCompiledFilterPattern(String pattern) {
        if (pattern == null || pattern.isEmpty()) return;
        if ("*".equals(pattern.trim())) {
            filterHasWildcard = true;
            return;
        }
        Pattern sensitive = tryCompilePattern(pattern, 0);
        if (sensitive != null) {
            compiledFilterPatternsSensitive.add(new PatternEntry(pattern, sensitive));
        }
        Pattern insensitive = tryCompilePattern(pattern, Pattern.CASE_INSENSITIVE);
        if (insensitive != null) {
            compiledFilterPatternsInsensitive.add(new PatternEntry(pattern, insensitive));
        }
    }

    // ─── Anti-spam tag ───

    private String buildAntiSpamTag() {
        long value = ThreadLocalRandom.current().nextLong(0x1000000000000L);
        return "[" + String.format(Locale.ROOT, "%012x", value) + "]";
    }

    // ═══════════════════════════════════════════════════
    //  Component rewriting helpers
    // ═══════════════════════════════════════════════════

    /**
     * Rewrites the first literal text node in the Component tree using the given transformer.
     * The transformer returns {@code null} if no change is needed, or the replacement string.
     * Returns {@code null} if no change was made.
     */
    private Component rewriteFirstLiteral(Component root, Function<String, String> transformer) {
        if (root == null || transformer == null) return null;
        RewriteResult result = rewriteNode(root, transformer);
        return result.changed ? result.text : null;
    }

    private RewriteResult rewriteNode(Component node, Function<String, String> transformer) {
        boolean changed = false;

        Component rewrittenSelf = node;
        if (node.getContents() instanceof PlainTextContents.LiteralContents literal) {
            String value = literal.text();
            String updated = transformer.apply(value);
            if (updated != null && !updated.equals(value)) {
                rewrittenSelf = Component.literal(updated).setStyle(node.getStyle());
                changed = true;
            }
        }

        List<Component> rewrittenSiblings = new ArrayList<>(node.getSiblings().size());
        for (Component sibling : node.getSiblings()) {
            RewriteResult siblingResult = rewriteNode(sibling, transformer);
            rewrittenSiblings.add(siblingResult.text);
            changed |= siblingResult.changed;
        }

        if (!changed) return new RewriteResult(node, false);

        MutableComponent copy = rewrittenSelf.copy();
        copy.getSiblings().clear();
        copy.getSiblings().addAll(rewrittenSiblings);
        return new RewriteResult(copy, true);
    }

    /**
     * Rewrites the first green arrow ('&gt;' prefix) in the Component tree.
     * Returns {@code null} if no change was made.
     */
    private Component rewriteFirstGreenArrow(Component root) {
        if (root == null) return null;
        RewriteState result = rewriteGreenNode(root, false);
        return result.changed ? result.text : null;
    }

    private RewriteState rewriteGreenNode(Component node, boolean alreadyRewritten) {
        boolean changed = false;
        boolean rewritten = alreadyRewritten;

        Component rewrittenSelf = node;
        if (!rewritten
            && node.getContents() instanceof PlainTextContents.LiteralContents literal
            && isGreen(node)) {
            String updated = stripLeadingArrow(literal.text());
            if (updated != null) {
                rewrittenSelf = Component.literal(updated).setStyle(node.getStyle());
                changed = true;
                rewritten = true;
            }
        }

        List<Component> rewrittenSiblings = new ArrayList<>(node.getSiblings().size());
        for (Component sibling : node.getSiblings()) {
            RewriteState siblingResult = rewriteGreenNode(sibling, rewritten);
            rewrittenSiblings.add(siblingResult.text);
            changed |= siblingResult.changed;
            rewritten |= siblingResult.rewritten;
        }

        if (!changed) return new RewriteState(node, false, rewritten);

        MutableComponent copy = rewrittenSelf.copy();
        copy.getSiblings().clear();
        copy.getSiblings().addAll(rewrittenSiblings);
        return new RewriteState(copy, true, rewritten);
    }

    private boolean isGreen(Component node) {
        TextColor color = node.getStyle().getColor();
        return color != null && color.equals(TextColor.fromLegacyFormat(ChatFormatting.GREEN));
    }

    private String stripLeadingArrow(String value) {
        if (value == null || value.isEmpty()) return null;
        int len = value.length();
        int firstNonSpace = 0;
        while (firstNonSpace < len && Character.isWhitespace(value.charAt(firstNonSpace))) {
            firstNonSpace++;
        }
        if (firstNonSpace >= len || value.charAt(firstNonSpace) != '>') return null;

        int afterMarker = firstNonSpace + 1;
        while (afterMarker < len && value.charAt(afterMarker) == ' ') {
            afterMarker++;
        }

        String updated = value.substring(0, firstNonSpace) + value.substring(afterMarker);
        return updated.equals(value) ? null : updated;
    }

    // ═══════════════════════════════════════════════════
    //  Friend alert
    // ═══════════════════════════════════════════════════

    /**
     * Call this when a friend is added to send an automatic whisper.
     */
    public static void notifyFriendAdded(String friendName) {
        Chat module = ModuleManager.get().getModule(Chat.class);
        if (module == null || !module.isEnabled() || !module.friends.get()) return;
        if (friendName == null) return;

        String target = friendName.trim();
        if (target.isEmpty() || target.contains(" ")) return;

        String payload = module.friendsMessage.get();
        if (payload != null) payload = payload.trim();
        if (payload == null || payload.isEmpty()) return;

        StringBuilder whisperBuilder = new StringBuilder();
        whisperBuilder.append("w ").append(target).append(" ").append(payload);
        if (module.friendsAntispam.get()) {
            whisperBuilder.append(" ").append(module.buildAntiSpamTag());
        }

        String command = whisperBuilder.toString();
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.connection.sendCommand(command);
            }
        });
    }

    // ─── Supporting records ───

    private record PatternEntry(String source, Pattern pattern) {}
    private record RewriteResult(Component text, boolean changed) {}
    private record RewriteState(Component text, boolean changed, boolean rewritten) {}
}
