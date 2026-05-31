package me.hackware.client.screen.clickgui.hud.elements;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.EnumNames;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Base class for list-style HUD elements (potion timers, entity radar, item radar, visual range).
 * Provides shared settings, config persistence helpers, editor state management, and utilities.
 */
public abstract class ListHud extends HudElement {

    // ─── Padding (matches TextHudElement) ───

    protected static final int PAD_H = 1;
    protected static final int PAD_V = 1;

    // ─── Enums ───

    public enum IconPosition {
        BEFORE("BEFORE"), AFTER("AFTER");
        private final String displayName;
        IconPosition(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }
    public enum Alignment {
        AUTO("AUTO"), LEFT("LEFT"), CENTER("CENTER"), RIGHT("RIGHT");
        private final String displayName;
        Alignment(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Shared settings ───

    protected boolean showTitle = false;
    protected String titleTemplate = "";
    protected int lineGap = 0;
    protected Alignment alignment = Alignment.AUTO;
    protected int itemIndent = 0;
    protected boolean showIcons = false;
    protected IconPosition iconPosition = IconPosition.BEFORE;
    protected int iconSize = 16;
    protected int iconSpacing = 2;
    protected boolean inEditor = false;

    protected ListHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
    }

    // ─── Config persistence helpers ───

    protected String key(String name) { return "hud." + id + "." + name; }

    protected <E extends Enum<E>> E loadEnum(ConfigManager cfg, String name, Class<E> cls, E def) {
        Object val = cfg.getHudSetting(key(name), null);
        if (val instanceof String s) {
            E result = EnumNames.fromName(cls, s);
            if (result != null) return result;
        }
        return def;
    }

    protected boolean loadBool(ConfigManager cfg, String name, boolean def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Boolean b ? b : def;
    }

    protected int loadInt(ConfigManager cfg, String name, int def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.intValue() : def;
    }

    protected String loadString(ConfigManager cfg, String name, String def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof String s ? s : def;
    }

    protected int loadHexColor(ConfigManager cfg, String name, int def) {
        Object val = cfg.getHudSetting(key(name), null);
        if (val instanceof String s && !s.isEmpty()) {
            try { return 0xFF000000 | Integer.parseInt(s, 16); } catch (NumberFormatException ignored) {}
        }
        return def;
    }

    protected void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value instanceof Enum<?> e ? EnumNames.of(e) : value);
        cfg.saveHudSettings();
    }

    // ─── Shared getters/setters ───

    public boolean isShowTitle() { return showTitle; }
    public void setShowTitle(boolean v) { showTitle = v; save("showTitle", v); }

    public String getTitleTemplate() { return titleTemplate; }
    public void setTitleTemplate(String v) { titleTemplate = v; save("titleTemplate", v); }

    public int getLineGap() { return lineGap; }
    public void setLineGap(int v) { lineGap = Math.max(0, Math.min(v, 16)); save("lineGap", lineGap); }
    /** Effective gap used for rendering (user value + 2). */
    protected int effectiveLineGap() { return lineGap + 2; }

    public Alignment getAlignment() { return alignment; }
    public void setAlignment(Alignment v) { alignment = v; save("alignment", v); }

    public int getItemIndent() { return itemIndent; }
    public void setItemIndent(int v) { itemIndent = Math.max(0, Math.min(v, 32)); save("itemIndent", itemIndent); }

    /** Returns the effective item indent (0 when centered). */
    protected int effectiveItemIndent() {
        return resolveAlignment() == Alignment.CENTER ? 0 : itemIndent;
    }

    public boolean isShowIcons() { return showIcons; }
    public void setShowIcons(boolean v) { showIcons = v; save("showIcons", v); }

    public IconPosition getIconPosition() { return iconPosition; }
    public void setIconPosition(IconPosition v) { iconPosition = v; save("iconPosition", v); }

    public int getIconSize() { return iconSize; }
    public void setIconSize(int v) { iconSize = Math.max(4, Math.min(v, 64)); save("iconSize", iconSize); }

    public int getIconSpacing() { return iconSpacing; }
    public void setIconSpacing(int v) { iconSpacing = Math.max(0, Math.min(v, 12)); save("iconSpacing", iconSpacing); }

    public void setInEditor(boolean inEditor) { this.inEditor = inEditor; }

    // ─── Editor state management ───

    @Override
    public void renderEditor(GuiGraphics graphics, Font font, float textScale) {
        inEditor = true;
        super.renderEditor(graphics, font, textScale);
        inEditor = false;
    }

    @Override
    public void render(GuiGraphics graphics, Font font, float textScale) {
        inEditor = false;
        super.render(graphics, font, textScale);
    }

    @Override
    public void updateEditorSize(Font font) {
        inEditor = true;
        updateSize(font);
        inEditor = false;
    }

    // ─── Title resolution ───

    protected abstract String resolveTitle();

    protected Component resolveTitleComponent() {
        return ChatUtils.parse(resolveTitle());
    }

    // ─── Alignment ───

    protected Alignment resolveAlignment() {
        if (alignment != Alignment.AUTO) return alignment;
        Minecraft mc = Minecraft.getInstance();
        int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hudScale());
        return switch (resolvedExpandX(screenW)) {
            case RIGHT -> Alignment.RIGHT;
            case CENTER -> Alignment.CENTER;
            case LEFT, AUTO -> Alignment.LEFT;
        };
    }

    /** Legacy screen-third alignment fallback retained for list implementations that need it. */
    protected Alignment resolveAlignmentByScreenThirds() {
        Minecraft mc = Minecraft.getInstance();
        int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hudScale());
        float centerX = x + width / 2.0f;
        float third = screenW / 3.0f;
        if (centerX < third) return Alignment.LEFT;
        if (centerX > third * 2) return Alignment.RIGHT;
        return Alignment.CENTER;
    }

    // ─── Utilities ───

    protected static int applyAlpha(int color, float alpha) {
        if (alpha >= 1.0f) return color;
        int a = (int) (((color >>> 24) & 0xFF) * alpha);
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
