package me.hackware.client.systems.modules.categories.client;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.screen.clickgui.GuiConstants;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import org.lwjgl.glfw.GLFW;

/**
 * ClickGui — host for the editable ClickGUI open keybind plus appearance
 * customization (colors, dimensions, paddings).
 * <p>
 * The module does NOT open or close the GUI itself; it just owns the
 * configurable keybind value. {@code HackwareClient}'s tick handler reads
 * {@link #openKey} via {@code InputTracker} and dispatches the open call.
 * Animation / spotlight / scale / smooth-scroll toggles live in the Client
 * tab and are intentionally not duplicated here.
 */
public class ClickGui extends Module {

    private static ClickGui INSTANCE;

    public static ClickGui get() {
        return INSTANCE;
    }

    // ─── Keybind (read by HackwareClient; the module is not responsible for opening) ───
    public final KeybindSetting openKey = addSettings(
            new KeybindSetting("Open Key", "Key that opens the ClickGUI.", GLFW.GLFW_KEY_RIGHT_SHIFT));

    // ─── Dimensions ───
    private final SettingGroup dimensions = addSettings(new SettingGroup("Dimensions", "Panel / module / setting sizes."));
    public final NumberSetting<Integer> panelWidth = dimensions.addSettings(
            new NumberSetting<>("Panel Width", "Width of each category panel.", 128).min(95).max(240).step(1));
    public final NumberSetting<Integer> headerHeight = dimensions.addSettings(
            new NumberSetting<>("Header Height", "Height of the category header bar.", 16).min(10).max(32).step(1));
    public final NumberSetting<Integer> moduleHeight = dimensions.addSettings(
            new NumberSetting<>("Module Height", "Height of each module row.", 14).min(8).max(28).step(1));
    public final NumberSetting<Integer> settingHeight = dimensions.addSettings(
            new NumberSetting<>("Setting Height", "Height of each setting row.", 14).min(8).max(28).step(1));
    public final NumberSetting<Integer> panelGap = dimensions.addSettings(
            new NumberSetting<>("Panel Gap", "Horizontal gap between panels when snapped.", 4).min(0).max(20).step(1));
    public final NumberSetting<Integer> indentWidth = dimensions.addSettings(
            new NumberSetting<>("Indent Width", "Indent width for nested settings.", 5).min(0).max(20).step(1));
    public final NumberSetting<Integer> searchBarHeight = dimensions.addSettings(
            new NumberSetting<>("Search Bar Height", "Height of the search input.", 16).min(10).max(32).step(1));

    // ─── Tab bar ───
    private final SettingGroup tabBar = addSettings(new SettingGroup("Tab Bar", "Top tab bar appearance."));
    public final NumberSetting<Integer> tabHeight = tabBar.addSettings(
            new NumberSetting<>("Tab Height", "Height of the tab bar.", 22).min(14).max(40).step(1));
    public final NumberSetting<Integer> tabPadding = tabBar.addSettings(
            new NumberSetting<>("Tab Padding", "Horizontal padding inside each tab.", 10).min(2).max(30).step(1));
    public final ColorSetting tabBarBg = tabBar.addSettings(
            new ColorSetting("Tab Bar Background", "Tab bar background.", 0x101010).alpha().defaultAlpha(0xC0));
    public final ColorSetting tabHoverBg = tabBar.addSettings(
            new ColorSetting("Tab Hover", "Tab hover background.", 0xFFFFFF).alpha().defaultAlpha(0x20));
    public final ColorSetting tabAccent = tabBar.addSettings(
            new ColorSetting("Tab Accent", "Active-tab underline / accent color.", 0xFF0080).alpha().defaultAlpha(0xFF));

    // ─── Colors ───
    private final SettingGroup colors = addSettings(new SettingGroup("Colors", "Panel, module and text colors."));
    public final ColorSetting bgOverlay = colors.addSettings(
            new ColorSetting("Background Overlay", "Dim behind the whole GUI.", 0x000000).alpha().defaultAlpha(0x66));
    public final ColorSetting panelBg = colors.addSettings(
            new ColorSetting("Panel Background", "Category panel background.", 0x111111).alpha().defaultAlpha(0xE0));
    public final ColorSetting moduleBg = colors.addSettings(
            new ColorSetting("Module Background", "Module row background.", 0x0D0D0D).alpha().defaultAlpha(0xE0));
    public final ColorSetting settingBg = colors.addSettings(
            new ColorSetting("Setting Background", "Setting row background.", 0x0D0D0D).alpha().defaultAlpha(0x40));
    public final ColorSetting moduleHoverBg = colors.addSettings(
            new ColorSetting("Module Hover", "Module row hover overlay.", 0xFFFFFF).alpha().defaultAlpha(0x30));
    public final ColorSetting dimOverlay = colors.addSettings(
            new ColorSetting("Dim Overlay", "Spotlight dim layer base color.", 0x000000).alpha().defaultAlpha(0x70));
    public final ColorSetting textPrimary = colors.addSettings(
            new ColorSetting("Text Primary", "Primary text color.", 0xFFFFFF).alpha().defaultAlpha(0xFF));
    public final ColorSetting textSecondary = colors.addSettings(
            new ColorSetting("Text Secondary", "Secondary / dimmed text color.", 0xAAAAAA).alpha().defaultAlpha(0xFF));
    public final ColorSetting textTertiary = colors.addSettings(
            new ColorSetting("Text Tertiary", "Disabled / muted text color.", 0x555555).alpha().defaultAlpha(0xFF));

    // ─── Color picker ───
    private final SettingGroup picker = addSettings(new SettingGroup("Color Picker", "Color picker sizing."));
    public final NumberSetting<Integer> pickerPad = picker.addSettings(
            new NumberSetting<>("Picker Padding", "Inner padding of the color picker.", 2).min(0).max(10).step(1));
    public final NumberSetting<Integer> pickerSvHeight = picker.addSettings(
            new NumberSetting<>("Saturation/Value Height", "Height of the SV square.", 60).min(30).max(120).step(1));
    public final NumberSetting<Integer> pickerBarHeight = picker.addSettings(
            new NumberSetting<>("Bar Height", "Height of hue / alpha bars.", 7).min(3).max(20).step(1));
    public final NumberSetting<Integer> pickerBarGap = picker.addSettings(
            new NumberSetting<>("Bar Gap", "Gap between picker bars.", 2).min(0).max(10).step(1));
    public final NumberSetting<Integer> settingsIconSize = picker.addSettings(
            new NumberSetting<>("Settings Icon Size", "Size of the gear icon in headers.", 22).min(10).max(40).step(1));

    // ─── Panel blur ───
    private final SettingGroup panelBlur = addSettings(
            new SettingGroup("Panel Blur", "Blur only the rectangles behind category panels.")
                    .toggleable().defaultValue(false));
    public final NumberSetting<Integer> panelBlurMargin = panelBlur.addSettings(
            new NumberSetting<>("Blur Margin", "Extra pixels to blur outside each category panel.", 2)
                    .min(0).max(12).step(1));

    // ─── Category panel outline glow ───
    private final SettingGroup panelOutlineGlow = addSettings(
            new SettingGroup("Panel Outline Glow", "Soft category-colored glow around each category panel outline.")
                    .toggleable().defaultValue(false));
    public final NumberSetting<Integer> panelOutlineGlowRadius = panelOutlineGlow.addSettings(
            new NumberSetting<>("Glow Radius", "How far the category panel outline glow spreads.", 6)
                    .min(0).max(24).step(1));
    public final NumberSetting<Integer> panelOutlineGlowAlpha = panelOutlineGlow.addSettings(
            new NumberSetting<>("Glow Alpha", "Maximum alpha used by the category panel outline glow.", 0x55)
                    .min(0).max(0xFF).step(1));

    // ─── Enabled module highlight (tint + optional accents) ───
    private final SettingGroup enabledHighlights = addSettings(
            new SettingGroup("Enabled Modules", "How enabled module rows are highlighted.")
                    .toggleable().defaultValue(true));
    public final NumberSetting<Integer> enabledTintAlpha = enabledHighlights.addSettings(
            new NumberSetting<>("Tint Alpha", "Strength of the category color tint on enabled modules.", 0x38)
                    .min(0).max(0xFF).step(1));
    public final BooleanSetting enabledLeftBar = enabledHighlights.addSettings(
            new BooleanSetting("Left Accent Bar", "Show a vertical category-colored bar on the left edge.", true));
    public final NumberSetting<Integer> enabledLeftBarWidth = enabledHighlights.addSettings(
            new NumberSetting<>("Left Bar Width", "Width of the left accent bar in pixels.", 1).min(1).max(4).step(1));
    public final BooleanSetting enabledBorder = enabledHighlights.addSettings(
            new BooleanSetting("Outline Border", "Draw a 1px category-colored outline around enabled modules.", false));
    public final NumberSetting<Integer> enabledBorderAlpha = enabledHighlights.addSettings(
            new NumberSetting<>("Outline Alpha", "Alpha of the outline border.", 0xB0).min(0).max(0xFF).step(1));

    // ─── Behavior ───
    private final SettingGroup behavior = addSettings(new SettingGroup("Behavior", "Hover & search behavior."));
    public final BooleanSetting hoverOverlays = behavior.addSettings(
            new BooleanSetting("Hover Overlays", "Show hover-highlight overlays on modules and settings.", true));
    public final BooleanSetting searchEnabled = behavior.addSettings(
            new BooleanSetting("Search (Ctrl+F)", "Enable the Ctrl+F search bar inside the modules tab.", true));

    // ─── Per-category colors (header / accent color for each module category) ───
    private final SettingGroup categoryColors = addSettings(
            new SettingGroup("Category Colors", "Header / accent color for each module category."));
    /** Indexed by {@link Category#ordinal()}. */
    public final ColorSetting[] categoryColorSettings = new ColorSetting[Category.values().length];

    {
        for (Category cat : Category.values()) {
            int defArgb = cat.getDefaultColor();
            int defRgb = defArgb & 0xFFFFFF;
            int defA = (defArgb >>> 24) & 0xFF;
            ColorSetting cs = categoryColors.addSettings(
                    new ColorSetting(cat.getDisplayName(),
                            "Header color for the " + cat.getDisplayName() + " category.",
                            defRgb)
                            .alpha()
                            .defaultAlpha(defA));
            categoryColorSettings[cat.ordinal()] = cs;
        }
    }

    public ClickGui() {
        super("ClickGui", "Customize the ClickGUI appearance and open keybind.", Category.CLIENT);
        INSTANCE = this;
        wireToConstants();
        applyToConstants();
    }

    @Override
    public boolean isAlwaysEnabled() {
        return true;
    }

    /** Wire every visual setting so a change immediately repushes the value into {@link GuiConstants}. */
    private void wireToConstants() {
        panelWidth.onChanged(this::applyToConstants);
        headerHeight.onChanged(this::applyToConstants);
        moduleHeight.onChanged(this::applyToConstants);
        settingHeight.onChanged(this::applyToConstants);
        panelGap.onChanged(this::applyToConstants);
        indentWidth.onChanged(this::applyToConstants);
        searchBarHeight.onChanged(this::applyToConstants);
        tabHeight.onChanged(this::applyToConstants);
        tabPadding.onChanged(this::applyToConstants);
        tabBarBg.onChanged(this::applyToConstants);
        tabHoverBg.onChanged(this::applyToConstants);
        tabAccent.onChanged(this::applyToConstants);
        bgOverlay.onChanged(this::applyToConstants);
        panelBg.onChanged(this::applyToConstants);
        moduleBg.onChanged(this::applyToConstants);
        settingBg.onChanged(this::applyToConstants);
        moduleHoverBg.onChanged(this::applyToConstants);
        dimOverlay.onChanged(this::applyToConstants);
        textPrimary.onChanged(this::applyToConstants);
        textSecondary.onChanged(this::applyToConstants);
        textTertiary.onChanged(this::applyToConstants);
        pickerPad.onChanged(this::applyToConstants);
        pickerSvHeight.onChanged(this::applyToConstants);
        pickerBarHeight.onChanged(this::applyToConstants);
        pickerBarGap.onChanged(this::applyToConstants);
        settingsIconSize.onChanged(this::applyToConstants);
        panelBlur.onChanged(this::applyToConstants);
        panelBlurMargin.onChanged(this::applyToConstants);
        panelOutlineGlow.onChanged(this::applyToConstants);
        panelOutlineGlowRadius.onChanged(this::applyToConstants);
        panelOutlineGlowAlpha.onChanged(this::applyToConstants);
        enabledHighlights.onChanged(this::applyToConstants);
        enabledTintAlpha.onChanged(this::applyToConstants);
        enabledLeftBar.onChanged(this::applyToConstants);
        enabledLeftBarWidth.onChanged(this::applyToConstants);
        enabledBorder.onChanged(this::applyToConstants);
        enabledBorderAlpha.onChanged(this::applyToConstants);
        hoverOverlays.onChanged(this::applyToConstants);
        searchEnabled.onChanged(this::applyToConstants);
        for (ColorSetting cs : categoryColorSettings) {
            cs.onChanged(this::applyToConstants);
        }
    }

    /** Copy current setting values into the live {@link GuiConstants} fields. */
    public void applyToConstants() {
        GuiConstants.PANEL_WIDTH = panelWidth.get();
        GuiConstants.HEADER_HEIGHT = headerHeight.get();
        GuiConstants.MODULE_HEIGHT = moduleHeight.get();
        GuiConstants.SETTING_HEIGHT = settingHeight.get();
        GuiConstants.PANEL_GAP = panelGap.get();
        GuiConstants.INDENT_WIDTH = indentWidth.get();
        GuiConstants.SEARCH_BAR_HEIGHT = searchBarHeight.get();

        GuiConstants.TAB_HEIGHT = tabHeight.get();
        GuiConstants.TAB_PADDING_H = tabPadding.get();
        GuiConstants.TAB_BAR_BG = tabBarBg.toARGB();
        GuiConstants.TAB_HOVER_BG = tabHoverBg.toARGB();
        GuiConstants.TAB_ACCENT = tabAccent.toARGB();

        GuiConstants.BG_OVERLAY = bgOverlay.toARGB();
        GuiConstants.PANEL_BG = panelBg.toARGB();
        GuiConstants.MODULE_BG = moduleBg.toARGB();
        GuiConstants.SETTING_BG = settingBg.toARGB();
        GuiConstants.MODULE_HOVER_BG = hoverOverlays.get() ? moduleHoverBg.toARGB() : 0;
        GuiConstants.DIM_OVERLAY_BASE = dimOverlay.toARGB();
        GuiConstants.TEXT_WHITE = textPrimary.toARGB();
        GuiConstants.TEXT_GRAY = textSecondary.toARGB();
        GuiConstants.TEXT_DARK_GRAY = textTertiary.toARGB();

        GuiConstants.PICKER_PAD = pickerPad.get();
        GuiConstants.PICKER_SV_HEIGHT = pickerSvHeight.get();
        GuiConstants.PICKER_BAR_HEIGHT = pickerBarHeight.get();
        GuiConstants.PICKER_BAR_GAP = pickerBarGap.get();
        GuiConstants.SETTINGS_ICON_SIZE = settingsIconSize.get();

        GuiConstants.PANEL_BLUR = panelBlur.get();
        GuiConstants.PANEL_BLUR_MARGIN = panelBlurMargin.get();
        GuiConstants.PANEL_OUTLINE_GLOW = panelOutlineGlow.get();
        GuiConstants.PANEL_OUTLINE_GLOW_RADIUS = panelOutlineGlowRadius.get();
        GuiConstants.PANEL_OUTLINE_GLOW_ALPHA = panelOutlineGlowAlpha.get();

        GuiConstants.ENABLED_HIGHLIGHTS = enabledHighlights.get();
        GuiConstants.ENABLED_TINT_ALPHA = enabledTintAlpha.get();
        GuiConstants.ENABLED_LEFT_BAR = enabledLeftBar.get();
        GuiConstants.ENABLED_LEFT_BAR_WIDTH = enabledLeftBarWidth.get();
        GuiConstants.ENABLED_BORDER = enabledBorder.get();
        GuiConstants.ENABLED_BORDER_ALPHA = enabledBorderAlpha.get();
        GuiConstants.HOVER_OVERLAYS = hoverOverlays.get();
        GuiConstants.SEARCH_ENABLED = searchEnabled.get();

        // Per-category color overrides
        for (Category cat : Category.values()) {
            ColorSetting cs = categoryColorSettings[cat.ordinal()];
            if (cs == null) continue;
            cat.setColorOverride(cs.toARGB());
        }
    }

    /**
     * Re-apply on every tick so {@link ColorSetting#isRainbow() rainbow} colors
     * cycle live inside both {@link GuiConstants} and {@link Category} overrides.
     * Without this, the cached int values would stay frozen at the last
     * non-rainbow color since rainbow mode never fires {@code onChanged}.
     */
    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (anyRainbowActive()) {
            applyToConstants();
        }
    }

    private boolean anyRainbowActive() {
        if (tabBarBg.isRainbow() || tabHoverBg.isRainbow() || tabAccent.isRainbow()) return true;
        if (bgOverlay.isRainbow() || panelBg.isRainbow() || moduleBg.isRainbow()
                || settingBg.isRainbow() || moduleHoverBg.isRainbow() || dimOverlay.isRainbow()
                || textPrimary.isRainbow() || textSecondary.isRainbow() || textTertiary.isRainbow()) return true;
        for (ColorSetting cs : categoryColorSettings) {
            if (cs != null && cs.isRainbow()) return true;
        }
        return false;
    }

    /**
     * Reset every setting on this module to its compiled default value, then
     * re-push the values into {@link GuiConstants} and clear category color overrides.
     * Used by the {@code .clickgui reset} command.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void resetAll() {
        for (me.hackware.client.systems.modules.settings.Setting<?> s : getSettings()) {
            resetSettingRecursive(s);
        }
        for (Category cat : Category.values()) cat.clearColorOverride();
        applyToConstants();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void resetSettingRecursive(me.hackware.client.systems.modules.settings.Setting<?> s) {
        ((me.hackware.client.systems.modules.settings.Setting) s)
                .setValue(s.getDefaultValue());
        if (s instanceof SettingGroup g) {
            for (me.hackware.client.systems.modules.settings.Setting<?> child : g.getChildren()) {
                resetSettingRecursive(child);
            }
        }
    }
}
