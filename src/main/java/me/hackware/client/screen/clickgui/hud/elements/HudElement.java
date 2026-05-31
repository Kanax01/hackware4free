package me.hackware.client.screen.clickgui.hud.elements;

import me.hackware.api.util.EnumNames;
import me.hackware.client.screen.clickgui.hud.HudManager;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.*;

/**
 * Base class for draggable HUD elements.
 * Position is stored as an anchor (which 3×3 grid section) plus an offset
 * relative to that section's corner, so elements survive screen-size changes.
 */
public abstract class HudElement {

    /** HUD elements target 2× scale, matching the ClickGUI panel scale. */
    public static float hudScale() {
        double guiScale = net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale();
        return guiScale <= 2.0 ? 1.0f : (float) (2.0 / guiScale);
    }

    // ─── Anchor enum (3×3 grid sections) ───

    public enum Anchor {
        TOP_LEFT,    TOP_CENTER,    TOP_RIGHT,
        MIDDLE_LEFT, MIDDLE_CENTER, MIDDLE_RIGHT,
        BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT;

        public int col() { return ordinal() % 3; }
        public int row() { return ordinal() / 3; }

        /** Determine which section the element center falls into. */
        public static Anchor fromPosition(int x, int y, int w, int h, int screenW, int screenH) {
            int margin = HudManager.get().getScreenMargin();
            int edgeThreshold = Math.max(2, HudManager.get().getSnapDistance());
            boolean nearLeft = x <= margin + edgeThreshold;
            boolean nearRight = x + w >= screenW - margin - edgeThreshold;
            boolean nearTop = y <= margin + edgeThreshold;
            boolean nearBottom = y + h >= screenH - margin - edgeThreshold;

            int col;
            if (nearLeft && nearRight) {
                col = Math.abs(x - margin) <= Math.abs((x + w) - (screenW - margin)) ? 0 : 2;
            } else if (nearLeft) {
                col = 0;
            } else if (nearRight) {
                col = 2;
            } else {
                int cx = x + w / 2;
                col = cx < screenW / 3 ? 0 : cx < 2 * screenW / 3 ? 1 : 2;
            }

            int row;
            if (nearTop && nearBottom) {
                row = Math.abs(y - margin) <= Math.abs((y + h) - (screenH - margin)) ? 0 : 2;
            } else if (nearTop) {
                row = 0;
            } else if (nearBottom) {
                row = 2;
            } else {
                int cy = y + h / 2;
                row = cy < screenH / 3 ? 0 : cy < 2 * screenH / 3 ? 1 : 2;
            }

            return values()[row * 3 + col];
        }

        /** Legacy center-third anchoring, kept separate for clarity when edge snapping is not desired. */
        public static Anchor fromCenterPosition(int x, int y, int w, int h, int screenW, int screenH) {
            int cx = x + w / 2;
            int cy = y + h / 2;
            int col = cx < screenW / 3 ? 0 : cx < 2 * screenW / 3 ? 1 : 2;
            int row = cy < screenH / 3 ? 0 : cy < 2 * screenH / 3 ? 1 : 2;
            return values()[row * 3 + col];
        }
    }

    // ─── Expand anchor enums (controls which edge stays fixed when size changes) ───

    public enum ExpandAnchorX {
        AUTO("AUTO"), LEFT("LEFT"), CENTER("CENTER"), RIGHT("RIGHT");
        private final String displayName;
        ExpandAnchorX(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
        public static ExpandAnchorX cycle(ExpandAnchorX v) {
            var vals = values();
            return vals[(v.ordinal() + 1) % vals.length];
        }
    }

    public enum ExpandAnchorY {
        AUTO("AUTO"), TOP("TOP"), CENTER("CENTER"), BOTTOM("BOTTOM");
        private final String displayName;
        ExpandAnchorY(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
        public static ExpandAnchorY cycle(ExpandAnchorY v) {
            var vals = values();
            return vals[(v.ordinal() + 1) % vals.length];
        }
    }

    // ─── Visibility conditions ───

    public enum ConditionType {
        KEY_HELD("Key Held"),
        MODULE_ENABLED("Module Enabled"),
        MODULE_DISABLED("Module Disabled"),
        CUSTOM("Custom");

        private final String label;
        ConditionType(String label) { this.label = label; }
        public String getLabel() { return label; }
    }

    public record VisibilityCondition(ConditionType type, String value) {
        public boolean evaluate() {
            return switch (type) {
                case KEY_HELD -> {
                    int keyCode = parseKeyCode(value);
                    if (keyCode == -1) yield true;
                    long window = Minecraft.getInstance().getWindow().handle();
                    yield org.lwjgl.glfw.GLFW.glfwGetKey(window, keyCode) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
                }
                case MODULE_ENABLED -> {
                    Optional<Module> mod = ModuleManager.get().getModule(value);
                    yield mod.map(Module::isEnabled).orElse(true);
                }
                case MODULE_DISABLED -> {
                    Optional<Module> mod = ModuleManager.get().getModule(value);
                    yield mod.map(m -> !m.isEnabled()).orElse(true);
                }
                case CUSTOM -> evaluateExpression(value);
            };
        }

        private static boolean evaluateExpression(String expr) {
            if (expr == null || expr.isEmpty()) return true;
            // Find the operator (check multi-char ops before single-char)
            String[] ops = {"!=", "==", ">=", "<=", ">", "<"};
            String op = null;
            int opIdx = -1;
            for (String candidate : ops) {
                int idx = expr.indexOf(candidate);
                if (idx > 0) {
                    op = candidate;
                    opIdx = idx;
                    break;
                }
            }
            if (op == null) {
                // No operator — treat as truthy check
                String resolved = TemplateTextHud.resolveExpression(expr.trim());
                return isTruthy(resolved);
            }
            String varName = expr.substring(0, opIdx).trim();
            String literal = expr.substring(opIdx + op.length()).trim();
            String resolved = TemplateTextHud.resolveExpression(varName);
            // null checks
            if ("null".equals(literal)) {
                return switch (op) {
                    case "==" -> resolved == null;
                    case "!=" -> resolved != null;
                    default -> true;
                };
            }
            // Variable not available — treat as false
            if (resolved == null) return false;
            // String equality / inequality
            if ("==".equals(op)) return resolved.equals(literal);
            if ("!=".equals(op)) return !resolved.equals(literal);
            // Numeric comparisons
            try {
                double lhs = Double.parseDouble(resolved);
                double rhs = Double.parseDouble(literal);
                return switch (op) {
                    case ">" -> lhs > rhs;
                    case "<" -> lhs < rhs;
                    case ">=" -> lhs >= rhs;
                    case "<=" -> lhs <= rhs;
                    default -> true;
                };
            } catch (NumberFormatException e) {
                return false;
            }
        }

        private static boolean isTruthy(String value) {
            if (value == null) return false;
            if (value.isEmpty() || "false".equalsIgnoreCase(value) || "0".equals(value) || "null".equalsIgnoreCase(value)) return false;
            return true;
        }

        private static int parseKeyCode(String name) {
            if (name == null || name.isEmpty()) return -1;
            try {
                var field = org.lwjgl.glfw.GLFW.class.getField("GLFW_KEY_" + name.toUpperCase(Locale.ROOT));
                return field.getInt(null);
            } catch (Exception e) {
                return -1;
            }
        }
    }

    protected final String id;
    /** Current screen-space position (computed from anchor + offset each frame). */
    protected int x, y;
    protected int width, height;

    /** Transient alpha multiplier set by the editor for elements with unmet conditions (0.0–1.0). */
    private float editorAlpha = 1.0f;

    /** Per-side clamping flags (false = allow overflow on that side). */
    private boolean clampLeft = true, clampRight = true, clampTop = true, clampBottom = true;

    /** Transient expand anchor overrides set by the group render loop (null = use normal resolution). */
    private ExpandAnchorX overrideExpandX = null;
    private ExpandAnchorY overrideExpandY = null;

    /** Persisted anchor + offsets. */
    private Anchor anchor;
    private int offsetX, offsetY;

    /** Original constructor-supplied defaults — used by {@link #resetToDefault()}. */
    private final Anchor defaultAnchor;
    private final int defaultOffsetX;
    private final int defaultOffsetY;

    /** Expand anchor — determines which point stays fixed when element size changes. */
    private ExpandAnchorX expandAnchorX = ExpandAnchorX.AUTO;
    private ExpandAnchorY expandAnchorY = ExpandAnchorY.AUTO;

    /** Visibility conditions — all must be true for the element to render. */
    private final List<VisibilityCondition> conditions = new ArrayList<>();

    protected HudElement(String id, int defaultX, int defaultY) {
        this(id, defaultX, defaultY, Anchor.TOP_LEFT);
    }

    protected HudElement(String id, int defaultX, int defaultY, Anchor defaultAnchor) {
        this.id = id;
        this.anchor = defaultAnchor;
        this.offsetX = defaultX;
        this.offsetY = defaultY;
        this.defaultAnchor = defaultAnchor;
        this.defaultOffsetX = defaultX;
        this.defaultOffsetY = defaultY;
        loadPosition();
        loadConditions();
    }

    public String getId() { return id; }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }

    /**
     * Minimum bounding-box size this element reserves on its parent
     * runtime list/group, even when {@link #areConditionsMet()} returns
     * false and the element is otherwise collapsed.  Used so that the
     * hotbar (which can disappear in spectator mode) still enforces a
     * minimum width on the surrounding container, preventing siblings
     * from re-flowing into the space the hotbar normally occupies.
     */
    public int getReservedWidth() { return 0; }
    public int getReservedHeight() { return 0; }

    /**
     * Whether this element supports the "Reset to default" context-menu action.
     * Subclasses that have a meaningful default position (e.g. built-in HUD
     * elements anchored to vanilla positions) should override and return true.
     */
    public boolean canResetToDefault() { return false; }

    /**
     * Restore the constructor-supplied default anchor + offsets and persist them.
     */
    public void resetToDefault() {
        this.anchor = defaultAnchor;
        this.offsetX = defaultOffsetX;
        this.offsetY = defaultOffsetY;
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting("hud." + id + ".anchor", EnumNames.of(anchor));
        cfg.setHudSetting("hud." + id + ".ox", offsetX);
        cfg.setHudSetting("hud." + id + ".oy", offsetY);
    }

    public float getEditorAlpha() { return editorAlpha; }
    public void setEditorAlpha(float alpha) { this.editorAlpha = alpha; }

    public ExpandAnchorX getExpandAnchorX() { return expandAnchorX; }
    public void setExpandAnchorX(ExpandAnchorX v) { this.expandAnchorX = v; saveExpandAnchor(); }
    public ExpandAnchorY getExpandAnchorY() { return expandAnchorY; }
    public void setExpandAnchorY(ExpandAnchorY v) { this.expandAnchorY = v; saveExpandAnchor(); }

    public void setClampSides(boolean left, boolean right, boolean top, boolean bottom) {
        this.clampLeft = left; this.clampRight = right; this.clampTop = top; this.clampBottom = bottom;
    }
    public void resetClampSides() { clampLeft = clampRight = clampTop = clampBottom = true; }

    public void setExpandOverrides(ExpandAnchorX ox, ExpandAnchorY oy) {
        this.overrideExpandX = ox; this.overrideExpandY = oy;
    }
    public void clearExpandOverrides() { overrideExpandX = null; overrideExpandY = null; }

    public void setPosition(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public boolean contains(double mx, double my) {
        return mx >= x && mx < x + width && my >= y && my < y + height;
    }

    /** Clamp position to screen bounds, respecting screen margin and per-side flags. */
    public void clamp(int screenWidth, int screenHeight) {
        int m = HudManager.get().getScreenMargin();
        if (width > 0) {
            int lo = clampLeft ? m : Integer.MIN_VALUE;
            int hi = clampRight ? screenWidth - width - m : Integer.MAX_VALUE;
            x = Math.max(lo, Math.min(x, hi));
        }
        if (height > 0) {
            int lo = clampTop ? m : Integer.MIN_VALUE;
            int hi = clampBottom ? screenHeight - height - m : Integer.MAX_VALUE;
            y = Math.max(lo, Math.min(y, hi));
        }
    }

    // ─── Anchor-relative positioning ───

    /**
     * Resolve absolute x,y from the saved anchor + offset for the current screen size.
     * Also clamps to keep the element on-screen.
     */
    public void resolve(int screenW, int screenH) {
        updateSize(getDefaultFont());
        x = switch (anchor.col()) {
            case 0 -> offsetX;
            case 1 -> (screenW - width) / 2 + offsetX;
            case 2 -> screenW - width - offsetX;
            default -> offsetX;
        };
        y = switch (anchor.row()) {
            case 0 -> offsetY;
            case 1 -> (screenH - height) / 2 + offsetY;
            case 2 -> screenH - height - offsetY;
            default -> offsetY;
        };
        clamp(screenW, screenH);
    }

    /**
     * Snapshot the current absolute position into anchor + offset for the given screen size.
     * Called after dragging finishes.
     */
    public void snapshotAnchor(int screenW, int screenH) {
        updateSize(getDefaultFont());
        anchor = Anchor.fromPosition(x, y, width, height, screenW, screenH);
        offsetX = switch (anchor.col()) {
            case 0 -> x;
            case 1 -> x - (screenW - width) / 2;
            case 2 -> screenW - x - width;
            default -> x;
        };
        offsetY = switch (anchor.row()) {
            case 0 -> y;
            case 1 -> y - (screenH - height) / 2;
            case 2 -> screenH - y - height;
            default -> y;
        };
    }

    private static Font getDefaultFont() {
        return net.minecraft.client.Minecraft.getInstance().font;
    }

    // ─── Rendering ───

    /**
     * Resolve the effective expand anchor for an axis, handling AUTO by inferring
     * from the element's screen position.
     */
    public ExpandAnchorX resolvedExpandX(int screenW) {
        if (overrideExpandX != null) return overrideExpandX;
        if (expandAnchorX != ExpandAnchorX.AUTO) return expandAnchorX;
        // If clamped to a screen edge, anchor to that edge
        int m = HudManager.get().getScreenMargin();
        boolean atLeft  = x <= m;
        boolean atRight = x + width >= screenW - m;
        if (atLeft && !atRight) return ExpandAnchorX.LEFT;
        if (atRight && !atLeft) return ExpandAnchorX.RIGHT;
        if (atLeft && atRight) {
            // Both edges touch — the edge closer to the margin is the true origin
            return Math.abs(x - m) <= Math.abs((x + width) - (screenW - m))
                    ? ExpandAnchorX.LEFT : ExpandAnchorX.RIGHT;
        }
        // Fallback: infer from center position in screen thirds
        int cx = x + width / 2;
        if (cx < screenW / 3) return ExpandAnchorX.LEFT;
        if (cx > 2 * screenW / 3) return ExpandAnchorX.RIGHT;
        return ExpandAnchorX.CENTER;
    }

    public ExpandAnchorY resolvedExpandY(int screenH) {
        if (overrideExpandY != null) return overrideExpandY;
        if (expandAnchorY != ExpandAnchorY.AUTO) return expandAnchorY;
        // If clamped to a screen edge, anchor to that edge
        int m = HudManager.get().getScreenMargin();
        boolean atTop    = y <= m;
        boolean atBottom = y + height >= screenH - m;
        if (atTop && !atBottom) return ExpandAnchorY.TOP;
        if (atBottom && !atTop) return ExpandAnchorY.BOTTOM;
        if (atTop && atBottom) {
            // Both edges touch — the edge closer to the margin is the true origin
            return Math.abs(y - m) <= Math.abs((y + height) - (screenH - m))
                    ? ExpandAnchorY.TOP : ExpandAnchorY.BOTTOM;
        }
        // Fallback: infer from center position in screen thirds
        int cy = y + height / 2;
        if (cy < screenH / 3) return ExpandAnchorY.TOP;
        if (cy > 2 * screenH / 3) return ExpandAnchorY.BOTTOM;
        return ExpandAnchorY.CENTER;
    }

    /**
     * After updateSize(), compensate x/y so the chosen expand anchor point stays fixed.
     */
    private void compensateExpand(int oldW, int oldH) {
        int dw = width - oldW;
        int dh = height - oldH;
        if ((dw == 0 && dh == 0) || (oldW <= 0 && oldH <= 0)) return;
        var mc = Minecraft.getInstance();
        int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hudScale());
        int screenH = (int) (mc.getWindow().getGuiScaledHeight() / hudScale());
        if (dw != 0 && oldW > 0) {
            switch (resolvedExpandX(screenW)) {
                case RIGHT  -> x -= dw;
                case CENTER -> x -= dw / 2;
                default -> {} // LEFT: x stays
            }
        }
        if (dh != 0 && oldH > 0) {
            switch (resolvedExpandY(screenH)) {
                case BOTTOM -> y -= dh;
                case CENTER -> y -= dh / 2;
                default -> {} // TOP: y stays
            }
        }
    }

    public void render(GuiGraphics graphics, Font font) {
        render(graphics, font, 1.0f);
    }

    public void render(GuiGraphics graphics, Font font, float textScale) {
        int oldW = width, oldH = height;
        updateSize(font);
        compensateExpand(oldW, oldH);
        clamp((int) (Minecraft.getInstance().getWindow().getGuiScaledWidth() / hudScale()),
              (int) (Minecraft.getInstance().getWindow().getGuiScaledHeight() / hudScale()));
        if (textScale != 1.0f) {
            var mc = Minecraft.getInstance();
            int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hudScale());
            int screenH = (int) (mc.getWindow().getGuiScaledHeight() / hudScale());
            float ax = switch (resolvedExpandX(screenW)) {
                case LEFT, AUTO -> (float) x;
                case CENTER -> x + width / 2.0f;
                case RIGHT -> (float) (x + width);
            };
            float ay = switch (resolvedExpandY(screenH)) {
                case TOP, AUTO -> (float) y;
                case CENTER -> y + height / 2.0f;
                case BOTTOM -> (float) (y + height);
            };
            var pose = graphics.pose();
            pose.pushMatrix();
            pose.translate(ax, ay);
            pose.scale(textScale, textScale);
            pose.translate(-ax, -ay);
            renderContent(graphics, font);
            pose.popMatrix();
            int scaledW = Math.round(width * textScale);
            int scaledH = Math.round(height * textScale);
            x = Math.round(ax - (ax - x) * textScale);
            y = Math.round(ay - (ay - y) * textScale);
            width = scaledW;
            height = scaledH;
        } else {
            renderContent(graphics, font);
        }
    }

    public void renderEditor(GuiGraphics graphics, Font font) {
        renderEditor(graphics, font, 1.0f);
    }

    public void renderEditor(GuiGraphics graphics, Font font, float textScale) {
        int oldW = width, oldH = height;
        updateSize(font);
        compensateExpand(oldW, oldH);
        clamp((int) (Minecraft.getInstance().getWindow().getGuiScaledWidth() / hudScale()),
              (int) (Minecraft.getInstance().getWindow().getGuiScaledHeight() / hudScale()));
        if (textScale != 1.0f) {
            var mc = Minecraft.getInstance();
            int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hudScale());
            int screenH = (int) (mc.getWindow().getGuiScaledHeight() / hudScale());
            float ax = switch (resolvedExpandX(screenW)) {
                case LEFT, AUTO -> (float) x;
                case CENTER -> x + width / 2.0f;
                case RIGHT -> (float) (x + width);
            };
            float ay = switch (resolvedExpandY(screenH)) {
                case TOP, AUTO -> (float) y;
                case CENTER -> y + height / 2.0f;
                case BOTTOM -> (float) (y + height);
            };
            var pose = graphics.pose();
            pose.pushMatrix();
            pose.translate(ax, ay);
            pose.scale(textScale, textScale);
            pose.translate(-ax, -ay);
            renderContent(graphics, font);
            pose.popMatrix();
            int scaledW = Math.round(width * textScale);
            int scaledH = Math.round(height * textScale);
            x = Math.round(ax - (ax - x) * textScale);
            y = Math.round(ay - (ay - y) * textScale);
            width = scaledW;
            height = scaledH;
        } else {
            renderContent(graphics, font);
        }
    }

    protected abstract void renderContent(GuiGraphics graphics, Font font);
    protected abstract void updateSize(Font font);

    /**
     * Update width/height as the editor would see them (with placeholder content).
     * Subclasses that report 0 size outside the editor should override this.
     */
    public void updateEditorSize(Font font) {
        updateSize(font);
    }

    // ─── Config persistence ───

    public void savePosition(int screenW, int screenH) {
        snapshotAnchor(screenW, screenH);
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting("hud." + id + ".anchor", EnumNames.of(anchor));
        cfg.setHudSetting("hud." + id + ".ox", offsetX);
        cfg.setHudSetting("hud." + id + ".oy", offsetY);
    }

    /** Remove saved position keys (for elements whose position is determined by a list). */
    public void clearSavedPosition() {
        ConfigManager cfg = ConfigManager.get();
        cfg.removeHudSetting("hud." + id + ".anchor");
        cfg.removeHudSetting("hud." + id + ".ox");
        cfg.removeHudSetting("hud." + id + ".oy");
    }

    private void loadPosition() {
        ConfigManager cfg = ConfigManager.get();
        Object oa = cfg.getHudSetting("hud." + id + ".anchor", null);
        Object ox = cfg.getHudSetting("hud." + id + ".ox", null);
        Object oy = cfg.getHudSetting("hud." + id + ".oy", null);
        if (oa instanceof String s) {
            Anchor a = EnumNames.fromName(Anchor.class, s);
            if (a != null) anchor = a;
        }
        if (ox instanceof Number n) offsetX = n.intValue();
        if (oy instanceof Number n) offsetY = n.intValue();
        // Load expand anchors
        Object eax = cfg.getHudSetting("hud." + id + ".expandAnchorX", null);
        Object eay = cfg.getHudSetting("hud." + id + ".expandAnchorY", null);
        if (eax instanceof String s) {
            ExpandAnchorX ex = EnumNames.fromName(ExpandAnchorX.class, s);
            if (ex != null) expandAnchorX = ex;
        }
        if (eay instanceof String s) {
            ExpandAnchorY ey = EnumNames.fromName(ExpandAnchorY.class, s);
            if (ey != null) expandAnchorY = ey;
        }
    }

    private void saveExpandAnchor() {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting("hud." + id + ".expandAnchorX", EnumNames.of(expandAnchorX));
        cfg.setHudSetting("hud." + id + ".expandAnchorY", EnumNames.of(expandAnchorY));
        cfg.saveHudSettings();
    }

    // ─── Visibility conditions ───

    public List<VisibilityCondition> getConditions() {
        return conditions;
    }

    public void addCondition(VisibilityCondition condition) {
        conditions.add(condition);
        saveConditions();
    }

    public void removeCondition(int index) {
        if (index >= 0 && index < conditions.size()) {
            conditions.remove(index);
            saveConditions();
        }
    }

    public boolean areConditionsMet() {
        for (VisibilityCondition cond : conditions) {
            if (!cond.evaluate()) return false;
        }
        return true;
    }

    public void saveConditions() {
        ConfigManager cfg = ConfigManager.get();
        if (conditions.isEmpty()) {
            cfg.setHudSetting("hud." + id + ".conditions", null);
        } else {
            List<Map<String, String>> list = new ArrayList<>();
            for (VisibilityCondition c : conditions) {
                LinkedHashMap<String, String> m = new LinkedHashMap<>();
                m.put("type", EnumNames.of(c.type()));
                if (c.value() != null && !c.value().isEmpty()) m.put("value", c.value());
                list.add(m);
            }
            cfg.setHudSetting("hud." + id + ".conditions", list);
        }
        cfg.saveHudSettings();
    }

    private void loadConditions() {
        Object raw = ConfigManager.get().getHudSetting("hud." + id + ".conditions", null);
        if (!(raw instanceof List<?> list)) return;
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> map)) continue;
            Object rawType = map.get("type");
            if (!(rawType instanceof String typeName)) continue;
                ConditionType type = EnumNames.fromName(ConditionType.class, typeName);
                if (type == null) continue;
                String value = map.get("value") instanceof String v ? v : "";
                conditions.add(new VisibilityCondition(type, value));
        }
    }
}
