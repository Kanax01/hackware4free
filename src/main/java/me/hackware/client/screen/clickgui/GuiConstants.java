package me.hackware.client.screen.clickgui;

import net.minecraft.client.Minecraft;

/**
 * Shared constants and enums for the ClickGUI system.
 */
public final class GuiConstants {

    private GuiConstants() {}

    // ─── Dimensions ───
    public static int PANEL_WIDTH = 128;
    public static int HEADER_HEIGHT = 16;
    public static int MODULE_HEIGHT = 14;
    public static int SETTING_HEIGHT = 14;
    public static int PANEL_GAP = 4;
    public static int INDENT_WIDTH = 5;

    // ─── Tab bar ───
    public static int TAB_HEIGHT = 22;
    public static int TAB_PADDING_H = 10;
    public static int TAB_BAR_BG = 0xC0101010;
    public static int TAB_HOVER_BG = 0x20FFFFFF;
    public static int TAB_ACCENT = 0xFFFF0080;
    public static final String[] TABS = {"Modules", "HUD Editor", "Relations",  "Client", "Macros", "Profiles", "Kits"};
    public static final int TAB_MODULES = 0;
    public static final int TAB_HUD_EDITOR = 1;
    public static final int TAB_CLIENT = 2;
    public static final int TAB_RELATIONS = 3;
    public static final int TAB_MACROS = 4;
    public static final int TAB_PROFILES = 5;
    public static final int TAB_KITS = 6;
    public static final int TAB_DEBUG = 7;
    public static final int TAB_BAR_REVEAL_ZONE = 1;

    // ─── Colors (ARGB) ───
    public static int BG_OVERLAY = 0x66000000;
    public static int PANEL_BG = 0xE0111111;
    public static int MODULE_BG = 0xE00D0D0D;
    public static int SETTING_BG = 0x400D0D0D;
    public static int MODULE_HOVER_BG = 0x30FFFFFF;
    public static int DIM_OVERLAY_BASE = 0x70000000;
    public static int TEXT_WHITE = 0xFFFFFFFF;
    public static int TEXT_GRAY = 0xFFAAAAAA;
    public static int TEXT_DARK_GRAY = 0xFF555555;
    public static final String RESET_ICON = "\u2715";
    public static final String SETTINGS_ICON = "\u2699";
    public static int SETTINGS_ICON_SIZE = 22;

    // ─── Color picker ───
    public static int PICKER_PAD = 2;
    public static int PICKER_SV_HEIGHT = 60;
    public static int PICKER_BAR_HEIGHT = 7;
    public static int PICKER_BAR_GAP = 2;

    // ─── Search ───
    public static int SEARCH_BAR_HEIGHT = 16;
    public static boolean SEARCH_ENABLED = true;

    // ─── Panel blur ───
    public static boolean PANEL_BLUR = false;
    public static int PANEL_BLUR_MARGIN = 2;

    // ─── Category panel outline glow ───
    public static boolean PANEL_OUTLINE_GLOW = false;
    public static int PANEL_OUTLINE_GLOW_RADIUS = 6;
    public static int PANEL_OUTLINE_GLOW_ALPHA = 0x55;

    // ─── Enabled-module effects ───
    public static boolean ENABLED_HIGHLIGHTS = true;
    public static int ENABLED_TINT_ALPHA = 0x38;
    public static boolean ENABLED_LEFT_BAR = true;
    public static int ENABLED_LEFT_BAR_WIDTH = 1;
    public static boolean ENABLED_BORDER = false;
    public static int ENABLED_BORDER_ALPHA = 0xB0;

    // ─── Behavior ───
    public static boolean HOVER_OVERLAYS = true;

    // ─── Spotlight ───
    public static final long SPOTLIGHT_GRACE_NS = 50_000_000L;

    // ─── Enums ───
    public enum ColorPickerMode { HEX, RGB, HSL, RAINBOW }
    public enum ColorPickerDrag { SV, HUE, CONTROL }

    public static float getFixedUiScale(Minecraft minecraft) {
        if (minecraft == null) return 1.0f;
        double guiScale = minecraft.getWindow().getGuiScale();
        return guiScale <= 2.0 ? 1.0f : (float) (2.0 / guiScale);
    }

    public static int scaleForFixedUi(Minecraft minecraft, int value) {
        return Math.max(1, Math.round(value * getFixedUiScale(minecraft)));
    }

    public static int getTabBarHeight(Minecraft minecraft) {
        return scaleForFixedUi(minecraft, TAB_HEIGHT);
    }
}
