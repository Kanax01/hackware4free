package me.hackware.client.screen.clickgui.hud;

import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;

import java.util.Set;

/**
 * Global HUD text theming: a single solid color or a 2-color gradient applied
 * to text rendered by most HUD elements. Read by {@code GuiGraphicsMixin} and
 * primed per-element by {@link HudManager}.
 *
 * <p>Excluded element classes (data-color elements like VisualRange, ArmorHud,
 * ItemHud, etc.) bypass the override so their semantic colors stay intact.</p>
 *
 * <p>{@code forceMeta} lets specific draws (ModuleList brackets/meta) force a
 * fixed gray, overriding even the gradient.</p>
 */
public final class HudTheme {

    private static final HudTheme INSTANCE = new HudTheme();
    public static HudTheme get() { return INSTANCE; }

    public enum Mode { SOLID, GRADIENT, PULSE_GRADIENT }
    public enum Direction { LEFT_RIGHT, UP_DOWN }

    /** Class simple-names whose text should NOT be theme-overridden. */
    private static final Set<String> EXCLUDED = Set.of(
            "VisualRangeHud",
            "ArmorHud",
            "ItemHud",
            "InventoryHud",
            "ItemRadarHud",
            "EntityRadarHud",
            "XaeroMinimapHud",
            "HotbarHud",
            "BossBarHud",
            "SpotifyHud",
            "CompassHud",
            "PotionTimersHud"
    );

    /** Meta-text gray used for module list brackets and meta info. */
    public static final int META_GRAY = 0xFFA0A0A0;

    // ── User settings (persisted to hud config) ────────────────
    private boolean enabled = false;
    private Mode mode = Mode.SOLID;
    private int solidColor = 0xFFFFFFFF;
    private int gradientColorA = 0xFFFF55FF;
    private int gradientColorB = 0xFF55FFFF;
    private Direction direction = Direction.LEFT_RIGHT;
    /** Pulse speed in cycles per second for {@link Mode#PULSE_GRADIENT}. */
    private float pulseSpeed = 1.0f;

    // ── Per-element render state (only touched on the render thread) ──
    private boolean elementActive;
    private int elemX, elemY, elemW, elemH;
    private boolean forceMeta;
    /** Guard to prevent recursion when our mixin re-issues drawString. */
    public static final ThreadLocal<Boolean> GUARD = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private HudTheme() {}

    // ── Settings API ───────────────────────────────────────────

    public boolean isEnabled()              { return enabled; }
    public Mode    getMode()                { return mode; }
    public int     getSolidColor()          { return solidColor; }
    public int     getGradientColorA()      { return gradientColorA; }
    public int     getGradientColorB()      { return gradientColorB; }
    public Direction getDirection()         { return direction; }
    public float   getPulseSpeed()          { return pulseSpeed; }

    public void setEnabled(boolean v)          { this.enabled = v;          save(); }
    public void setMode(Mode v)                { this.mode = v;             save(); }
    public void setSolidColor(int v)           { this.solidColor = v;       save(); }
    public void setGradientColorA(int v)       { this.gradientColorA = v;   save(); }
    public void setGradientColorB(int v)       { this.gradientColorB = v;   save(); }
    public void setDirection(Direction v)      { this.direction = v;        save(); }
    public void setPulseSpeed(float v)         { this.pulseSpeed = v;       save(); }

    private void save() {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting("hud.theme.enabled", enabled);
        cfg.setHudSetting("hud.theme.mode", mode.name());
        cfg.setHudSetting("hud.theme.solidColor", solidColor);
        cfg.setHudSetting("hud.theme.gradientA", gradientColorA);
        cfg.setHudSetting("hud.theme.gradientB", gradientColorB);
        cfg.setHudSetting("hud.theme.direction", direction.name());
        cfg.setHudSetting("hud.theme.pulseSpeed", pulseSpeed);
        // setHudSetting only touches the in-memory map; flush to disk so values
        // survive a restart (matches what HudManager/HudElement do after edits).
        cfg.saveHudSettings();
    }

    public void load() {
        ConfigManager cfg = ConfigManager.get();
        Object e   = cfg.getHudSetting("hud.theme.enabled",     null);
        Object m   = cfg.getHudSetting("hud.theme.mode",        null);
        Object sc  = cfg.getHudSetting("hud.theme.solidColor",  null);
        Object ga  = cfg.getHudSetting("hud.theme.gradientA",   null);
        Object gb  = cfg.getHudSetting("hud.theme.gradientB",   null);
        Object dir = cfg.getHudSetting("hud.theme.direction",   null);
        Object ps  = cfg.getHudSetting("hud.theme.pulseSpeed",  null);
        if (e instanceof Boolean b) enabled = b;
        if (m instanceof String s)  { try { mode = Mode.valueOf(s); } catch (Exception ignored) {} }
        if (sc instanceof Number n) solidColor      = n.intValue();
        if (ga instanceof Number n) gradientColorA  = n.intValue();
        if (gb instanceof Number n) gradientColorB  = n.intValue();
        if (dir instanceof String s){ try { direction = Direction.valueOf(s); } catch (Exception ignored) {} }
        if (ps instanceof Number n) pulseSpeed      = n.floatValue();
    }

    // ── Per-element lifecycle (called from HudManager) ─────────

    public void beginElement(HudElement el) {
        if (!enabled || el == null) { elementActive = false; return; }
        if (EXCLUDED.contains(el.getClass().getSimpleName())) { elementActive = false; return; }
        elementActive = true;
        elemX = el.getX();
        elemY = el.getY();
        elemW = Math.max(1, el.getWidth());
        elemH = Math.max(1, el.getHeight());
    }

    public void endElement() {
        elementActive = false;
        forceMeta = false;
    }

    public boolean isElementActive() { return enabled && elementActive; }

    /**
     * True when the current draw should be split into per-character segments so
     * each glyph picks up its own gradient color (only horizontal gradients).
     */
    public boolean isPerCharGradient() {
        if (!enabled || !elementActive || forceMeta) return false;
        if (mode == Mode.SOLID) return false;
        return direction == Direction.LEFT_RIGHT;
    }

    // ── Meta / bracket force-gray scope ────────────────────────

    public void setForceMeta(boolean v) { this.forceMeta = v; }

    // ── Color resolver (called from GuiGraphicsMixin) ──────────

    /**
     * Returns the color that should actually be used, given the original color
     * and the draw position. When the theme is inactive or the current element
     * is excluded, the original is returned unchanged.
     */
    public int maybeOverride(int originalColor, int x, int y) {
        if (!enabled || !elementActive) return originalColor;
        int alpha = originalColor & 0xFF000000;
        if (alpha == 0) alpha = 0xFF000000; // some HUDs pass 0xRRGGBB without alpha
        if (forceMeta) {
            return alpha | (META_GRAY & 0x00FFFFFF);
        }
        int rgb;
        if (mode == Mode.SOLID) {
            rgb = solidColor & 0x00FFFFFF;
        } else {
            float t;
            if (direction == Direction.LEFT_RIGHT) {
                t = (float)(x - elemX) / (float) elemW;
            } else {
                t = (float)(y - elemY) / (float) elemH;
            }
            if (Float.isNaN(t) || Float.isInfinite(t)) t = 0f;
            if (t < 0f) t = 0f; else if (t > 1f) t = 1f;
            if (mode == Mode.PULSE_GRADIENT) {
                // Shift the spatial gradient over time using a triangle wave so it
                // ping-pongs smoothly between A and B without a hard seam.
                float phase = (System.nanoTime() / 1_000_000_000f) * pulseSpeed;
                float shifted = (t + phase) % 1f;
                if (shifted < 0f) shifted += 1f;
                t = shifted < 0.5f ? shifted * 2f : (1f - shifted) * 2f;
            }
            rgb = lerpRgb(gradientColorA, gradientColorB, t) & 0x00FFFFFF;
        }
        return alpha | rgb;
    }

    private static int lerpRgb(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.round(ar + (br - ar) * t);
        int g = Math.round(ag + (bg - ag) * t);
        int bl = Math.round(ab + (bb - ab) * t);
        return (r << 16) | (g << 8) | bl;
    }
}
