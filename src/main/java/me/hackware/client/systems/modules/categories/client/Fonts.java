package me.hackware.client.systems.modules.categories.client;

import me.hackware.api.font.FontRenderer;
import me.hackware.client.mixin.FontAccessor;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.FormattedCharSequence;

import java.awt.*;
import java.util.*;
import java.util.List;

/**
 * Custom font module — replaces all client &amp; chat text with a system TrueType font.
 */
public class Fonts extends Module {

    private static final Minecraft mc = Minecraft.getInstance();
    private static Fonts INSTANCE;

    public static Fonts get() { return INSTANCE; }

    // ─── System fonts cache ───────────────────────────────────

    private static List<String> systemFonts;

    private static List<String> getSystemFonts() {
        if (systemFonts == null) {
            String[] names = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
            List<String> list = new ArrayList<>(Arrays.asList(names));
            list.sort(String.CASE_INSENSITIVE_ORDER);
            systemFonts = list;
        }
        return systemFonts;
    }

    // ─── Settings ─────────────────────────────────────────────

    public enum FontStyle { Plain, Bold, Italic, BoldItalic }

    public final ListSetting<String> fontFamily = addSettings(
            new ListSetting<String>("Font")
                    .description("System font family.")
                    .options(getSystemFonts())
                    .nameMapper(s -> s)
                    .idMapper(s -> s)
                    .limit(1)
                    .defaultValue(new LinkedHashSet<>(Set.of("Tahoma"))));

    public final NumberSetting<Float> fontSize = addSettings(
            new NumberSetting<>("Size", "Font size in points.", 9.0f)
                    .range(4.0f, 48.0f).step(0.5f));

    public final EnumSetting<FontStyle> fontStyle = addSettings(
            new EnumSetting<>("Style", "Font weight / style.", FontStyle.Plain));

    public final NumberSetting<Float> shadowOffset = addSettings(
            new NumberSetting<>("Shadow Offset", "Distance of drop-shadow.", 0.5f)
                    .range(-2.0f, 2.0f).step(0.1f));

    public final BooleanSetting glow = addSettings(
            new BooleanSetting("Glow", "Soft halo behind every glyph; inherits per-character color.", false));

    public final NumberSetting<Float> glowRadius = addSettings(
            new NumberSetting<>("Glow Radius", "Halo size in GUI pixels.", 1.5f)
                    .range(0.5f, 6.0f).step(0.1f));

    public final NumberSetting<Float> glowStrength = addSettings(
            new NumberSetting<>("Glow Strength", "Halo opacity multiplier.", 0.55f)
                    .range(0.05f, 2.0f).step(0.05f));

    public final BooleanSetting global = addSettings(
            new BooleanSetting("Global", "Override all Minecraft text (HUD, chat, menus).", false));

    // ─── Font renderer state ──────────────────────────────────

    private static volatile FontRenderer fontRenderer;

    public Fonts() {
        super("Fonts", "Custom TrueType font rendering.", Category.CLIENT);
        INSTANCE = this;

        Runnable rebuild = this::rebuildFontRenderer;
        fontFamily.onSelectionChanged(rebuild);
        fontSize.onChanged(rebuild);
        fontStyle.onChanged(rebuild);
        global.onChanged(rebuild);
    }

    @Override
    protected void onEnable() {
        rebuildFontRenderer();
    }

    @Override
    protected void onDisable() {
        FontRenderer old = fontRenderer;
        fontRenderer = null;
        if (old != null) old.close();
        restoreVanillaLineHeight();
    }

    // ─── Static helpers for mixins / render hooks ─────────────

    /** Returns true when the custom font should replace all MC text. */
    public static boolean isGlobal() {
        Fonts f = INSTANCE;
        return f != null && f.isEnabled() && f.global.get() && renderer() != null;
    }

    /** Returns the active custom font renderer, or null if disabled. */
    public static FontRenderer renderer() {
        // Lazy init: if the module is enabled but the renderer wasn't built yet
        // (e.g. window was null during config load), build it now.
        if (fontRenderer == null && INSTANCE != null && INSTANCE.isEnabled() && mc.getWindow() != null) {
            INSTANCE.rebuildFontRenderer();
        }
        return fontRenderer;
    }

    /** Returns the selected font family name, or "Tahoma" if none selected. */
    public String getSelectedFontName() {
        Set<String> selected = fontFamily.getSelected();
        return selected.isEmpty() ? "Tahoma" : selected.iterator().next();
    }

    public float getShadowOffset() {
        return shadowOffset.get();
    }

    public static boolean isGlowEnabled() {
        return hudPassActive && INSTANCE != null && INSTANCE.isEnabled() && INSTANCE.glow.get();
    }

    // HUD-only glow gate: HudManager flips this on around its render pass so
    // glow doesn't fire for ClickGUI / vanilla screens (it's expensive: rings×8 extra
    // blits per string, which lagged out the ClickGUI when applied globally).
    private static volatile boolean hudPassActive = false;

    public static void beginHudPass() { hudPassActive = true; }
    public static void endHudPass() { hudPassActive = false; }

    // Per-pass override (e.g. Chat module's CustomFont) — forces the custom font
    // renderer on for the duration of a specific draw call without enabling Global.
    // Reference-counted so nested scopes don't break each other.
    private static final java.util.concurrent.atomic.AtomicInteger forceActiveDepth = new java.util.concurrent.atomic.AtomicInteger(0);
    public static void beginForceActive() { forceActiveDepth.incrementAndGet(); }
    public static void endForceActive() { forceActiveDepth.decrementAndGet(); }
    /** True when a Force-Active scope is open and the renderer is ready. */
    public static boolean isForceActive() {
        if (forceActiveDepth.get() <= 0) return false;
        Fonts f = INSTANCE;
        return f != null && f.isEnabled() && renderer() != null;
    }

    public static float getGlowRadius() {
        return INSTANCE != null ? INSTANCE.glowRadius.get() : 0f;
    }

    public static float getGlowStrength() {
        return INSTANCE != null ? INSTANCE.glowStrength.get() : 0f;
    }

    // ─── Drawing utilities (used by mixins and ClientTab) ─────

    public static void drawStringWithShadow(GuiGraphics graphics, String text, float x, float y, int color) {
        FontRenderer fr = fontRenderer;
        if (fr == null) return;
        if (isGlowEnabled()) {
            fr.drawStringGlow(graphics, text, x, y, color, getGlowRadius(), getGlowStrength());
        }
        float so = INSTANCE != null ? INSTANCE.getShadowOffset() : 0.5f;
        fr.drawString(graphics, text, x + so, y + so, color, true);
        fr.drawString(graphics, text, x, y, color, false);
    }

    public static void drawText(GuiGraphics graphics, String text, float x, float y, int color) {
        FontRenderer fr = fontRenderer;
        if (fr == null) return;
        if (isGlowEnabled()) {
            fr.drawStringGlow(graphics, text, x, y, color, getGlowRadius(), getGlowStrength());
        }
        fr.drawString(graphics, text, x, y, color, false);
    }

    public static void drawText(GuiGraphics graphics, FormattedCharSequence text, float x, float y, int color, boolean shadow) {
        FontRenderer fr = fontRenderer;
        if (fr == null) return;
        if (isGlowEnabled()) {
            fr.drawTextGlow(graphics, text, x, y, color, getGlowRadius(), getGlowStrength());
        }
        if (shadow) {
            float so = INSTANCE != null ? INSTANCE.getShadowOffset() : 0.5f;
            fr.drawText(graphics, text, x + so, y + so, color, true);
        }
        fr.drawText(graphics, text, x, y, color, false);
    }

    public static int getWidth(String text) {
        FontRenderer fr = fontRenderer;
        if (fr != null) return (int) fr.getTextWidth(text);
        return mc.font.width(text);
    }

    public static int getWidth(FormattedCharSequence text) {
        FontRenderer fr = fontRenderer;
        if (fr != null) return (int) fr.getTextWidth(text);
        return mc.font.width(text);
    }

    public static float getHeight() {
        FontRenderer fr = fontRenderer;
        if (fr != null) return fr.getHeight();
        return mc.font.lineHeight;
    }

    // ─── Internal ─────────────────────────────────────────────

    private void rebuildFontRenderer() {
        FontRenderer old = fontRenderer;
        fontRenderer = null;
        if (old != null) old.close();

        if (!isEnabled()) return;
        // Window not ready yet (config load during init) — skip, drawText() re-inits on first use
        if (mc.getWindow() == null) return;

        String familyName = getSelectedFontName();

        int awtStyle = switch (fontStyle.get()) {
            case Bold       -> java.awt.Font.BOLD;
            case Italic     -> java.awt.Font.ITALIC;
            case BoldItalic -> java.awt.Font.BOLD | java.awt.Font.ITALIC;
            default         -> java.awt.Font.PLAIN;
        };

        // Build at 1pt and let FontRenderer scale via deriveFont(sizePx * multiplier) so
        // fractional sizes (e.g. 9.5) are preserved instead of being truncated by intValue().
        java.awt.Font awtFont = new java.awt.Font(familyName, awtStyle, 1);
        fontRenderer = new FontRenderer(new java.awt.Font[]{awtFont}, fontSize.get() / 2.0f);

        // Keep all vanilla layout (everywhere reading mc.font.lineHeight) tight to the
        // actual rendered glyph height so HUD elements don't reserve vanilla bitmap-font
        // spacing for a (typically shorter) AWT TrueType font.
        if (global.get() && mc.font != null) {
            ((FontAccessor) mc.font).hackware$setLineHeight(Math.max(1, (int) Math.ceil(fontRenderer.getHeight())));
        } else {
            restoreVanillaLineHeight();
        }
    }

    private static final int VANILLA_LINE_HEIGHT = 9;

    private static void restoreVanillaLineHeight() {
        if (mc.font != null) {
            ((FontAccessor) mc.font).hackware$setLineHeight(VANILLA_LINE_HEIGHT);
        }
    }
}
