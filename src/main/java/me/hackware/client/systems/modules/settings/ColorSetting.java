package me.hackware.client.systems.modules.settings;

import java.util.function.BooleanSupplier;

/**
 * A setting that stores a color as an {@code int}.
 * <p>
 * By default the value is treated as RGB ({@code 0xRRGGBB}).
 * Call {@link #alpha()} to enable an opacity channel, making the
 * value RGBA ({@code 0xRRGGBBAA}).
 * <p>
 * Usage:
 * <pre>{@code
 * ColorSetting color = addSetting(new ColorSetting("Color", 0xFF0000));           // red, no alpha
 * ColorSetting glow  = addSetting(new ColorSetting("Glow", 0x00FF00).alpha());    // green, alpha enabled (defaults 0xFF)
 * }</pre>
 */
public class ColorSetting extends Setting<Integer> {

    private boolean alphaEnabled = false;
    private boolean toggleable = false;
    private boolean enabled = true;

    // ─── Rainbow ───
    private boolean rainbow = false;
    private int rainbowSpeed = 50;       // 1..200 — hue degrees per second is roughly speed * 3.6
    private int rainbowSaturation = 100; // 0..100 percent
    private int rainbowLightness = 50;   // 0..100 percent

    public ColorSetting(String name) {
        super(name);
        defaultValue(0xFFFFFF);
    }

    public ColorSetting(String name, String description) {
        super(name, description);
        defaultValue(0xFFFFFF);
    }

    public ColorSetting(String name, int defaultValue) {
        super(name);
        defaultValue(defaultValue);
    }

    public ColorSetting(String name, String description, int defaultValue) {
        super(name, description);
        defaultValue(defaultValue);
    }

    // ─── Fluent configuration ───

    /** Enables the alpha (opacity) channel. The default alpha is 0xFF (fully opaque). */
    public ColorSetting alpha() {
        this.alphaEnabled = true;
        // If the current value has no alpha component, apply full opacity
        Integer v = get();
        if (v != null && (v & 0xFF000000) == 0) {
            // Store as 0xRRGGBBAA — append 0xFF as the alpha byte
            super.defaultValue((v << 8) | 0xFF);
        }
        return this;
    }

    /** Makes this color setting toggleable (has an enabled/disabled state). */
    public ColorSetting toggleable() { this.toggleable = true; return this; }
    public ColorSetting toggleable(boolean toggleable) { this.toggleable = toggleable; return this; }

    /** Sets the default enabled state (only meaningful when toggleable). Mirrors SettingGroup's {@code defaultValue(boolean)} pattern. */
    public ColorSetting defaultEnabled(boolean enabled) { this.enabled = enabled; return this; }

    /** Sets the enabled state (only meaningful when toggleable). */
    public ColorSetting enabled(boolean enabled) { this.enabled = enabled; return this; }

    /** Sets the default alpha (0–255) when alpha is enabled. Convenience for specifying opacity without encoding it into the hex color. */
    public ColorSetting defaultAlpha(int alpha) {
        if (!alphaEnabled) alpha();
        Integer v = get();
        if (v != null) {
            // Current value is 0xRRGGBBAA — replace the AA byte
            super.defaultValue((v & 0xFFFFFF00) | (alpha & 0xFF));
        }
        return this;
    }

    @Override public ColorSetting displayName(String displayName) { super.displayName(displayName); return this; }
    @Override public ColorSetting defaultValue(Integer defaultValue) { super.defaultValue(defaultValue); return this; }
    @Override public ColorSetting description(String description) { super.description(description); return this; }
    @Override public ColorSetting group(String group) { super.group(group); return this; }
    @Override public ColorSetting visible(boolean visible) { super.visible(visible); return this; }
    @Override public ColorSetting visible(BooleanSupplier visible) { super.visible(visible); return this; }

    // ─── Toggle ───

    /** Whether this color setting can be toggled on/off. */
    public boolean isToggleable() { return toggleable; }

    /** Whether this color setting is enabled (always true when not toggleable). */
    public boolean isEnabled() { return !toggleable || enabled; }

    /** Sets the enabled state and triggers a config save. */
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        // Trigger save via setValue path
        setValue(get());
    }

    /** Toggles the enabled state. */
    public void toggle() { setEnabled(!enabled); }

    // ─── Getters ───

    /** Whether the alpha (opacity) channel is enabled. */
    public boolean isAlphaEnabled() { return alphaEnabled; }

    /** Returns the red component (0–255). */
    public int getRed() {
        if (rainbow) return (rainbowARGB() >>> 16) & 0xFF;
        int v = get();
        return alphaEnabled ? (v >>> 24) & 0xFF : (v >>> 16) & 0xFF;
    }

    /** Returns the green component (0–255). */
    public int getGreen() {
        if (rainbow) return (rainbowARGB() >>> 8) & 0xFF;
        int v = get();
        return alphaEnabled ? (v >>> 16) & 0xFF : (v >>> 8) & 0xFF;
    }

    /** Returns the blue component (0–255). */
    public int getBlue() {
        if (rainbow) return rainbowARGB() & 0xFF;
        int v = get();
        return alphaEnabled ? (v >>> 8) & 0xFF : v & 0xFF;
    }

    /** Returns the alpha component (0–255). Always 255 when alpha is disabled. */
    public int getAlpha() {
        return alphaEnabled ? get() & 0xFF : 0xFF;
    }

    /** Returns the color as Minecraft's ARGB format ({@code 0xAARRGGBB}). */
    public int toARGB() {
        if (rainbow) {
            int rgb = rainbowARGB();
            return (getAlpha() << 24) | (rgb & 0x00FFFFFF);
        }
        return (getAlpha() << 24) | (getRed() << 16) | (getGreen() << 8) | getBlue();
    }

    // ─── Rainbow API ───

    /** Whether rainbow mode is enabled. */
    public boolean isRainbow() { return rainbow; }

    /** Toggle / set the rainbow flag. Triggers a config save via setValue passthrough. */
    public void setRainbow(boolean rainbow) {
        if (this.rainbow == rainbow) return;
        this.rainbow = rainbow;
        setValue(get());
    }

    public int getRainbowSpeed()       { return rainbowSpeed; }
    public int getRainbowSaturation()  { return rainbowSaturation; }
    public int getRainbowLightness()   { return rainbowLightness; }

    public void setRainbowSpeed(int v)      { this.rainbowSpeed = Math.max(1, Math.min(200, v)); setValue(get()); }
    public void setRainbowSaturation(int v) { this.rainbowSaturation = Math.max(0, Math.min(100, v)); setValue(get()); }
    public void setRainbowLightness(int v)  { this.rainbowLightness = Math.max(0, Math.min(100, v)); setValue(get()); }

    /** Compute the current cycled rainbow color as packed 0xRRGGBB. */
    private int rainbowARGB() {
        // Hue cycles a full 360° every (36000 / speed) ms — at speed=50 that's a full cycle in 12s.
        float hue = (float) ((System.currentTimeMillis() * (long) rainbowSpeed / 100L) % 360);
        float s = rainbowSaturation / 100f;
        float l = rainbowLightness / 100f;
        return hslToRgbInternal(hue, s, l);
    }

    private static int hslToRgbInternal(float h, float s, float l) {
        float c = (1 - Math.abs(2 * l - 1)) * s;
        float hPrime = (((h % 360) + 360) % 360) / 60f;
        float x = c * (1 - Math.abs(hPrime % 2 - 1));
        float r1, g1, b1;
        if (hPrime < 1)      { r1 = c; g1 = x; b1 = 0; }
        else if (hPrime < 2) { r1 = x; g1 = c; b1 = 0; }
        else if (hPrime < 3) { r1 = 0; g1 = c; b1 = x; }
        else if (hPrime < 4) { r1 = 0; g1 = x; b1 = c; }
        else if (hPrime < 5) { r1 = x; g1 = 0; b1 = c; }
        else                 { r1 = c; g1 = 0; b1 = x; }
        float m = l - c / 2;
        int r = Math.max(0, Math.min(255, Math.round((r1 + m) * 255)));
        int g = Math.max(0, Math.min(255, Math.round((g1 + m) * 255)));
        int b = Math.max(0, Math.min(255, Math.round((b1 + m) * 255)));
        return (r << 16) | (g << 8) | b;
    }
}
