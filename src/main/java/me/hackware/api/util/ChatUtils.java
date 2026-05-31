package me.hackware.api.util;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.HashMap;
import java.util.Map;

/**
 * Utility for sending styled chat messages using {@code &} color codes.
 * <p>
 * Supports standard Minecraft codes ({@code &0}–{@code &9}, {@code &a}–{@code &f},
 * {@code &l}, {@code &o}, {@code &n}, {@code &m}, {@code &k}, {@code &r})
 * and hex colors via {@code &#RRGGBB}.
 */
public final class ChatUtils {

    /** Tracks the last int ID used for each keyed message slot. */
    private static final Map<String, Integer> keyedIds = new HashMap<>();
    /** Counter to generate unique IDs for keyed message slots. Start above 0 (0 = no ID). */
    private static int nextKeyedId = 1;

    private ChatUtils() {}

    /**
     * Parses a string with {@code &} color/format codes into a styled {@link Component}.
     *
     * @param input the raw string with {@code &} codes
     * @return a fully styled component
     */
    public static MutableComponent parse(String input) {
        MutableComponent result = Component.empty();
        Style currentStyle = Style.EMPTY;
        StringBuilder buffer = new StringBuilder();

        int i = 0;
        while (i < input.length()) {
            char c = input.charAt(i);

            if (c == '&' && i + 1 < input.length()) {
                char next = input.charAt(i + 1);

                // &#RRGGBB — hex color
                if (next == '#' && i + 8 <= input.length()) {
                    String hex = input.substring(i + 2, i + 8);
                    if (isValidHex(hex)) {
                        // flush current buffer
                        if (buffer.length() > 0) {
                            result.append(Component.literal(buffer.toString()).withStyle(currentStyle));
                            buffer.setLength(0);
                        }
                        int rgb = Integer.parseInt(hex, 16);
                        currentStyle = Style.EMPTY.withColor(TextColor.fromRgb(rgb));
                        i += 8;
                        continue;
                    }
                }

                // &0–&9, &a–&f — standard color codes
                TextColor color = getColor(next);
                if (color != null) {
                    if (buffer.length() > 0) {
                        result.append(Component.literal(buffer.toString()).withStyle(currentStyle));
                        buffer.setLength(0);
                    }
                    currentStyle = Style.EMPTY.withColor(color);
                    i += 2;
                    continue;
                }

                // &l, &o, &n, &m, &k — formatting codes (additive)
                Style fmt = getFormatting(next, currentStyle);
                if (fmt != null) {
                    if (buffer.length() > 0) {
                        result.append(Component.literal(buffer.toString()).withStyle(currentStyle));
                        buffer.setLength(0);
                    }
                    currentStyle = fmt;
                    i += 2;
                    continue;
                }

                // &r — reset
                if (next == 'r' || next == 'R') {
                    if (buffer.length() > 0) {
                        result.append(Component.literal(buffer.toString()).withStyle(currentStyle));
                        buffer.setLength(0);
                    }
                    currentStyle = Style.EMPTY;
                    i += 2;
                    continue;
                }
            }

            buffer.append(c);
            i++;
        }

        // flush remainder
        if (buffer.length() > 0) {
            result.append(Component.literal(buffer.toString()).withStyle(currentStyle));
        }

        return result;
    }

    /**
     * Sends a color-coded message to the local player's chat.
     *
     * @param message the message with {@code &} color codes
     */
    public static void send(String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(parse(message), false);
        }
    }

    /**
     * Sends a color-coded message, replacing any previous message sent with the same key.
     * Only the most recent message per key is kept visible in chat.
     *
     * @param key     a unique identifier (e.g. module name) used to find and replace the old message
     * @param message the message with {@code &} color codes
     */
    public static void sendKeyed(String key, String message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        // Ensure chat mutations always happen on the main thread
        if (!mc.isSameThread()) {
            mc.execute(() -> sendKeyed(key, message));
            return;
        }

        // Reuse a stable int ID per key so hackware$addMessage can remove the
        // previous entry by ID before inserting the replacement. This also
        // skips the combine-duplicates path (which only fires when nextId == 0).
        int id = keyedIds.computeIfAbsent(key, k -> nextKeyedId++);

        MutableComponent component = parse(message);
        ((IChatComponent) mc.gui.getChat()).hackware$addMessage(component, id);
    }

    // ── helpers ───────────────────────────────────────────────────────

    private static boolean isValidHex(String s) {
        if (s.length() != 6) return false;
        for (char c : s.toCharArray()) {
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'))) {
                return false;
            }
        }
        return true;
    }

    private static TextColor getColor(char code) {
        return switch (Character.toLowerCase(code)) {
            case '0' -> TextColor.fromRgb(0x000000);
            case '1' -> TextColor.fromRgb(0x0000AA);
            case '2' -> TextColor.fromRgb(0x00AA00);
            case '3' -> TextColor.fromRgb(0x00AAAA);
            case '4' -> TextColor.fromRgb(0xAA0000);
            case '5' -> TextColor.fromRgb(0xAA00AA);
            case '6' -> TextColor.fromRgb(0xFFAA00);
            case '7' -> TextColor.fromRgb(0xAAAAAA);
            case '8' -> TextColor.fromRgb(0x555555);
            case '9' -> TextColor.fromRgb(0x5555FF);
            case 'a' -> TextColor.fromRgb(0x55FF55);
            case 'b' -> TextColor.fromRgb(0x55FFFF);
            case 'c' -> TextColor.fromRgb(0xFF5555);
            case 'd' -> TextColor.fromRgb(0xFF55FF);
            case 'e' -> TextColor.fromRgb(0xFFFF55);
            case 'f' -> TextColor.fromRgb(0xFFFFFF);
            default -> null;
        };
    }

    private static Style getFormatting(char code, Style base) {
        return switch (Character.toLowerCase(code)) {
            case 'l' -> base.withBold(true);
            case 'o' -> base.withItalic(true);
            case 'n' -> base.withUnderlined(true);
            case 'm' -> base.withStrikethrough(true);
            case 'k' -> base.withObfuscated(true);
            default -> null;
        };
    }
}
