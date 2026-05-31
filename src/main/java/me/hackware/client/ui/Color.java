package me.hackware.client.ui;

/**
 * Color utility for converting RGBA (0xRRGGBBAA) to Minecraft's ARGB (0xAARRGGBB).
 * If the upper byte is zero and the value is non-zero, alpha was omitted — defaults to 0xFF.
 */
public final class Color {

    private Color() {}

    /**
     * Convert a color from 0xRRGGBBAA (or 0xRRGGBB with implied full opacity) to 0xAARRGGBB.
     */
    public static int rgba(int color) {
        // If upper byte is empty and color isn't fully transparent black, alpha was omitted
        if ((color & 0xFF000000) == 0 && color != 0) {
            return 0xFF000000 | color;
        }
        // 0xRRGGBBAA → 0xAARRGGBB
        int a = color & 0xFF;
        int rgb = (color >>> 8) & 0x00FFFFFF;
        return (a << 24) | rgb;
    }
}
