package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.GuiUtils;
import me.hackware.client.screen.clickgui.hud.HudProperty;
import me.hackware.client.screen.clickgui.hud.elements.ListHud;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * HUD element that displays a customizable list of active modules with optional
 * keybind and meta (info string) display, each with configurable colors.
 */
public class ModuleListHud extends ListHud {

    // ─── Enums ───

    public enum SortMode {
        ALPHABETICAL("ALPHABETICAL"), LENGTH("LENGTH");
        private final String displayName;
        SortMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    public enum FilterMode {
        ALL("ALL"), BOUND("BOUND"), SELECTED("SELECTED");
        private final String displayName;
        FilterMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    public enum VerticalDirection {
        AUTO("AUTO"), DOWN("DOWN"), UP("UP");
        private final String displayName;
        VerticalDirection(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    public enum RainbowMode {
        OFF("OFF"), GRADIENT("GRADIENT"), GRADIENT_HUE("GRADIENT_HUE"), STATIC_HUE("STATIC_HUE");
        private final String displayName;
        RainbowMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private SortMode sortMode = SortMode.LENGTH;
    private int animationTimeMs = 1000;
    private int activeColor = 0xFFFFFFFF;
    private int disabledColor = 0xFF777777;
    private boolean showKeybind = true;
    private int keybindColor = 0xFF5AB4FF;
    private boolean showMeta = true;
    private boolean bracketMeta = false;
    private int metaColor = 0xFFA0A0A0;
    private int metaDisabledColor = 0xFF646464;
    private int bracketColor = 0xFF777777;
    private boolean onlyActive = true;
    private FilterMode filterMode = FilterMode.ALL;
    private VerticalDirection verticalDirection = VerticalDirection.AUTO;
    private RainbowMode rainbowMode = RainbowMode.OFF;
    private int gradientColor = 0xFFFFFFFF;
    private float rainbowSpeed = 50.0f;
    private int rainbowSaturation = 35;
    private int rainbowBrightness = 100;
    private float rainbowDifference = 40.0f;
    private final Set<String> selectedModules = new HashSet<>();

    // ─── State ───

    private final List<ModuleLine> entries = new ArrayList<>();
    private final Map<String, ModuleAnimation> animations = new HashMap<>();

    public ModuleListHud() {
        super("module-list", 4, 4);
        loadSettings();
    }

    public ModuleListHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        sortMode = loadEnum(cfg, "sortMode", SortMode.class, SortMode.LENGTH);
        animationTimeMs = Math.max(0, Math.min(loadInt(cfg, "animationTimeMs", defaultAnimationTimeMs()), 500));
        activeColor = loadHexColor(cfg, "activeColor", defaultActiveColor());
        disabledColor = loadHexColor(cfg, "disabledColor", defaultDisabledColor());
        showKeybind = loadBool(cfg, "showKeybind", defaultShowKeybind());
        keybindColor = loadHexColor(cfg, "keybindColor", defaultKeybindColor());
        showMeta = loadBool(cfg, "showMeta", defaultShowMeta());
        bracketMeta = loadBool(cfg, "bracketMeta", defaultBracketMeta());
        metaColor = loadHexColor(cfg, "metaColor", defaultMetaColor());
        metaDisabledColor = loadHexColor(cfg, "metaDisabledColor", defaultMetaDisabledColor());
        bracketColor = loadHexColor(cfg, "bracketColor", defaultBracketColor());
        onlyActive = loadBool(cfg, "onlyActive", defaultOnlyActive());
        filterMode = loadEnum(cfg, "filterMode", FilterMode.class, FilterMode.ALL);
        verticalDirection = loadEnum(cfg, "verticalDirection", VerticalDirection.class, defaultVerticalDirection());
        rainbowMode = loadEnum(cfg, "rainbowMode", RainbowMode.class, defaultRainbowMode());
        gradientColor = loadHexColor(cfg, "gradientColor", defaultGradientColor());
        rainbowSpeed = loadFloat(cfg, "rainbowSpeed", defaultRainbowSpeed());
        rainbowSaturation = loadInt(cfg, "rainbowSaturation", defaultRainbowSaturation());
        rainbowBrightness = loadInt(cfg, "rainbowBrightness", defaultRainbowBrightness());
        rainbowDifference = loadFloat(cfg, "rainbowDifference", defaultRainbowDifference());
        Object selObj = cfg.getHudSetting(key("selectedModules"), null);
        selectedModules.clear();
        if (selObj instanceof String csv && !csv.isEmpty()) {
            for (String part : csv.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) selectedModules.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        lineGap = loadInt(cfg, "lineGap", 0);
        alignment = loadEnum(cfg, "alignment", Alignment.class, Alignment.AUTO);
        itemIndent = loadInt(cfg, "itemIndent", 0);
        showTitle = loadBool(cfg, "showTitle", false);
        titleTemplate = loadString(cfg, "titleTemplate", defaultTitleTemplate());
    }

    protected boolean defaultShowKeybind() { return true; }
    protected boolean defaultShowMeta() { return true; }
    protected boolean defaultBracketMeta() { return false; }
    protected boolean defaultOnlyActive() { return true; }
    protected VerticalDirection defaultVerticalDirection() { return VerticalDirection.AUTO; }
    protected RainbowMode defaultRainbowMode() { return RainbowMode.OFF; }
    protected int defaultAnimationTimeMs() { return 180; }
    protected int defaultActiveColor() { return 0xFFFFFFFF; }
    protected int defaultDisabledColor() { return 0xFF777777; }
    protected int defaultKeybindColor() { return 0xFF5AB4FF; }
    protected int defaultMetaColor() { return 0xFFA0A0A0; }
    protected int defaultMetaDisabledColor() { return 0xFF646464; }
    protected int defaultBracketColor() { return 0xFF777777; }
    protected int defaultGradientColor() { return 0xFFFFFFFF; }
    protected float defaultRainbowSpeed() { return 50.0f; }
    protected int defaultRainbowSaturation() { return 35; }
    protected int defaultRainbowBrightness() { return 100; }
    protected float defaultRainbowDifference() { return 40.0f; }
    protected String defaultTitleTemplate() { return "Modules ({this.length})"; }

    private float loadFloat(ConfigManager cfg, String name, float def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.floatValue() : def;
    }

    // ─── Public getters/setters for properties panel ───

    public SortMode getSortMode() { return sortMode; }
    public void setSortMode(SortMode v) { sortMode = v; save("sortMode", v); }

    public int getAnimationTimeMs() { return animationTimeMs; }
    public void setAnimationTimeMs(int v) { animationTimeMs = Math.max(0, Math.min(v, 500)); save("animationTimeMs", animationTimeMs); }

    public int getActiveColor() { return activeColor; }
    public void setActiveColor(int v) { activeColor = v; save("activeColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getDisabledColor() { return disabledColor; }
    public void setDisabledColor(int v) { disabledColor = v; save("disabledColor", String.format("%06X", v & 0x00FFFFFF)); }

    public boolean isShowKeybind() { return showKeybind; }
    public void setShowKeybind(boolean v) { showKeybind = v; save("showKeybind", v); }

    public int getKeybindColor() { return keybindColor; }
    public void setKeybindColor(int v) { keybindColor = v; save("keybindColor", String.format("%06X", v & 0x00FFFFFF)); }

    public boolean isShowMeta() { return showMeta; }
    public void setShowMeta(boolean v) { showMeta = v; save("showMeta", v); }

    public boolean isBracketMeta() { return bracketMeta; }
    public void setBracketMeta(boolean v) { bracketMeta = v; save("bracketMeta", v); }

    public int getMetaColor() { return metaColor; }
    public void setMetaColor(int v) { metaColor = v; save("metaColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getMetaDisabledColor() { return metaDisabledColor; }
    public void setMetaDisabledColor(int v) { metaDisabledColor = v; save("metaDisabledColor", String.format("%06X", v & 0x00FFFFFF)); }

    public int getBracketColor() { return bracketColor; }
    public void setBracketColor(int v) { bracketColor = v; save("bracketColor", String.format("%06X", v & 0x00FFFFFF)); }

    public boolean isOnlyActive() { return onlyActive; }
    public void setOnlyActive(boolean v) { onlyActive = v; save("onlyActive", v); }

    public FilterMode getFilterMode() { return filterMode; }
    public void setFilterMode(FilterMode v) { filterMode = v; save("filterMode", v); }

    public VerticalDirection getVerticalDirection() { return verticalDirection; }
    public void setVerticalDirection(VerticalDirection v) { verticalDirection = v; save("verticalDirection", v); }

    public RainbowMode getRainbowMode() { return rainbowMode; }
    public void setRainbowMode(RainbowMode v) { rainbowMode = v; save("rainbowMode", v); }

    public int getGradientColor() { return gradientColor; }
    public void setGradientColor(int v) { gradientColor = v; save("gradientColor", String.format("%06X", v & 0x00FFFFFF)); }

    public float getRainbowSpeed() { return rainbowSpeed; }
    public void setRainbowSpeed(float v) { rainbowSpeed = Math.max(0.1f, Math.min(v, 100.0f)); save("rainbowSpeed", rainbowSpeed); }

    public int getRainbowSaturation() { return rainbowSaturation; }
    public void setRainbowSaturation(int v) { rainbowSaturation = Math.max(0, Math.min(v, 100)); save("rainbowSaturation", rainbowSaturation); }

    public int getRainbowBrightness() { return rainbowBrightness; }
    public void setRainbowBrightness(int v) { rainbowBrightness = Math.max(0, Math.min(v, 100)); save("rainbowBrightness", rainbowBrightness); }

    public float getRainbowDifference() { return rainbowDifference; }
    public void setRainbowDifference(float v) { rainbowDifference = Math.max(0.1f, Math.min(v, 100.0f)); save("rainbowDifference", rainbowDifference); }

    public Set<String> getSelectedModules() { return selectedModules; }
    public void toggleSelectedModule(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (selectedModules.contains(key)) {
            selectedModules.remove(key);
        } else {
            selectedModules.add(key);
        }
        save("selectedModules", String.join(",", selectedModules));
    }

    public void addProperties(List<HudProperty> props) {
        props.add(new HudProperty.Section("ArrayList"));
        props.add(new HudProperty.IntSlider("Arraylist-Time", this::getAnimationTimeMs, this::setAnimationTimeMs, 0, 500));
        props.add(HudProperty.enumCycle("Ordering", SortMode.class, this::getSortMode, this::setSortMode));
        props.add(HudProperty.enumCycle("Rendering", VerticalDirection.class, this::getVerticalDirection, this::setVerticalDirection));
        props.add(HudProperty.enumCycle("Align", Alignment.class, this::getAlignment, this::setAlignment));
        props.add(new HudProperty.Toggle("Only Active", this::isOnlyActive, this::setOnlyActive));
        props.add(HudProperty.enumCycle("Filter", FilterMode.class, this::getFilterMode, this::setFilterMode));
        if (getFilterMode() == FilterMode.SELECTED) {
            props.add(new HudProperty.ExcludeList("Modules", this::getSelectedModules, this::toggleSelectedModule, ModuleListHud::getAllModuleNames));
        }

        props.add(new HudProperty.Section("Formatting"));
        props.add(new HudProperty.Color("Active Color", this::getActiveColor, this::setActiveColor));
        props.add(new HudProperty.Color("Off Color", this::getDisabledColor, this::setDisabledColor));
        props.add(new HudProperty.Toggle("Meta", this::isShowMeta, this::setShowMeta));
        if (isShowMeta()) {
            props.add(new HudProperty.Toggle("Meta Brackets", this::isBracketMeta, this::setBracketMeta));
            props.add(new HudProperty.Color("Meta Color", this::getMetaColor, this::setMetaColor));
            props.add(new HudProperty.Color("Meta Off", this::getMetaDisabledColor, this::setMetaDisabledColor));
            props.add(new HudProperty.Color("Bracket Color", this::getBracketColor, this::setBracketColor));
        }
        props.add(new HudProperty.Toggle("Keybind", this::isShowKeybind, this::setShowKeybind));
        if (isShowKeybind()) {
            props.add(new HudProperty.Color("Bind Color", this::getKeybindColor, this::setKeybindColor));
        }

        props.add(new HudProperty.Section("Rainbow"));
        props.add(HudProperty.enumCycle("Rainbow", RainbowMode.class, this::getRainbowMode, this::setRainbowMode));
        if (rainbowMode == RainbowMode.GRADIENT) {
            props.add(new HudProperty.Color("GradientColor", this::getGradientColor, this::setGradientColor));
        }
        if (rainbowMode != RainbowMode.OFF) {
            props.add(new HudProperty.FloatSlider("Rainbow-Speed", this::getRainbowSpeed, this::setRainbowSpeed, 0.1f, 100.0f, 1));
            props.add(new HudProperty.IntSlider("Rainbow-Saturation", this::getRainbowSaturation, this::setRainbowSaturation, 0, 100));
            props.add(new HudProperty.IntSlider("Rainbow-Brightness", this::getRainbowBrightness, this::setRainbowBrightness, 0, 100));
            props.add(new HudProperty.FloatSlider("Rainbow-Difference", this::getRainbowDifference, this::setRainbowDifference, 0.1f, 100.0f, 1));
        }

        props.add(new HudProperty.Section("Layout"));
        props.add(new HudProperty.IntSlider("Line Gap", this::getLineGap, this::setLineGap, 0, 16));
        props.add(new HudProperty.IntSlider("Line Indent", this::getItemIndent, this::setItemIndent, 0, 32));
        props.add(new HudProperty.Toggle("Title", this::isShowTitle, this::setShowTitle));
        if (isShowTitle()) {
            props.add(new HudProperty.Text("Title Template", this::getTitleTemplate, this::setTitleTemplate, true, "{this.length} = number of modules"));
        }
    }

    public static List<String> getAllModuleNames() {
        List<String> names = new ArrayList<>();
        for (Module m : ModuleManager.get().getModules()) {
            names.add(m.getName());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    // ─── Rendering ───

    @Override
    protected String resolveTitle() {
        return titleTemplate
                .replace("{this.length}", String.valueOf(entries.size()));
    }

    @Override
    protected void updateSize(Font font) {
        entries.clear();

        List<Module> modules = ModuleManager.get().getModules();
        long now = System.currentTimeMillis();
        Set<String> seen = new HashSet<>();
        for (Module module : modules) {
            String moduleKey = module.getName().toLowerCase(Locale.ROOT);
            seen.add(moduleKey);

            String name = module.getName();
            boolean active = module.isEnabled();
            String info = showMeta && active ? cleanInfo(module.getInfoString()) : null;
            String bind = null;
            if (showKeybind && module.getKeybind().isBound()) {
                bind = module.getKeybind().getKeyName();
            }

            boolean filterMatches = matchesFilter(module);
            float targetProgress = filterMatches && (!onlyActive || active) ? 1.0f : 0.0f;
            ModuleAnimation animation = animations.computeIfAbsent(moduleKey, ignored -> new ModuleAnimation());

            if (!showMeta) animation.lastInfo = null;
            if (!showKeybind) animation.lastBind = null;
            if (targetProgress > 0.0f) animation.capture(info, bind);

            float progress = animation.update(targetProgress, animationTimeMs, now);

            if (targetProgress <= 0.0f && progress <= 0.01f) {
                animation.resetTransientText();
                continue;
            }

            String renderInfo = info != null ? info : animation.lastInfo;
            String renderBind = bind != null ? bind : animation.lastBind;
            int textWidth = computeLineWidth(font, name, renderInfo, renderBind);
            int fullWidth = animation.reserveFullWidth(textWidth, targetProgress > 0.0f || progress > 0.01f);

            entries.add(new ModuleLine(name, active, renderInfo, renderBind, progress, textWidth, fullWidth));
        }

        animations.entrySet().removeIf(entry -> !seen.contains(entry.getKey()) || (entry.getValue().targetProgress <= 0.0f && entry.getValue().currentProgress <= 0.01f));

        if (entries.isEmpty()) {
            if (inEditor) {
                width = font.width("(no modules)") + 4;
                height = font.lineHeight + 2;
            } else {
                width = 0;
                height = 0;
            }
            return;
        }

        sortEntries(font);
        computeDimensions(font);
    }

    private boolean matchesFilter(Module module) {
        if (filterMode == FilterMode.BOUND && !module.getKeybind().isBound()) return false;
        return filterMode != FilterMode.SELECTED || selectedModules.contains(module.getName().toLowerCase(Locale.ROOT));
    }

    private void sortEntries(Font font) {
        // Sort by the actual current rendered width (textWidth), NOT fullWidth.
        // fullWidth is monotonically reserved for slide-in animation and never
        // shrinks, so using it locks the order to historical-max widths and the
        // list ends up only "kinda" sorted by visible length.
        Comparator<ModuleLine> cmp = switch (sortMode) {
            case ALPHABETICAL -> Comparator.comparing(e -> e.name, String.CASE_INSENSITIVE_ORDER);
            case LENGTH -> Comparator.comparingInt((ModuleLine e) -> e.textWidth).reversed();
        };
        entries.sort(cmp);
    }

    private int computeLineWidth(Font font, ModuleLine entry) {
        return entry.fullWidth;
    }

    private int computeLineWidth(Font font, String name, String info, String bind) {
        int w = font.width(name);
        if (info != null) {
            w += computeMetaWidth(font, info);
        }
        if (bind != null) {
            w += font.width(" [" + bind + "]");
        }
        return w;
    }

    private static String cleanInfo(String info) {
        if (info == null) return null;
        String trimmed = info.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void computeDimensions(Font font) {
        int gap = effectiveLineGap();
        int lineH = font.lineHeight;
        int maxW = 0;
        int totalH = 0;

        if (showTitle) {
            maxW = font.width(resolveTitle());
            totalH += lineH + gap;
        }

        for (int i = 0; i < entries.size(); i++) {
            int lineW = entries.get(i).fullWidth + effectiveItemIndent();
            maxW = Math.max(maxW, lineW);
            totalH += lineH;
            if (i < entries.size() - 1) totalH += gap;
        }

        width = maxW + PAD_H * 2;
        height = totalH + PAD_V * 2;
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        float alpha = getEditorAlpha();

        if (entries.isEmpty()) {
            if (inEditor) {
                int color = applyAlpha(0xFF888888, alpha);
                graphics.drawString(font, "(no modules)", x + 1, y + 1, color, true);
            }
            return;
        }

        Alignment resolved = resolveAlignment();
        VerticalDirection direction = resolveVerticalDirection();
        boolean drawUp = direction == VerticalDirection.UP;
        int lineH = font.lineHeight;
        int gap = effectiveLineGap();
        int cy = drawUp ? y + height - PAD_V - lineH : y + PAD_V;
        int indent = effectiveItemIndent();

        // Title line
        if (showTitle) {
            String title = resolveTitle();
            int titleW = font.width(title);
            int leftEdge = x + PAD_H;
            int rightEdge = x + width - PAD_H;
            int titleX = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - titleW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - titleW) / 2;
            };
            int titleColor = applyAlpha(activeColor, alpha);
            graphics.drawString(font, title, titleX, cy, titleColor, true);
            cy += drawUp ? -(lineH + gap) : lineH + gap;
        }

        for (int i = 0; i < entries.size(); i++) {
            ModuleLine entry = entries.get(i);
            int contentW = entry.textWidth;
            int fullW = entry.fullWidth;
            int leftEdge = x + PAD_H + indent;
            int rightEdge = x + width - PAD_H;
            int lineX = switch (resolved) {
                case LEFT, AUTO -> leftEdge;
                case RIGHT -> rightEdge - contentW;
                case CENTER -> leftEdge + (rightEdge - leftEdge - contentW) / 2;
            };

            int slide = Math.round((1.0f - entry.progress) * (fullW + 4));
            lineX += switch (resolved) {
                case RIGHT -> slide;
                case CENTER -> centerSlideDirection() * slide;
                case LEFT, AUTO -> -slide;
            };

            int cursor = lineX;

            // Module name
            int nameColor = applyAlpha(lineColor(i, entry.active), alpha * entry.progress);
            graphics.drawString(font, entry.name, cursor, cy, nameColor, true);
            cursor += font.width(entry.name);

            // Meta (info string)
            if (entry.info != null) {
                cursor = renderMeta(graphics, font, entry, cursor, cy, alpha * entry.progress);
            }

            // Keybind
            if (entry.bind != null) {
                String bindText = " [" + entry.bind + "]";
                int bc = applyAlpha(keybindColor, alpha * entry.progress);
                me.hackware.client.screen.clickgui.hud.HudTheme.get().setForceMeta(true);
                try {
                    graphics.drawString(font, bindText, cursor, cy, bc, true);
                } finally {
                    me.hackware.client.screen.clickgui.hud.HudTheme.get().setForceMeta(false);
                }
            }

            cy += drawUp ? -(lineH + gap) : lineH + gap;
        }
    }

    private String formatMeta(String info) {
        if (info == null || info.isBlank()) return info;
        String trimmed = info.trim();
        if (!bracketMeta) return trimmed;
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) return trimmed;
        return "[" + trimmed + "]";
    }

    private int computeMetaWidth(Font font, String info) {
        if (info == null || info.isBlank()) return 0;
        String trimmed = info.trim();
        if (!bracketMeta || (trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            return font.width(" " + formatMeta(trimmed));
        }
        return font.width(" [") + font.width(trimmed) + font.width("]");
    }

    private int renderMeta(GuiGraphics graphics, Font font, ModuleLine entry, int cursor, int cy, float alpha) {
        String info = entry.info.trim();
        int contentColor = applyAlpha(entry.active ? metaColor : metaDisabledColor, alpha);
        int bracketCol = applyAlpha(bracketColor, alpha);
        me.hackware.client.screen.clickgui.hud.HudTheme.get().setForceMeta(true);
        try {
            if (!bracketMeta || (info.startsWith("[") && info.endsWith("]"))) {
                String metaText = " " + formatMeta(info);
                graphics.drawString(font, metaText, cursor, cy, contentColor, true);
                return cursor + font.width(metaText);
            }

            String open = " [";
            graphics.drawString(font, open, cursor, cy, bracketCol, true);
            cursor += font.width(open);
            graphics.drawString(font, info, cursor, cy, contentColor, true);
            cursor += font.width(info);
            graphics.drawString(font, "]", cursor, cy, bracketCol, true);
            return cursor + font.width("]");
        } finally {
            me.hackware.client.screen.clickgui.hud.HudTheme.get().setForceMeta(false);
        }
    }

    private VerticalDirection resolveVerticalDirection() {
        if (verticalDirection != VerticalDirection.AUTO) return verticalDirection;
        Minecraft mc = Minecraft.getInstance();
        int screenH = (int) (mc.getWindow().getGuiScaledHeight() / hudScale());
        return switch (resolvedExpandY(screenH)) {
            case BOTTOM -> VerticalDirection.UP;
            case TOP, AUTO -> VerticalDirection.DOWN;
            case CENTER -> y + height / 2.0f > screenH / 2.0f ? VerticalDirection.UP : VerticalDirection.DOWN;
        };
    }

    private int centerSlideDirection() {
        Minecraft mc = Minecraft.getInstance();
        int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hudScale());
        return x + width / 2.0f > screenW / 2.0f ? 1 : -1;
    }

    private int lineColor(int index, boolean active) {
        if (!active) return disabledColor;
        return switch (rainbowMode) {
            case OFF -> activeColor;
            case STATIC_HUE -> rainbow(1);
            case GRADIENT_HUE -> rainbow(index);
            case GRADIENT -> gradient(index);
        };
    }

    private int gradient(int offset) {
        float speed = Math.max(100.0f - rainbowSpeed, 0.1f);
        float difference = Math.max(100.0f - rainbowDifference, 0.1f);
        double wave = Math.sin(Math.toRadians((offset * difference) + (System.currentTimeMillis() / speed)));
        float factor = (float) Math.max(0.0, Math.min(1.0, Math.abs(wave)));
        return GuiUtils.lerpColor(activeColor, gradientColor, factor);
    }

    private int rainbow(int offset) {
        float speed = Math.max(rainbowSpeed, 0.1f);
        float difference = Math.max(rainbowDifference, 0.1f);
        float hue = (float) (((System.currentTimeMillis() * speed / 10000.0) + offset * difference / 100.0) % 1.0);
        if (hue < 0.0f) hue += 1.0f;
        return 0xFF000000 | (java.awt.Color.HSBtoRGB(hue, rainbowSaturation / 100.0f, rainbowBrightness / 100.0f) & 0x00FFFFFF);
    }

    // ─── Entry record ───

    private static final class ModuleAnimation {
        private float startProgress;
        private float currentProgress;
        private float targetProgress;
        private long startTimeMs;
        private String lastInfo;
        private String lastBind;
        private int fullWidth;

        private void capture(String info, String bind) {
            if (info != null) lastInfo = info;
            if (bind != null) lastBind = bind;
        }

        private int reserveFullWidth(int currentWidth, boolean visible) {
            if (!visible) {
                fullWidth = 0;
                return currentWidth;
            }
            fullWidth = Math.max(fullWidth, currentWidth);
            return Math.max(currentWidth, fullWidth);
        }

        private void resetTransientText() {
            lastInfo = null;
            lastBind = null;
            fullWidth = 0;
        }

        private float update(float target, int durationMs, long nowMs) {
            if (target != targetProgress) {
                startProgress = currentProgress;
                targetProgress = target;
                startTimeMs = nowMs;
            }

            if (durationMs <= 0) {
                currentProgress = targetProgress;
                return currentProgress;
            }

            float elapsed = Math.max(0.0f, Math.min(1.0f, (nowMs - startTimeMs) / (float) durationMs));
            currentProgress = startProgress + (targetProgress - startProgress) * elapsed;
            if (Math.abs(currentProgress - targetProgress) <= 0.001f) currentProgress = targetProgress;
            return currentProgress;
        }
    }

    private record ModuleLine(String name, boolean active, String info, String bind, float progress,
                              int textWidth, int fullWidth) {}
}
