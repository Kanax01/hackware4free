package me.hackware.client.systems.modules;

import me.hackware.client.BuildConstants;

public enum Category {
    COMBAT("Combat", 0xef4444ff),
    MOVEMENT("Movement", 0x0ea5e9ff),
    PLAYER("Player", 0xeab308ff),
    RENDER("Render", 0x8b5cf6ff),
    UTILITY("Utility", 0x10b981ff),
    WORLD("World", 0xd946efff),
    CLIENT("Client", 0x64748bff),
    FUN("Fun", 0xff69b4ff, true),
    DEBUG("Debug", 0x22d3eeff, true);

    private final String displayName;
    private final int color; // RRGGBBAA
    private final boolean hiddenByDefault;
    private boolean unlocked = false;
    /** ARGB override applied by {@code ClickGui} module; Integer.MIN_VALUE = no override. */
    private int colorOverrideArgb = Integer.MIN_VALUE;

    Category(String displayName, int color) {
        this(displayName, color, false);
    }

    Category(String displayName, int color, boolean hiddenByDefault) {
        this.displayName = displayName;
        this.color = color;
        this.hiddenByDefault = hiddenByDefault;
    }

    public String getDisplayName() { return displayName; }
    /** Returns color in ARGB format for Minecraft rendering. Honors {@link #setColorOverride(int)}. */
    public int getColor() {
        if (colorOverrideArgb != Integer.MIN_VALUE) return colorOverrideArgb;
        return (color >>> 8) | ((color & 0xFF) << 24);
    }
    /** Returns the 6-digit RGB hex string (e.g. "FF5555") for use in {@code &#RRGGBB} color codes. */
    public String getHexColor() {
        int rgb = (colorOverrideArgb != Integer.MIN_VALUE)
            ? (colorOverrideArgb & 0xFFFFFF)
            : ((color >>> 8) & 0xFFFFFF);
        return String.format("%06X", rgb);
    }
    /** Default ARGB color (ignores override) — used by the ClickGui module to seed its color picker. */
    public int getDefaultColor() { return (color >>> 8) | ((color & 0xFF) << 24); }
    /** Apply a runtime ARGB color override (e.g. from the ClickGui module). */
    public void setColorOverride(int argb) { this.colorOverrideArgb = argb; }
    /** Remove any runtime color override; revert to the compiled default. */
    public void clearColorOverride() { this.colorOverrideArgb = Integer.MIN_VALUE; }

    public boolean isHiddenByDefault() { return hiddenByDefault; }
    public boolean isUnlocked() {
        if (this == DEBUG) return BuildConstants.DEV_BUILD;
        return !hiddenByDefault || unlocked;
    }
    public void setUnlocked(boolean unlocked) { this.unlocked = unlocked; }
}
