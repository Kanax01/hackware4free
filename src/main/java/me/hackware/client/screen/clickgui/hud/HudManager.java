package me.hackware.client.screen.clickgui.hud;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.render.Render2DEvent;
import me.hackware.client.mixin.ChatScreenAccessor;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.screen.clickgui.hud.elements.impl.BossBarHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.HotbarHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.StaticTextHud;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;

import java.util.*;

/**
 * Singleton that owns all HUD elements and renders them in-game.
 * Initialized once during mod startup so elements appear immediately,
 * without needing to open the HUD editor first.
 */
public class HudManager {

    private static final HudManager INSTANCE = new HudManager();
    public static HudManager get() { return INSTANCE; }

    private final List<HudElement> elements = new ArrayList<>();
    private boolean initialized = false;
    private float textScale = 2.0f;
    private boolean fractionalScaling = false;
    private boolean snapping = true;
    private int snapDistance = 5;
    private int screenMargin = 2;

    private static final float CHATBAR_CLEARANCE_PX = 3.0f;
    private static final float CHATBAR_ANIMATION_SPEED = 16.0f;
    private static final float CHATBAR_OFFSET_EPSILON = 0.05f;
    private final Map<String, Float> chatbarOffsets = new HashMap<>();
    private long lastRenderNanos = 0L;

    private HudManager() {}

    /** Call once after config is loaded. Creates elements and registers the render listener. */
    public void init() {
        if (initialized) return;
        initialized = true;
        elements.add(new HotbarHud());
        elements.add(new BossBarHud());
        if (me.hackware.client.compat.xaero.XaeroMinimapCompat.isAvailable()) {
            elements.add(new me.hackware.client.screen.clickgui.hud.elements.impl.XaeroMinimapHud());
        }
        restoreUserElements();
        loadTextScale();
        HudTheme.get().load();
        reloadGroups();
        EventBus.get().register(this);
    }

    /** Restore user-created elements from config so they appear without opening the editor. */
    private void restoreUserElements() {
        Object raw = ConfigManager.get().getHudSetting("hud.userElements", List.of());
        if (!(raw instanceof List<?> userEntries)) return;
        Set<String> existing = new HashSet<>();
        for (HudElement e : elements) existing.add(e.getId());
        for (Object rawEntry : userEntries) {
            if (rawEntry instanceof Map<?, ?> map) {
                Object type = map.get("type");
                Object id = map.get("id");
                if (type instanceof String t && id instanceof String i && !existing.contains(i)) {
                    elements.add(HudEditorTab.createElementByType(t, i, 0, 0));
                }
            } else if (rawEntry instanceof String id && !existing.contains(id)) {
                // Backward compatibility: plain string IDs are StaticTextHud
                elements.add(new StaticTextHud(id, 0, 0, ""));
            }
        }
    }

    public List<HudElement> getElements() { return elements; }

    public float getTextScale() { return textScale / 2.0f; }

    public float getTextScaleSetting() { return textScale; }

    public boolean isFractionalScaling() { return fractionalScaling; }

    public void setFractionalScaling(boolean enabled) {
        float oldEffective = this.textScale / 2.0f;
        this.fractionalScaling = enabled;
        if (!enabled) this.textScale = Math.round(textScale);
        float newEffective = this.textScale / 2.0f;
        if (oldEffective != newEffective) rescalePositions(oldEffective, newEffective);
        ConfigManager.get().setHudSetting("hud.fractionalScaling", enabled);
        ConfigManager.get().saveHudSettings();
    }

    public boolean isSnapping() { return snapping; }

    public int getSnapDistance() { return snapDistance; }

    public void setSnapping(boolean enabled) {
        this.snapping = enabled;
        ConfigManager.get().setHudSetting("hud.snapping", enabled);
        ConfigManager.get().saveHudSettings();
    }

    public void setSnapDistance(int distance) {
        this.snapDistance = Math.max(1, Math.min(distance, 20));
        ConfigManager.get().setHudSetting("hud.snapDistance", this.snapDistance);
        ConfigManager.get().saveHudSettings();
    }

    public int getScreenMargin() { return screenMargin; }

    public void setScreenMargin(int margin) {
        this.screenMargin = Math.max(0, Math.min(margin, 50));
        ConfigManager.get().setHudSetting("hud.screenMargin", this.screenMargin);
        ConfigManager.get().saveHudSettings();
    }

    public void setTextScale(float scale) {
        float oldEffective = this.textScale / 2.0f;
        if (fractionalScaling) {
            this.textScale = Math.round(scale * 20.0f) / 20.0f;
        } else {
            this.textScale = Math.round(scale);
        }
        this.textScale = Math.max(1.0f, Math.min(this.textScale, 6.0f));
        float newEffective = this.textScale / 2.0f;
        if (oldEffective != newEffective) rescalePositions(oldEffective, newEffective);
        ConfigManager.get().setHudSetting("hud.textScale", this.textScale);
        ConfigManager.get().saveHudSettings();
    }

    /**
     * Proportionally reposition all elements when text scale changes.
     * Scaling positions by (newScale / oldScale) from the origin preserves
     * all touching / adjacency relationships between elements.
     */
    private void rescalePositions(float oldScale, float newScale) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getWindow() == null) return;
        float hs = HudElement.hudScale();
        int screenW = (int) (mc.getWindow().getGuiScaledWidth() / hs);
        int screenH = (int) (mc.getWindow().getGuiScaledHeight() / hs);
        if (screenW <= 0 || screenH <= 0) return;
        float ratio = newScale / oldScale;
        for (HudElement element : elements) {
            element.resolve(screenW, screenH);
            element.setPosition(Math.round(element.getX() * ratio), Math.round(element.getY() * ratio));
            element.clamp(screenW, screenH);
            element.savePosition(screenW, screenH);
        }
    }

    private void loadTextScale() {
        Object val = ConfigManager.get().getHudSetting("hud.textScale", null);
        if (val instanceof Number n) textScale = Math.max(1.0f, Math.min(n.floatValue(), 6.0f));
        Object frac = ConfigManager.get().getHudSetting("hud.fractionalScaling", null);
        if (frac instanceof Boolean b) fractionalScaling = b;
        Object snap = ConfigManager.get().getHudSetting("hud.snapping", null);
        if (snap instanceof Boolean b) snapping = b;
        Object dist = ConfigManager.get().getHudSetting("hud.snapDistance", null);
        if (dist instanceof Number n) snapDistance = Math.max(1, Math.min(n.intValue(), 20));
        Object mar = ConfigManager.get().getHudSetting("hud.screenMargin", null);
        if (mar instanceof Number n) screenMargin = Math.max(0, Math.min(n.intValue(), 50));
    }

    // ─── Runtime list-group layout (mirrors HudEditorTab's group layout, skipping hidden) ───

    /** Cross-axis alignment for list children: 0=Auto, 1=Start, 2=Center, 3=End */
    /** Expand anchor: 0=Auto, 1=Left/Top, 2=Center, 3=Right/Bottom */
    private record RuntimeGroup(boolean isList, int gap, boolean horizontal, int hAlign, int vAlign,
                                int expandAnchorX, int expandAnchorY,
                                List<String> elementIds, List<RuntimeGroup> childGroups,
                                List<Object> childOrder) {}

    private record FloatBounds(float left, float top, float right, float bottom) {
        boolean intersects(FloatBounds other) {
            return right > other.left && left < other.right && bottom > other.top && top < other.bottom;
        }
    }

    private List<RuntimeGroup> runtimeGroups = List.of();

    /** Per-element group layout info: {clampLeft, clampRight, clampTop, clampBottom, resolvedEAX (1-3), resolvedEAY (1-3)}. */
    private Map<String, int[]> collectListMemberGroupInfo(Map<String, HudElement> elementMap, int screenW, int screenH) {
        Map<String, int[]> result = new HashMap<>();
        collectListMemberGroupInfo(runtimeGroups, elementMap, result, screenW, screenH);
        return result;
    }

    private void collectListMemberGroupInfo(List<RuntimeGroup> groups, Map<String, HudElement> elementMap,
                                            Map<String, int[]> result, int screenW, int screenH) {
        for (RuntimeGroup group : groups) {
            if (group.isList()) {
                int[] info = computeGroupInfo(group, elementMap, screenW, screenH);
                for (String id : group.elementIds()) result.put(id, info);
            }
            collectListMemberGroupInfo(group.childGroups(), elementMap, result, screenW, screenH);
        }
    }

    /** Compute {clampL?1:0, clampR?1:0, clampT?1:0, clampB?1:0, eax, eay} for a list group. */
    private int[] computeGroupInfo(RuntimeGroup group, Map<String, HudElement> elementMap,
                                   int screenW, int screenH) {
        boolean cL = true, cR = true, cT = true, cB = true;
        int eax = group.expandAnchorX(); // 0=auto, 1=left, 2=center, 3=right
        int eay = group.expandAnchorY(); // 0=auto, 1=top, 2=center, 3=bottom
        if (eax == 0 || eay == 0) {
            int[] bounds = visibleBounds(group, elementMap);
            if (bounds != null) {
                int m = getScreenMargin();
                if (eax == 0) {
                    boolean atLeft  = bounds[0] <= m;
                    boolean atRight = bounds[2] >= screenW - m;
                    if (atLeft && !atRight) eax = 1;
                    else if (atRight && !atLeft) eax = 3;
                    else if (atLeft) { eax = Math.abs(bounds[0] - m) <= Math.abs(bounds[2] - (screenW - m)) ? 1 : 3; }
                    else { int cx = (bounds[0] + bounds[2]) / 2; eax = cx < screenW / 3 ? 1 : cx > 2 * screenW / 3 ? 3 : 2; }
                }
                if (eay == 0) {
                    boolean atTop    = bounds[1] <= m;
                    boolean atBottom = bounds[3] >= screenH - m;
                    if (atTop && !atBottom) eay = 1;
                    else if (atBottom && !atTop) eay = 3;
                    else if (atTop) { eay = Math.abs(bounds[1] - m) <= Math.abs(bounds[3] - (screenH - m)) ? 1 : 3; }
                    else { int cy = (bounds[1] + bounds[3]) / 2; eay = cy < screenH / 3 ? 1 : cy > 2 * screenH / 3 ? 3 : 2; }
                }
            }
        }
        if (group.horizontal()) {
            // Main axis is X: clamp origin side, allow overflow on opposite
            switch (eax) { case 1 -> cR = false; case 3 -> cL = false; case 2 -> { cL = false; cR = false; } }
        } else {
            // Main axis is Y: clamp origin side, allow overflow on opposite
            switch (eay) { case 1 -> cB = false; case 3 -> cT = false; case 2 -> { cT = false; cB = false; } }
        }
        return new int[]{cL?1:0, cR?1:0, cT?1:0, cB?1:0, eax, eay};
    }

    /** Reload group structure from config.  Called from HudEditorTab after saving. */
    public void reloadGroups() {
        Object raw = ConfigManager.get().getHudSetting("hud.groups", List.of());
        List<RuntimeGroup> loaded = new ArrayList<>();
        if (raw instanceof List<?> groupList) {
            for (Object g : groupList) {
                RuntimeGroup rg = parseRuntimeGroup(g);
                if (rg != null) loaded.add(rg);
            }
        }
        runtimeGroups = loaded;
    }

    private static RuntimeGroup parseRuntimeGroup(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) return null;
        boolean isList = Boolean.TRUE.equals(map.get("list"));
        int gap = map.get("gap") instanceof Number n ? n.intValue() : 0;
        boolean horizontal = Boolean.TRUE.equals(map.get("horizontal"));
        int hAlign = parseAlign(map.get("hAlign"));
        int vAlign = parseAlign(map.get("vAlign"));
        int expandAnchorX = parseExpandAnchor(map.get("expandAnchorX"));
        int expandAnchorY = parseExpandAnchor(map.get("expandAnchorY"));
        List<String> elementIds = new ArrayList<>();
        if (map.get("elements") instanceof List<?> elems) {
            for (Object e : elems) if (e instanceof String s) elementIds.add(s);
        }
        List<RuntimeGroup> children = new ArrayList<>();
        if (map.get("groups") instanceof List<?> groups) {
            for (Object g : groups) {
                RuntimeGroup rg = parseRuntimeGroup(g);
                if (rg != null) children.add(rg);
            }
        }
        List<Object> childOrder = new ArrayList<>();
        if (map.get("childOrder") instanceof List<?> co) {
            childOrder.addAll(co);
        }
        if (elementIds.isEmpty() && children.isEmpty()) return null;
        return new RuntimeGroup(isList, gap, horizontal, hAlign, vAlign, expandAnchorX, expandAnchorY, elementIds, children, childOrder);
    }

    private static int parseExpandAnchor(Object raw) {
        if (!(raw instanceof String s)) return 0;
        return switch (s) {
            case "LEFT", "TOP" -> 1;
            case "CENTER" -> 2;
            case "RIGHT", "BOTTOM" -> 3;
            default -> 0; // AUTO
        };
    }

    private static int parseAlign(Object raw) {
        if (!(raw instanceof String s)) return 0;
        return switch (s.toUpperCase()) {
            case "START" -> 1;
            case "CENTER" -> 2;
            case "END" -> 3;
            default -> 0;
        };
    }

    private void applyRuntimeLayouts(Map<String, HudElement> elementMap, int screenW, int screenH) {
        for (RuntimeGroup group : runtimeGroups) {
            applyRuntimeLayout(group, elementMap, screenW, screenH);
        }
    }

    private void applyRuntimeLayout(RuntimeGroup group, Map<String, HudElement> elementMap, int screenW, int screenH) {
        for (RuntimeGroup child : group.childGroups) {
            applyRuntimeLayout(child, elementMap, screenW, screenH);
        }
        if (!group.isList) return;

        int[] bounds = visibleBounds(group, elementMap);
        if (bounds == null) return;

        float ts = getTextScale();
        int scaledGap = Math.round((group.gap + 1) * ts);

        // Cross-axis alignment
        int crossAlign = group.horizontal ? group.vAlign : group.hAlign;
        // Resolve Auto (0) to Start/Center/End based on screen-thirds position
        if (crossAlign == 0) {
            if (group.horizontal) {
                int bcy = (bounds[1] + bounds[3]) / 2;
                if (bcy < screenH / 3) crossAlign = 1;
                else if (bcy > 2 * screenH / 3) crossAlign = 3;
                else crossAlign = 2;
            } else {
                int bcx = (bounds[0] + bounds[2]) / 2;
                if (bcx < screenW / 3) crossAlign = 1;
                else if (bcx > 2 * screenW / 3) crossAlign = 3;
                else crossAlign = 2;
            }
        }
        int crossStart = group.horizontal ? bounds[1] : bounds[0];
        int crossSize = group.horizontal ? (bounds[3] - bounds[1]) : (bounds[2] - bounds[0]);

        // Use the first ordered child's position as the main-axis origin,
        // even if that child is zero-size (collapsed) or hidden.  This ensures
        // that when a leading element collapses or hides, subsequent elements
        // shift to fill its space instead of staying at their anchor-resolved
        // positions (which were saved with the leading element's size baked in).
        List<Object> ordered = orderedChildren(group, elementMap);
        int cx = bounds[0], cy = bounds[1];
        boolean firstChildAnchored = false;
        for (Object first : ordered) {
            if (first instanceof HudElement el) {
                if (group.horizontal) cx = el.getX();
                else                  cy = el.getY();
                firstChildAnchored = true;
                break;
            } else if (first instanceof RuntimeGroup cg) {
                int[] cb = visibleBounds(cg, elementMap);
                if (cb != null) {
                    if (group.horizontal) cx = cb[0];
                    else                  cy = cb[1];
                    firstChildAnchored = true;
                    break;
                }
            }
        }
        for (Object child : ordered) {
            if (child instanceof RuntimeGroup cg) {
                int[] cb = visibleBounds(cg, elementMap);
                if (cb == null) continue;
                int dx = cx - cb[0], dy = cy - cb[1];
                int childCross = group.horizontal ? (cb[3] - cb[1]) : (cb[2] - cb[0]);
                int aligned = runtimeAlignedCrossPos(crossAlign, crossStart, crossSize, childCross);
                if (group.horizontal) dy = aligned - cb[1];
                else                  dx = aligned - cb[0];
                moveGroup(cg, elementMap, dx, dy);
                int extent = group.horizontal
                        ? visualGroupExtent(cg, elementMap, true, ts, screenW, screenH)
                        : visualGroupExtent(cg, elementMap, false, ts, screenW, screenH);
                if (group.horizontal) cx += extent + scaledGap;
                else                  cy += extent + scaledGap;
            } else if (child instanceof HudElement el) {
                if (!el.areConditionsMet()) continue;
                int mainSize = group.horizontal ? el.getWidth() : el.getHeight();
                if (mainSize <= 0) continue;
                int posX = cx, posY = cy;
                int elCross = group.horizontal ? el.getHeight() : el.getWidth();
                if (group.horizontal) posY = runtimeAlignedCrossPos(crossAlign, crossStart, crossSize, elCross);
                else                  posX = runtimeAlignedCrossPos(crossAlign, crossStart, crossSize, elCross);
                el.setPosition(posX, posY);
                // Pre-compensate for render()'s textScale expand-anchor shift so visual gaps stay correct
                if (ts != 1.0f) {
                    if (group.horizontal) {
                        float ao = switch (el.resolvedExpandX(screenW)) {
                            case CENTER -> el.getWidth() / 2f;
                            case RIGHT -> (float) el.getWidth();
                            default -> 0f;
                        };
                        if (ao != 0f) el.setPosition(posX + Math.round(ao * (ts - 1)), posY);
                    } else {
                        float ao = switch (el.resolvedExpandY(screenH)) {
                            case CENTER -> el.getHeight() / 2f;
                            case BOTTOM -> (float) el.getHeight();
                            default -> 0f;
                        };
                        if (ao != 0f) el.setPosition(posX, posY + Math.round(ao * (ts - 1)));
                    }
                }
                if (group.horizontal) cx += Math.round(el.getWidth() * ts) + scaledGap;
                else                  cy += Math.round(el.getHeight() * ts) + scaledGap;
            }
        }

        // ── Expand anchor compensation ──
        int[] newBounds = visibleBounds(group, elementMap);
        if (newBounds != null) {
            int shiftX = 0, shiftY = 0;
            int m = getScreenMargin();
            int eax = group.expandAnchorX;
            if (eax == 0) { // AUTO — edge-snap first, then screen-thirds fallback
                boolean atLeft  = bounds[0] <= m;
                boolean atRight = bounds[2] >= screenW - m;
                if (atLeft && !atRight) eax = 1;
                else if (atRight && !atLeft) eax = 3;
                else if (atLeft) { eax = Math.abs(bounds[0] - m) <= Math.abs(bounds[2] - (screenW - m)) ? 1 : 3; }
                else { int bcx = (bounds[0] + bounds[2]) / 2; eax = bcx < screenW / 3 ? 1 : bcx > 2 * screenW / 3 ? 3 : 2; }
            }
            shiftX = switch (eax) {
                case 2 -> (bounds[0] + bounds[2]) / 2 - (newBounds[0] + newBounds[2]) / 2;
                case 3 -> bounds[2] - newBounds[2];
                default -> 0; // 1=Left/Start, 0=Auto fallback
            };
            int eay = group.expandAnchorY;
            if (eay == 0) { // AUTO — edge-snap first, then screen-thirds fallback
                boolean atTop    = bounds[1] <= m;
                boolean atBottom = bounds[3] >= screenH - m;
                if (atTop && !atBottom) eay = 1;
                else if (atBottom && !atTop) eay = 3;
                else if (atTop) { eay = Math.abs(bounds[1] - m) <= Math.abs(bounds[3] - (screenH - m)) ? 1 : 3; }
                else { int bcy = (bounds[1] + bounds[3]) / 2; eay = bcy < screenH / 3 ? 1 : bcy > 2 * screenH / 3 ? 3 : 2; }
            }
            shiftY = switch (eay) {
                case 2 -> (bounds[1] + bounds[3]) / 2 - (newBounds[1] + newBounds[3]) / 2;
                case 3 -> bounds[3] - newBounds[3];
                default -> 0; // 1=Top/Start, 0=Auto fallback
            };
            // When first-child anchoring placed the layout origin, the main axis
            // is already correctly anchored to that child's anchor-resolved
            // position; any remaining shift along the main axis would re-introduce
            // gaps from collapsed leading elements (whose stale offsets are baked
            // into `bounds`).  Cross-axis compensation is still applied.
            if (firstChildAnchored) {
                if (group.horizontal) shiftX = 0;
                else                  shiftY = 0;
            }
            if (shiftX != 0 || shiftY != 0) {
                moveGroup(group, elementMap, shiftX, shiftY);
            }
        }
    }

    /** Compute the cross-axis position. align: 0=Auto, 1=Start, 2=Center, 3=End. */
    private static int runtimeAlignedCrossPos(int align, int containerStart, int containerSize, int childSize) {
        return switch (align) {
            case 2 -> containerStart + (containerSize - childSize) / 2;
            case 3 -> containerStart + containerSize - childSize;
            default -> containerStart;  // 0=Auto, 1=Start
        };
    }

    private int[] visibleBounds(RuntimeGroup group, Map<String, HudElement> em) {
        int x1 = Integer.MAX_VALUE, y1 = Integer.MAX_VALUE;
        int x2 = Integer.MIN_VALUE, y2 = Integer.MIN_VALUE;
        boolean any = false;
        for (String id : group.elementIds) {
            HudElement el = em.get(id);
            if (el == null || !el.areConditionsMet()) continue;
            if (el.getWidth() <= 0 && el.getHeight() <= 0) continue;
            x1 = Math.min(x1, el.getX()); y1 = Math.min(y1, el.getY());
            x2 = Math.max(x2, el.getX() + el.getWidth()); y2 = Math.max(y2, el.getY() + el.getHeight());
            any = true;
        }
        for (RuntimeGroup child : group.childGroups) {
            int[] cb = visibleBounds(child, em);
            if (cb == null) continue;
            x1 = Math.min(x1, cb[0]); y1 = Math.min(y1, cb[1]);
            x2 = Math.max(x2, cb[2]); y2 = Math.max(y2, cb[3]);
            any = true;
        }
        if (any) {
            // Phantom min-size enforcement: collapsed elements (e.g. HotbarHud
            // in spectator) still reserve their nominal width/height so the
            // container preserves its overall footprint.
            int reservedW = 0, reservedH = 0;
            for (String id : group.elementIds) {
                HudElement el = em.get(id);
                if (el == null) continue;
                reservedW = Math.max(reservedW, el.getReservedWidth());
                reservedH = Math.max(reservedH, el.getReservedHeight());
            }
            if (reservedW > 0) x2 = Math.max(x2, x1 + reservedW);
            if (reservedH > 0) y2 = Math.max(y2, y1 + reservedH);
        }
        return any ? new int[]{x1, y1, x2, y2} : null;
    }

    /** Compute the visual extent of a runtime group in one axis, accounting for textScale expand-anchor shifts. */
    private int visualGroupExtent(RuntimeGroup group, Map<String, HudElement> em,
                                  boolean horizontal, float ts, int screenW, int screenH) {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (String id : group.elementIds) {
            HudElement el = em.get(id);
            if (el == null || !el.areConditionsMet()) continue;
            if (el.getWidth() <= 0 && el.getHeight() <= 0) continue;
            int pos = horizontal ? el.getX() : el.getY();
            int size = horizontal ? el.getWidth() : el.getHeight();
            float anchorOff;
            if (horizontal) {
                anchorOff = switch (el.resolvedExpandX(screenW)) {
                    case CENTER -> size / 2f;
                    case RIGHT -> (float) size;
                    default -> 0f;
                };
            } else {
                anchorOff = switch (el.resolvedExpandY(screenH)) {
                    case CENTER -> size / 2f;
                    case BOTTOM -> (float) size;
                    default -> 0f;
                };
            }
            int visualStart = pos + Math.round(anchorOff * (1 - ts));
            int visualEnd = visualStart + Math.round(size * ts);
            min = Math.min(min, visualStart);
            max = Math.max(max, visualEnd);
        }
        for (RuntimeGroup child : group.childGroups) {
            int childExtent = visualGroupExtent(child, em, horizontal, ts, screenW, screenH);
            if (childExtent <= 0) continue;
            int[] cb = visibleBounds(child, em);
            if (cb == null) continue;
            // Use the unscaled min as approximate visual min — the child extent already covers
            // the full visual span, so we compute the visual start from the child's bounds.
            int childMin = horizontal ? cb[0] : cb[1];
            min = Math.min(min, childMin);
            max = Math.max(max, childMin + childExtent);
        }
        return min > max ? 0 : max - min;
    }

    private List<Object> orderedChildren(RuntimeGroup group, Map<String, HudElement> em) {
        if (group.isList && !group.childOrder.isEmpty()) {
            List<Object> result = new ArrayList<>();
            for (Object entry : group.childOrder) {
                if (entry instanceof String id) {
                    HudElement el = em.get(id);
                    if (el != null) result.add(el);
                } else if (entry instanceof Number idx) {
                    int i = idx.intValue();
                    if (i >= 0 && i < group.childGroups.size()) {
                        result.add(group.childGroups.get(i));
                    }
                }
            }
            return result;
        }
        List<Object> children = new ArrayList<>(group.childGroups);
        for (String id : group.elementIds) {
            HudElement el = em.get(id);
            if (el != null) children.add(el);
        }
        children.sort((a, b) -> {
            if (group.horizontal) {
                int ax = childLeft(a, em), bx = childLeft(b, em);
                if (ax != bx) return Integer.compare(ax, bx);
                return Integer.compare(childTop(a, em), childTop(b, em));
            }
            int ay = childTop(a, em), by = childTop(b, em);
            if (ay != by) return Integer.compare(ay, by);
            return Integer.compare(childLeft(a, em), childLeft(b, em));
        });
        return children;
    }

    private int childTop(Object child, Map<String, HudElement> em) {
        if (child instanceof RuntimeGroup g) { int[] b = visibleBounds(g, em); return b != null ? b[1] : Integer.MAX_VALUE; }
        if (child instanceof HudElement el) return el.getY();
        return Integer.MAX_VALUE;
    }

    private int childLeft(Object child, Map<String, HudElement> em) {
        if (child instanceof RuntimeGroup g) { int[] b = visibleBounds(g, em); return b != null ? b[0] : Integer.MAX_VALUE; }
        if (child instanceof HudElement el) return el.getX();
        return Integer.MAX_VALUE;
    }

    private void moveGroup(RuntimeGroup group, Map<String, HudElement> em, int dx, int dy) {
        for (String id : group.elementIds) {
            HudElement el = em.get(id);
            if (el != null && el.areConditionsMet()) el.setPosition(el.getX() + dx, el.getY() + dy);
        }
        for (RuntimeGroup child : group.childGroups) moveGroup(child, em, dx, dy);
    }

    private float updateRenderDeltaMs() {
        long now = System.nanoTime();
        if (lastRenderNanos == 0L) {
            lastRenderNanos = now;
            return 16.666f;
        }
        float deltaMs = (now - lastRenderNanos) / 1_000_000.0f;
        lastRenderNanos = now;
        return Math.max(0.0f, Math.min(deltaMs, 50.0f));
    }

    private FloatBounds getChatbarBounds(Minecraft mc, float hudScale) {
        if (!(mc.screen instanceof ChatScreen chatScreen)) return null;

        EditBox input = ((ChatScreenAccessor) chatScreen).hackware$getInput();
        if (input == null) return null;

        float pad = CHATBAR_CLEARANCE_PX;
        return new FloatBounds(
                (input.getX() - pad) / hudScale,
                (input.getY() - pad) / hudScale,
                (input.getX() + input.getWidth() + pad) / hudScale,
                (input.getY() + input.getHeight() + pad) / hudScale);
    }

    private float updateChatbarOffset(HudElement element, FloatBounds chatbarBounds,
                                      int screenW, int screenH, float textScale, float deltaMs) {
        float target = 0.0f;
        if (chatbarBounds != null) {
            FloatBounds elementBounds = visualBounds(element, screenW, screenH, textScale);
            if (elementBounds.intersects(chatbarBounds)) {
                target = Math.max(0.0f, elementBounds.bottom() - chatbarBounds.top());
            }
        }

        String id = element.getId();
        float current = chatbarOffsets.getOrDefault(id, 0.0f);
        float next = animateChatbarOffset(current, target, deltaMs);

        if (target == 0.0f && next <= CHATBAR_OFFSET_EPSILON) {
            chatbarOffsets.remove(id);
            return 0.0f;
        }

        chatbarOffsets.put(id, next);
        return next;
    }

    private FloatBounds visualBounds(HudElement element, int screenW, int screenH, float textScale) {
        if (textScale == 1.0f) {
            return new FloatBounds(element.getX(), element.getY(),
                    element.getX() + element.getWidth(), element.getY() + element.getHeight());
        }

        float ax = switch (element.resolvedExpandX(screenW)) {
            case LEFT, AUTO -> element.getX();
            case CENTER -> element.getX() + element.getWidth() / 2.0f;
            case RIGHT -> element.getX() + element.getWidth();
        };
        float ay = switch (element.resolvedExpandY(screenH)) {
            case TOP, AUTO -> element.getY();
            case CENTER -> element.getY() + element.getHeight() / 2.0f;
            case BOTTOM -> element.getY() + element.getHeight();
        };

        float left = ax - (ax - element.getX()) * textScale;
        float top = ay - (ay - element.getY()) * textScale;
        float width = element.getWidth() * textScale;
        float height = element.getHeight() * textScale;
        return new FloatBounds(left, top, left + width, top + height);
    }

    private float animateChatbarOffset(float current, float target, float deltaMs) {
        if (Math.abs(current - target) <= CHATBAR_OFFSET_EPSILON) return target;
        float alpha = 1.0f - (float) Math.exp(-CHATBAR_ANIMATION_SPEED * (deltaMs / 1000.0f));
        float next = current + (target - current) * alpha;
        return Math.abs(next - target) <= CHATBAR_OFFSET_EPSILON ? target : next;
    }

    @SubscribeEvent
    private void onRender2D(Render2DEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ClickGUIScreen) return;
        var font = mc.font;
        var graphics = event.getGraphics();
        float hs = HudElement.hudScale();
        float ts = getTextScale();
        float deltaMs = updateRenderDeltaMs();
        FloatBounds chatbarBounds = getChatbarBounds(mc, hs);
        int sw = (int) (event.getScreenWidth() / hs);
        int sh = (int) (event.getScreenHeight() / hs);
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(hs, hs);
        Map<String, HudElement> elementMap = new LinkedHashMap<>();
        for (HudElement element : elements) {
            element.resolve(sw, sh);
            if (!element.areConditionsMet()) {
                element.setPosition(0, 0);
            }
            elementMap.put(element.getId(), element);
        }
        applyRuntimeLayouts(elementMap, sw, sh);
        Map<String, int[]> groupInfoMap = collectListMemberGroupInfo(elementMap, sw, sh);
        for (HudElement element : elements) {
            if (!element.areConditionsMet()) {
                chatbarOffsets.remove(element.getId());
                continue;
            }
            if (element.getWidth() <= 0 && element.getHeight() <= 0) {
                chatbarOffsets.remove(element.getId());
                continue;
            }
            int[] info = groupInfoMap.get(element.getId());
            if (info != null) {
                element.setClampSides(info[0]==1, info[1]==1, info[2]==1, info[3]==1);
                element.setExpandOverrides(intToExpandX(info[4]), intToExpandY(info[5]));
            }
            element.clamp(sw, sh);
            float chatbarOffset = updateChatbarOffset(element, chatbarBounds, sw, sh, ts, deltaMs);
            boolean shifted = chatbarOffset > CHATBAR_OFFSET_EPSILON;
            if (shifted) pose.pushMatrix();
            try {
                if (shifted) pose.translate(0.0f, -chatbarOffset);
                me.hackware.client.systems.modules.categories.client.Fonts.beginHudPass();
                try {
                    HudTheme.get().beginElement(element);
                    try {
                        element.render(graphics, font, ts);
                    } finally {
                        HudTheme.get().endElement();
                    }
                } finally {
                    me.hackware.client.systems.modules.categories.client.Fonts.endHudPass();
                }
            } finally {
                if (shifted) pose.popMatrix();
            }
            if (info != null) {
                element.resetClampSides();
                element.clearExpandOverrides();
            }
        }
        pose.popMatrix();
    }

    private static HudElement.ExpandAnchorX intToExpandX(int v) {
        return switch (v) { case 1 -> HudElement.ExpandAnchorX.LEFT; case 3 -> HudElement.ExpandAnchorX.RIGHT; default -> HudElement.ExpandAnchorX.CENTER; };
    }

    private static HudElement.ExpandAnchorY intToExpandY(int v) {
        return switch (v) { case 1 -> HudElement.ExpandAnchorY.TOP; case 3 -> HudElement.ExpandAnchorY.BOTTOM; default -> HudElement.ExpandAnchorY.CENTER; };
    }
}
