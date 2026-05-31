package me.hackware.client.screen.clickgui.hud;

import static me.hackware.client.screen.clickgui.GuiConstants.TAB_HEIGHT;
import static me.hackware.client.screen.clickgui.GuiUtils.hsvToRgb;
import static me.hackware.client.screen.clickgui.GuiUtils.rgbToHsv;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ListIterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;

import me.hackware.api.util.ChatUtils;
import me.hackware.api.util.EnumNames;
import me.hackware.client.HackwareClient;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.screen.clickgui.GuiConstants;
import me.hackware.client.screen.clickgui.GuiUtils;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.screen.clickgui.hud.elements.ListHud;
import me.hackware.client.screen.clickgui.hud.elements.TemplateTextHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.ActiveModulesHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.ArmorHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.CompassHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.EntityRadarHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.InteractionHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.InventoryHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.ItemHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.ItemRadarHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.ModuleListHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.NotificationsHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.PingHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.PotionTimersHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.FactsHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.SpotifyHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.StaticTextHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.TargetInfoHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.TpsHud;
import me.hackware.client.screen.clickgui.hud.elements.impl.VisualRangeHud;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * HUD editor tab – renders a 3×3 guide grid using 1px-unscaled dashed lines,
 * and manages draggable HUD elements.
 */
public class HudEditorTab {

    /** Grid line colour (semi-transparent white). */
    private static final int GRID_COLOR = 0x55FFFFFF;
    /** Dash length in physical (unscaled) pixels. */
    private static final int DASH_ON  = 5;
    /** Gap length in physical (unscaled) pixels. */
    private static final int DASH_OFF = 5;
    /** Selection box colours. */
    private static final int SEL_BOX_FILL   = 0x220088FF;
    private static final int SEL_BOX_BORDER = 0xAA0088FF;
    /** Element border colours. */
    private static final int EDITOR_BORDER_DEFAULT  = 0xFF808080;
    private static final int EDITOR_BORDER_SELECTED = 0xFF4488FF;
    private static final int GROUP_BORDER_DEFAULT   = EDITOR_BORDER_DEFAULT;
    private static final int SNAP_LINE_COLOR        = 0xCCFF0000;
    /** Context menu colours. */
    private static final int CTX_BG        = 0xF0111111;
    private static final int CTX_BORDER    = 0xFF333333;
    private static final int CTX_HOVER_BG  = 0x30FFFFFF;
    private static final int CTX_TEXT       = 0xFFCCCCCC;
    private static final int CTX_TEXT_DIM   = 0xFF888888;
    private static final int CTX_TEXT_DISABLED = 0xFF555555;
    private static final int PROP_BG         = 0xF00B0B10;
    private static final int PROP_BORDER     = 0xFF3A2833;
    private static final int PROP_HEADER_BG  = 0xF0161018;
    private static final int PROP_ACCENT     = 0xFFFF0080;
    private static final int PROP_ACCENT_DIM = 0x70FF0080;
    private static final int PROP_SHADOW     = 0x70000000;
    private static final int PROP_CARD_BG    = 0x58181820;
    private static final int PROP_CARD_HOVER = 0x7622222B;
    private static final int PROP_CARD_ACTIVE = 0x7A2A1020;
    private static final int PROP_DIVIDER    = 0x553A3A42;
    private static final int PROP_BUTTON_BG  = 0x40202028;
    private static final int PROP_BUTTON_HOVER = 0x70352A34;
    private static final int SWITCH_WIDTH     = 26;
    private static final int SWITCH_HEIGHT    = 10;
    private static final int SWITCH_KNOB      = 14;
    private static final int SWITCH_TRACK_OFF = 0xFF3A3A3A;
    private static final int SWITCH_TRACK_ON  = 0x60FF0080;
    private static final int SWITCH_KNOB_COL  = 0xFF9E9E9E;
    private static final int SWITCH_KNOB_HOVER = 0xFFBDBDBD;
    private static final int SWITCH_KNOB_ON   = 0xFFFF0080;
    private static final int SWITCH_KNOB_ON_HOVER = 0xFFFF60B0;
    private static final int SWITCH_KNOB_SHADOW = 0x30000000;
    private static final int SLIDER_TRACK_H   = 4;
    private static final int SLIDER_THUMB_W   = 10;
    private static final int SLIDER_TRACK_BG  = 0xFF333333;
    private static final int SLIDER_FILL_COL  = 0xFFFF0080;
    private static final int SLIDER_THUMB_COL = 0xFFFF0080;
    private static final int SLIDER_THUMB_HOVER = 0xFFFF60B0;
    private static final int SLIDER_THUMB_SHADOW = 0x30000000;
    private static final int NUM_FIELD_WIDTH  = 32;
    private static final int PROP_FIELD_BG   = 0x80101015;
    private static final int PROP_FIELD_BORDER = 0xFF3A3038;
    private static final int PROP_LABEL_DIM  = 0xFF9C96A0;
    private static final int PROP_VALUE_COL  = 0xFFEAE7EC;
    private static final int CTX_ITEM_PAD_H    = 6;
    private static final int CTX_ITEM_PAD_V    = 2;
    private static final int CTX_MENU_PAD_V    = 2;
    private static final int CTX_SHORTCUT_GAP  = 12;
    private static final int CTX_SEP_MARGIN    = 2;   // vertical margin above & below each divider
    private static final int CTX_SUBMENU_GAP   = 0;
    private static final int PROP_WIDTH = 224;
    private static final int PROP_HEADER_HEIGHT = 21;
    private static final int PROP_PAD = 8;
    private static final int PROP_ROW_HEIGHT = 20;
    private static final int PROP_ROW_GAP = 2;
    private static final int PROP_SECTION_GAP = 5;
    private static final int PROP_BUTTON_SIZE = 14;
    private static final int PROP_TEXT_FIELD_HEIGHT = 18;
    private static final int PROP_LABEL_WIDTH = 68;
    private static final int PROP_HELP_SIZE = 12;
    private static final int PROP_SCROLLBAR_W = 3;

    // ─── Color picker (in properties panel) ───
    private static final int CP_SV_HEIGHT = 40;
    private static final int CP_BAR_HEIGHT = 7;
    private static final int CP_BAR_GAP = 2;
    private static final int CP_PAD = 2;
    private static final int CP_MODE_HEIGHT = 16;
    private static final int CP_CONTROL_HEIGHT = 14;
    // ─── Dropdown ───
    private static final int DROPDOWN_ITEM_HEIGHT = 16;
    private static final int DROPDOWN_BG = 0xF0181818;
    private static final int DROPDOWN_HOVER = 0x30FFFFFF;
    private static final int DROPDOWN_SELECTED = 0x20FF0080;
    /** 4×4 RGBA PNG — white dots at (x+y)%4==0, transparent elsewhere. */
    private static final String PATTERN_BASE64 =
        "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAYAAACp8Z5+AAAAEklEQVR4nGP4DwQMuACKJE4OAB5CD/HkYiURAAAAAElFTkSuQmCC";
    private static final Identifier PATTERN_TEXTURE =
        Identifier.fromNamespaceAndPath("hackware", "dynamic/diagonal_pattern");
    private static boolean patternTextureRegistered;
    private static final String HINT_TEXT = "Vars: {tps} {ping} {fps} {client.version} {client.commit} {player.biome} {player.direction} {player.axis} {player.pos.x} {player.pos.y} {player.pos.z} {player.pos.dim} {player.oppositePos.x} {player.oppositePos.y} {player.oppositePos.z} {player.oppositePos.dim} {player.isFlying} {player.speed} {via.version}  Funcs: {comma(var)} {floor(var)} {ceil(var)} {round(var)} {round(var, precision)} {smooth(var, window)} {smooth(\"key\", var, window)} {format_time(seconds)} {player.total_item_durability_unbreaking(\"item\")} {player.total_item_damage_unbreaking(\"item\")}  Arithmetic: {floor(var) / 10} {round(a * b / 1000, 1)}  Nesting: {smooth(\"key\", round(var, 1), 20)}";
    private static final String POTION_TITLE_HINT_TEXT = "Vars: {this.length} {tps} {ping} {fps} {client.version} {player.biome} {player.pos.x} {player.pos.y} {player.pos.z} {via.version}";
    private static final String VR_TITLE_HINT_TEXT = "Vars: {this.length} {tps} {ping} {fps} {client.version} {player.biome} {player.pos.x} {player.pos.y} {player.pos.z} {via.version}";
    private static final String ER_TITLE_HINT_TEXT = "Vars: {this.length} {this.sum} {tps} {ping} {fps} {client.version} {player.biome} {player.pos.x} {player.pos.y} {player.pos.z} {via.version}";
    private static final String IR_TITLE_HINT_TEXT = "Vars: {this.length} {this.sum} {tps} {ping} {fps} {client.version} {player.biome} {player.pos.x} {player.pos.y} {player.pos.z} {via.version}";

    /** A clickable context menu entry. {@code null} in the menu array represents a separator. */
    private record CtxEntry(String label, String hint) {}
    private static class GroupNode {
        protected GroupNode parent;
        protected final List<GroupNode> childGroups = new ArrayList<>();
        protected final LinkedHashSet<HudElement> directElements = new LinkedHashSet<>();
        protected final List<Object> childOrder = new ArrayList<>();

        private LinkedHashSet<HudElement> getAllElements() {
            LinkedHashSet<HudElement> elements = new LinkedHashSet<>(directElements);
            for (GroupNode childGroup : childGroups) {
                elements.addAll(childGroup.getAllElements());
            }
            return elements;
        }

        private int childItemCount() {
            return directElements.size() + childGroups.size();
        }
    }

    /** Cross-axis alignment for list children. */
    private enum ListAlign { AUTO, START, CENTER, END }

    private static final class ListGroupNode extends GroupNode {
        private int listGap = 0;
        private boolean horizontal = false;
        /** Horizontal alignment of children (for vertical/Column lists). */
        private ListAlign hAlign = ListAlign.AUTO;
        /** Vertical alignment of children (for horizontal/Row lists). */
        private ListAlign vAlign = ListAlign.AUTO;
        private HudElement.ExpandAnchorX expandAnchorX = HudElement.ExpandAnchorX.AUTO;
        private HudElement.ExpandAnchorY expandAnchorY = HudElement.ExpandAnchorY.AUTO;
    }

    /** Collect element IDs that are direct children of a ListGroupNode, mapped to clamp sides. */
    private Map<String, int[]> collectListMemberGroupInfo(int screenW, int screenH) {
        Map<String, int[]> result = new HashMap<>();
        collectListMemberGroupInfo(rootGroups, result, screenW, screenH);
        return result;
    }

    private void collectListMemberGroupInfo(List<GroupNode> groups, Map<String, int[]> result,
                                            int screenW, int screenH) {
        for (GroupNode group : groups) {
            if (group instanceof ListGroupNode lg) {
                int[] info = computeGroupInfo(lg, screenW, screenH);
                for (HudElement el : group.directElements) result.put(el.getId(), info);
            }
            collectListMemberGroupInfo(group.childGroups, result, screenW, screenH);
        }
    }

    /** Compute {clampL?1:0, clampR?1:0, clampT?1:0, clampB?1:0, eax, eay} for a list group. */
    private int[] computeGroupInfo(ListGroupNode lg, int screenW, int screenH) {
        boolean cL = true, cR = true, cT = true, cB = true;
        int eax, eay;
        int m = HudManager.get().getScreenMargin();
        if (lg.expandAnchorX != HudElement.ExpandAnchorX.AUTO) {
            eax = switch (lg.expandAnchorX) { case LEFT -> 1; case CENTER -> 2; case RIGHT -> 3; default -> 0; };
        } else {
            int[] bounds = getGroupBounds(lg);
            if (bounds != null) {
                boolean atLeft  = bounds[0] <= m;
                boolean atRight = bounds[2] >= screenW - m;
                if (atLeft && !atRight) eax = 1;
                else if (atRight && !atLeft) eax = 3;
                else if (atLeft) { eax = Math.abs(bounds[0] - m) <= Math.abs(bounds[2] - (screenW - m)) ? 1 : 3; }
                else { int cx = (bounds[0] + bounds[2]) / 2; eax = cx < screenW / 3 ? 1 : cx > 2 * screenW / 3 ? 3 : 2; }
            } else { eax = 1; }
        }
        if (lg.expandAnchorY != HudElement.ExpandAnchorY.AUTO) {
            eay = switch (lg.expandAnchorY) { case TOP -> 1; case CENTER -> 2; case BOTTOM -> 3; default -> 0; };
        } else {
            int[] bounds = getGroupBounds(lg);
            if (bounds != null) {
                boolean atTop    = bounds[1] <= m;
                boolean atBottom = bounds[3] >= screenH - m;
                if (atTop && !atBottom) eay = 1;
                else if (atBottom && !atTop) eay = 3;
                else if (atTop) { eay = Math.abs(bounds[1] - m) <= Math.abs(bounds[3] - (screenH - m)) ? 1 : 3; }
                else { int cy = (bounds[1] + bounds[3]) / 2; eay = cy < screenH / 3 ? 1 : cy > 2 * screenH / 3 ? 3 : 2; }
            } else { eay = 1; }
        }
        if (lg.horizontal) {
            switch (eax) { case 1 -> cR = false; case 3 -> cL = false; case 2 -> { cL = false; cR = false; } }
        } else {
            switch (eay) { case 1 -> cB = false; case 3 -> cT = false; case 2 -> { cT = false; cB = false; } }
        }
        return new int[]{cL?1:0, cR?1:0, cT?1:0, cB?1:0, eax, eay};
    }

    private static HudElement.ExpandAnchorX intToExpandX(int v) {
        return switch (v) { case 1 -> HudElement.ExpandAnchorX.LEFT; case 3 -> HudElement.ExpandAnchorX.RIGHT; default -> HudElement.ExpandAnchorX.CENTER; };
    }

    private static HudElement.ExpandAnchorY intToExpandY(int v) {
        return switch (v) { case 1 -> HudElement.ExpandAnchorY.TOP; case 3 -> HudElement.ExpandAnchorY.BOTTOM; default -> HudElement.ExpandAnchorY.CENTER; };
    }
    private static final Object[] NEW_CTX_MENU = {
        new CtxEntry("Preset", ">"),
        null,
        new CtxEntry("Text Element", null),
        null,
        new CtxEntry("Entity Radar", null),
        new CtxEntry("Item Drops", null),
        new CtxEntry("Status Effects", null),
        new CtxEntry("Visual Range", null),
        null,
        new CtxEntry("Armor", null),
        new CtxEntry("Inventory", null),
        new CtxEntry("Item", null),
        new CtxEntry("Active Modules", null),
        new CtxEntry("Module List", null),
        new CtxEntry("Target Info", null),
        new CtxEntry("Compass", null),
        new CtxEntry("Facts", null),
        new CtxEntry("Notifications", null),
        null,
        new CtxEntry("Packet Limits", null),
    };
    private static final CtxEntry[] PRESET_CTX_MENU = {
        new CtxEntry("Direction", null),
        new CtxEntry("FPS", null),
        new CtxEntry("Ping", null),
        new CtxEntry("Speed km/h", null),
        new CtxEntry("Speed m/s", null),
        new CtxEntry("TPS", null),
        new CtxEntry("XYZ", null),
        new CtxEntry("XZ Opposite Dimension", null),
    };

    private final ClickGUIScreen screen;
    private boolean settingsOpen = false;

    // ─── Selection state ───
    private final Set<HudElement> selectedElements = new LinkedHashSet<>();
    private final List<GroupNode> rootGroups = new ArrayList<>();
    private Object selectionTarget = null;
    private List<Object> lastDrillPath = List.of();

    // ─── Dragging (single or multi) ───
    private boolean isDragging = false;
    private double dragStartScreenX, dragStartScreenY;
    private final Set<HudElement> draggedElements = new LinkedHashSet<>();
    private final Map<HudElement, int[]> dragStartPositions = new HashMap<>();
    private boolean pendingLeftClickSelection = false;
    private double pendingLeftClickX, pendingLeftClickY;
    private List<Object> pendingLeftClickHierarchy = List.of();
    private boolean pendingLeftClickWithinSelection = false;

    // ─── Box selection ───
    private boolean boxSelecting = false;
    private double boxStartX, boxStartY;
    private double boxCurrentX, boxCurrentY;

    // ─── List item drag (reorder / drag in-out) ───
    private boolean listItemDrag = false;
    private ListGroupNode listItemDragSource = null;
    private GroupNode listDragGroup = null; // non-null when dragging a child group within a list
    private int[] listDropGhostPos = null; // {x, y} position for ghost preview in HUD-scaled space
    private ListGroupNode listDropTarget = null; // which list to show gap in
    private int listDropInsertIdx = -1; // insertion index among non-dragged children
    // Latches once the dragged item's bbox no longer overlaps `listItemDragSource`
    // bounds. After that, the source list ignores the dragged element entirely
    // (no childOrder presence, no drop-target re-acquisition) so it stays stable
    // and visually behaves as if the element had already been removed.
    private boolean dragLeftSource = false;
    // Source list bounds snapshotted at drag start so the leave-detection test is
    // immune to gap-reservation expansion (which would otherwise grow with the
    // cursor and prevent dragLeftSource from latching).
    private int[] dragSourceBoundsAtStart = null;

    // ─── Snap guides (in HUD-scaled space, cleared each frame) ───
    private final List<int[]> snapLinesH = new ArrayList<>();  // each: {y, x1, x2}
    private final List<int[]> snapLinesV = new ArrayList<>();  // each: {x, y1, y2}

    // ─── Context menu ───
    private boolean contextMenuOpen = false;
    private boolean newSubmenuOpen = false;
    private boolean presetSubmenuOpen = false;
    private int contextMenuX, contextMenuY;
    private List<Object> contextMenuHierarchy = List.of();
    private static final String HUD_GROUPS_CONFIG_KEY = "hud.groups";
    private static final String HUD_USER_ELEMENTS_KEY = "hud.userElements";

    private static final Set<String> BUILT_IN_IDS = Set.of(
        "interaction", "tps", "ping", "potion-timers", "target-info", "inventory", "visual-range", "armor", "entity-radar", "item-radar", "itemstack", "active-modules", "module-list", "compass"
    );

    private static String getElementTypeName(HudElement el) {
        if (el instanceof StaticTextHud) return "TEXT";
        if (el instanceof PingHud) return "PING";
        if (el instanceof TpsHud) return "TPS";
        if (el instanceof InteractionHud) return "INTERACTION";
        if (el instanceof PotionTimersHud) return "POTION_TIMERS";
        if (el instanceof TargetInfoHud) return "TARGET_INFO";
        if (el instanceof InventoryHud) return "INVENTORY";
        if (el instanceof VisualRangeHud) return "VISUAL_RANGE";
        if (el instanceof ArmorHud) return "ARMOR";
        if (el instanceof EntityRadarHud) return "ENTITY_RADAR";
        if (el instanceof ItemRadarHud) return "ITEM_RADAR";
        if (el instanceof ItemHud) return "ITEMSTACK";
        if (el instanceof ActiveModulesHud) return "ACTIVE_MODULES";
        if (el instanceof ModuleListHud) return "MODULE_LIST";
        if (el instanceof CompassHud) return "COMPASS";
        if (el instanceof FactsHud) return "FACTS";
        if (el instanceof NotificationsHud) return "NOTIFICATIONS";
        return null;
    }

    static HudElement createElementByType(String type, String id, int x, int y) {
        return switch (type.toUpperCase()) {
            case "PING" -> new PingHud(id, x, y);
            case "TPS" -> new TpsHud(id, x, y);
            case "INTERACTION" -> new InteractionHud(id, x, y);
            case "POTION_TIMERS", "POTION-TIMERS" -> new PotionTimersHud(id, x, y);
            case "TARGET_INFO", "TARGET-INFO" -> new TargetInfoHud(id, x, y);
            case "INVENTORY" -> new InventoryHud(id, x, y);
            case "VISUAL_RANGE", "VISUAL-RANGE" -> new VisualRangeHud(id, x, y);
            case "ARMOR" -> new ArmorHud(id, x, y);
            case "ENTITY_RADAR", "ENTITY-RADAR" -> new EntityRadarHud(id, x, y);
            case "ITEM_RADAR", "ITEM-RADAR" -> new ItemRadarHud(id, x, y);
            case "ITEMSTACK", "ITEM_HUD", "ITEM-HUD" -> new ItemHud(id, x, y);
            case "ACTIVE_MODULES", "ACTIVE-MODULES" -> new ActiveModulesHud(id, x, y);
            case "MODULE_LIST", "MODULE-LIST" -> new ModuleListHud(id, x, y);
            case "HOTBAR_CLUSTER", "HOTBAR-CLUSTER", "HOTBAR" -> new me.hackware.client.screen.clickgui.hud.elements.impl.HotbarHud();
            case "BOSS_BAR", "BOSS-BAR" -> new me.hackware.client.screen.clickgui.hud.elements.impl.BossBarHud();
            case "XAERO_MINIMAP", "XAERO-MINIMAP" -> new me.hackware.client.screen.clickgui.hud.elements.impl.XaeroMinimapHud();
            case "COMPASS" -> new CompassHud(id, x, y);
            case "FACTS" -> new FactsHud(id, x, y);
            case "NOTIFICATIONS" -> new NotificationsHud(id, x, y);
            case "SPOTIFY" -> new SpotifyHud(id, x, y);
            default -> new StaticTextHud(id, x, y, "");
        };
    }

    private static String inferTypeFromId(String id) {
        if (id.startsWith("potion-timers") || id.startsWith("potion_timers")) return "POTION_TIMERS";
        if (id.startsWith("target-info") || id.startsWith("target_info")) return "TARGET_INFO";
        if (id.startsWith("interaction")) return "INTERACTION";
        if (id.startsWith("inventory")) return "INVENTORY";
        if (id.startsWith("visual-range") || id.startsWith("visual_range")) return "VISUAL_RANGE";
        if (id.startsWith("armor")) return "ARMOR";
        if (id.startsWith("entity-radar") || id.startsWith("entity_radar")) return "ENTITY_RADAR";
        if (id.startsWith("item-radar") || id.startsWith("item_radar")) return "ITEM_RADAR";
        if (id.startsWith("itemstack") || id.startsWith("item-hud") || id.startsWith("item_hud")) return "ITEMSTACK";
        if (id.startsWith("active-modules") || id.startsWith("active_modules")) return "ACTIVE_MODULES";
        if (id.startsWith("ping")) return "PING";
        if (id.startsWith("tps")) return "TPS";
        if (id.startsWith("module-list") || id.startsWith("module_list")) return "MODULE_LIST";
        if (id.startsWith("compass")) return "COMPASS";
        if (id.startsWith("facts")) return "FACTS";
        if (id.startsWith("notifications")) return "NOTIFICATIONS";
        if (id.startsWith("spotify")) return "SPOTIFY";
        if (id.startsWith("text")) return "TEXT";
        return null;
    }

    private static String getElementType(HudElement el) {
        if (el instanceof PingHud) return "PING";
        if (el instanceof TpsHud) return "TPS";
        if (el instanceof InteractionHud) return "INTERACTION";
        if (el instanceof PotionTimersHud) return "POTION_TIMERS";
        if (el instanceof TargetInfoHud) return "TARGET_INFO";
        if (el instanceof InventoryHud) return "INVENTORY";
        if (el instanceof VisualRangeHud) return "VISUAL_RANGE";
        if (el instanceof ArmorHud) return "ARMOR";
        if (el instanceof EntityRadarHud) return "ENTITY_RADAR";
        if (el instanceof ItemRadarHud) return "ITEM_RADAR";
        if (el instanceof ItemHud) return "ITEMSTACK";
        if (el instanceof ActiveModulesHud) return "ACTIVE_MODULES";
        if (el instanceof ModuleListHud) return "MODULE_LIST";
        if (el instanceof CompassHud) return "COMPASS";
        if (el instanceof FactsHud) return "FACTS";
        if (el instanceof NotificationsHud) return "NOTIFICATIONS";
        if (el instanceof SpotifyHud) return "SPOTIFY";
        return "TEXT";
    }

    private static String typeIdPrefix(String type) {
        return switch (type.toUpperCase()) {
            case "PING" -> "ping";
            case "TPS" -> "tps";
            case "INTERACTION" -> "interaction";
            case "POTION_TIMERS" -> "potion-timers";
            case "TARGET_INFO" -> "target-info";
            case "INVENTORY" -> "inventory";
            case "VISUAL_RANGE" -> "visual-range";
            case "ARMOR" -> "armor";
            case "ENTITY_RADAR" -> "entity-radar";
            case "ITEM_RADAR" -> "item-radar";
            case "ITEMSTACK" -> "itemstack";
            case "ACTIVE_MODULES" -> "active-modules";
            case "MODULE_LIST" -> "module-list";
            case "COMPASS" -> "compass";
            case "FACTS" -> "facts";
            case "NOTIFICATIONS" -> "notifications";
            case "SPOTIFY" -> "spotify";
            default -> "text";
        };
    }

    // ─── Properties window (coordinates in panelScale-space) ───
    private Object propertiesTarget = null;
    private int propertiesWindowX = 24;
    private int propertiesWindowY = 46;
    private int propertiesScroll = 0;
    private boolean propertiesDragging = false;
    private int propertiesDragOffsetX = 0;
    private int propertiesDragOffsetY = 0;
    private boolean propertiesTextEditing = false;
    private final StringBuilder propertiesTextBuffer = new StringBuilder();
    private int propertiesTextCursor = 0;
    private int propertiesTextSelStart = -1; // selection anchor, -1 = no selection
    private boolean propertiesTextDragging = false;
    private int propertiesTextScrollX = 0; // horizontal scroll offset in pixels

    // ─── Slider / numeric input state ───
    private String activeSliderLabel = null;     // label of slider being dragged, null=none
    private float activeSliderMin, activeSliderMax;
    private DoubleConsumer activeSliderApply = null;
    private String numericEditLabel = null;  // label of active numeric field, null=none
    private Runnable numericApplyAction = null;
    private boolean numericIsHex = false;    // true when editing a hex color value
    private final StringBuilder numericBuffer = new StringBuilder();
    private int numericCursor = 0;
    private int numericSelStart = -1;  // selection anchor, -1 = no selection

    // ─── Text field editing state ───
    private String activeTextLabel = null;       // label of active text property, null=none
    private Consumer<String> activeTextSetter = null;
    private String activeHelpLabel = null;

    // ─── Animation state ───
    private long lastRenderNanos = 0;
    private final Map<String, Float> switchAnimProgress = new HashMap<>();
    private final Map<String, Float> sliderAnimFraction = new HashMap<>();
    private static final float SWITCH_ANIM_DURATION_MS = 150f;
    private static final float SLIDER_ANIM_DURATION_MS = 100f;

    // ─── Enum dropdown state ───
    private String activeDropdownLabel = null;

    // ─── Exclude list popup state ───
    private String activeExcludeListLabel = null;
    private int excludeListScroll = 0;

    // ─── Color picker state ───
    private String activeColorPickerLabel = null;
    private float cpHue, cpSat, cpVal;
    private GuiConstants.ColorPickerDrag cpDrag = null;
    private GuiConstants.ColorPickerMode cpMode = GuiConstants.ColorPickerMode.HEX;
    private int cpControlDragRow = -1;

    // ─── Condition editor state ───
    private boolean conditionPickerOpen = false;
    private boolean conditionValueEditing = false;
    private HudElement.ConditionType pendingConditionType = null;
    private final StringBuilder conditionValueBuffer = new StringBuilder();
    private int conditionValueCursor = 0;

    // ─── Clipboard (internal copy/paste for HUD elements) ───
    private record ClipboardEntry(String type, String template, int offsetX, int offsetY) {}
    private final List<ClipboardEntry> hudClipboard = new ArrayList<>();
    private Map<String, Object> clipboardGroupData = null; // serialized group structure, null for plain element copies

    // ─── Undo / Redo ───
    private record UndoState(
        Map<String, int[]> positions,       // elementId → {x, y}
        List<Map<String, Object>> groups,   // serialized group tree
        Map<String, String> templates,      // TemplateTextHud id → template
        Map<String, String> elementTypes    // elementId → type name (for user-created elements)
    ) {}
    private final ArrayDeque<UndoState> undoStack = new ArrayDeque<>();
    private final ArrayDeque<UndoState> redoStack = new ArrayDeque<>();
    private UndoState lastSavedState = null;
    private boolean restoringState = false;
    private static final int MAX_UNDO_DEPTH = 50;

    public HudEditorTab(ClickGUIScreen screen) {
        this.screen = screen;
        loadPersistedGroups();
        lastSavedState = captureState();
    }

    // ─── Debug: log editor group tree + positions on first 3 frames ───
    private int editorDebugFrames = 0;
    private static final int EDITOR_DEBUG_MAX = 3;

    private void logEditorGroupTree(GroupNode group, String indent) {
        boolean isList = group instanceof ListGroupNode;
        StringBuilder sb = new StringBuilder(indent);
        sb.append(isList ? "LIST" : "GROUP");
        if (isList) {
            ListGroupNode lg = (ListGroupNode) group;
            sb.append(" gap=").append(lg.listGap);
            sb.append(lg.horizontal ? " HORIZ" : " VERT");
            sb.append(" hAlign=").append(lg.hAlign).append(" vAlign=").append(lg.vAlign);
        }
        sb.append(" directElems=").append(group.directElements.size());
        sb.append(" childGroups=").append(group.childGroups.size());
        sb.append(" childOrder=").append(group.childOrder.size());
        int[] b = getGroupBounds(group);
        sb.append(" bounds=").append(b == null ? "null" : Arrays.toString(b));
        HackwareClient.LOGGER.info("[Editor-Debug] {}", sb);

        // childOrder contents
        StringBuilder co = new StringBuilder(indent).append("  childOrder: [");
        for (int i = 0; i < group.childOrder.size(); i++) {
            Object entry = group.childOrder.get(i);
            if (i > 0) co.append(", ");
            if (entry instanceof HudElement el) co.append("ELEM:").append(el.getId());
            else if (entry instanceof GroupNode gn) co.append("GROUP(").append(gn instanceof ListGroupNode ? "LIST" : "GRP").append(")");
            else co.append(entry);
        }
        co.append("]");
        HackwareClient.LOGGER.info("[Editor-Debug] {}", co);

        for (HudElement el : group.directElements) {
            HackwareClient.LOGGER.info("[Editor-Debug] {}  ELEM {} cond={} pos=({},{}) size={}x{}",
                    indent, el.getId(), el.areConditionsMet(), el.getX(), el.getY(), el.getWidth(), el.getHeight());
        }

        for (int i = 0; i < group.childGroups.size(); i++) {
            HackwareClient.LOGGER.info("[Editor-Debug] {}  ChildGroup[{}]:", indent, i);
            logEditorGroupTree(group.childGroups.get(i), indent + "    ");
        }
    }

    private List<HudElement> getElements() { return HudManager.get().getElements(); }

    // ─── Undo / Redo helpers ───

    private UndoState captureState() {
        Map<String, int[]> positions = new LinkedHashMap<>();
        Map<String, String> templates = new LinkedHashMap<>();
        Map<String, String> elementTypes = new LinkedHashMap<>();
        for (HudElement el : getElements()) {
            positions.put(el.getId(), new int[]{el.getX(), el.getY()});
            if (el instanceof TemplateTextHud t) {
                templates.put(el.getId(), t.getTemplate());
            }
            if (!BUILT_IN_IDS.contains(el.getId())) {
                String type = getElementTypeName(el);
                if (type != null) elementTypes.put(el.getId(), type);
            }
        }
        List<Map<String, Object>> groups = new ArrayList<>();
        for (GroupNode g : rootGroups) {
            groups.add(serializeGroup(g));
        }
        return new UndoState(positions, groups, templates, elementTypes);
    }

    private void restoreState(UndoState state) {
        restoringState = true;
        try {
            Set<String> snapshotIds = state.positions().keySet();
            List<HudElement> currentElements = getElements();

            // Remove user-created elements not in snapshot
            currentElements.removeIf(el -> !BUILT_IN_IDS.contains(el.getId()) && !snapshotIds.contains(el.getId()));

            // Add missing user-created elements
            Set<String> currentIds = new HashSet<>();
            for (HudElement el : currentElements) currentIds.add(el.getId());
            for (Map.Entry<String, String> entry : state.elementTypes().entrySet()) {
                if (!currentIds.contains(entry.getKey())) {
                    currentElements.add(createElementByType(entry.getValue(), entry.getKey(), 0, 0));
                }
            }

            // Restore templates
            Map<String, HudElement> byId = new LinkedHashMap<>();
            for (HudElement el : currentElements) byId.put(el.getId(), el);
            for (Map.Entry<String, String> entry : state.templates().entrySet()) {
                HudElement el = byId.get(entry.getKey());
                if (el instanceof TemplateTextHud t) {
                    t.setTemplate(entry.getValue());
                }
            }

            // Restore positions and persist anchors
            float hs = getElementScale();
            int scaledW = (int) (screen.getScreenWidth() / hs);
            int scaledH = (int) (screen.getScreenHeight() / hs);
            for (Map.Entry<String, int[]> entry : state.positions().entrySet()) {
                HudElement el = byId.get(entry.getKey());
                if (el != null) {
                    el.setPosition(entry.getValue()[0], entry.getValue()[1]);
                    el.savePosition(scaledW, scaledH);
                }
            }

            // Restore groups
            rootGroups.clear();
            for (Map<String, Object> rawGroup : state.groups()) {
                GroupNode group = deserializeGroup(rawGroup, null, byId);
                if (group != null) rootGroups.add(group);
            }

            // Clear selection
            selectedElements.clear();
            selectionTarget = null;
            lastDrillPath = List.of();
            closePropertiesWindow();

            // Persist
            saveHudEditorState(false);
            ConfigManager.get().saveHudSettings();
        } finally {
            restoringState = false;
        }
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.push(captureState());
        restoreState(undoStack.pop());
        lastSavedState = captureState();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.push(captureState());
        restoreState(redoStack.pop());
        lastSavedState = captureState();
    }

    public boolean isSettingsOpen() {
        return settingsOpen;
    }

    public void toggleSettings() {
        settingsOpen = !settingsOpen;
    }

    private void openPropertiesWindow() {
        openPropertiesWindow(selectionTarget);
    }

    private void openPropertiesWindow(Object target) {
        propertiesTarget = target;
        settingsOpen = propertiesTarget != null;
        propertiesDragging = false;
        propertiesTextEditing = false;
        propertiesTextSelStart = -1;
        propertiesTextDragging = false;
        numericEditLabel = null;
        numericApplyAction = null;
        numericIsHex = false;
        numericSelStart = -1;
        activeSliderLabel = null;
        activeSliderApply = null;
        activeTextLabel = null;
        activeTextSetter = null;
        activeHelpLabel = null;
        propertiesScroll = 0;
        activeDropdownLabel = null;
        activeExcludeListLabel = null;
        excludeListScroll = 0;
        activeColorPickerLabel = null;
        cpDrag = null;
        cpControlDragRow = -1;
        // Position: background target centers on screen, others open near mouse
        float ps = getPropScale();
        if (target == BACKGROUND_TARGET) {
            int vw = (int) (screen.getScreenWidth() / ps);
            int vh = (int) (screen.getScreenHeight() / ps);
            propertiesWindowX = (vw - getPropertiesWindowWidth()) / 2;
            propertiesWindowY = (vh - getPropertiesWindowHeight(screen.getFont())) / 2;
        } else {
            var mc = screen.getMinecraft();
            double rawMX = mc.mouseHandler.xpos() * screen.getScreenWidth() / mc.getWindow().getWidth();
            double rawMY = mc.mouseHandler.ypos() * screen.getScreenHeight() / mc.getWindow().getHeight();
            propertiesWindowX = (int) (rawMX / ps) + 8;
            propertiesWindowY = (int) (rawMY / ps) + 8;
        }
        clampPropertiesWindowToScreen();
    }

    private void closePropertiesWindow() {
        if (numericEditLabel != null) {
            applyGenericNumericField();
        }
        if (activeTextLabel != null) {
            closeActiveTextEditing();
        }
        settingsOpen = false;
        propertiesTarget = null;
        propertiesDragging = false;
        propertiesTextEditing = false;
        numericEditLabel = null;
        numericApplyAction = null;
        numericIsHex = false;
        numericSelStart = -1;
        activeSliderLabel = null;
        activeSliderApply = null;
        activeTextLabel = null;
        activeTextSetter = null;
        activeHelpLabel = null;
        propertiesScroll = 0;
        activeDropdownLabel = null;
        activeExcludeListLabel = null;
        excludeListScroll = 0;
        activeColorPickerLabel = null;
        cpDrag = null;
        cpControlDragRow = -1;
        conditionPickerOpen = false;
        conditionValueEditing = false;
        pendingConditionType = null;
    }

    private boolean isPropertiesTargetValid() {
        if (!settingsOpen || propertiesTarget == null) {
            return false;
        }
        if (propertiesTarget == BACKGROUND_TARGET) {
            return true;
        }
        if (propertiesTarget instanceof HudElement element) {
            return getElements().contains(element);
        }
        if (propertiesTarget instanceof GroupNode group) {
            return isGroupInTree(group);
        }
        return false;
    }

    private float getPropScale() {
        return screen.getPanelScale();
    }

    /** Combined element scale: hudScale * textScale. */
    private float getElementScale() {
        return HudElement.hudScale();
    }

    /** Text scale factor applied to element rendering only. */
    private float getTextScale() {
        return HudManager.get().getTextScale();
    }

    /** Sentinel target for the background/global HUD properties popup. */
    private static final Object BACKGROUND_TARGET = new Object();

    private int getPropertiesWindowWidth() {
        return PROP_WIDTH;
    }

    private String getPropertiesTitle() {
        if (propertiesTarget == BACKGROUND_TARGET) {
            return "HUD Properties";
        }
        if (propertiesTarget instanceof ListGroupNode) {
            return "List Properties";
        }
        if (propertiesTarget instanceof GroupNode) {
            return "Group Properties";
        }
        if (propertiesTarget instanceof HudElement element) {
            return getElementDisplayName(element) + " Properties";
        }
        return "Properties";
    }

    /** Human-readable label for a ListAlign value.  @param vertical true → Top/Bottom, false → Left/Right */
    private static String listAlignLabel(ListAlign align, boolean vertical) {
        return switch (align) {
            case AUTO -> "Auto";
            case START -> vertical ? "Top" : "Left";
            case CENTER -> "Center";
            case END -> vertical ? "Bottom" : "Right";
        };
    }

    private static String getElementDisplayName(HudElement element) {
        String type = getElementType(element);
        // Convert enum-style "POTION_TIMERS" → "Potion Timers"
        String[] words = type.split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(words[i].charAt(0));
            sb.append(words[i].substring(1).toLowerCase());
        }
        return sb.toString();
    }

    /** Returns 2 when the properties target should show expand-anchor rows, 0 otherwise. */
    private int expandRowOffset() {
        if (propertiesTarget instanceof HudElement el) {
            return (findDirectParentGroup(el) instanceof ListGroupNode) ? 0 : 2;
        }
        return 0;
    }

    // ─── Declarative property list ───

    private List<HudProperty> buildPropertyList() {
        List<HudProperty> props = new ArrayList<>();
        if (propertiesTarget == BACKGROUND_TARGET) {
            props.add(new HudProperty.FloatSlider("Scale",
                    () -> HudManager.get().getTextScaleSetting(),
                    v -> HudManager.get().setTextScale(v), 1.0f, 6.0f,
                    HudManager.get().isFractionalScaling() ? 2 : 0));
            props.add(new HudProperty.Toggle("Fractional",
                    () -> HudManager.get().isFractionalScaling(),
                    v -> HudManager.get().setFractionalScaling(v)));
            props.add(new HudProperty.Toggle("Snapping",
                    () -> HudManager.get().isSnapping(),
                    v -> HudManager.get().setSnapping(v)));
            props.add(new HudProperty.IntSlider("Snap Dist",
                    () -> HudManager.get().getSnapDistance(),
                    v -> HudManager.get().setSnapDistance(v), 1, 20));
            props.add(new HudProperty.IntSlider("Margin",
                    () -> HudManager.get().getScreenMargin(),
                    v -> HudManager.get().setScreenMargin(v), 0, 50));

            // ─── Global Theme ───
            me.hackware.client.screen.clickgui.hud.HudTheme theme = me.hackware.client.screen.clickgui.hud.HudTheme.get();
            props.add(new HudProperty.Section("Theme"));
            props.add(new HudProperty.Toggle("Override Colors",
                    theme::isEnabled, theme::setEnabled));
            props.add(HudProperty.enumCycle("Mode",
                    me.hackware.client.screen.clickgui.hud.HudTheme.Mode.class,
                    theme::getMode, theme::setMode));
            props.add(new HudProperty.Color("Solid",
                    theme::getSolidColor, theme::setSolidColor));
            props.add(new HudProperty.Color("Color A",
                    theme::getGradientColorA, theme::setGradientColorA));
            props.add(new HudProperty.Color("Color B",
                    theme::getGradientColorB, theme::setGradientColorB));
            props.add(HudProperty.enumCycle("Direction",
                    me.hackware.client.screen.clickgui.hud.HudTheme.Direction.class,
                    theme::getDirection, theme::setDirection));
            props.add(new HudProperty.FloatSlider("Pulse Speed",
                    theme::getPulseSpeed, theme::setPulseSpeed, 0.0f, 4.0f, 2));
            return props;
        }
        if (propertiesTarget instanceof GroupNode group) {
            int[] gb = getGroupBounds(group);
            props.add(new HudProperty.Info("Type", () -> group instanceof ListGroupNode ? "List" : "Group"));
            props.add(new HudProperty.Info("Items", () -> String.valueOf(group.getAllElements().size())));
            props.add(new HudProperty.Info("Position", () -> gb != null ? gb[0] + ", " + gb[1] : "\u2014"));
            props.add(new HudProperty.Info("Size", () -> gb != null ? (gb[2] - gb[0]) + " \u00D7 " + (gb[3] - gb[1]) : "\u2014"));
            if (group instanceof ListGroupNode lg) {
                props.add(new HudProperty.IntStepper("Gap", () -> lg.listGap, v -> lg.listGap = Math.max(0, v), 0));
                props.add(new HudProperty.Toggle("Direction", () -> lg.horizontal, v -> lg.horizontal = v, "Row", "Column"));
                props.add(HudProperty.enumCycle("H Align", ListAlign.class, () -> lg.hAlign, v -> lg.hAlign = v, a -> listAlignLabel(a, false)));
                props.add(HudProperty.enumCycle("V Align", ListAlign.class, () -> lg.vAlign, v -> lg.vAlign = v, a -> listAlignLabel(a, true)));
                props.add(HudProperty.enumCycle("Expand X", HudElement.ExpandAnchorX.class, () -> lg.expandAnchorX, v -> lg.expandAnchorX = v));
                props.add(HudProperty.enumCycle("Expand Y", HudElement.ExpandAnchorY.class, () -> lg.expandAnchorY, v -> lg.expandAnchorY = v));
            }
            return props;
        }
        if (propertiesTarget instanceof HudElement el) {
            props.add(new HudProperty.Info("Type", () -> getElementType(el)));
            props.add(new HudProperty.Info("ID", el::getId));
            props.add(new HudProperty.Info("Position", () -> el.getX() + ", " + el.getY()));
            props.add(new HudProperty.Info("Size", () -> el.getWidth() + " \u00D7 " + el.getHeight()));
            if (expandRowOffset() > 0) {
                props.add(HudProperty.enumCycle("Expand X", HudElement.ExpandAnchorX.class, el::getExpandAnchorX, el::setExpandAnchorX));
                props.add(HudProperty.enumCycle("Expand Y", HudElement.ExpandAnchorY.class, el::getExpandAnchorY, el::setExpandAnchorY));
            }
            if (el instanceof PotionTimersHud p) {
                props.add(HudProperty.enumCycle("Align", ListHud.Alignment.class, p::getAlignment, p::setAlignment));
                props.add(HudProperty.enumCycle("Color", PotionTimersHud.ColorMode.class, p::getColorMode, p::setColorMode));
                props.add(HudProperty.enumCycle("Sort", PotionTimersHud.SortMode.class, p::getSortMode, p::setSortMode));
                props.add(new HudProperty.Toggle("Ambient", p::isShowAmbient, p::setShowAmbient));
                props.add(new HudProperty.Toggle("Title", p::isShowTitle, p::setShowTitle));
                props.add(new HudProperty.IntSlider("Line Gap", p::getLineGap, p::setLineGap, 0, 16));
                props.add(new HudProperty.IntSlider("Line Indent", p::getItemIndent, p::setItemIndent, 0, 32));
                props.add(new HudProperty.Toggle("Durations", p::isShowDurations, p::setShowDurations));
                props.add(HudProperty.enumCycle("Dur. Pos", PotionTimersHud.DurationPosition.class, p::getDurationPosition, p::setDurationPosition));
                props.add(new HudProperty.IntSlider("Dur. Gap", p::getDurationSpacing, p::setDurationSpacing, 0, 16));
                props.add(new HudProperty.Toggle("Icons", p::isShowIcons, p::setShowIcons));
                props.add(HudProperty.enumCycle("Icon Pos", ListHud.IconPosition.class, p::getIconPosition, p::setIconPosition));
                props.add(new HudProperty.IntSlider("Icon Size", p::getIconSize, p::setIconSize, 4, 64));
                props.add(new HudProperty.IntSlider("Icon Gap", p::getIconSpacing, p::setIconSpacing, 0, 12));
                if (p.isShowTitle()) {
                    props.add(new HudProperty.Text("Title Template", p::getTitleTemplate, p::setTitleTemplate, true, POTION_TITLE_HINT_TEXT));
                }
            } else if (el instanceof InventoryHud inv) {
                props.add(HudProperty.enumCycle("Background", InventoryHud.Background.class, inv::getBackground, inv::setBackground));
                props.add(new HudProperty.IntSlider("Alpha",
                        () -> (inv.getBackgroundColor() >>> 24) & 0xFF,
                        v -> inv.setBackgroundColor((v << 24) | (inv.getBackgroundColor() & 0x00FFFFFF)), 0, 255));
            } else if (el instanceof TargetInfoHud t) {
                props.add(new HudProperty.DoubleSlider("Icon Scale", t::getIconScale, t::setIconScale, 0.0, 4.0, 1));
                props.add(new HudProperty.IntSlider("Icon Pad", t::getIconPadding, t::setIconPadding, 0, 20));
                props.add(new HudProperty.IntSlider("Pad X", t::getContentPaddingX, t::setContentPaddingX, 0, 20));
                props.add(new HudProperty.IntSlider("Pad Y", t::getContentPaddingY, t::setContentPaddingY, 0, 20));
                props.add(new HudProperty.IntSlider("Spacing", t::getSectionSpacing, t::setSectionSpacing, 0, 20));
                props.add(new HudProperty.Toggle("Entities", t::isShowEntities, t::setShowEntities));
                props.add(HudProperty.enumCycle("Icon Align", TargetInfoHud.IconAlignment.class, t::getIconAlignment, t::setIconAlignment));
            } else if (el instanceof VisualRangeHud vr) {
                props.add(HudProperty.enumCycle("Sort", VisualRangeHud.SortMode.class, vr::getSortMode, vr::setSortMode));
                props.add(new HudProperty.Toggle("Faces", vr::isShowFaces, vr::setShowFaces));
                props.add(new HudProperty.IntSlider("Face Size", vr::getFaceSize, vr::setFaceSize, 4, 16));
                props.add(new HudProperty.IntSlider("Face Gap", vr::getFaceGap, vr::setFaceGap, 0, 16));
                props.add(new HudProperty.Toggle("Health", vr::isShowHealth, vr::setShowHealth));
                props.add(new HudProperty.Toggle("Totems", vr::isShowTotems, vr::setShowTotems));
                props.add(new HudProperty.Toggle("Distance", vr::isShowDistance, vr::setShowDistance));
                props.add(new HudProperty.Toggle("IRC", vr::isShowIrcPresence, vr::setShowIrcPresence));
                props.add(new HudProperty.Toggle("Logouts", vr::isShowLogoutSpots, vr::setShowLogoutSpots));
                props.add(new HudProperty.IntSlider("Line Gap", vr::getLineGap, vr::setLineGap, 0, 16));
                props.add(new HudProperty.IntSlider("Line Indent", vr::getItemIndent, vr::setItemIndent, 0, 32));
                props.add(new HudProperty.Toggle("Title", vr::isShowTitle, vr::setShowTitle));
                if (vr.isShowTitle()) {
                    props.add(new HudProperty.Text("Title Template", vr::getTitleTemplate, vr::setTitleTemplate, true, VR_TITLE_HINT_TEXT));
                }
            } else if (el instanceof ArmorHud ah) {
                props.add(HudProperty.enumCycle("Orientation", ArmorHud.Orientation.class, ah::getOrientation, ah::setOrientation));
                props.add(HudProperty.enumCycle("Durability", ArmorHud.DurabilityMode.class, ah::getDurabilityMode, ah::setDurabilityMode));
                props.add(HudProperty.enumCycle("Order", ArmorHud.OrderMode.class, ah::getOrderMode, ah::setOrderMode));
                props.add(new HudProperty.IntSlider("Item Gap", ah::getItemGap, ah::setItemGap, 0, 16));
                props.add(new HudProperty.FloatSlider("Scale", ah::getScale, ah::setScale, 0.5f, 4.0f, 1));
                if (ah.getDurabilityMode() == ArmorHud.DurabilityMode.PERCENTAGE) {
                    props.add(new HudProperty.FloatSlider("Text Scale", ah::getDurabilityTextScale, ah::setDurabilityTextScale, 0.25f, 2.0f, 2));
                    if (ah.getOrientation() == ArmorHud.Orientation.HORIZONTAL) {
                        props.add(HudProperty.enumCycle("Text Pos", ArmorHud.TextPosition.class, ah::getTextPosition, ah::setTextPosition));
                    }
                }
            } else if (el instanceof EntityRadarHud er) {
                props.add(HudProperty.enumCycle("Sort", EntityRadarHud.SortMode.class, er::getSortMode, er::setSortMode));
                props.add(new HudProperty.Toggle("Players", er::isShowPlayers, er::setShowPlayers));
                props.add(new HudProperty.Toggle("Items", er::isShowItems, er::setShowItems));
                props.add(new HudProperty.Toggle("Misc", er::isShowMisc, er::setShowMisc));
                props.add(new HudProperty.Toggle("Group", er::isGroupEntities, er::setGroupEntities));
                props.add(new HudProperty.Color("Cnt Color", er::getCountColor, er::setCountColor));
                props.add(new HudProperty.Toggle("Distance", er::isShowDistance, er::setShowDistance));
                props.add(new HudProperty.Toggle("Title", er::isShowTitle, er::setShowTitle));
                props.add(new HudProperty.IntSlider("Line Gap", er::getLineGap, er::setLineGap, 0, 16));
                props.add(new HudProperty.IntSlider("Line Indent", er::getItemIndent, er::setItemIndent, 0, 32));
                props.add(new HudProperty.IntSlider("Max Entries", er::getMaxEntries, er::setMaxEntries, 1, 200));
                props.add(new HudProperty.ExcludeList("Exclude", er::getExcludeList, er::toggleExclude, EntityRadarHud::getAllEntityTypeNames));
                if (er.isShowTitle()) {
                    props.add(new HudProperty.Text("Title Template", er::getTitleTemplate, er::setTitleTemplate, true, ER_TITLE_HINT_TEXT));
                }
            } else if (el instanceof ItemRadarHud ir) {
                props.add(HudProperty.enumCycle("Sort", ItemRadarHud.SortMode.class, ir::getSortMode, ir::setSortMode));
                props.add(new HudProperty.Toggle("Icons", ir::isShowIcons, ir::setShowIcons));
                props.add(HudProperty.enumCycle("Icon Pos", ListHud.IconPosition.class, ir::getIconPosition, ir::setIconPosition));
                props.add(new HudProperty.IntSlider("Icon Size", ir::getIconSize, ir::setIconSize, 4, 64));
                props.add(new HudProperty.IntSlider("Icon Gap", ir::getIconSpacing, ir::setIconSpacing, 0, 12));
                props.add(new HudProperty.Toggle("Group", ir::isGroupStacks, ir::setGroupStacks));
                props.add(new HudProperty.Toggle("Count", ir::isShowCount, ir::setShowCount));
                props.add(new HudProperty.Color("Cnt Color", ir::getCountColor, ir::setCountColor));
                props.add(new HudProperty.Toggle("Distance", ir::isShowDistance, ir::setShowDistance));
                props.add(new HudProperty.Color("Dist Color", ir::getDistanceColor, ir::setDistanceColor));
                props.add(new HudProperty.Toggle("Title", ir::isShowTitle, ir::setShowTitle));
                props.add(new HudProperty.IntSlider("Line Gap", ir::getLineGap, ir::setLineGap, 0, 16));
                props.add(new HudProperty.IntSlider("Line Indent", ir::getItemIndent, ir::setItemIndent, 0, 32));
                props.add(new HudProperty.IntSlider("Max Entries", ir::getMaxEntries, ir::setMaxEntries, 1, 200));
                if (ir.isShowTitle()) {
                    props.add(new HudProperty.Text("Title Template", ir::getTitleTemplate, ir::setTitleTemplate, true, IR_TITLE_HINT_TEXT));
                }
            } else if (el instanceof ItemHud ih) {
                props.add(HudProperty.enumCycle("Mode", ItemHud.Mode.class, ih::getMode, ih::setMode));
                if (ih.getMode() != ItemHud.Mode.DECORATION) {
                    props.add(HudProperty.enumCycle("None Mode", ItemHud.NoneMode.class, ih::getNoneMode, ih::setNoneMode));
                }
                if (ih.getMode() == ItemHud.Mode.GOAL) {
                    props.add(new HudProperty.Toggle("Use Kit", ih::isUseKit, ih::setUseKit));
                    if (ih.isUseKit()) {
                        props.add(new HudProperty.IntSlider("Kit ID", ih::getKitId, ih::setKitId, 1, 32));
                    } else {
                        props.add(new HudProperty.IntSlider("Goal", ih::getGoal, ih::setGoal, 1, 9999));
                    }
                    props.add(new HudProperty.Color("Goal Color", ih::getGoalColor, ih::setGoalColor));
                    props.add(new HudProperty.Color("Done Color", ih::getCompleteColor, ih::setCompleteColor));
                }
                props.add(new HudProperty.FloatSlider("Scale", ih::getScale, ih::setScale, 0.5f, 4.0f, 1));
                props.add(new HudProperty.Text("Item ID", ih::getItemId, ih::setItemId, false, "e.g. totem_of_undying, minecraft:diamond"));
            } else if (el instanceof ModuleListHud ml) {
                ml.addProperties(props);
            } else if (el instanceof me.hackware.client.screen.clickgui.hud.elements.impl.XaeroMinimapHud xm) {
                props.add(new HudProperty.IntSlider("Padding",
                        xm::getPadding, xm::setPadding,
                        0, me.hackware.client.screen.clickgui.hud.elements.impl.XaeroMinimapHud.MAX_PADDING));
            } else if (el instanceof FactsHud facts) {
                props.add(new HudProperty.Color("Text Color", facts::getTextColor, facts::setTextColor));
                props.add(new HudProperty.Toggle("Streamer Mode", facts::isStreamerMode, facts::setStreamerMode));
            } else if (el instanceof TemplateTextHud textHud) {
                props.add(new HudProperty.Color("Text Color", textHud::getTextColor, textHud::setTextColor));
                props.add(new HudProperty.Text("Content", textHud::getTemplate, textHud::setTemplate, true, HINT_TEXT, true));
            }
        }
        return props;
    }

    private int getPropertyHeight(HudProperty prop, Font font) {
        return switch (prop) {
            case HudProperty.Text t -> {
                int h = font.lineHeight + 5 + PROP_TEXT_FIELD_HEIGHT;
                if (t.showPreview()) h += font.lineHeight + 4;
                yield h;
            }
            case HudProperty.Section s -> font.lineHeight + 8;
            case HudProperty.EnumCycle<?> cycle -> PROP_ROW_HEIGHT;
            case HudProperty.Color color -> PROP_ROW_HEIGHT;
            default -> PROP_ROW_HEIGHT;
        };
    }

    private int getColorPickerExpandedHeight() {
        int h = CP_PAD + CP_SV_HEIGHT + CP_BAR_GAP + CP_BAR_HEIGHT + CP_BAR_GAP + CP_MODE_HEIGHT;
        switch (cpMode) {
            case HEX -> h += CP_CONTROL_HEIGHT;
            case RGB, HSL, RAINBOW -> h += CP_CONTROL_HEIGHT * 3;
        }
        return h + CP_PAD;
    }

    private int getPropertyListHeight(Font font) {
        List<HudProperty> props = buildPropertyList();
        int h = 0;
        for (int i = 0; i < props.size(); i++) {
            if (i > 0) h += PROP_ROW_GAP;
            h += getPropertyHeight(props.get(i), font);
        }
        return h;
    }

    private int getPropertyYByLabel(String label, Font font) {
        List<HudProperty> props = buildPropertyList();
        int y = getPropertiesBodyStartY(font);
        for (int i = 0; i < props.size(); i++) {
            if (props.get(i).label().equals(label)) return y;
            y += getPropertyHeight(props.get(i), font);
            if (i < props.size() - 1) y += PROP_ROW_GAP;
        }
        return -1;
    }

    // ─── Generic property state management ───

    private void beginGenericNumericEditing(String label, String initialValue, Consumer<String> applyAction) {
        beginGenericNumericEditing(label, initialValue, false, applyAction);
    }

    private void beginGenericNumericEditing(String label, String initialValue, boolean hex, Consumer<String> applyAction) {
        if (numericEditLabel != null) applyGenericNumericField();
        numericEditLabel = label;
        numericIsHex = hex;
        numericBuffer.setLength(0);
        numericBuffer.append(initialValue);
        numericCursor = numericBuffer.length();
        numericSelStart = -1;
        numericApplyAction = () -> {
            applyAction.accept(numericBuffer.toString());
            saveHudEditorState(true);
        };
    }

    private void applyGenericNumericField() {
        if (numericApplyAction != null) numericApplyAction.run();
        numericEditLabel = null;
        numericApplyAction = null;
        numericIsHex = false;
        numericSelStart = -1;
    }

    private int[] numericSelection() {
        if (numericSelStart < 0 || numericSelStart == numericCursor) return null;
        return new int[]{Math.min(numericSelStart, numericCursor), Math.max(numericSelStart, numericCursor)};
    }

    private void deleteNumericSelection() {
        int[] sel = numericSelection();
        if (sel == null) return;
        numericBuffer.delete(sel[0], sel[1]);
        numericCursor = sel[0];
        numericSelStart = -1;
    }

    private void beginTextEditing(String label, HudProperty.Text text) {
        if (activeTextLabel != null) applyActiveTextEditing();
        activeTextLabel = label;
        activeTextSetter = text.setter();
        propertiesTextEditing = true;
        propertiesTextBuffer.setLength(0);
        propertiesTextBuffer.append(text.getter().get());
        propertiesTextCursor = propertiesTextBuffer.length();
        propertiesTextScrollX = 0;
    }

    private void applyActiveTextEditing() {
        if (activeTextSetter != null) {
            activeTextSetter.accept(propertiesTextBuffer.toString());
            saveHudEditorState(true);
        }
    }

    private void closeActiveTextEditing() {
        if (activeTextLabel != null) applyActiveTextEditing();
        activeTextLabel = null;
        activeTextSetter = null;
        propertiesTextEditing = false;
    }

    private void applySliderFromMouse(double pmx, int[] sb) {
        float fraction = (float) Math.max(0, Math.min(1, (pmx - sb[0]) / (double) (sb[2] - sb[0])));
        double value = activeSliderMin + fraction * (activeSliderMax - activeSliderMin);
        activeSliderApply.accept(value);
        saveHudEditorState(true);
    }

    private int[] getSliderBoundsForRow(int rowY, int[] bounds) {
        int slLeft = bounds[0] + PROP_PAD + PROP_LABEL_WIDTH + NUM_FIELD_WIDTH + 4;
        return new int[]{slLeft, rowY, bounds[2] - PROP_PAD, rowY + PROP_ROW_HEIGHT};
    }

    private int[] getNumericFieldBoundsForRow(int rowY, int[] bounds) {
        int left = bounds[0] + PROP_PAD + PROP_LABEL_WIDTH;
        return new int[]{left, rowY, left + NUM_FIELD_WIDTH, rowY + PROP_ROW_HEIGHT};
    }

    private int propTextCursorFromMouseAt(Font font, double mouseX, int[] tf) {
        int textPad = 4;
        String text = propertiesTextBuffer.toString();
        double relX = mouseX - tf[0] - textPad + propertiesTextScrollX;
        if (relX <= 0) return 0;
        for (int i = 0; i < text.length(); i++) {
            int charW = font.width(text.substring(0, i + 1));
            int prevW = font.width(text.substring(0, i));
            if (relX < prevW + (charW - prevW) / 2.0) return i;
        }
        return text.length();
    }

    // ─── Generic property rendering ───

    private void renderColorPickerExpanded(GuiGraphics graphics, Font font, HudProperty.Color color,
                                           int startY, int[] bounds, double mouseX, double mouseY) {
        int padX = bounds[0] + PROP_PAD;
        int padW = bounds[2] - bounds[0] - PROP_PAD * 2;
        int sy = startY + CP_PAD;

        // SV area
        int svX = padX + CP_PAD;
        int svY = sy;
        int svW = padW - CP_PAD * 2;
        int svH = CP_SV_HEIGHT;
        int hueColor = hsvToRgb(cpHue, 1, 1);
        int hR = (hueColor >> 16) & 0xFF, hG = (hueColor >> 8) & 0xFF, hB = hueColor & 0xFF;
        for (int col = 0; col < svW; col++) {
            float s = (float) col / (svW - 1);
            int cr = (int) (255 * (1 - s) + hR * s);
            int cg = (int) (255 * (1 - s) + hG * s);
            int cb = (int) (255 * (1 - s) + hB * s);
            graphics.fill(svX + col, svY, svX + col + 1, svY + svH,
                    0xFF000000 | (cr << 16) | (cg << 8) | cb);
        }
        graphics.fillGradient(svX, svY, svX + svW, svY + svH, 0x00000000, 0xFF000000);
        // Crosshair cursor
        int cursorX = svX + (int) (cpSat * (svW - 1));
        int cursorY = svY + (int) ((1 - cpVal) * (svH - 1));
        graphics.fill(cursorX - 2, cursorY, cursorX + 3, cursorY + 1, 0xFFFFFFFF);
        graphics.fill(cursorX, cursorY - 2, cursorX + 1, cursorY + 3, 0xFFFFFFFF);
        graphics.fill(cursorX - 1, cursorY, cursorX + 2, cursorY + 1, 0xFF000000);
        graphics.fill(cursorX, cursorY - 1, cursorX + 1, cursorY + 2, 0xFF000000);
        sy += svH + CP_BAR_GAP;

        // Hue bar
        int barX = padX + CP_PAD;
        int barW = padW - CP_PAD * 2;
        int hueY = sy;
        for (int col = 0; col < barW; col++) {
            float h = (float) col / (barW - 1) * 360;
            int c = hsvToRgb(h, 1, 1);
            graphics.fill(barX + col, hueY, barX + col + 1, hueY + CP_BAR_HEIGHT, 0xFF000000 | c);
        }
        int hueInd = barX + (int) (cpHue / 360 * (barW - 1));
        graphics.fill(hueInd, hueY - 1, hueInd + 1, hueY + CP_BAR_HEIGHT + 1, 0xFFFFFFFF);
        sy += CP_BAR_HEIGHT + CP_BAR_GAP;

        // Mode toggle row
        int modeY = sy;
        String[] modes = {"HEX", "RGB", "HSL"};
        GuiConstants.ColorPickerMode[] modeValues = GuiConstants.ColorPickerMode.values();
        int modeButtonW = padW / 3;
        for (int i = 0; i < 3; i++) {
            int bx = padX + i * modeButtonW;
            int bw = (i == 2) ? (padW - 2 * modeButtonW) : modeButtonW;
            boolean active = cpMode == modeValues[i];
            boolean modeHov = mouseX >= bx && mouseX < bx + bw && mouseY >= modeY && mouseY < modeY + CP_MODE_HEIGHT;
            graphics.fill(bx, modeY, bx + bw, modeY + CP_MODE_HEIGHT,
                    active ? ((PROP_ACCENT & 0x00FFFFFF) | 0x60000000) : 0xFF1A1A1A);
            if (modeHov) graphics.fill(bx, modeY, bx + bw, modeY + CP_MODE_HEIGHT, 0x30FFFFFF);
            int tw = font.width(modes[i]);
            int mTextY = modeY + (CP_MODE_HEIGHT - font.lineHeight) / 2;
            graphics.drawString(font, modes[i], bx + (bw - tw) / 2, mTextY,
                    active ? 0xFFFFFFFF : 0xFFAAAAAA, false);
        }
        sy += CP_MODE_HEIGHT;

        // Control rows
        int rgb = hsvToRgb(cpHue, cpSat, cpVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        switch (cpMode) {
            case HEX -> {
                boolean editing = "__cp_hex".equals(numericEditLabel);
                graphics.fill(padX, sy, padX + padW, sy + CP_CONTROL_HEIGHT, 0xFF1A1A1A);
                int ctY = sy + (CP_CONTROL_HEIGHT - font.lineHeight) / 2;
                if (editing) {
                    graphics.fill(padX, sy, padX + padW, sy + 1, PROP_ACCENT);
                    graphics.fill(padX, sy + CP_CONTROL_HEIGHT - 1, padX + padW, sy + CP_CONTROL_HEIGHT, PROP_ACCENT);
                    graphics.fill(padX, sy, padX + 1, sy + CP_CONTROL_HEIGHT, PROP_ACCENT);
                    graphics.fill(padX + padW - 1, sy, padX + padW, sy + CP_CONTROL_HEIGHT, PROP_ACCENT);
                    String dt = "#" + numericBuffer.toString();
                    int[] sel = numericSelection();
                    if (sel != null) {
                        // Offset by 1 for the '#' prefix
                        int selX1 = padX + 4 + font.width("#" + numericBuffer.substring(0, sel[0]));
                        int selX2 = padX + 4 + font.width("#" + numericBuffer.substring(0, sel[1]));
                        graphics.fill(selX1, sy + 2, selX2, sy + CP_CONTROL_HEIGHT - 2, 0x403399FF);
                    }
                    graphics.drawString(font, dt, padX + 4, ctY, 0xFFFFFFFF, false);
                    String bc = "#" + numericBuffer.substring(0, Math.min(numericCursor, numericBuffer.length()));
                    int cx = padX + 4 + font.width(bc);
                    if ((System.currentTimeMillis() / 500) % 2 == 0) {
                        graphics.fill(cx, sy + 2, cx + 1, sy + CP_CONTROL_HEIGHT - 2, PROP_ACCENT);
                    }
                } else {
                    String hexStr = String.format("#%06X", rgb & 0xFFFFFF);
                    boolean hexHov = mouseX >= padX && mouseX < padX + padW && mouseY >= sy && mouseY < sy + CP_CONTROL_HEIGHT;
                    if (hexHov) graphics.fill(padX, sy, padX + padW, sy + CP_CONTROL_HEIGHT, 0x30FFFFFF);
                    graphics.drawString(font, hexStr, padX + 4, ctY, 0xFFFFFFFF, false);
                }
            }
            case RGB -> {
                renderCpControlBar(graphics, font, "R", r, 255, 0xFFFF0000, padX, sy, padW, 0, mouseX, mouseY);
                renderCpControlBar(graphics, font, "G", g, 255, 0xFF00FF00, padX, sy + CP_CONTROL_HEIGHT, padW, 1, mouseX, mouseY);
                renderCpControlBar(graphics, font, "B", b, 255, 0xFF0000FF, padX, sy + CP_CONTROL_HEIGHT * 2, padW, 2, mouseX, mouseY);
            }
            case HSL -> {
                float[] hsl = GuiUtils.rgbToHsl(r, g, b);
                renderCpControlBar(graphics, font, "H", (int) hsl[0], 360, PROP_ACCENT, padX, sy, padW, 0, mouseX, mouseY);
                renderCpControlBar(graphics, font, "S", (int) (hsl[1] * 100), 100, PROP_ACCENT, padX, sy + CP_CONTROL_HEIGHT, padW, 1, mouseX, mouseY);
                renderCpControlBar(graphics, font, "L", (int) (hsl[2] * 100), 100, PROP_ACCENT, padX, sy + CP_CONTROL_HEIGHT * 2, padW, 2, mouseX, mouseY);
            }
            case RAINBOW -> {
                // RAINBOW only meaningful for ColorSetting; in HUD picker treat as HSL display.
                float[] hsl = GuiUtils.rgbToHsl(r, g, b);
                renderCpControlBar(graphics, font, "H", (int) hsl[0], 360, PROP_ACCENT, padX, sy, padW, 0, mouseX, mouseY);
                renderCpControlBar(graphics, font, "S", (int) (hsl[1] * 100), 100, PROP_ACCENT, padX, sy + CP_CONTROL_HEIGHT, padW, 1, mouseX, mouseY);
                renderCpControlBar(graphics, font, "L", (int) (hsl[2] * 100), 100, PROP_ACCENT, padX, sy + CP_CONTROL_HEIGHT * 2, padW, 2, mouseX, mouseY);
            }
        }
    }

    private void renderCpControlBar(GuiGraphics graphics, Font font, String label, int value, int max,
                                     int barColor, int x, int y, int w, int row, double mouseX, double mouseY) {
        graphics.fill(x, y, x + w, y + CP_CONTROL_HEIGHT, 0xFF1A1A1A);
        boolean hov = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + CP_CONTROL_HEIGHT;
        if (hov) graphics.fill(x, y, x + w, y + CP_CONTROL_HEIGHT, 0x18FFFFFF);
        int labelW = font.width(label) + 6;
        int ctY = y + (CP_CONTROL_HEIGHT - font.lineHeight) / 2;
        graphics.drawString(font, label, x + 3, ctY, 0xFFAAAAAA, false);
        // Slider track
        int trackX = x + labelW;
        int trackW = w - labelW - 28;
        int trackY = y + (CP_CONTROL_HEIGHT - 3) / 2;
        float frac = Math.max(0, Math.min(1, value / (float) max));
        graphics.fill(trackX, trackY, trackX + trackW, trackY + 3, 0xFF333333);
        int fillW = (int) (frac * trackW);
        if (fillW > 0) graphics.fill(trackX, trackY, trackX + fillW, trackY + 3, barColor);
        // Value text
        String valStr = String.valueOf(value);
        int valW = font.width(valStr);
        graphics.drawString(font, valStr, x + w - valW - 3, ctY, 0xFFFFFFFF, false);
    }

    private boolean handleColorPickerClick(HudProperty.Color color, int startY, int[] bounds, double pmx, double pmy) {
        int padX = bounds[0] + PROP_PAD;
        int padW = bounds[2] - bounds[0] - PROP_PAD * 2;
        int sy = startY + CP_PAD;
        int svX = padX + CP_PAD, svW = padW - CP_PAD * 2;

        // SV area
        if (pmx >= svX && pmx < svX + svW && pmy >= sy && pmy < sy + CP_SV_HEIGHT) {
            cpDrag = GuiConstants.ColorPickerDrag.SV;
            applyCpSvFromMouse(pmx, pmy, svX, sy, svW, CP_SV_HEIGHT);
            cpApplyColor(color.setter());
            return true;
        }
        sy += CP_SV_HEIGHT + CP_BAR_GAP;

        // Hue bar
        int barX = padX + CP_PAD, barW = padW - CP_PAD * 2;
        if (pmx >= barX && pmx < barX + barW && pmy >= sy && pmy < sy + CP_BAR_HEIGHT) {
            cpDrag = GuiConstants.ColorPickerDrag.HUE;
            cpHue = Math.max(0, Math.min(360, (float) (pmx - barX) / (barW - 1) * 360));
            cpApplyColor(color.setter());
            return true;
        }
        sy += CP_BAR_HEIGHT + CP_BAR_GAP;

        // Mode toggle row
        GuiConstants.ColorPickerMode[] modeValues = GuiConstants.ColorPickerMode.values();
        int modeButtonW = padW / 3;
        for (int mi = 0; mi < 3; mi++) {
            int bx = padX + mi * modeButtonW;
            int bw = (mi == 2) ? (padW - 2 * modeButtonW) : modeButtonW;
            if (pmx >= bx && pmx < bx + bw && pmy >= sy && pmy < sy + CP_MODE_HEIGHT) {
                cpMode = modeValues[mi];
                return true;
            }
        }
        sy += CP_MODE_HEIGHT;

        // Control rows
        int controlRows = (cpMode == GuiConstants.ColorPickerMode.HEX) ? 1 : 3;
        for (int cr = 0; cr < controlRows; cr++) {
            int cY = sy + cr * CP_CONTROL_HEIGHT;
            if (pmx >= padX && pmx < padX + padW && pmy >= cY && pmy < cY + CP_CONTROL_HEIGHT) {
                if (cpMode == GuiConstants.ColorPickerMode.HEX) {
                    // Start hex editing
                    int rgb = hsvToRgb(cpHue, cpSat, cpVal);
                    String hexInit = String.format("%06X", rgb & 0xFFFFFF);
                    beginGenericNumericEditing("__cp_hex", hexInit, true, s -> {
                        try {
                            int parsed = Integer.parseUnsignedInt(s.replaceFirst("^#", ""), 16) & 0xFFFFFF;
                            float[] hsv = rgbToHsv((parsed >> 16) & 0xFF, (parsed >> 8) & 0xFF, parsed & 0xFF);
                            cpHue = hsv[0]; cpSat = hsv[1]; cpVal = hsv[2];
                            cpApplyColor(color.setter());
                        } catch (NumberFormatException ignored) {}
                    });
                    return true;
                }
                cpDrag = GuiConstants.ColorPickerDrag.CONTROL;
                cpControlDragRow = cr;
                applyCpControlFromMouse(pmx, color, padX, padW, cr);
                return true;
            }
        }
        return false;
    }

    private void applyCpSvFromMouse(double mx, double my, int svX, int svY, int svW, int svH) {
        cpSat = Math.max(0, Math.min(1, (float) (mx - svX) / (svW - 1)));
        cpVal = Math.max(0, Math.min(1, 1 - (float) (my - svY) / (svH - 1)));
    }

    private void cpApplyColor(java.util.function.IntConsumer setter) {
        int rgb = hsvToRgb(cpHue, cpSat, cpVal);
        setter.accept(0xFF000000 | rgb);
        saveHudEditorState(true);
    }

    private void applyCpControlFromMouse(double mx, HudProperty.Color color, int padX, int padW, int row) {
        int labelW = 12; // approx label width
        int trackX = padX + labelW;
        int trackW = padW - labelW - 28;
        float frac = Math.max(0, Math.min(1, (float) (mx - trackX) / trackW));

        int rgb = hsvToRgb(cpHue, cpSat, cpVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;

        switch (cpMode) {
            case RGB -> {
                switch (row) {
                    case 0 -> r = Math.round(frac * 255);
                    case 1 -> g = Math.round(frac * 255);
                    case 2 -> b = Math.round(frac * 255);
                }
                float[] hsv = rgbToHsv(r, g, b);
                cpHue = hsv[0]; cpSat = hsv[1]; cpVal = hsv[2];
            }
            case HSL -> {
                float[] hsl = GuiUtils.rgbToHsl(r, g, b);
                switch (row) {
                    case 0 -> hsl[0] = frac * 360;
                    case 1 -> hsl[1] = frac;
                    case 2 -> hsl[2] = frac;
                }
                int newRgb = GuiUtils.hslToRgb(hsl[0], hsl[1], hsl[2]);
                float[] hsv = rgbToHsv((newRgb >> 16) & 0xFF, (newRgb >> 8) & 0xFF, newRgb & 0xFF);
                cpHue = hsv[0]; cpSat = hsv[1]; cpVal = hsv[2];
            }
            default -> { return; }
        }
        cpApplyColor(color.setter());
    }

    // ─── Modal overlay rendering for dropdown / color picker ───

    private void renderPropertyModals(GuiGraphics graphics, Font font, double mouseX, double mouseY, float deltaMs) {
        int[] bounds = getPropertiesBounds(font);
        int valueX = bounds[0] + PROP_PAD + PROP_LABEL_WIDTH;
        int right = bounds[2] - PROP_PAD;

        if (activeDropdownLabel != null) {
            int rowY = getPropertyYByLabel(activeDropdownLabel, font);
            if (rowY < 0) { activeDropdownLabel = null; return; }
            List<HudProperty> props = buildPropertyList();
            HudProperty.EnumCycle<?> cycle = null;
            for (HudProperty p : props) {
                if (p.label().equals(activeDropdownLabel) && p instanceof HudProperty.EnumCycle<?> c) {
                    cycle = c; break;
                }
            }
            if (cycle == null) { activeDropdownLabel = null; return; }

            int dY = rowY + PROP_ROW_HEIGHT;
            int dLeft = valueX - 2;
            int dRight = right + 2;
            Object[] values = cycle.values();
            int listH = values.length * DROPDOWN_ITEM_HEIGHT + 2;
            graphics.fill(dLeft, dY, dRight, dY + listH, DROPDOWN_BG);
            graphics.fill(dLeft, dY, dRight, dY + 1, PROP_BORDER);
            graphics.fill(dLeft, dY + listH - 1, dRight, dY + listH, PROP_BORDER);
            graphics.fill(dLeft, dY, dLeft + 1, dY + listH, PROP_BORDER);
            graphics.fill(dRight - 1, dY, dRight, dY + listH, PROP_BORDER);
            int itemY = dY + 1;
            for (Object val : values) {
                boolean isSelected = val.equals(cycle.getter().get());
                boolean itemHovered = mouseX >= dLeft && mouseX < dRight
                        && mouseY >= itemY && mouseY < itemY + DROPDOWN_ITEM_HEIGHT;
                if (isSelected) graphics.fill(dLeft + 1, itemY, dRight - 1, itemY + DROPDOWN_ITEM_HEIGHT, DROPDOWN_SELECTED);
                if (itemHovered) graphics.fill(dLeft + 1, itemY, dRight - 1, itemY + DROPDOWN_ITEM_HEIGHT, DROPDOWN_HOVER);
                int itemTextY = itemY + (DROPDOWN_ITEM_HEIGHT - font.lineHeight) / 2;
                @SuppressWarnings("unchecked")
                String display = cycle.displayFn() != null
                        ? ((java.util.function.Function<Object, String>) cycle.displayFn()).apply(val)
                        : val.toString();
                graphics.drawString(font, display, dLeft + 4, itemTextY,
                        isSelected ? PROP_ACCENT : (itemHovered ? 0xFFFFFFFF : PROP_VALUE_COL), false);
                itemY += DROPDOWN_ITEM_HEIGHT;
            }
        }

        if (activeColorPickerLabel != null) {
            int rowY = getPropertyYByLabel(activeColorPickerLabel, font);
            if (rowY < 0) { activeColorPickerLabel = null; return; }
            List<HudProperty> props = buildPropertyList();
            HudProperty.Color color = null;
            for (HudProperty p : props) {
                if (p.label().equals(activeColorPickerLabel) && p instanceof HudProperty.Color c) {
                    color = c; break;
                }
            }
            if (color == null) { activeColorPickerLabel = null; return; }

            int startY = rowY + PROP_ROW_HEIGHT;
            int padX = bounds[0] + PROP_PAD;
            int padW = bounds[2] - bounds[0] - PROP_PAD * 2;
            int pickerH = getColorPickerExpandedHeight();
            // Picker background + border
            graphics.fill(padX, startY, padX + padW, startY + pickerH, DROPDOWN_BG);
            graphics.fill(padX, startY, padX + padW, startY + 1, PROP_BORDER);
            graphics.fill(padX, startY + pickerH - 1, padX + padW, startY + pickerH, PROP_BORDER);
            graphics.fill(padX, startY, padX + 1, startY + pickerH, PROP_BORDER);
            graphics.fill(padX + padW - 1, startY, padX + padW, startY + pickerH, PROP_BORDER);
            renderColorPickerExpanded(graphics, font, color, startY, bounds, mouseX, mouseY);
        }

        if (activeExcludeListLabel != null) {
            int rowY = getPropertyYByLabel(activeExcludeListLabel, font);
            if (rowY < 0) { activeExcludeListLabel = null; return; }
            List<HudProperty> props = buildPropertyList();
            HudProperty.ExcludeList el = null;
            for (HudProperty p : props) {
                if (p.label().equals(activeExcludeListLabel) && p instanceof HudProperty.ExcludeList e) {
                    el = e; break;
                }
            }
            if (el == null) { activeExcludeListLabel = null; return; }

            java.util.List<String> allNames = el.allOptions().get();
            java.util.Set<String> excluded = el.excluded().get();
            int dY = rowY + PROP_ROW_HEIGHT;
            int dLeft = bounds[0] + PROP_PAD;
            int dRight = bounds[2] - PROP_PAD;
            int maxVisible = 12;
            int visibleCount = Math.min(allNames.size(), maxVisible);
            int listH = visibleCount * DROPDOWN_ITEM_HEIGHT + 2;
            // Background + border
            graphics.fill(dLeft, dY, dRight, dY + listH, DROPDOWN_BG);
            graphics.fill(dLeft, dY, dRight, dY + 1, PROP_BORDER);
            graphics.fill(dLeft, dY + listH - 1, dRight, dY + listH, PROP_BORDER);
            graphics.fill(dLeft, dY, dLeft + 1, dY + listH, PROP_BORDER);
            graphics.fill(dRight - 1, dY, dRight, dY + listH, PROP_BORDER);
            // Clip items
            screen.enablePanelScissor(graphics, dLeft + 1, dY + 1, dRight - 1, dY + listH - 1);
            int itemY = dY + 1;
            for (int idx = excludeListScroll; idx < allNames.size() && idx < excludeListScroll + maxVisible; idx++) {
                String name = allNames.get(idx);
                boolean isExcluded = excluded.contains(name.toLowerCase(java.util.Locale.ROOT));
                boolean itemHovered = mouseX >= dLeft && mouseX < dRight
                        && mouseY >= itemY && mouseY < itemY + DROPDOWN_ITEM_HEIGHT;
                if (itemHovered) graphics.fill(dLeft + 1, itemY, dRight - 1, itemY + DROPDOWN_ITEM_HEIGHT, DROPDOWN_HOVER);
                int itemTextY = itemY + (DROPDOWN_ITEM_HEIGHT - font.lineHeight) / 2;
                // Checkbox
                int cbX = dLeft + 4, cbY = itemY + (DROPDOWN_ITEM_HEIGHT - 8) / 2;
                graphics.fill(cbX, cbY, cbX + 8, cbY + 8, 0xFF333333);
                if (isExcluded) {
                    graphics.fill(cbX + 1, cbY + 1, cbX + 7, cbY + 7, PROP_ACCENT);
                }
                graphics.drawString(font, name, cbX + 12, itemTextY,
                        isExcluded ? PROP_ACCENT : (itemHovered ? 0xFFFFFFFF : PROP_VALUE_COL), false);
                itemY += DROPDOWN_ITEM_HEIGHT;
            }
            graphics.disableScissor();
            // Scrollbar indicator
            if (allNames.size() > maxVisible) {
                int barH = Math.max(4, listH * maxVisible / allNames.size());
                int barTop = dY + 1 + (listH - 2 - barH) * excludeListScroll / (allNames.size() - maxVisible);
                graphics.fill(dRight - 3, barTop, dRight - 1, barTop + barH, 0x80FFFFFF);
            }
        }
    }

    /**
     * Handle clicks on the active dropdown / color picker modal overlay.
     * Returns true if the click was consumed (either interacting or dismissing).
     */
    private boolean handleModalClick(Font font, double pmx, double pmy) {
        if (activeDropdownLabel == null && activeColorPickerLabel == null && activeExcludeListLabel == null) return false;

        int[] bounds = getPropertiesBounds(font);
        int valueX = bounds[0] + PROP_PAD + PROP_LABEL_WIDTH;
        int right = bounds[2] - PROP_PAD;

        if (activeDropdownLabel != null) {
            int rowY = getPropertyYByLabel(activeDropdownLabel, font);
            if (rowY >= 0) {
                List<HudProperty> props = buildPropertyList();
                HudProperty.EnumCycle<?> cycle = null;
                for (HudProperty p : props) {
                    if (p.label().equals(activeDropdownLabel) && p instanceof HudProperty.EnumCycle<?> c) {
                        cycle = c; break;
                    }
                }
                if (cycle != null) {
                    int dY = rowY + PROP_ROW_HEIGHT;
                    int dLeft = valueX - 2;
                    int dRight = right + 2;
                    int listH = cycle.values().length * DROPDOWN_ITEM_HEIGHT + 2;
                    if (pmx >= dLeft && pmx < dRight && pmy >= dY && pmy < dY + listH) {
                        // Click within dropdown list — find which option
                        int itemY = dY + 1;
                        Object[] values = cycle.values();
                        for (int vi = 0; vi < values.length; vi++) {
                            if (pmy >= itemY && pmy < itemY + DROPDOWN_ITEM_HEIGHT) {
                                @SuppressWarnings("unchecked")
                                var rawSetter = (java.util.function.Consumer<Object>) (java.util.function.Consumer<?>) cycle.setter();
                                rawSetter.accept(values[vi]);
                                activeDropdownLabel = null;
                                saveHudEditorState(true);
                                return true;
                            }
                            itemY += DROPDOWN_ITEM_HEIGHT;
                        }
                        return true; // In dropdown area but missed items
                    }
                }
            }
            // Click outside dropdown → dismiss
            activeDropdownLabel = null;
            return true;
        }

        if (activeColorPickerLabel != null) {
            int rowY = getPropertyYByLabel(activeColorPickerLabel, font);
            if (rowY >= 0) {
                int startY = rowY + PROP_ROW_HEIGHT;
                int padX = bounds[0] + PROP_PAD;
                int padW = bounds[2] - bounds[0] - PROP_PAD * 2;
                int pickerH = getColorPickerExpandedHeight();
                if (pmx >= padX && pmx < padX + padW && pmy >= startY && pmy < startY + pickerH) {
                    // Click within picker — delegate to picker click handler
                    List<HudProperty> props = buildPropertyList();
                    HudProperty.Color color = null;
                    for (HudProperty p : props) {
                        if (p.label().equals(activeColorPickerLabel) && p instanceof HudProperty.Color c) {
                            color = c; break;
                        }
                    }
                    if (color != null) {
                        return handleColorPickerClick(color, startY, bounds, pmx, pmy);
                    }
                    return true;
                }
            }
            // Click outside picker → dismiss
            activeColorPickerLabel = null;
            return true;
        }

        if (activeExcludeListLabel != null) {
            int rowY = getPropertyYByLabel(activeExcludeListLabel, font);
            if (rowY >= 0) {
                List<HudProperty> props = buildPropertyList();
                HudProperty.ExcludeList el = null;
                for (HudProperty p : props) {
                    if (p.label().equals(activeExcludeListLabel) && p instanceof HudProperty.ExcludeList e) {
                        el = e; break;
                    }
                }
                if (el != null) {
                    java.util.List<String> allNames = el.allOptions().get();
                    int dY = rowY + PROP_ROW_HEIGHT;
                    int dLeft = bounds[0] + PROP_PAD;
                    int dRight = bounds[2] - PROP_PAD;
                    int maxVisible = 12;
                    int visibleCount = Math.min(allNames.size(), maxVisible);
                    int listH = visibleCount * DROPDOWN_ITEM_HEIGHT + 2;
                    if (pmx >= dLeft && pmx < dRight && pmy >= dY && pmy < dY + listH) {
                        int itemY = dY + 1;
                        for (int idx = excludeListScroll; idx < allNames.size() && idx < excludeListScroll + maxVisible; idx++) {
                            if (pmy >= itemY && pmy < itemY + DROPDOWN_ITEM_HEIGHT) {
                                el.toggle().accept(allNames.get(idx));
                                saveHudEditorState(true);
                                return true;
                            }
                            itemY += DROPDOWN_ITEM_HEIGHT;
                        }
                        return true;
                    }
                }
            }
            // Click outside → dismiss
            activeExcludeListLabel = null;
            return true;
        }

        return false;
    }

    private void renderActiveNumericField(GuiGraphics graphics, Font font, int[] nf) {
        graphics.fill(nf[0], nf[1], nf[2], nf[3], PROP_FIELD_BG);
        graphics.fill(nf[0], nf[1], nf[2], nf[1] + 1, PROP_ACCENT);
        graphics.fill(nf[0], nf[3] - 1, nf[2], nf[3], PROP_ACCENT);
        graphics.fill(nf[0], nf[1], nf[0] + 1, nf[3], PROP_ACCENT);
        graphics.fill(nf[2] - 1, nf[1], nf[2], nf[3], PROP_ACCENT);
        String displayText = numericBuffer.toString();
        int textY = nf[1] + (nf[3] - nf[1] - font.lineHeight + 1) / 2;
        int[] sel = numericSelection();
        if (sel != null) {
            int selX1 = nf[0] + 2 + font.width(displayText.substring(0, sel[0]));
            int selX2 = nf[0] + 2 + font.width(displayText.substring(0, sel[1]));
            graphics.fill(selX1, nf[1] + 2, selX2, nf[3] - 2, 0x403399FF);
        }
        graphics.drawString(font, displayText, nf[0] + 2, textY, PROP_VALUE_COL, false);
        String beforeCursor = displayText.substring(0, Math.min(numericCursor, displayText.length()));
        int cursorX = nf[0] + 2 + font.width(beforeCursor);
        if ((System.currentTimeMillis() / 500) % 2 == 0) {
            graphics.fill(cursorX, nf[1] + 2, cursorX + 1, nf[3] - 2, PROP_ACCENT);
        }
    }

    private void renderSliderTrack(GuiGraphics graphics, int[] sb, float fraction, String key,
                                   float deltaMs, double mouseX, double mouseY) {
        float animFrac = sliderAnimFraction.getOrDefault(key, fraction);
        if (key.equals(activeSliderLabel)) {
            animFrac = fraction;
        } else {
            animFrac = GuiUtils.animateTowardTimed(animFrac, fraction, deltaMs, SLIDER_ANIM_DURATION_MS);
        }
        sliderAnimFraction.put(key, animFrac);
        int trackY = sb[1] + (sb[3] - sb[1] - SLIDER_TRACK_H) / 2;
        int sliderW = sb[2] - sb[0];
        int fillW = Math.round(animFrac * sliderW);
        fillRoundedRect(graphics, sb[0], trackY, sb[2], trackY + SLIDER_TRACK_H, 1, SLIDER_TRACK_BG);
        if (fillW > 0) {
            fillRoundedRect(graphics, sb[0], trackY, sb[0] + fillW, trackY + SLIDER_TRACK_H, 1, SLIDER_FILL_COL);
        }
        int thumbR = SLIDER_THUMB_W / 2;
        int thumbCx = Math.max(sb[0] + thumbR, Math.min(sb[0] + fillW, sb[2] - thumbR));
        int thumbCy = sb[1] + (sb[3] - sb[1]) / 2;
        boolean thumbHover = mouseX >= thumbCx - thumbR && mouseX < thumbCx + thumbR
                && mouseY >= thumbCy - thumbR && mouseY < thumbCy + thumbR;
        fillCircle(graphics, thumbCx, thumbCy + 1, thumbR, SLIDER_THUMB_SHADOW);
        fillCircle(graphics, thumbCx, thumbCy, thumbR,
                (thumbHover || key.equals(activeSliderLabel)) ? SLIDER_THUMB_HOVER : SLIDER_THUMB_COL);
    }

    private boolean isPropertyActive(HudProperty prop) {
        String key = prop.label();
        return key.equals(activeDropdownLabel)
                || key.equals(activeColorPickerLabel)
                || key.equals(activeExcludeListLabel)
                || key.equals(activeSliderLabel)
                || key.equals(activeTextLabel)
                || key.equals(numericEditLabel);
    }

    private void renderPropertyCard(GuiGraphics graphics, Font font, HudProperty prop, int rowY,
                                    double mouseX, double mouseY) {
        if (prop instanceof HudProperty.Section section) {
            int[] bounds = getPropertiesBounds(font);
            int left = bounds[0] + PROP_PAD;
            int right = bounds[2] - PROP_PAD;
            int midY = rowY + font.lineHeight / 2 + 4;
            graphics.fill(left, midY, right, midY + 1, PROP_DIVIDER);
            String label = section.label().toUpperCase(Locale.ROOT);
            int labelW = font.width(label) + 8;
            graphics.fill(left, rowY + 1, left + labelW, rowY + font.lineHeight + 5, PROP_BG);
            graphics.drawString(font, label, left + 4, rowY + 4, PROP_ACCENT, false);
            return;
        }

        int[] bounds = getPropertiesBounds(font);
        int rowH = getPropertyHeight(prop, font);
        int left = bounds[0] + 5;
        int right = bounds[2] - 5;
        boolean hovered = mouseX >= left && mouseX < right && mouseY >= rowY && mouseY < rowY + rowH;
        boolean active = isPropertyActive(prop);
        int bg = active ? PROP_CARD_ACTIVE : (hovered ? PROP_CARD_HOVER : PROP_CARD_BG);
        fillRoundedRect(graphics, left, rowY, right, rowY + rowH, 4, bg);
        if (active || hovered) {
            graphics.fill(left, rowY + 3, left + 2, rowY + rowH - 3, active ? PROP_ACCENT : PROP_ACCENT_DIM);
        }
    }

    private int[] getHelpButtonBoundsForRow(Font font, int rowY) {
        int[] bounds = getPropertiesBounds(font);
        int right = bounds[2] - PROP_PAD;
        int top = rowY + 1;
        return new int[]{right - PROP_HELP_SIZE, top, right, top + PROP_HELP_SIZE};
    }

    private void renderHelpButton(GuiGraphics graphics, Font font, String label, int rowY,
                                  double mouseX, double mouseY) {
        int[] hb = getHelpButtonBoundsForRow(font, rowY);
        boolean hovered = isWithin(hb, mouseX, mouseY);
        boolean active = label.equals(activeHelpLabel);
        fillRoundedRect(graphics, hb[0], hb[1], hb[2], hb[3], PROP_HELP_SIZE / 2,
                active ? PROP_ACCENT_DIM : (hovered ? PROP_BUTTON_HOVER : PROP_BUTTON_BG));
        String q = "?";
        int qx = hb[0] + (PROP_HELP_SIZE - font.width(q)) / 2;
        int qy = hb[1] + (PROP_HELP_SIZE - font.lineHeight) / 2 + 1;
        graphics.drawString(font, q, qx, qy, active || hovered ? 0xFFFFFFFF : PROP_LABEL_DIM, false);
    }

    private void renderTextHelpPopup(GuiGraphics graphics, Font font, double mouseX, double mouseY) {
        if (activeHelpLabel == null) return;

        HudProperty.Text text = null;
        for (HudProperty prop : buildPropertyList()) {
            if (prop.label().equals(activeHelpLabel) && prop instanceof HudProperty.Text t) {
                text = t;
                break;
            }
        }
        if (text == null || text.hint() == null) {
            activeHelpLabel = null;
            return;
        }

        int rowY = getPropertyYByLabel(activeHelpLabel, font);
        if (rowY < 0) return;
        int[] bounds = getPropertiesBounds(font);
        int[] help = getHelpButtonBoundsForRow(font, rowY);
        int popW = bounds[2] - bounds[0] - PROP_PAD * 2;
        List<String> lines = wrapText(font, text.hint(), popW - 10);
        int maxLines = Math.min(lines.size(), 9);
        boolean clipped = lines.size() > maxLines;
        int popH = 8 + maxLines * (font.lineHeight + 1) + (clipped ? font.lineHeight + 1 : 0);
        int popX = bounds[0] + PROP_PAD;
        int popY = help[3] + 3;
        int bodyBottom = bounds[3] - 5;
        if (popY + popH > bodyBottom) {
            popY = help[1] - popH - 3;
        }
        popY = Math.max(bounds[1] + PROP_HEADER_HEIGHT + 3, popY);

        fillRoundedRect(graphics, popX + 2, popY + 3, popX + popW + 2, popY + popH + 3, 5, PROP_SHADOW);
        fillRoundedRect(graphics, popX, popY, popX + popW, popY + popH, 5, 0xF018121A);
        graphics.fill(popX + 1, popY + 1, popX + 3, popY + popH - 1, PROP_ACCENT_DIM);

        int ty = popY + 4;
        for (int i = 0; i < maxLines; i++) {
            graphics.drawString(font, lines.get(i), popX + 7, ty, PROP_VALUE_COL, false);
            ty += font.lineHeight + 1;
        }
        if (clipped) {
            graphics.drawString(font, "…scroll docs are collapsed here", popX + 7, ty, PROP_LABEL_DIM, false);
        }
    }

    private void renderPropertyAtY(GuiGraphics graphics, Font font, HudProperty prop, int rowY,
                                   double mouseX, double mouseY, float deltaMs) {
        int[] bounds = getPropertiesBounds(font);
        int labelX = bounds[0] + PROP_PAD;
        int valueX = labelX + PROP_LABEL_WIDTH;
        int right = bounds[2] - PROP_PAD;
        int textY = rowY + (PROP_ROW_HEIGHT - font.lineHeight + 1) / 2;
        String key = prop.label();
        renderPropertyCard(graphics, font, prop, rowY, mouseX, mouseY);
        switch (prop) {
            case HudProperty.Info info -> {
                graphics.drawString(font, info.label(), labelX, textY, PROP_LABEL_DIM, false);
                graphics.drawString(font, info.value().get(), valueX, textY, PROP_VALUE_COL, false);
            }
            case HudProperty.Toggle toggle -> {
                graphics.drawString(font, toggle.label(), labelX, textY, PROP_LABEL_DIM, false);
                if (toggle.trueLabel() != null) {
                    String valText = toggle.getter().getAsBoolean() ? toggle.trueLabel() : toggle.falseLabel();
                    graphics.drawString(font, valText, valueX, textY, PROP_VALUE_COL, false);
                }
                boolean on = toggle.getter().getAsBoolean();
                float target = on ? 1f : 0f;
                float progress = switchAnimProgress.getOrDefault(key, target);
                progress = GuiUtils.animateTowardTimed(progress, target, deltaMs, SWITCH_ANIM_DURATION_MS);
                switchAnimProgress.put(key, progress);
                int sy = rowY + (PROP_ROW_HEIGHT - SWITCH_KNOB) / 2;
                int sx1 = right - SWITCH_WIDTH, sx2 = right;
                boolean switchHovered = isWithin(new int[]{sx1, sy, sx2, sy + SWITCH_KNOB}, mouseX, mouseY);
                int trackY2 = sy + (SWITCH_KNOB - SWITCH_HEIGHT) / 2;
                fillRoundedRect(graphics, sx1, trackY2, sx2, trackY2 + SWITCH_HEIGHT, SWITCH_HEIGHT / 2,
                        GuiUtils.lerpColor(SWITCH_TRACK_OFF, SWITCH_TRACK_ON, progress));
                int offX = sx1 + SWITCH_KNOB / 2, onX = sx2 - SWITCH_KNOB / 2;
                int knobCx = Math.round(offX + (onX - offX) * progress);
                int knobCy = sy + SWITCH_KNOB / 2;
                fillCircle(graphics, knobCx, knobCy + 1, SWITCH_KNOB / 2, SWITCH_KNOB_SHADOW);
                int knobOff = switchHovered ? SWITCH_KNOB_HOVER : SWITCH_KNOB_COL;
                int knobOn = switchHovered ? SWITCH_KNOB_ON_HOVER : SWITCH_KNOB_ON;
                fillCircle(graphics, knobCx, knobCy, SWITCH_KNOB / 2, GuiUtils.lerpColor(knobOff, knobOn, progress));
            }
            case HudProperty.IntSlider slider -> {
                graphics.drawString(font, slider.label(), labelX, textY, PROP_LABEL_DIM, false);
                int[] nf = getNumericFieldBoundsForRow(rowY, bounds);
                if (key.equals(numericEditLabel)) {
                    renderActiveNumericField(graphics, font, nf);
                } else {
                    if (isWithin(nf, mouseX, mouseY)) graphics.fill(nf[0], nf[1], nf[2], nf[3], 0x20FFFFFF);
                    int nfTextY = nf[1] + (nf[3] - nf[1] - font.lineHeight + 1) / 2;
                    graphics.drawString(font, String.valueOf(slider.getter().getAsInt()), nf[0] + 2, nfTextY, PROP_VALUE_COL, false);
                }
                int[] sb = getSliderBoundsForRow(rowY, bounds);
                float val = slider.getter().getAsInt();
                float fraction = Math.max(0, Math.min(1, (val - slider.min()) / (float) (slider.max() - slider.min())));
                renderSliderTrack(graphics, sb, fraction, key, deltaMs, mouseX, mouseY);
            }
            case HudProperty.FloatSlider slider -> {
                graphics.drawString(font, slider.label(), labelX, textY, PROP_LABEL_DIM, false);
                int[] nf = getNumericFieldBoundsForRow(rowY, bounds);
                if (key.equals(numericEditLabel)) {
                    renderActiveNumericField(graphics, font, nf);
                } else {
                    if (isWithin(nf, mouseX, mouseY)) graphics.fill(nf[0], nf[1], nf[2], nf[3], 0x20FFFFFF);
                    int nfTextY = nf[1] + (nf[3] - nf[1] - font.lineHeight + 1) / 2;
                    String valStr = slider.decimals() > 0 ? String.format("%." + slider.decimals() + "f", slider.getter().get())
                            : String.valueOf(slider.getter().get().intValue());
                    graphics.drawString(font, valStr, nf[0] + 2, nfTextY, PROP_VALUE_COL, false);
                }
                int[] sb = getSliderBoundsForRow(rowY, bounds);
                float val = slider.getter().get();
                float fraction = Math.max(0, Math.min(1, (val - slider.min()) / (slider.max() - slider.min())));
                renderSliderTrack(graphics, sb, fraction, key, deltaMs, mouseX, mouseY);
            }
            case HudProperty.DoubleSlider slider -> {
                graphics.drawString(font, slider.label(), labelX, textY, PROP_LABEL_DIM, false);
                int[] nf = getNumericFieldBoundsForRow(rowY, bounds);
                if (key.equals(numericEditLabel)) {
                    renderActiveNumericField(graphics, font, nf);
                } else {
                    if (isWithin(nf, mouseX, mouseY)) graphics.fill(nf[0], nf[1], nf[2], nf[3], 0x20FFFFFF);
                    int nfTextY = nf[1] + (nf[3] - nf[1] - font.lineHeight + 1) / 2;
                    String valStr = slider.decimals() > 0 ? String.format("%." + slider.decimals() + "f", slider.getter().get())
                            : String.valueOf(slider.getter().get().intValue());
                    graphics.drawString(font, valStr, nf[0] + 2, nfTextY, PROP_VALUE_COL, false);
                }
                int[] sb = getSliderBoundsForRow(rowY, bounds);
                float val = slider.getter().get().floatValue();
                float fraction = (float) Math.max(0, Math.min(1, (val - slider.min()) / (slider.max() - slider.min())));
                renderSliderTrack(graphics, sb, fraction, key, deltaMs, mouseX, mouseY);
            }
            case HudProperty.EnumCycle<?> cycle -> {
                graphics.drawString(font, cycle.label(), labelX, textY, PROP_LABEL_DIM, false);
                boolean isOpen = key.equals(activeDropdownLabel);
                // Header row: current value + dropdown arrow
                int[] cb = {valueX, rowY, right, rowY + PROP_ROW_HEIGHT};
                boolean headerHovered = isWithin(cb, mouseX, mouseY);
                String arrow = isOpen ? "\u25B2" : "\u25BC"; // ▲ / ▼
                int arrowW = font.width(arrow);
                graphics.drawString(font, cycle.displayValue(), valueX, textY,
                        headerHovered ? PROP_ACCENT : PROP_VALUE_COL, false);
                graphics.drawString(font, arrow, right - arrowW, textY,
                        headerHovered ? PROP_ACCENT : PROP_LABEL_DIM, false);
            }
            case HudProperty.Color color -> {
                graphics.drawString(font, color.label(), labelX, textY, PROP_LABEL_DIM, false);
                // Swatch + hex value on header row
                int swatchSize = PROP_ROW_HEIGHT - 4;
                int swatchX = valueX, swatchY2 = rowY + 2;
                int currentColor = color.getter().getAsInt();
                graphics.fill(swatchX, swatchY2, swatchX + swatchSize, swatchY2 + swatchSize, currentColor);
                graphics.fill(swatchX, swatchY2, swatchX + swatchSize, swatchY2 + 1, 0xFF333333);
                graphics.fill(swatchX, swatchY2 + swatchSize - 1, swatchX + swatchSize, swatchY2 + swatchSize, 0xFF333333);
                graphics.fill(swatchX, swatchY2, swatchX + 1, swatchY2 + swatchSize, 0xFF333333);
                graphics.fill(swatchX + swatchSize - 1, swatchY2, swatchX + swatchSize, swatchY2 + swatchSize, 0xFF333333);
                int hexX = swatchX + swatchSize + 3;
                boolean hexEditing = key.equals(numericEditLabel);
                if (hexEditing) {
                    int[] nf = getNumericFieldBoundsForRow(rowY, bounds);
                    graphics.fill(nf[0], nf[1], nf[2], nf[3], PROP_FIELD_BG);
                    graphics.fill(nf[0], nf[1], nf[2], nf[1] + 1, PROP_ACCENT);
                    graphics.fill(nf[0], nf[3] - 1, nf[2], nf[3], PROP_ACCENT);
                    graphics.fill(nf[0], nf[1], nf[0] + 1, nf[3], PROP_ACCENT);
                    graphics.fill(nf[2] - 1, nf[1], nf[2], nf[3], PROP_ACCENT);
                    String dt = numericBuffer.toString();
                    int nfTextY = nf[1] + (nf[3] - nf[1] - font.lineHeight + 1) / 2;
                    int[] sel = numericSelection();
                    if (sel != null) {
                        int selX1 = hexX + font.width(dt.substring(0, sel[0]));
                        int selX2 = hexX + font.width(dt.substring(0, sel[1]));
                        graphics.fill(selX1, nf[1] + 2, selX2, nf[3] - 2, 0x403399FF);
                    }
                    graphics.drawString(font, dt, hexX, nfTextY, PROP_VALUE_COL, false);
                    String bc = dt.substring(0, Math.min(numericCursor, dt.length()));
                    int cx = hexX + font.width(bc);
                    if ((System.currentTimeMillis() / 500) % 2 == 0) {
                        graphics.fill(cx, nf[1] + 2, cx + 1, nf[3] - 2, PROP_ACCENT);
                    }
                } else {
                    String hexStr = String.format("#%06X", currentColor & 0x00FFFFFF);
                    boolean headerHover = mouseX >= valueX && mouseX < right && mouseY >= rowY && mouseY < rowY + PROP_ROW_HEIGHT;
                    graphics.drawString(font, hexStr, hexX, textY, headerHover ? PROP_ACCENT : PROP_VALUE_COL, false);
                }
            }
            case HudProperty.Text text -> {
                int labelY = rowY + 2;
                graphics.drawString(font, text.label(), labelX, labelY, PROP_LABEL_DIM, false);
                if (text.hint() != null) {
                    renderHelpButton(graphics, font, key, rowY, mouseX, mouseY);
                }

                int fieldY = rowY + font.lineHeight + 5;
                int[] tf = {bounds[0] + PROP_PAD, fieldY, bounds[2] - PROP_PAD, fieldY + PROP_TEXT_FIELD_HEIGHT};
                boolean isActive = key.equals(activeTextLabel);
                boolean fieldHover = isWithin(tf, mouseX, mouseY);
                graphics.fill(tf[0], tf[1], tf[2], tf[3], PROP_FIELD_BG);
                int fieldBorder = isActive ? PROP_ACCENT : (fieldHover ? 0xFF555555 : PROP_FIELD_BORDER);
                graphics.fill(tf[0], tf[1], tf[2], tf[1] + 1, fieldBorder);
                graphics.fill(tf[0], tf[3] - 1, tf[2], tf[3], fieldBorder);
                graphics.fill(tf[0], tf[1], tf[0] + 1, tf[3], fieldBorder);
                graphics.fill(tf[2] - 1, tf[1], tf[2], tf[3], fieldBorder);
                String displayText = isActive ? propertiesTextBuffer.toString() : text.getter().get();
                int textPad = 4;
                int maxTextW = tf[2] - tf[0] - textPad * 2;
                int tfTextY = tf[1] + (PROP_TEXT_FIELD_HEIGHT - font.lineHeight) / 2;
                if (isActive) {
                    ensureTextCursorVisible(font);
                    int scrollOff = propertiesTextScrollX;
                    screen.enablePanelScissor(graphics, tf[0] + textPad, tf[1], tf[2] - textPad, tf[3]);
                    int[] sel = propTextSelection();
                    if (sel != null) {
                        int selX1 = tf[0] + textPad + font.width(displayText.substring(0, sel[0])) - scrollOff;
                        int selX2 = tf[0] + textPad + font.width(displayText.substring(0, sel[1])) - scrollOff;
                        graphics.fill(selX1, tf[1] + 2, selX2, tf[3] - 2, 0x403399FF);
                    }
                    if (text.highlighted()) {
                        drawHighlightedTemplate(graphics, font, displayText, tf[0] + textPad - scrollOff, tfTextY);
                    } else {
                        graphics.drawString(font, displayText, tf[0] + textPad - scrollOff, tfTextY, PROP_VALUE_COL, false);
                    }
                    String beforeCursor = displayText.substring(0, Math.min(propertiesTextCursor, displayText.length()));
                    int cursorX = tf[0] + textPad + font.width(beforeCursor) - scrollOff;
                    if ((System.currentTimeMillis() / 500) % 2 == 0) {
                        graphics.fill(cursorX, tf[1] + 3, cursorX + 1, tf[3] - 3, PROP_ACCENT);
                    }
                    graphics.disableScissor();
                } else {
                    propertiesTextScrollX = 0;
                    if (displayText.isEmpty() && !text.highlighted()) {
                        graphics.drawString(font, "(none)", tf[0] + textPad, tfTextY, PROP_LABEL_DIM, false);
                    } else {
                        String clipped = displayText;
                        if (font.width(clipped) > maxTextW) {
                            while (clipped.length() > 0 && font.width(clipped + "...") > maxTextW) {
                                clipped = clipped.substring(0, clipped.length() - 1);
                            }
                            clipped += "...";
                        }
                        if (text.highlighted()) {
                            drawHighlightedTemplate(graphics, font, clipped, tf[0] + textPad, tfTextY);
                        } else {
                            graphics.drawString(font, clipped, tf[0] + textPad, tfTextY, PROP_VALUE_COL, false);
                        }
                    }
                }
                int belowField = tf[3];
                if (text.showPreview()) {
                    Component preview = ChatUtils.parse(displayText);
                    int previewY = belowField + 3;
                    int previewW = font.width(preview);
                    int availW = tf[2] - tf[0];
                    if (previewW > availW) {
                        int overflow = previewW - availW;
                        int pauseMs = 1000;
                        int scrollMs = Math.max(1, overflow * 25);
                        int cycleMs = 2 * pauseMs + 2 * scrollMs;
                        long elapsed = System.currentTimeMillis() % cycleMs;
                        int scrollOffset;
                        if (elapsed < pauseMs) scrollOffset = 0;
                        else if (elapsed < pauseMs + scrollMs) scrollOffset = (int) ((elapsed - pauseMs) * overflow / scrollMs);
                        else if (elapsed < 2 * pauseMs + scrollMs) scrollOffset = overflow;
                        else scrollOffset = overflow - (int) ((elapsed - 2 * pauseMs - scrollMs) * overflow / scrollMs);
                        screen.enablePanelScissor(graphics, tf[0], previewY, tf[2], previewY + font.lineHeight + 1);
                        graphics.drawString(font, preview, tf[0] - scrollOffset, previewY, PROP_VALUE_COL, false);
                        graphics.disableScissor();
                    } else {
                        graphics.drawString(font, preview, tf[0], previewY, PROP_VALUE_COL, false);
                    }
                    belowField = previewY + font.lineHeight + 1;
                }
            }
            case HudProperty.IntStepper stepper -> {
                graphics.drawString(font, stepper.label(), labelX, textY, PROP_LABEL_DIM, false);
                graphics.drawString(font, String.valueOf(stepper.getter().getAsInt()), valueX, textY, PROP_VALUE_COL, false);
                int btnSize = PROP_BUTTON_SIZE;
                int btnRight = right;
                int btnLeft = btnRight - btnSize * 2 - 4;
                int btnY = rowY + (PROP_ROW_HEIGHT - btnSize) / 2;
                int[] minB = {btnLeft, btnY, btnLeft + btnSize, btnY + btnSize};
                int[] plusB = {btnRight - btnSize, btnY, btnRight, btnY + btnSize};
                boolean minH = isWithin(minB, mouseX, mouseY);
                boolean plusH = isWithin(plusB, mouseX, mouseY);
                graphics.fill(minB[0], minB[1], minB[2], minB[3], minH ? PROP_BUTTON_HOVER : PROP_BUTTON_BG);
                graphics.fill(plusB[0], plusB[1], plusB[2], plusB[3], plusH ? PROP_BUTTON_HOVER : PROP_BUTTON_BG);
                int mbCx = minB[0] + (btnSize - font.width("\u2212")) / 2;
                int mbCy = minB[1] + (btnSize - font.lineHeight) / 2;
                int pbCx = plusB[0] + (btnSize - font.width("+")) / 2;
                int pbCy = plusB[1] + (btnSize - font.lineHeight) / 2;
                graphics.drawString(font, "\u2212", mbCx, mbCy, minH ? 0xFFFFFFFF : PROP_VALUE_COL, false);
                graphics.drawString(font, "+", pbCx, pbCy, plusH ? 0xFFFFFFFF : PROP_VALUE_COL, false);
            }
            case HudProperty.ExcludeList el -> {
                graphics.drawString(font, el.label(), labelX, textY, PROP_LABEL_DIM, false);
                boolean isOpen = key.equals(activeExcludeListLabel);
                int excluded = el.excluded().get().size();
                String valStr = excluded == 0 ? "None" : excluded + " excluded";
                int[] cb = {valueX, rowY, right, rowY + PROP_ROW_HEIGHT};
                boolean hovered = isWithin(cb, mouseX, mouseY);
                String arrow = isOpen ? "\u25B2" : "\u25BC";
                int arrowW = font.width(arrow);
                graphics.drawString(font, valStr, valueX, textY,
                        hovered ? PROP_ACCENT : PROP_VALUE_COL, false);
                graphics.drawString(font, arrow, right - arrowW, textY,
                        hovered ? PROP_ACCENT : PROP_LABEL_DIM, false);
            }
            case HudProperty.Section section -> {
                // Section header is drawn by renderPropertyCard for consistent spacing.
            }
        }
    }

    // ─── Generic property click handling ───

    private boolean handlePropertyClick(Font font, double pmx, double pmy) {
        List<HudProperty> props = buildPropertyList();
        int[] bounds = getPropertiesBounds(font);
        int y = getPropertiesBodyStartY(font);
        int right = bounds[2] - PROP_PAD;
        int valueX = bounds[0] + PROP_PAD + PROP_LABEL_WIDTH;
        for (int i = 0; i < props.size(); i++) {
            HudProperty prop = props.get(i);
            int rowY = y;
            String key = prop.label();
            switch (prop) {
                case HudProperty.Toggle toggle -> {
                    int sy = rowY + (PROP_ROW_HEIGHT - SWITCH_KNOB) / 2;
                    if (isWithin(new int[]{right - SWITCH_WIDTH, sy, right, sy + SWITCH_KNOB}, pmx, pmy)) {
                        toggle.setter().accept(!toggle.getter().getAsBoolean());
                        closeActiveTextEditing();
                        saveHudEditorState(true);
                        return true;
                    }
                }
                case HudProperty.EnumCycle<?> cycle -> {
                    // Click on header row opens dropdown modal
                    if (isWithin(new int[]{valueX, rowY, right, rowY + PROP_ROW_HEIGHT}, pmx, pmy)) {
                        activeDropdownLabel = key;
                        activeColorPickerLabel = null;
                        return true;
                    }
                }
                case HudProperty.IntSlider slider -> {
                    int[] nf = getNumericFieldBoundsForRow(rowY, bounds);
                    if (isWithin(nf, pmx, pmy)) {
                        beginGenericNumericEditing(key, String.valueOf(slider.getter().getAsInt()),
                                s -> { try { slider.setter().accept(Integer.parseInt(s)); } catch (NumberFormatException ignored) {} });
                        return true;
                    }
                    int[] sb = getSliderBoundsForRow(rowY, bounds);
                    if (isWithin(sb, pmx, pmy)) {
                        activeSliderLabel = key;
                        activeSliderMin = slider.min();
                        activeSliderMax = slider.max();
                        activeSliderApply = v -> slider.setter().accept((int) Math.round(v));
                        applySliderFromMouse(pmx, sb);
                        return true;
                    }
                }
                case HudProperty.FloatSlider slider -> {
                    int[] nf = getNumericFieldBoundsForRow(rowY, bounds);
                    if (isWithin(nf, pmx, pmy)) {
                        String init = slider.decimals() > 0 ? String.format("%." + slider.decimals() + "f", slider.getter().get())
                                : String.valueOf(slider.getter().get().intValue());
                        beginGenericNumericEditing(key, init,
                                s -> { try { slider.setter().accept(Float.parseFloat(s)); } catch (NumberFormatException ignored) {} });
                        return true;
                    }
                    int[] sb = getSliderBoundsForRow(rowY, bounds);
                    if (isWithin(sb, pmx, pmy)) {
                        activeSliderLabel = key;
                        activeSliderMin = slider.min();
                        activeSliderMax = slider.max();
                        activeSliderApply = v -> slider.setter().accept((float) v);
                        applySliderFromMouse(pmx, sb);
                        return true;
                    }
                }
                case HudProperty.DoubleSlider slider -> {
                    int[] nf = getNumericFieldBoundsForRow(rowY, bounds);
                    if (isWithin(nf, pmx, pmy)) {
                        String init = slider.decimals() > 0 ? String.format("%." + slider.decimals() + "f", slider.getter().get())
                                : String.valueOf(slider.getter().get().intValue());
                        beginGenericNumericEditing(key, init,
                                s -> { try { slider.setter().accept(Double.parseDouble(s)); } catch (NumberFormatException ignored) {} });
                        return true;
                    }
                    int[] sb = getSliderBoundsForRow(rowY, bounds);
                    if (isWithin(sb, pmx, pmy)) {
                        activeSliderLabel = key;
                        activeSliderMin = (float) slider.min();
                        activeSliderMax = (float) slider.max();
                        activeSliderApply = slider.setter()::accept;
                        applySliderFromMouse(pmx, sb);
                        return true;
                    }
                }
                case HudProperty.Color color -> {
                    // Click on header row opens color picker modal
                    if (isWithin(new int[]{valueX, rowY, right, rowY + PROP_ROW_HEIGHT}, pmx, pmy)) {
                        int rgb = color.getter().getAsInt();
                        float[] hsv = rgbToHsv((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
                        cpHue = hsv[0]; cpSat = hsv[1]; cpVal = hsv[2];
                        activeColorPickerLabel = key;
                        activeDropdownLabel = null;
                        return true;
                    }
                }
                case HudProperty.Text text -> {
                    if (text.hint() != null && isWithin(getHelpButtonBoundsForRow(font, rowY), pmx, pmy)) {
                        activeHelpLabel = key.equals(activeHelpLabel) ? null : key;
                        return true;
                    }
                    int fieldY = rowY + font.lineHeight + 5;
                    int[] tf = {bounds[0] + PROP_PAD, fieldY, bounds[2] - PROP_PAD, fieldY + PROP_TEXT_FIELD_HEIGHT};
                    if (isWithin(tf, pmx, pmy)) {
                        activeHelpLabel = null;
                        beginTextEditing(key, text);
                        propertiesTextCursor = propTextCursorFromMouseAt(font, pmx, tf);
                        propertiesTextSelStart = -1;
                        propertiesTextDragging = true;
                        conditionPickerOpen = false;
                        conditionValueEditing = false;
                        pendingConditionType = null;
                        return true;
                    }
                }
                case HudProperty.ExcludeList el -> {
                    if (isWithin(new int[]{valueX, rowY, right, rowY + PROP_ROW_HEIGHT}, pmx, pmy)) {
                        if (key.equals(activeExcludeListLabel)) {
                            activeExcludeListLabel = null;
                        } else {
                            activeExcludeListLabel = key;
                            excludeListScroll = 0;
                            activeDropdownLabel = null;
                            activeColorPickerLabel = null;
                        }
                        return true;
                    }
                }
                case HudProperty.IntStepper stepper -> {
                    int btnSize = PROP_BUTTON_SIZE;
                    int btnRight = right;
                    int btnLeft = btnRight - btnSize * 2 - 4;
                    int btnY = rowY + (PROP_ROW_HEIGHT - btnSize) / 2;
                    if (isWithin(new int[]{btnLeft, btnY, btnLeft + btnSize, btnY + btnSize}, pmx, pmy)) {
                        stepper.setter().accept(Math.max(stepper.min(), stepper.getter().getAsInt() - 1));
                        saveHudEditorState(true);
                        return true;
                    }
                    if (isWithin(new int[]{btnRight - btnSize, btnY, btnRight, btnY + btnSize}, pmx, pmy)) {
                        stepper.setter().accept(stepper.getter().getAsInt() + 1);
                        saveHudEditorState(true);
                        return true;
                    }
                }
                default -> {} // Info, Section — not interactive
            }
            y += getPropertyHeight(prop, font);
            if (i < props.size() - 1) y += PROP_ROW_GAP;
        }
        return false;
    }

    /** Returns the text field bounds for the active text property, or null. */
    private int[] getActiveTextFieldBoundsFromProps(Font font) {
        if (activeTextLabel == null) return null;
        List<HudProperty> props = buildPropertyList();
        int[] bounds = getPropertiesBounds(font);
        int y = getPropertiesBodyStartY(font);
        for (int i = 0; i < props.size(); i++) {
            if (props.get(i).label().equals(activeTextLabel) && props.get(i) instanceof HudProperty.Text) {
                int fieldY = y + font.lineHeight + 5;
                return new int[]{bounds[0] + PROP_PAD, fieldY, bounds[2] - PROP_PAD, fieldY + PROP_TEXT_FIELD_HEIGHT};
            }
            y += getPropertyHeight(props.get(i), font);
            if (i < props.size() - 1) y += PROP_ROW_GAP;
        }
        return null;
    }

    private List<String> wrapText(Font font, String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        String[] words = text.split(" ");
        StringBuilder line = new StringBuilder();
        for (String word : words) {
            if (line.length() > 0) {
                String test = line + " " + word;
                if (font.width(test) > maxWidth) {
                    lines.add(line.toString());
                    line = new StringBuilder(word);
                } else {
                    line.append(" ").append(word);
                }
            } else {
                line.append(word);
            }
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }

    private int getConditionsSectionHeight(Font font) {
        int h = 0;
        if (propertiesTarget instanceof HudElement element) {
            int condCount = element.getConditions().size();
            h += PROP_SECTION_GAP + font.lineHeight + 8
                    + condCount * (font.lineHeight + 4)
                    + (font.lineHeight + 6);
            if (conditionPickerOpen) {
                h += 2 + HudElement.ConditionType.values().length * (font.lineHeight + 4);
            }
            if (conditionValueEditing) {
                h += 2 + PROP_TEXT_FIELD_HEIGHT;
            }
        }
        return h;
    }

    private int getPropertiesBodyContentHeight(Font font) {
        return getPropertyListHeight(font) + getConditionsSectionHeight(font);
    }

    private int getPropertiesAvailableHeight() {
        float ps = getPropScale();
        int vh = (int) (screen.getScreenHeight() / ps);
        int minY = (int) (TAB_HEIGHT / ps);
        return Math.max(PROP_HEADER_HEIGHT + 54, vh - minY - 6);
    }

    private int getPropertiesWindowHeight(Font font) {
        int full = PROP_HEADER_HEIGHT + 4 + getPropertiesBodyContentHeight(font) + 4;
        return Math.max(PROP_HEADER_HEIGHT + 54, Math.min(full, getPropertiesAvailableHeight()));
    }

    private int getPropertiesBodyViewportHeight(Font font) {
        return Math.max(0, getPropertiesWindowHeight(font) - PROP_HEADER_HEIGHT - 8);
    }

    private int getPropertiesMaxScroll(Font font) {
        return Math.max(0, getPropertiesBodyContentHeight(font) - getPropertiesBodyViewportHeight(font));
    }

    private void clampPropertiesScroll(Font font) {
        int maxScroll = getPropertiesMaxScroll(font);
        propertiesScroll = Math.max(0, Math.min(propertiesScroll, maxScroll));
    }

    /** Clamp in panelScale-space. */
    private void clampPropertiesWindowToScreen() {
        float ps = getPropScale();
        int vw = (int) (screen.getScreenWidth() / ps);
        int vh = (int) (screen.getScreenHeight() / ps);
        int minY = (int) (TAB_HEIGHT / ps);
        int width = getPropertiesWindowWidth();
        int height = getPropertiesWindowHeight(screen.getFont());
        propertiesWindowX = Math.max(0, Math.min(propertiesWindowX, Math.max(0, vw - width)));
        propertiesWindowY = Math.max(minY, Math.min(propertiesWindowY, Math.max(minY, vh - height)));
        clampPropertiesScroll(screen.getFont());
    }

    /** Bounds in panelScale-space. */
    private int[] getPropertiesBounds(Font font) {
        clampPropertiesWindowToScreen();
        clampPropertiesScroll(font);
        return new int[]{
            propertiesWindowX,
            propertiesWindowY,
            propertiesWindowX + getPropertiesWindowWidth(),
            propertiesWindowY + getPropertiesWindowHeight(font)
        };
    }

    private int[] getPropertiesBodyBounds(Font font) {
        int[] bounds = getPropertiesBounds(font);
        return new int[]{bounds[0] + 3, bounds[1] + PROP_HEADER_HEIGHT + 4, bounds[2] - 3, bounds[3] - 4};
    }

    private int getPropertiesBodyStartY(Font font) {
        return getPropertiesBodyBounds(font)[1] - propertiesScroll;
    }

    private int[] getPropertiesCloseBounds(Font font) {
        int[] bounds = getPropertiesBounds(font);
        return new int[]{bounds[2] - PROP_HEADER_HEIGHT, bounds[1], bounds[2], bounds[1] + PROP_HEADER_HEIGHT};
    }

    private boolean isWithin(int[] bounds, double mouseX, double mouseY) {
        return mouseX >= bounds[0] && mouseX < bounds[2] && mouseY >= bounds[1] && mouseY < bounds[3];
    }

    private void applyPropertiesTextBuffer() {
        applyActiveTextEditing();
    }

    private int[] propTextSelection() {
        if (propertiesTextSelStart < 0 || propertiesTextSelStart == propertiesTextCursor) return null;
        return new int[]{Math.min(propertiesTextSelStart, propertiesTextCursor), Math.max(propertiesTextSelStart, propertiesTextCursor)};
    }

    private void deletePropTextSelection() {
        int[] sel = propTextSelection();
        if (sel == null) return;
        propertiesTextBuffer.delete(sel[0], sel[1]);
        propertiesTextCursor = sel[0];
        propertiesTextSelStart = -1;
    }



    /** Ensure the cursor is visible within the text field by adjusting scroll offset. */
    private void ensureTextCursorVisible(Font font) {
        int[] tf = getActiveTextFieldBoundsFromProps(font);
        if (tf == null) return;
        int textPad = 4;
        int fieldW = tf[2] - tf[0] - textPad * 2;
        String text = propertiesTextBuffer.toString();
        int cursorPixelX = font.width(text.substring(0, Math.min(propertiesTextCursor, text.length())));
        if (cursorPixelX - propertiesTextScrollX > fieldW) {
            propertiesTextScrollX = cursorPixelX - fieldW;
        } else if (cursorPixelX - propertiesTextScrollX < 0) {
            propertiesTextScrollX = cursorPixelX;
        }
        propertiesTextScrollX = Math.max(0, propertiesTextScrollX);
    }

    // ─── Editor keyboard handling ───

    public boolean keyPressed(KeyEvent event) {
        int key = event.key();

        // Escape → close context menu, or deselect all
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (activeExcludeListLabel != null) {
                activeExcludeListLabel = null;
                return true;
            }
            if (activeHelpLabel != null) {
                activeHelpLabel = null;
                return true;
            }
            if (numericEditLabel != null) {
                numericEditLabel = null;
                numericApplyAction = null;
                numericIsHex = false;
                numericSelStart = -1;
                return true;
            }
            if (conditionValueEditing) {
                conditionValueEditing = false;
                pendingConditionType = null;
                conditionPickerOpen = false;
                return true;
            }
            if (conditionPickerOpen) {
                conditionPickerOpen = false;
                return true;
            }
            if (propertiesTextEditing) {
                propertiesTextEditing = false;
                return true;
            }
            if (settingsOpen) {
                closePropertiesWindow();
                return true;
            }
            if (contextMenuOpen) {
                contextMenuOpen = false;
                newSubmenuOpen = false;
                presetSubmenuOpen = false;
                return true;
            }
            if (!selectedElements.isEmpty()) {
                selectedElements.clear();
                selectionTarget = null;
                lastDrillPath = List.of();
                return true;
            }
            return false;
        }

        // Numeric field editing
        if (numericEditLabel != null) {
            // Select all
            if (event.isSelectAll()) {
                numericSelStart = 0;
                numericCursor = numericBuffer.length();
                return true;
            }
            // Copy / Cut
            if (event.isCopy() || event.isCut()) {
                int[] sel = numericSelection();
                if (sel != null) {
                    String selected = numericBuffer.substring(sel[0], sel[1]);
                    screen.getMinecraft().keyboardHandler.setClipboard(selected);
                    if (event.isCut()) {
                        deleteNumericSelection();
                    }
                }
                return true;
            }
            // Paste
            if (event.isPaste()) {
                String clip = screen.getMinecraft().keyboardHandler.getClipboard();
                if (clip != null) {
                    deleteNumericSelection();
                    // Filter to valid chars only
                    StringBuilder filtered = new StringBuilder();
                    for (char c : clip.toCharArray()) {
                        if ((c >= '0' && c <= '9') || c == '.' || (numericIsHex && ((c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')))) {
                            filtered.append(c);
                        }
                    }
                    if (numericIsHex) {
                        int remaining = 6 - numericBuffer.length();
                        if (filtered.length() > remaining) filtered.setLength(Math.max(0, remaining));
                    }
                    numericBuffer.insert(numericCursor, filtered);
                    numericCursor += filtered.length();
                    numericSelStart = -1;
                }
                return true;
            }
            switch (key) {
                case GLFW.GLFW_KEY_BACKSPACE -> {
                    if (numericSelection() != null) {
                        deleteNumericSelection();
                    } else if (numericCursor > 0) {
                        if (event.hasControlDownWithQuirk()) {
                            int newPos = GuiUtils.findWordBoundary(numericBuffer.toString(), numericCursor, -1);
                            numericBuffer.delete(newPos, numericCursor);
                            numericCursor = newPos;
                        } else {
                            numericBuffer.deleteCharAt(numericCursor - 1);
                            numericCursor--;
                        }
                    }
                    numericSelStart = -1;
                }
                case GLFW.GLFW_KEY_DELETE -> {
                    if (numericSelection() != null) {
                        deleteNumericSelection();
                    } else if (numericCursor < numericBuffer.length()) {
                        if (event.hasControlDownWithQuirk()) {
                            int newPos = GuiUtils.findWordBoundary(numericBuffer.toString(), numericCursor, 1);
                            numericBuffer.delete(numericCursor, newPos);
                        } else {
                            numericBuffer.deleteCharAt(numericCursor);
                        }
                    }
                    numericSelStart = -1;
                }
                case GLFW.GLFW_KEY_LEFT -> {
                    if (event.hasShiftDown()) {
                        if (numericSelStart < 0) numericSelStart = numericCursor;
                    } else {
                        int[] sel = numericSelection();
                        if (sel != null) { numericCursor = sel[0]; numericSelStart = -1; return true; }
                        numericSelStart = -1;
                    }
                    if (event.hasControlDownWithQuirk()) {
                        numericCursor = GuiUtils.findWordBoundary(numericBuffer.toString(), numericCursor, -1);
                    } else if (numericCursor > 0) {
                        numericCursor--;
                    }
                }
                case GLFW.GLFW_KEY_RIGHT -> {
                    if (event.hasShiftDown()) {
                        if (numericSelStart < 0) numericSelStart = numericCursor;
                    } else {
                        int[] sel = numericSelection();
                        if (sel != null) { numericCursor = sel[1]; numericSelStart = -1; return true; }
                        numericSelStart = -1;
                    }
                    if (event.hasControlDownWithQuirk()) {
                        numericCursor = GuiUtils.findWordBoundary(numericBuffer.toString(), numericCursor, 1);
                    } else if (numericCursor < numericBuffer.length()) {
                        numericCursor++;
                    }
                }
                case GLFW.GLFW_KEY_HOME -> {
                    if (event.hasShiftDown() && numericSelStart < 0) numericSelStart = numericCursor;
                    else if (!event.hasShiftDown()) numericSelStart = -1;
                    numericCursor = 0;
                }
                case GLFW.GLFW_KEY_END -> {
                    if (event.hasShiftDown() && numericSelStart < 0) numericSelStart = numericCursor;
                    else if (!event.hasShiftDown()) numericSelStart = -1;
                    numericCursor = numericBuffer.length();
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> applyGenericNumericField();
            }
            return true;
        }

        // Condition value field editing
        if (conditionValueEditing && pendingConditionType != null) {
            switch (key) {
                case GLFW.GLFW_KEY_BACKSPACE -> {
                    if (conditionValueCursor > 0) {
                        conditionValueBuffer.deleteCharAt(conditionValueCursor - 1);
                        conditionValueCursor--;
                    }
                }
                case GLFW.GLFW_KEY_DELETE -> {
                    if (conditionValueCursor < conditionValueBuffer.length()) {
                        conditionValueBuffer.deleteCharAt(conditionValueCursor);
                    }
                }
                case GLFW.GLFW_KEY_LEFT -> conditionValueCursor = Math.max(0, conditionValueCursor - 1);
                case GLFW.GLFW_KEY_RIGHT -> conditionValueCursor = Math.min(conditionValueBuffer.length(), conditionValueCursor + 1);
                case GLFW.GLFW_KEY_HOME -> conditionValueCursor = 0;
                case GLFW.GLFW_KEY_END -> conditionValueCursor = conditionValueBuffer.length();
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    // Confirm the condition
                    String val = conditionValueBuffer.toString().trim();
                    if (!val.isEmpty() && propertiesTarget instanceof HudElement element) {
                        element.addCondition(new HudElement.VisibilityCondition(pendingConditionType, val));
                    }
                    conditionValueEditing = false;
                    pendingConditionType = null;
                }
            }
            return true;
        }

        // Ctrl+A → Select all (only when not editing text)
        if (!propertiesTextEditing && event.isSelectAll()) {
            selectAll();
            return true;
        }

        // Ctrl+C → Copy selected elements (only when not editing text)
        if (!propertiesTextEditing && event.isCopy()) {
            if (!selectedElements.isEmpty()) {
                copySelected();
                return true;
            }
        }

        // Ctrl+X → Cut selected elements (only when not editing text)
        if (!propertiesTextEditing && event.isCut()) {
            if (!selectedElements.isEmpty()) {
                cutSelected();
                return true;
            }
        }

        // Ctrl+V → Paste clipboard (only when not editing text)
        if (!propertiesTextEditing && event.isPaste()) {
            if (!hudClipboard.isEmpty()) {
                pasteClipboard();
                return true;
            }
        }

        // Ctrl+Z → Undo (only when not editing text)
        if (!propertiesTextEditing && event.hasControlDownWithQuirk() && key == GLFW.GLFW_KEY_Z) {
            undo();
            return true;
        }

        // Ctrl+Y → Redo (only when not editing text)
        if (!propertiesTextEditing && event.hasControlDownWithQuirk() && key == GLFW.GLFW_KEY_Y) {
            redo();
            return true;
        }

        // Delete → remove selected elements
        if (!propertiesTextEditing && key == GLFW.GLFW_KEY_DELETE) {
            if (!selectedElements.isEmpty()) {
                deleteSelected();
                return true;
            }
        }

        // Arrow keys → nudge selected elements by 1px
        if (!propertiesTextEditing && numericEditLabel == null && !selectedElements.isEmpty()) {
            int dx = 0, dy = 0;
            switch (key) {
                case GLFW.GLFW_KEY_LEFT  -> dx = -1;
                case GLFW.GLFW_KEY_RIGHT -> dx = 1;
                case GLFW.GLFW_KEY_UP    -> dy = -1;
                case GLFW.GLFW_KEY_DOWN  -> dy = 1;
            }
            if (dx != 0 || dy != 0) {
                for (HudElement el : selectedElements) {
                    el.setPosition(el.getX() + dx, el.getY() + dy);
                }
                saveHudEditorState(true);
                return true;
            }
        }

        if (propertiesTextEditing) {
            // Select all
            if (event.isSelectAll()) {
                propertiesTextSelStart = 0;
                propertiesTextCursor = propertiesTextBuffer.length();
                return true;
            }
            // Copy / Cut
            if (event.isCopy() || event.isCut()) {
                int[] sel = propTextSelection();
                if (sel != null) {
                    String selected = propertiesTextBuffer.substring(sel[0], sel[1]);
                    screen.getMinecraft().keyboardHandler.setClipboard(selected);
                    if (event.isCut()) {
                        propertiesTextBuffer.delete(sel[0], sel[1]);
                        propertiesTextCursor = sel[0];
                        propertiesTextSelStart = -1;
                        applyPropertiesTextBuffer();
                    }
                }
                return true;
            }
            // Paste
            if (event.isPaste()) {
                String clip = screen.getMinecraft().keyboardHandler.getClipboard();
                if (clip != null) {
                    deletePropTextSelection();
                    propertiesTextBuffer.insert(propertiesTextCursor, clip);
                    propertiesTextCursor += clip.length();
                    propertiesTextSelStart = -1;
                    applyPropertiesTextBuffer();
                }
                return true;
            }
            switch (key) {
                case GLFW.GLFW_KEY_BACKSPACE -> {
                    if (propTextSelection() != null) {
                        deletePropTextSelection();
                        applyPropertiesTextBuffer();
                    } else if (propertiesTextCursor > 0) {
                        if (event.hasControlDownWithQuirk()) {
                            int newPos = GuiUtils.findWordBoundary(propertiesTextBuffer.toString(), propertiesTextCursor, -1);
                            propertiesTextBuffer.delete(newPos, propertiesTextCursor);
                            propertiesTextCursor = newPos;
                        } else {
                            propertiesTextBuffer.deleteCharAt(propertiesTextCursor - 1);
                            propertiesTextCursor--;
                        }
                        applyPropertiesTextBuffer();
                    }
                    propertiesTextSelStart = -1;
                    return true;
                }
                case GLFW.GLFW_KEY_DELETE -> {
                    if (propTextSelection() != null) {
                        deletePropTextSelection();
                        applyPropertiesTextBuffer();
                    } else if (propertiesTextCursor < propertiesTextBuffer.length()) {
                        if (event.hasControlDownWithQuirk()) {
                            int newPos = GuiUtils.findWordBoundary(propertiesTextBuffer.toString(), propertiesTextCursor, 1);
                            propertiesTextBuffer.delete(propertiesTextCursor, newPos);
                        } else {
                            propertiesTextBuffer.deleteCharAt(propertiesTextCursor);
                        }
                        applyPropertiesTextBuffer();
                    }
                    propertiesTextSelStart = -1;
                    return true;
                }
                case GLFW.GLFW_KEY_LEFT -> {
                    if (event.hasShiftDown()) {
                        if (propertiesTextSelStart < 0) propertiesTextSelStart = propertiesTextCursor;
                    } else {
                        int[] sel = propTextSelection();
                        if (sel != null) { propertiesTextCursor = sel[0]; propertiesTextSelStart = -1; return true; }
                        propertiesTextSelStart = -1;
                    }
                    if (event.hasControlDownWithQuirk()) {
                        propertiesTextCursor = GuiUtils.findWordBoundary(propertiesTextBuffer.toString(), propertiesTextCursor, -1);
                    } else if (propertiesTextCursor > 0) {
                        propertiesTextCursor--;
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_RIGHT -> {
                    if (event.hasShiftDown()) {
                        if (propertiesTextSelStart < 0) propertiesTextSelStart = propertiesTextCursor;
                    } else {
                        int[] sel = propTextSelection();
                        if (sel != null) { propertiesTextCursor = sel[1]; propertiesTextSelStart = -1; return true; }
                        propertiesTextSelStart = -1;
                    }
                    if (event.hasControlDownWithQuirk()) {
                        propertiesTextCursor = GuiUtils.findWordBoundary(propertiesTextBuffer.toString(), propertiesTextCursor, 1);
                    } else if (propertiesTextCursor < propertiesTextBuffer.length()) {
                        propertiesTextCursor++;
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_HOME -> {
                    if (event.hasShiftDown() && propertiesTextSelStart < 0) propertiesTextSelStart = propertiesTextCursor;
                    else if (!event.hasShiftDown()) propertiesTextSelStart = -1;
                    propertiesTextCursor = 0;
                    return true;
                }
                case GLFW.GLFW_KEY_END -> {
                    if (event.hasShiftDown() && propertiesTextSelStart < 0) propertiesTextSelStart = propertiesTextCursor;
                    else if (!event.hasShiftDown()) propertiesTextSelStart = -1;
                    propertiesTextCursor = propertiesTextBuffer.length();
                    return true;
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    propertiesTextEditing = false;
                    propertiesTextSelStart = -1;
                    return true;
                }
            }
            // Consume all key presses while editing text so they don't
            // propagate (e.g. 'e' closing the GUI via inventory keybind).
            return true;
        }

        return false;
    }

    public boolean charTyped(int codepoint) {
        if (numericEditLabel != null) {
            char c = (char) codepoint;
            if ((c >= '0' && c <= '9') || c == '.' || (numericIsHex && ((c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')))) {
                deleteNumericSelection();
                if (numericIsHex && numericBuffer.length() >= 6) return true;
                numericBuffer.insert(numericCursor, c);
                numericCursor++;
                numericSelStart = -1;
            }
            return true;
        }
        if (conditionValueEditing && pendingConditionType != null) {
            char c = (char) codepoint;
            if (c >= 32) {
                conditionValueBuffer.insert(conditionValueCursor, c);
                conditionValueCursor++;
            }
            return true;
        }
        if (!propertiesTextEditing) {
            return false;
        }
        char c = (char) codepoint;
        if (c >= 32) {
            deletePropTextSelection();
            propertiesTextBuffer.insert(propertiesTextCursor, c);
            propertiesTextCursor++;
            propertiesTextSelStart = -1;
            applyPropertiesTextBuffer();
            return true;
        }
        return false;
    }

    private void selectAll() {
        selectedElements.clear();
        selectedElements.addAll(getElements());
        selectionTarget = null;
        lastDrillPath = List.of();
    }

    private void deleteSelected() {
        getElements().removeAll(selectedElements);
        pruneGroups();
        selectedElements.clear();
        selectionTarget = null;
        lastDrillPath = List.of();
        saveHudEditorState(false);
    }

    private void copySelected() {
        hudClipboard.clear();
        clipboardGroupData = null;

        if (selectionTarget instanceof GroupNode group) {
            // Copy the entire group/list with its structure
            LinkedHashSet<HudElement> allElements = group.getAllElements();
            if (allElements.isEmpty()) return;

            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
            for (HudElement el : allElements) {
                minX = Math.min(minX, el.getX());
                minY = Math.min(minY, el.getY());
            }

            // Build temp-ID mapping for the serialized group structure
            Map<String, String> oldToTemp = new LinkedHashMap<>();
            int idx = 0;
            for (HudElement el : allElements) {
                String type = getElementType(el);
                String template = (el instanceof TemplateTextHud t) ? t.getTemplate() : "";
                String tempId = "clip_" + idx;
                oldToTemp.put(el.getId(), tempId);
                hudClipboard.add(new ClipboardEntry(type, template, el.getX() - minX, el.getY() - minY));
                idx++;
            }

            // Serialize the group tree, then remap element IDs to temp IDs
            clipboardGroupData = serializeGroup(group);
            remapGroupIds(clipboardGroupData, oldToTemp);
        } else {
            // Copy individual (possibly mixed-type) elements
            if (selectedElements.isEmpty()) return;
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
            for (HudElement el : selectedElements) {
                minX = Math.min(minX, el.getX());
                minY = Math.min(minY, el.getY());
            }
            for (HudElement el : selectedElements) {
                String type = getElementType(el);
                String template = (el instanceof TemplateTextHud t) ? t.getTemplate() : "";
                hudClipboard.add(new ClipboardEntry(type, template, el.getX() - minX, el.getY() - minY));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void remapGroupIds(Map<String, Object> groupData, Map<String, String> oldToNew) {
        Object rawElements = groupData.get("elements");
        if (rawElements instanceof List<?> ids) {
            List<String> remapped = new ArrayList<>();
            for (Object id : ids) {
                if (id instanceof String s) remapped.add(oldToNew.getOrDefault(s, s));
            }
            groupData.put("elements", remapped);
        }
        Object rawOrder = groupData.get("childOrder");
        if (rawOrder instanceof List<?> order) {
            List<Object> remapped = new ArrayList<>();
            for (Object entry : order) {
                if (entry instanceof String s) remapped.add(oldToNew.getOrDefault(s, s));
                else remapped.add(entry);
            }
            groupData.put("childOrder", remapped);
        }
        Object rawChildren = groupData.get("groups");
        if (rawChildren instanceof List<?> children) {
            for (Object child : children) {
                if (child instanceof Map<?, ?> childMap) {
                    remapGroupIds((Map<String, Object>) childMap, oldToNew);
                }
            }
        }
    }

    private void cutSelected() {
        copySelected();
        if (!hudClipboard.isEmpty()) {
            deleteSelected();
        }
    }

    private void pasteClipboard() {
        float hs = getElementScale();
        int scaledW = (int) (screen.getScreenWidth() / hs);
        int scaledH = (int) (screen.getScreenHeight() / hs);
        int baseX = scaledW / 2;
        int baseY = scaledH / 2;

        selectedElements.clear();
        selectionTarget = null;
        lastDrillPath = List.of();

        // Create elements from clipboard entries and map temp IDs to new IDs
        Map<String, HudElement> tempIdToElement = new LinkedHashMap<>();
        int idx = 0;
        for (ClipboardEntry entry : hudClipboard) {
            int ex = baseX + entry.offsetX();
            int ey = baseY + entry.offsetY();
            String newId = typeIdPrefix(entry.type()) + "_" + System.nanoTime();
            HudElement element;
            if ("TEXT".equals(entry.type())) {
                element = new StaticTextHud(newId, ex, ey, entry.template());
            } else {
                element = createElementByType(entry.type(), newId, ex, ey);
                if (element instanceof TemplateTextHud t && !entry.template().isEmpty()) {
                    t.setTemplate(entry.template());
                }
            }
            element.resolve(scaledW, scaledH);
            element.clamp(scaledW, scaledH);
            getElements().add(element);
            selectedElements.add(element);
            tempIdToElement.put("clip_" + idx, element);
            idx++;
        }

        // Rebuild group structure if a group/list was copied
        if (clipboardGroupData != null) {
            // Remap temp IDs → new element IDs for deserialization
            Map<String, HudElement> elementsById = new HashMap<>();
            for (Map.Entry<String, HudElement> e : tempIdToElement.entrySet()) {
                elementsById.put(e.getValue().getId(), e.getValue());
            }
            Map<String, String> tempToNew = new LinkedHashMap<>();
            for (Map.Entry<String, HudElement> e : tempIdToElement.entrySet()) {
                tempToNew.put(e.getKey(), e.getValue().getId());
            }
            Map<String, Object> groupCopy = deepCopyGroupData(clipboardGroupData);
            remapGroupIds(groupCopy, tempToNew);
            GroupNode pastedGroup = deserializeGroup(groupCopy, null, elementsById);
            if (pastedGroup != null) {
                rootGroups.add(pastedGroup);
                selectionTarget = pastedGroup;
            }
        }

        if (selectionTarget == null && !selectedElements.isEmpty()) {
            selectionTarget = selectedElements.iterator().next();
        }
        saveHudEditorState(true);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> deepCopyGroupData(Map<String, Object> source) {
        LinkedHashMap<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : source.entrySet()) {
            Object val = e.getValue();
            if (val instanceof Map<?, ?> m) {
                copy.put(e.getKey(), deepCopyGroupData((Map<String, Object>) m));
            } else if (val instanceof List<?> list) {
                List<Object> listCopy = new ArrayList<>();
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m) {
                        listCopy.add(deepCopyGroupData((Map<String, Object>) m));
                    } else {
                        listCopy.add(item);
                    }
                }
                copy.put(e.getKey(), listCopy);
            } else {
                copy.put(e.getKey(), val);
            }
        }
        return copy;
    }

    private void groupSelection() {
        GroupSelection selection = getSelectedGroupingItems();
        if (selection.itemCount() < 2) {
            return;
        }

        pruneGroups();

        GroupNode commonParent = getCommonParent(selection);
        for (GroupNode group : selection.groups()) {
            detachGroup(group);
        }
        for (HudElement element : selection.elements()) {
            detachElement(element);
        }

        GroupNode group = new GroupNode();
        group.parent = commonParent;
        for (GroupNode childGroup : selection.groups()) {
            childGroup.parent = group;
            group.childGroups.add(childGroup);
        }
        group.directElements.addAll(selection.elements());

        if (commonParent != null) {
            commonParent.childGroups.add(group);
        } else {
            rootGroups.add(group);
        }

        pruneGroups();
        setSelectionTarget(group);
        saveHudEditorState(true);
    }

    private void ungroupSelection() {
        GroupSelection selection = getSelectedGroupingItems();
        if (selection.groups().isEmpty()) {
            return;
        }

        pruneGroups();
        for (GroupNode group : new ArrayList<>(selection.groups())) {
            GroupNode parent = group.parent;
            if (parent != null) {
                int index = parent.childGroups.indexOf(group);
                if (index >= 0) {
                    parent.childGroups.remove(index);
                    for (HudElement element : group.directElements) {
                        parent.directElements.add(element);
                    }
                    for (int i = 0; i < group.childGroups.size(); i++) {
                        GroupNode childGroup = group.childGroups.get(i);
                        childGroup.parent = parent;
                        parent.childGroups.add(index + i, childGroup);
                    }
                }
            } else {
                int index = rootGroups.indexOf(group);
                if (index >= 0) {
                    rootGroups.remove(index);
                    rootGroups.addAll(index, group.childGroups);
                    for (GroupNode childGroup : group.childGroups) {
                        childGroup.parent = null;
                    }
                }
            }
        }
        pruneGroups();
        selectionTarget = null;
        lastDrillPath = List.of();
        saveHudEditorState(true);
    }

    private void removeSelectionFromGroups() {
        HudElement element = null;
        if (selectionTarget instanceof HudElement el) {
            element = el;
        } else {
            element = getContextClickedElement();
        }
        if (element == null) return;

        GroupNode parentGroup = findDirectParentGroup(element);
        if (parentGroup == null) {
            return;
        }

        parentGroup.directElements.remove(element);
        GroupNode parent = parentGroup.parent;
        if (parent != null) {
            parent.directElements.add(element);
        }

        pruneGroups();
        setSelectionTarget(element);
        saveHudEditorState(true);
    }

    private void makeSelectedGroupList() {
        GroupNode group = findMakeListTarget();
        if (group != null) {
            ListGroupNode listGroup = asListGroup(group);
            selectionTarget = listGroup;
            saveHudEditorState(true);
        }
    }

    private ListGroupNode asListGroup(GroupNode group) {
        if (group instanceof ListGroupNode listGroup) {
            return listGroup;
        }

        ListGroupNode listGroup = new ListGroupNode();
        listGroup.parent = group.parent;
        listGroup.directElements.addAll(group.directElements);
        listGroup.childGroups.addAll(group.childGroups);
        for (GroupNode childGroup : listGroup.childGroups) {
            childGroup.parent = listGroup;
        }

        if (group.parent != null) {
            int index = group.parent.childGroups.indexOf(group);
            if (index >= 0) {
                group.parent.childGroups.set(index, listGroup);
            }
        } else {
            int index = rootGroups.indexOf(group);
            if (index >= 0) {
                rootGroups.set(index, listGroup);
            }
        }
        return listGroup;
    }

    private void loadPersistedGroups() {
        rootGroups.clear();

        // Restore user-created elements before building the group tree
        Object rawUserElements = ConfigManager.get().getHudSetting(HUD_USER_ELEMENTS_KEY, List.of());
        if (rawUserElements instanceof List<?> userEntries) {
            Set<String> existingIds = new HashSet<>();
            for (HudElement e : getElements()) existingIds.add(e.getId());
            for (Object rawEntry : userEntries) {
                if (rawEntry instanceof Map<?, ?> map) {
                    Object type = map.get("type");
                    Object id = map.get("id");
                    if (type instanceof String t && id instanceof String i && !existingIds.contains(i)) {
                        HudManager.get().getElements().add(createElementByType(t, i, 0, 0));
                    }
                } else if (rawEntry instanceof String id && !existingIds.contains(id)) {
                    // Backward compatibility: plain string IDs are StaticTextHud
                    HudManager.get().getElements().add(new StaticTextHud(id, 0, 0, ""));
                }
            }
        }

        Map<String, HudElement> elementsById = new LinkedHashMap<>();
        for (HudElement element : getElements()) {
            elementsById.put(element.getId(), element);
        }

        Object rawGroups = ConfigManager.get().getHudSetting(HUD_GROUPS_CONFIG_KEY, List.of());
        if (!(rawGroups instanceof List<?> groupList)) {
            return;
        }

        for (Object rawGroup : groupList) {
            GroupNode group = deserializeGroup(rawGroup, null, elementsById);
            if (group != null) {
                rootGroups.add(group);
            }
        }

        pruneGroups();
    }

    private GroupNode deserializeGroup(Object rawGroup, GroupNode parent, Map<String, HudElement> elementsById) {
        if (!(rawGroup instanceof Map<?, ?> rawMap)) {
            return null;
        }

        GroupNode group = Boolean.TRUE.equals(rawMap.get("list")) ? new ListGroupNode() : new GroupNode();
        group.parent = parent;

        Object listGap = rawMap.get("gap");
        if (group instanceof ListGroupNode listGroup && listGap instanceof Number gap) {
            listGroup.listGap = gap.intValue();
        }
        if (group instanceof ListGroupNode listGroup2 && Boolean.TRUE.equals(rawMap.get("horizontal"))) {
            listGroup2.horizontal = true;
        }
        if (group instanceof ListGroupNode lg) {
            if (rawMap.get("hAlign") instanceof String ha) {
                ListAlign v = EnumNames.fromName(ListAlign.class, ha);
                if (v != null) lg.hAlign = v;
            }
            if (rawMap.get("vAlign") instanceof String va) {
                ListAlign v = EnumNames.fromName(ListAlign.class, va);
                if (v != null) lg.vAlign = v;
            }
            if (rawMap.get("expandAnchorX") instanceof String eax) {
                HudElement.ExpandAnchorX v = EnumNames.fromName(HudElement.ExpandAnchorX.class, eax);
                if (v != null) lg.expandAnchorX = v;
            }
            if (rawMap.get("expandAnchorY") instanceof String eay) {
                HudElement.ExpandAnchorY v = EnumNames.fromName(HudElement.ExpandAnchorY.class, eay);
                if (v != null) lg.expandAnchorY = v;
            }
        }

        Object rawElements = rawMap.get("elements");
        if (rawElements instanceof List<?> elementIds) {
            for (Object rawElementId : elementIds) {
                if (rawElementId instanceof String elementId) {
                    HudElement element = elementsById.get(elementId);
                    if (element == null) {
                        // Try to recreate from saved template or infer type from ID prefix
                        String type = inferTypeFromId(elementId);
                        if (type != null) {
                            HudElement recreated = createElementByType(type, elementId, 0, 0);
                            HudManager.get().getElements().add(recreated);
                            elementsById.put(elementId, recreated);
                            element = recreated;
                        }
                    }
                    if (element != null) {
                        group.directElements.add(element);
                    }
                }
            }
        }

        Object rawChildren = rawMap.get("groups");
        if (rawChildren instanceof List<?> childGroups) {
            for (Object rawChildGroup : childGroups) {
                GroupNode childGroup = deserializeGroup(rawChildGroup, group, elementsById);
                if (childGroup != null) {
                    group.childGroups.add(childGroup);
                }
            }
        }

        // Build childOrder for correct list ordering
        if (rawMap.get("childOrder") instanceof List<?> co) {
            Map<String, HudElement> elemById = new HashMap<>();
            for (HudElement el : group.directElements) elemById.put(el.getId(), el);
            for (Object entry : co) {
                if (entry instanceof String id) {
                    HudElement el = elemById.get(id);
                    if (el != null) group.childOrder.add(el);
                } else if (entry instanceof Number idx) {
                    int i = idx.intValue();
                    if (i >= 0 && i < group.childGroups.size()) {
                        group.childOrder.add(group.childGroups.get(i));
                    }
                }
            }
        }

        return group.childItemCount() == 0 ? null : group;
    }

    /** Flush all pending HUD state to disk. Called on screen close / tab switch. */
    public void flushState() {
        if (numericEditLabel != null) {
            applyGenericNumericField();
        }
        if (activeTextLabel != null) {
            closeActiveTextEditing();
        }
        saveHudEditorState(true);
    }

    private void saveHudEditorState(boolean savePositions) {
        // Push previous state onto undo stack before saving
        if (!restoringState && lastSavedState != null) {
            undoStack.push(lastSavedState);
            redoStack.clear();
            if (undoStack.size() > MAX_UNDO_DEPTH) {
                undoStack.removeLast();
            }
        }

        pruneGroups();

        if (savePositions) {
            float hs = getElementScale();
            int scaledW = (int) (screen.getScreenWidth() / hs);
            int scaledH = (int) (screen.getScreenHeight() / hs);
            for (HudElement element : getElements()) {
                element.resolve(scaledW, scaledH);
            }
            applyGroupLayouts();
            for (HudElement element : getElements()) {
                element.savePosition(scaledW, scaledH);
            }
        }

        ArrayList<Map<String, Object>> serializedGroups = new ArrayList<>();
        for (GroupNode rootGroup : rootGroups) {
            serializedGroups.add(serializeGroup(rootGroup));
        }
        ConfigManager.get().setHudSetting(HUD_GROUPS_CONFIG_KEY, serializedGroups);
        HudManager.get().reloadGroups();

        // Persist user-created element type+ID pairs so they survive relaunch
        ArrayList<Object> userElements = new ArrayList<>();
        for (HudElement element : getElements()) {
            if (!BUILT_IN_IDS.contains(element.getId())) {
                String type = getElementTypeName(element);
                if (type != null) {
                    Map<String, String> entry = new LinkedHashMap<>();
                    entry.put("type", type);
                    entry.put("id", element.getId());
                    userElements.add(entry);
                }
            }
        }
        ConfigManager.get().setHudSetting(HUD_USER_ELEMENTS_KEY, userElements);
        ConfigManager.get().saveHudSettings();

        // Capture post-save state for the next undo cycle
        if (!restoringState) {
            lastSavedState = captureState();
        }
    }

    private Map<String, Object> serializeGroup(GroupNode group) {
        LinkedHashMap<String, Object> data = new LinkedHashMap<>();
        if (group instanceof ListGroupNode) {
            data.put("list", true);
        }
        if (group instanceof ListGroupNode listGroup && listGroup.listGap != 0) {
            data.put("gap", listGroup.listGap);
        }
        if (group instanceof ListGroupNode listGroup2 && listGroup2.horizontal) {
            data.put("horizontal", true);
        }
        if (group instanceof ListGroupNode lg && lg.hAlign != ListAlign.AUTO) {
            data.put("hAlign", EnumNames.of(lg.hAlign));
        }
        if (group instanceof ListGroupNode lg2 && lg2.vAlign != ListAlign.AUTO) {
            data.put("vAlign", EnumNames.of(lg2.vAlign));
        }
        if (group instanceof ListGroupNode lg3 && lg3.expandAnchorX != HudElement.ExpandAnchorX.AUTO) {
            data.put("expandAnchorX", EnumNames.of(lg3.expandAnchorX));
        }
        if (group instanceof ListGroupNode lg4 && lg4.expandAnchorY != HudElement.ExpandAnchorY.AUTO) {
            data.put("expandAnchorY", EnumNames.of(lg4.expandAnchorY));
        }

        ArrayList<String> elementIds = new ArrayList<>();
        for (HudElement element : group.directElements) {
            elementIds.add(element.getId());
        }
        data.put("elements", elementIds);

        ArrayList<Map<String, Object>> childGroups = new ArrayList<>();
        for (GroupNode childGroup : group.childGroups) {
            childGroups.add(serializeGroup(childGroup));
        }
        data.put("groups", childGroups);

        if (!group.childOrder.isEmpty()) {
            List<Object> serializedOrder = new ArrayList<>();
            for (Object entry : group.childOrder) {
                if (entry instanceof HudElement el) {
                    serializedOrder.add(el.getId());
                } else if (entry instanceof GroupNode cg) {
                    int idx = group.childGroups.indexOf(cg);
                    if (idx >= 0) serializedOrder.add(idx);
                }
            }
            data.put("childOrder", serializedOrder);
        }

        return data;
    }

    private void pruneGroups() {
        Set<HudElement> liveElements = new HashSet<>(getElements());
        ListIterator<GroupNode> iterator = rootGroups.listIterator();
        while (iterator.hasNext()) {
            GroupNode group = iterator.next();
            normalizeGroup(group, null, liveElements, iterator);
        }
        if (selectionTarget instanceof GroupNode group && !isGroupInTree(group)) {
            selectionTarget = null;
        }
        if (selectionTarget instanceof HudElement element && !getElements().contains(element)) {
            selectionTarget = null;
        }
    }

    private void normalizeGroup(GroupNode group, GroupNode parent, Set<HudElement> liveElements, ListIterator<GroupNode> iterator) {
        group.parent = parent;
        group.directElements.retainAll(liveElements);

        ListIterator<GroupNode> childIterator = group.childGroups.listIterator();
        while (childIterator.hasNext()) {
            GroupNode child = childIterator.next();
            normalizeGroup(child, group, liveElements, childIterator);
        }

        if (group.childItemCount() == 0) {
            iterator.remove();
            return;
        }

        if (group.childItemCount() == 1) {
            if (!group.childGroups.isEmpty()) {
                GroupNode child = group.childGroups.getFirst();
                child.parent = parent;
                iterator.set(child);
            } else {
                iterator.remove();
            }
        }
    }

    private boolean isGroupInTree(GroupNode target) {
        for (GroupNode rootGroup : rootGroups) {
            if (rootGroup == target || isGroupDescendant(rootGroup, target)) {
                return true;
            }
        }
        return false;
    }

    private boolean isGroupDescendant(GroupNode current, GroupNode target) {
        for (GroupNode childGroup : current.childGroups) {
            if (childGroup == target || isGroupDescendant(childGroup, target)) {
                return true;
            }
        }
        return false;
    }

    private void detachGroup(GroupNode group) {
        if (group.parent != null) {
            group.parent.childGroups.remove(group);
            group.parent = null;
        } else {
            rootGroups.remove(group);
        }
    }

    private void detachElement(HudElement element) {
        GroupNode parentGroup = findDirectParentGroup(element);
        if (parentGroup != null) {
            parentGroup.directElements.remove(element);
        }
    }

    private GroupNode findDirectParentGroup(HudElement element) {
        return findDirectParentGroup(rootGroups, element);
    }

    private GroupNode findDirectParentGroup(List<GroupNode> groups, HudElement element) {
        for (GroupNode group : groups) {
            if (group.directElements.contains(element)) {
                return group;
            }
            GroupNode childParent = findDirectParentGroup(group.childGroups, element);
            if (childParent != null) {
                return childParent;
            }
        }
        return null;
    }

    private List<GroupNode> getAncestorGroups(HudElement element) {
        ArrayList<GroupNode> ancestors = new ArrayList<>();
        GroupNode parent = findDirectParentGroup(element);
        while (parent != null) {
            ancestors.add(parent);
            parent = parent.parent;
        }
        Collections.reverse(ancestors);
        return ancestors;
    }

    private boolean isElementGrouped(HudElement element) {
        return getAncestorGroups(element).size() > 0;
    }

    /**
     * Find the ListGroupNode whose bounds contain the given point,
     * preferring the deepest (most nested) match. Returns null if none.
     */
    private ListGroupNode findListGroupAt(double x, double y, Set<HudElement> excludeFromBounds) {
        return findListGroupAt(rootGroups, x, y, excludeFromBounds);
    }

    private ListGroupNode findListGroupAt(List<GroupNode> groups, double x, double y, Set<HudElement> excludeFromBounds) {
        for (int i = groups.size() - 1; i >= 0; i--) {
            GroupNode group = groups.get(i);
            int[] bounds = excludeFromBounds.isEmpty()
                    ? getGroupBounds(group)
                    : getGroupBoundsExcluding(group, excludeFromBounds);
            if (bounds == null || !contains(bounds, x, y)) continue;
            // Check children first (deeper match wins)
            ListGroupNode deeper = findListGroupAt(group.childGroups, x, y, excludeFromBounds);
            if (deeper != null) return deeper;
            if (group instanceof ListGroupNode lg) return lg;
        }
        return null;
    }

    private GroupNode getRootGroup(HudElement element) {
        List<GroupNode> ancestors = getAncestorGroups(element);
        return ancestors.isEmpty() ? null : ancestors.getFirst();
    }

    private List<GroupNode> getDeepestGroupPathAt(double mouseX, double mouseY) {
        List<GroupNode> path = new ArrayList<>();
        findDeepestGroupPath(rootGroups, mouseX, mouseY, path);
        return path;
    }

    private boolean findDeepestGroupPath(List<GroupNode> groups, double mouseX, double mouseY, List<GroupNode> path) {
        for (int i = groups.size() - 1; i >= 0; i--) {
            GroupNode group = groups.get(i);
            int[] bounds = getGroupBounds(group);
            if (bounds == null || !contains(bounds, mouseX, mouseY)) {
                continue;
            }

            path.add(group);
            if (findDeepestGroupPath(group.childGroups, mouseX, mouseY, path)) {
                return true;
            }
            return true;
        }
        return false;
    }

    private List<Object> getSelectionHierarchyAt(double mouseX, double mouseY) {
        HudElement clickedElement = findTopElementAt(mouseX, mouseY);
        List<Object> hierarchy = new ArrayList<>();
        if (clickedElement != null) {
            hierarchy.addAll(getAncestorGroups(clickedElement));
            hierarchy.add(clickedElement);
            return hierarchy;
        }

        hierarchy.addAll(getDeepestGroupPathAt(mouseX, mouseY));
        return hierarchy;
    }

    private Object getNextSelectionTarget(List<Object> hierarchy) {
        if (hierarchy.isEmpty()) {
            return null;
        }

        if (!lastDrillPath.equals(hierarchy)) {
            return hierarchy.getFirst();
        }

        int currentIndex = hierarchy.indexOf(selectionTarget);
        if (currentIndex < 0) {
            return hierarchy.getFirst();
        }
        return hierarchy.get(Math.min(currentIndex + 1, hierarchy.size() - 1));
    }

    private void setSelectionTarget(Object target) {
        selectionTarget = target;
        selectedElements.clear();
        if (target instanceof GroupNode group) {
            selectedElements.addAll(group.getAllElements());
        } else if (target instanceof HudElement element) {
            selectedElements.add(element);
        }
    }


    private boolean isSingleGroupedElementSelected() {
        return selectionTarget instanceof HudElement element && isElementGrouped(element);
    }

    private List<CtxEntry> getGroupingMenuEntries() {
        ArrayList<CtxEntry> entries = new ArrayList<>();
        GroupSelection selection = getSelectedGroupingItems();
        if (selection.itemCount() > 1) {
            entries.add(new CtxEntry("Group selection", null));
        }
        if (!selection.groups().isEmpty()) {
            entries.add(new CtxEntry("Ungroup selection", null));
        }
        // "Remove from group" — show if right-clicked element is grouped
        if (isSingleGroupedElementSelected()) {
            entries.add(new CtxEntry("Remove from group", null));
        } else if (getContextClickedElement() != null && isElementGrouped(getContextClickedElement())) {
            entries.add(new CtxEntry("Remove from group", null));
        }
        // "Make list" — show from selection target or from right-click context group
        GroupNode makeListTarget = findMakeListTarget();
        if (makeListTarget != null) {
            entries.add(new CtxEntry("Make list", null));
        }
        return entries;
    }

    private HudElement getContextClickedElement() {
        for (int i = contextMenuHierarchy.size() - 1; i >= 0; i--) {
            if (contextMenuHierarchy.get(i) instanceof HudElement el) return el;
        }
        return null;
    }

    /**
     * Returns the element that the "Reset to default" action should apply to,
     * or null if no eligible element is targeted (right-click context or
     * single selection).
     */
    private HudElement getResetTarget() {
        HudElement ctx = getContextClickedElement();
        if (ctx != null && ctx.canResetToDefault()) return ctx;
        if (selectionTarget instanceof HudElement el && el.canResetToDefault()) return el;
        return null;
    }

    private void resetTargetToDefault() {
        HudElement target = getResetTarget();
        if (target == null) return;

        // Remove from every ancestor group so it ends up ungrouped.
        GroupNode parent;
        while ((parent = findDirectParentGroup(target)) != null) {
            parent.directElements.remove(target);
            if (parent.parent != null) {
                parent.parent.directElements.add(target);
            }
        }

        target.resetToDefault();

        float hs = getElementScale();
        int scaledW = (int) (screen.getScreenWidth() / hs);
        int scaledH = (int) (screen.getScreenHeight() / hs);
        target.resolve(scaledW, scaledH);

        pruneGroups();
        setSelectionTarget(target);
        saveHudEditorState(true);
    }

    private GroupNode findMakeListTarget() {
        // From selectionTarget
        if (selectionTarget instanceof GroupNode group && !(group instanceof ListGroupNode)) {
            return group;
        }
        if (selectionTarget instanceof HudElement el) {
            GroupNode pg = findDirectParentGroup(el);
            if (pg != null && !(pg instanceof ListGroupNode)) return pg;
        }
        // From right-click context hierarchy — find deepest non-list group
        for (int i = contextMenuHierarchy.size() - 1; i >= 0; i--) {
            if (contextMenuHierarchy.get(i) instanceof GroupNode g && !(g instanceof ListGroupNode)) {
                return g;
            }
        }
        return null;
    }

    private record GroupSelection(List<GroupNode> groups, LinkedHashSet<HudElement> elements) {
        private int itemCount() {
            return groups.size() + elements.size();
        }
    }

    private GroupSelection getSelectedGroupingItems() {
        pruneGroups();
        ArrayList<GroupNode> groups = new ArrayList<>();
        LinkedHashSet<HudElement> coveredElements = new LinkedHashSet<>();
        collectSelectedGroups(rootGroups, groups, coveredElements);

        LinkedHashSet<HudElement> directElements = new LinkedHashSet<>(selectedElements);
        directElements.removeAll(coveredElements);
        return new GroupSelection(groups, directElements);
    }

    private void collectSelectedGroups(List<GroupNode> groups, List<GroupNode> selectedGroups, Set<HudElement> coveredElements) {
        for (GroupNode group : groups) {
            Set<HudElement> groupElements = group.getAllElements();
            if (selectedElements.containsAll(groupElements)) {
                selectedGroups.add(group);
                coveredElements.addAll(groupElements);
            } else {
                collectSelectedGroups(group.childGroups, selectedGroups, coveredElements);
            }
        }
    }

    private GroupNode getCommonParent(GroupSelection selection) {
        GroupNode commonParent = null;
        boolean initialized = false;

        for (GroupNode group : selection.groups()) {
            if (!initialized) {
                commonParent = group.parent;
                initialized = true;
            } else if (commonParent != group.parent) {
                return null;
            }
        }

        for (HudElement element : selection.elements()) {
            GroupNode parentGroup = findDirectParentGroup(element);
            if (!initialized) {
                commonParent = parentGroup;
                initialized = true;
            } else if (commonParent != parentGroup) {
                return null;
            }
        }

        return commonParent;
    }

    private Object[] getContextMenuEntries() {
        List<Object> entries = new ArrayList<>();
        entries.add(new CtxEntry("New", ">"));
        entries.add(null);
        entries.add(new CtxEntry("Select all", "Ctrl+A"));

        List<CtxEntry> groupingEntries = getGroupingMenuEntries();
        if (!groupingEntries.isEmpty()) {
            entries.addAll(groupingEntries);
        }

        entries.add(null);
        entries.add(new CtxEntry("Cut", "Ctrl+X"));
        entries.add(new CtxEntry("Copy", "Ctrl+C"));
        entries.add(new CtxEntry("Paste", "Ctrl+V"));
        entries.add(null);
        entries.add(new CtxEntry("Undo", "Ctrl+Z"));
        entries.add(new CtxEntry("Redo", "Ctrl+Y"));
        entries.add(null);
        entries.add(new CtxEntry("Delete", "DEL"));
        if (getResetTarget() != null) {
            entries.add(new CtxEntry("Reset to default", null));
        }
        entries.add(null);
        entries.add(new CtxEntry("Properties", null));
        return entries.toArray();
    }

    private Set<HudElement> getDragElements() {
        LinkedHashSet<HudElement> dragElements = new LinkedHashSet<>();

        if (selectionTarget instanceof GroupNode group) {
            if (group.parent instanceof ListGroupNode) {
                // Child group inside a list: drag only this group for reorder
                dragElements.addAll(group.getAllElements());
            } else {
                // Non-list parent: drag the outermost group as a whole
                dragElements.addAll(getOutermostGroup(group).getAllElements());
            }
            return dragElements;
        }

        if (selectionTarget instanceof HudElement element) {
            GroupNode directParent = findDirectParentGroup(element);
            if (directParent instanceof ListGroupNode) {
                // Single element in a list: drag only this element for reorder
                dragElements.add(element);
            } else {
                GroupNode rootGroup = getRootGroup(element);
                if (rootGroup != null) {
                    dragElements.addAll(rootGroup.getAllElements());
                } else {
                    dragElements.add(element);
                }
            }
            return dragElements;
        }

        for (HudElement element : selectedElements) {
            GroupNode rootGroup = getRootGroup(element);
            if (rootGroup != null) {
                dragElements.addAll(rootGroup.getAllElements());
            } else {
                dragElements.add(element);
            }
        }
        return dragElements;
    }

    private GroupNode getOutermostGroup(GroupNode group) {
        GroupNode current = group;
        while (current.parent != null) {
            current = current.parent;
        }
        return current;
    }

    private void updateBoxSelection(double minX, double minY, double maxX, double maxY) {
        selectedElements.clear();
        selectionTarget = null;
        lastDrillPath = List.of();

        LinkedHashSet<GroupNode> groups = new LinkedHashSet<>();
        LinkedHashSet<HudElement> looseElements = new LinkedHashSet<>();

        for (GroupNode rootGroup : rootGroups) {
            int[] bounds = getGroupBounds(rootGroup);
            if (bounds != null && intersects(bounds, minX, minY, maxX, maxY)) {
                groups.add(rootGroup);
            }
        }

        for (HudElement element : getElements()) {
            if (getRootGroup(element) != null) {
                continue;
            }
            if (element.getX() + element.getWidth() > minX && element.getX() < maxX
                && element.getY() + element.getHeight() > minY && element.getY() < maxY) {
                looseElements.add(element);
            }
        }

        for (GroupNode group : groups) {
            selectedElements.addAll(group.getAllElements());
        }
        selectedElements.addAll(looseElements);

        if (groups.size() == 1 && looseElements.isEmpty()) {
            selectionTarget = groups.iterator().next();
        }
    }

    private void applyGroupLayouts() {
        applyGroupLayouts(false);
    }

    private void applyGroupLayouts(boolean skipHidden) {
        float hs = getElementScale();
        int screenW = (int) (screen.getScreenWidth() / hs);
        int screenH = (int) (screen.getScreenHeight() / hs);
        for (GroupNode rootGroup : rootGroups) {
            applyGroupLayout(rootGroup, skipHidden, screenW, screenH);
        }
    }

    private void applyGroupLayout(GroupNode group, boolean skipHidden, int screenW, int screenH) {
        for (GroupNode childGroup : group.childGroups) {
            applyGroupLayout(childGroup, skipHidden, screenW, screenH);
        }

        if (!(group instanceof ListGroupNode listGroup)) {
            return;
        }

        // Skip layout for the outermost group being dragged as a unit — but still
        // apply layout to nested child lists so auto-alignment updates during drag.
        if (isDragging && !listItemDrag) {
            boolean allDragged = !listGroup.directElements.isEmpty() || !listGroup.childGroups.isEmpty();
            for (HudElement el : ((GroupNode) listGroup).getAllElements()) {
                if (!draggedElements.contains(el)) { allDragged = false; break; }
            }
            if (allDragged) {
                // Check if parent is also fully dragged — if so, this is a nested list
                // and should still get layout so auto-alignment resolves with new position.
                boolean parentAlsoDragged = false;
                if (listGroup.parent != null) {
                    parentAlsoDragged = true;
                    for (HudElement el : listGroup.parent.getAllElements()) {
                        if (!draggedElements.contains(el)) { parentAlsoDragged = false; break; }
                    }
                }
                if (!parentAlsoDragged) return;
            }
        }

        int[] groupBounds;
        if (isDragging && listItemDrag && !draggedElements.isEmpty()) {
            // Exclude dragged elements from bounds so list doesn't expand to follow them
            if (skipHidden) {
                LinkedHashSet<HudElement> visible = new LinkedHashSet<>();
                for (HudElement el : group.getAllElements()) {
                    if (el.areConditionsMet() && !draggedElements.contains(el)) visible.add(el);
                }
                groupBounds = getSelectionBounds(visible);
            } else {
                groupBounds = getGroupBoundsExcluding(group, draggedElements);
            }
        } else {
            groupBounds = skipHidden ? getVisibleGroupBounds(group) : getGroupBounds(group);
        }
        if (groupBounds == null) {
            return;
        }

        float ts = HudManager.get().getTextScale();
        int scaledGap = Math.round((listGroup.listGap + 1) * ts);

        // Cross-axis alignment config
        ListAlign crossAlign = listGroup.horizontal ? listGroup.vAlign : listGroup.hAlign;
        // Resolve Auto to Start/Center/End based on the list's position in the screen-thirds
        if (crossAlign == ListAlign.AUTO) {
            if (listGroup.horizontal) {
                int bcy = (groupBounds[1] + groupBounds[3]) / 2;
                if (bcy < screenH / 3) crossAlign = ListAlign.START;
                else if (bcy > 2 * screenH / 3) crossAlign = ListAlign.END;
                else crossAlign = ListAlign.CENTER;
            } else {
                int bcx = (groupBounds[0] + groupBounds[2]) / 2;
                if (bcx < screenW / 3) crossAlign = ListAlign.START;
                else if (bcx > 2 * screenW / 3) crossAlign = ListAlign.END;
                else crossAlign = ListAlign.CENTER;
            }
        }
        int crossStart = listGroup.horizontal ? groupBounds[1] : groupBounds[0];
        int crossSize = listGroup.horizontal
                ? (groupBounds[3] - groupBounds[1])
                : (groupBounds[2] - groupBounds[0]);

        int currentX = groupBounds[0];
        int currentY = groupBounds[1];

        // Determine if we need to reserve a gap for a drop target in this list.
        // Skip gap at position 0 to prevent origin drift (ghost renders before first child instead).
        boolean reserveGap = isDragging && listItemDrag && listDropTarget == listGroup
                && listDropInsertIdx > 0;
        int gapSize = 0;
        if (reserveGap) {
            if (listDragGroup != null) {
                int[] db = getGroupBounds(listDragGroup);
                gapSize = db != null
                        ? (listGroup.horizontal ? (db[2] - db[0]) : (db[3] - db[1]))
                        : 0;
            } else if (draggedElements.size() == 1) {
                HudElement draggedEl = draggedElements.iterator().next();
                gapSize = listGroup.horizontal
                        ? draggedEl.getWidth()
                        : draggedEl.getHeight();
            }
            gapSize = Math.round(gapSize * ts);
        }
        int nonDragIdx = 0;

        for (Object child : getOrderedGroupChildren(group)) {
            if (child instanceof GroupNode childGroup) {
                if (isDragging && childGroup == listDragGroup) continue;
                int[] childBounds = skipHidden ? getVisibleGroupBounds(childGroup) : getGroupBounds(childGroup);
                if (childBounds == null) {
                    continue;
                }
                // Reserve gap before this child group if we've reached the insertion point
                if (reserveGap && nonDragIdx == listDropInsertIdx) {
                    if (listGroup.horizontal) {
                        currentX += gapSize + scaledGap;
                    } else {
                        currentY += gapSize + scaledGap;
                    }
                }
                int dx = currentX - childBounds[0];
                int dy = currentY - childBounds[1];
                // Apply cross-axis alignment for child groups
                int childCross = listGroup.horizontal
                        ? (childBounds[3] - childBounds[1])
                        : (childBounds[2] - childBounds[0]);
                int aligned = alignedCrossPos(crossAlign, crossStart, crossSize, childCross);
                if (listGroup.horizontal) dy = aligned - childBounds[1];
                else                      dx = aligned - childBounds[0];
                moveGroupBy(childGroup, dx, dy, skipHidden);
                // Re-apply layout for child lists whose auto alignment may have changed
                // now that the parent has repositioned them
                if (childGroup instanceof ListGroupNode) {
                    applyGroupLayout(childGroup, skipHidden, screenW, screenH);
                }
                if (listGroup.horizontal) {
                    currentX += getVisualGroupExtent(childGroup, true, skipHidden, ts, screenW, screenH) + scaledGap;
                } else {
                    currentY += getVisualGroupExtent(childGroup, false, skipHidden, ts, screenW, screenH) + scaledGap;
                }
                nonDragIdx++;
            } else if (child instanceof HudElement element) {
                if (skipHidden && !element.areConditionsMet()) continue;
                if (isDragging && draggedElements.contains(element)) continue;
                // Skip collapsed (zero-size) elements so they don't consume space or gap
                if (element.getWidth() == 0 && element.getHeight() == 0) continue;
                // Reserve gap before this child if we've reached the insertion point
                if (reserveGap && nonDragIdx == listDropInsertIdx) {
                    if (listGroup.horizontal) {
                        currentX += gapSize + scaledGap;
                    } else {
                        currentY += gapSize + scaledGap;
                    }
                }
                int posX = currentX;
                int posY = currentY;
                // Cross-axis alignment for elements
                int elCross = listGroup.horizontal
                        ? element.getHeight()
                        : element.getWidth();
                if (listGroup.horizontal) posY = alignedCrossPos(crossAlign, crossStart, crossSize, elCross);
                else                      posX = alignedCrossPos(crossAlign, crossStart, crossSize, elCross);
                element.setPosition(posX, posY);
                // Pre-compensate for renderEditor()'s textScale expand-anchor shift so visual gaps stay correct
                if (ts != 1.0f) {
                    if (listGroup.horizontal) {
                        float ao = switch (element.resolvedExpandX(screenW)) {
                            case CENTER -> element.getWidth() / 2f;
                            case RIGHT -> (float) element.getWidth();
                            default -> 0f;
                        };
                        if (ao != 0f) element.setPosition(posX + Math.round(ao * (ts - 1)), posY);
                    } else {
                        float ao = switch (element.resolvedExpandY(screenH)) {
                            case CENTER -> element.getHeight() / 2f;
                            case BOTTOM -> (float) element.getHeight();
                            default -> 0f;
                        };
                        if (ao != 0f) element.setPosition(posX, posY + Math.round(ao * (ts - 1)));
                    }
                }
                if (listGroup.horizontal) {
                    currentX += Math.round(element.getWidth() * ts) + scaledGap;
                } else {
                    currentY += Math.round(element.getHeight() * ts) + scaledGap;
                }
                nonDragIdx++;
            }
        }
        // Reserve gap after last child if inserting at the end
        // (no action needed here as layout is done, but the gap space is already accounted for)

        // ── Expand anchor compensation: shift the whole list so the anchor point stays fixed ──
        int[] newBounds = skipHidden ? getVisibleGroupBounds(group) : getGroupBounds(group);
        if (newBounds != null) {
            int shiftX = 0, shiftY = 0;
            // Resolve expand anchor X
            HudElement.ExpandAnchorX eax = listGroup.expandAnchorX;
            if (eax == HudElement.ExpandAnchorX.AUTO) {
                int cx = (groupBounds[0] + groupBounds[2]) / 2;
                if (cx < screenW / 3) eax = HudElement.ExpandAnchorX.LEFT;
                else if (cx > 2 * screenW / 3) eax = HudElement.ExpandAnchorX.RIGHT;
                else eax = HudElement.ExpandAnchorX.CENTER;
            }
            shiftX = switch (eax) {
                case LEFT, AUTO -> 0;
                case CENTER -> (groupBounds[0] + groupBounds[2]) / 2 - (newBounds[0] + newBounds[2]) / 2;
                case RIGHT -> groupBounds[2] - newBounds[2];
            };
            // Resolve expand anchor Y
            HudElement.ExpandAnchorY eay = listGroup.expandAnchorY;
            if (eay == HudElement.ExpandAnchorY.AUTO) {
                int cy = (groupBounds[1] + groupBounds[3]) / 2;
                if (cy < screenH / 3) eay = HudElement.ExpandAnchorY.TOP;
                else if (cy > 2 * screenH / 3) eay = HudElement.ExpandAnchorY.BOTTOM;
                else eay = HudElement.ExpandAnchorY.CENTER;
            }
            shiftY = switch (eay) {
                case TOP, AUTO -> 0;
                case CENTER -> (groupBounds[1] + groupBounds[3]) / 2 - (newBounds[1] + newBounds[3]) / 2;
                case BOTTOM -> groupBounds[3] - newBounds[3];
            };
            if (shiftX != 0 || shiftY != 0) {
                moveGroupBy(group, shiftX, shiftY, skipHidden);
            }
        }

        // Update childOrder from current (post-layout) positions for next frame
        group.childOrder.clear();
        ArrayList<Object> sorted = new ArrayList<>();
        sorted.addAll(group.childGroups);
        sorted.addAll(group.directElements);
        boolean h = listGroup.horizontal;
        sorted.sort((left, right) -> {
            if (h) {
                int lx = getChildLeft(left), rx = getChildLeft(right);
                if (lx != rx) return Integer.compare(lx, rx);
                return Integer.compare(getChildTop(left), getChildTop(right));
            }
            int ly = getChildTop(left), ry = getChildTop(right);
            if (ly != ry) return Integer.compare(ly, ry);
            return Integer.compare(getChildLeft(left), getChildLeft(right));
        });
        group.childOrder.addAll(sorted);
    }

    /** Compute the cross-axis position for an item of size childSize within a container of size containerSize. */
    /**
     * When dragging an entire list, re-apply cross-axis alignment in real-time
     * so the layout visually updates as the list crosses screen-third boundaries.
     */
    private void applyDragCrossAlignment(int screenW, int screenH) {
        if (!(listDragGroup instanceof ListGroupNode draggedList)) return;

        int[] bounds = getGroupBounds(draggedList);
        if (bounds == null) return;

        ListAlign crossAlign = draggedList.horizontal ? draggedList.vAlign : draggedList.hAlign;
        if (crossAlign == ListAlign.AUTO) {
            if (draggedList.horizontal) {
                int bcy = (bounds[1] + bounds[3]) / 2;
                crossAlign = bcy < screenH / 3 ? ListAlign.START
                           : bcy > 2 * screenH / 3 ? ListAlign.END
                           : ListAlign.CENTER;
            } else {
                int bcx = (bounds[0] + bounds[2]) / 2;
                crossAlign = bcx < screenW / 3 ? ListAlign.START
                           : bcx > 2 * screenW / 3 ? ListAlign.END
                           : ListAlign.CENTER;
            }
        }

        int crossStart = draggedList.horizontal ? bounds[1] : bounds[0];
        int crossSize = draggedList.horizontal ? (bounds[3] - bounds[1]) : (bounds[2] - bounds[0]);

        for (Object child : getOrderedGroupChildren(draggedList)) {
            if (child instanceof GroupNode childGroup) {
                int[] childBounds = getGroupBounds(childGroup);
                if (childBounds == null) continue;
                int childCross = draggedList.horizontal
                        ? (childBounds[3] - childBounds[1])
                        : (childBounds[2] - childBounds[0]);
                int aligned = alignedCrossPos(crossAlign, crossStart, crossSize, childCross);
                int dx = 0, dy = 0;
                if (draggedList.horizontal) dy = aligned - childBounds[1];
                else                        dx = aligned - childBounds[0];
                if (dx != 0 || dy != 0) moveGroupBy(childGroup, dx, dy);
            } else if (child instanceof HudElement element) {
                int elCross = draggedList.horizontal ? element.getHeight() : element.getWidth();
                int aligned = alignedCrossPos(crossAlign, crossStart, crossSize, elCross);
                if (draggedList.horizontal) {
                    element.setPosition(element.getX(), aligned);
                } else {
                    element.setPosition(aligned, element.getY());
                }
            }
        }
    }

    private static int alignedCrossPos(ListAlign align, int containerStart, int containerSize, int childSize) {
        return switch (align) {
            case AUTO, START -> containerStart;
            case CENTER -> containerStart + (containerSize - childSize) / 2;
            case END -> containerStart + containerSize - childSize;
        };
    }

    private int[] getVisibleGroupBounds(GroupNode group) {
        LinkedHashSet<HudElement> visible = new LinkedHashSet<>();
        for (HudElement el : group.getAllElements()) {
            if (el.areConditionsMet() && (el.getWidth() > 0 || el.getHeight() > 0)) visible.add(el);
        }
        return getSelectionBounds(visible);
    }

    /** Compute the visual extent of a group in one axis, accounting for textScale expand-anchor shifts. */
    private int getVisualGroupExtent(GroupNode group, boolean horizontal, boolean skipHidden,
                                     float ts, int screenW, int screenH) {
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        for (HudElement el : group.getAllElements()) {
            if (skipHidden && !el.areConditionsMet()) continue;
            if (el.getWidth() == 0 && el.getHeight() == 0) continue;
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
        return min > max ? 0 : max - min;
    }

    /**
     * Insert {@code child} into {@code list.childOrder} at the position corresponding
     * to {@code filteredInsertIdx} (an index in the list's HudElement-only or
     * GroupNode-only filtered sequence, matching the index used by drop logic).
     * Removes any prior occurrence first. {@code filteredInsertIdx < 0} appends.
     */
    private void insertIntoChildOrder(ListGroupNode list, Object child, int filteredInsertIdx) {
        list.childOrder.remove(child);
        if (filteredInsertIdx < 0) {
            list.childOrder.add(child);
            return;
        }
        Class<?> filterClass = child instanceof GroupNode ? GroupNode.class : HudElement.class;
        int cnt = 0;
        for (int i = 0; i < list.childOrder.size(); i++) {
            if (filterClass.isInstance(list.childOrder.get(i))) {
                if (cnt == filteredInsertIdx) {
                    list.childOrder.add(i, child);
                    return;
                }
                cnt++;
            }
        }
        list.childOrder.add(child);
    }

    private List<Object> getOrderedGroupChildren(GroupNode group) {
        // Once the dragged item has left its source list, hide it from the source
        // list's child order so layout, ordering, and bounds treat it as removed.
        boolean filterDragged = dragLeftSource && listItemDrag && group == listItemDragSource;
        if (group instanceof ListGroupNode && !group.childOrder.isEmpty()) {
            if (!filterDragged) return new ArrayList<>(group.childOrder);
            ArrayList<Object> filtered = new ArrayList<>(group.childOrder.size());
            for (Object child : group.childOrder) {
                if (child instanceof HudElement el && draggedElements.contains(el)) continue;
                if (child == listDragGroup) continue;
                filtered.add(child);
            }
            return filtered;
        }
        ArrayList<Object> children = new ArrayList<>();
        children.addAll(group.childGroups);
        children.addAll(group.directElements);
        if (filterDragged) {
            children.removeIf(c -> (c instanceof HudElement el && draggedElements.contains(el))
                                || c == listDragGroup);
        }
        boolean horiz = group instanceof ListGroupNode lg && lg.horizontal;
        children.sort((left, right) -> {
            if (horiz) {
                int leftX = getChildLeft(left);
                int rightX = getChildLeft(right);
                if (leftX != rightX) return Integer.compare(leftX, rightX);
                return Integer.compare(getChildTop(left), getChildTop(right));
            }
            int leftY = getChildTop(left);
            int rightY = getChildTop(right);
            if (leftY != rightY) {
                return Integer.compare(leftY, rightY);
            }
            return Integer.compare(getChildLeft(left), getChildLeft(right));
        });
        return children;
    }

    private int getChildTop(Object child) {
        if (child instanceof GroupNode group) {
            int[] bounds = getGroupBounds(group);
            return bounds != null ? bounds[1] : Integer.MAX_VALUE;
        }
        if (child instanceof HudElement element) {
            return element.getY();
        }
        return Integer.MAX_VALUE;
    }

    private int getChildLeft(Object child) {
        if (child instanceof GroupNode group) {
            int[] bounds = getGroupBounds(group);
            return bounds != null ? bounds[0] : Integer.MAX_VALUE;
        }
        if (child instanceof HudElement element) {
            return element.getX();
        }
        return Integer.MAX_VALUE;
    }

    private int getChildWidth(Object child) {
        if (child instanceof GroupNode group) {
            int[] bounds = getGroupBounds(group);
            return bounds != null ? (bounds[2] - bounds[0]) : 0;
        }
        if (child instanceof HudElement element) {
            return element.getWidth();
        }
        return 0;
    }

    private int getChildHeight(Object child) {
        if (child instanceof GroupNode group) {
            int[] bounds = getGroupBounds(group);
            return bounds != null ? (bounds[3] - bounds[1]) : 0;
        }
        if (child instanceof HudElement element) {
            return element.getHeight();
        }
        return 0;
    }

    private void moveGroupBy(GroupNode group, int deltaX, int deltaY) {
        moveGroupBy(group, deltaX, deltaY, false);
    }

    private void moveGroupBy(GroupNode group, int deltaX, int deltaY, boolean skipHidden) {
        for (HudElement element : group.getAllElements()) {
            if (skipHidden && !element.areConditionsMet()) continue;
            element.setPosition(element.getX() + deltaX, element.getY() + deltaY);
        }
    }

    private int[] getDraggedBoundsFromStart() {
        if (draggedElements.isEmpty()) {
            return null;
        }

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (HudElement element : draggedElements) {
            int[] start = dragStartPositions.get(element);
            if (start == null) {
                continue;
            }
            minX = Math.min(minX, start[0]);
            minY = Math.min(minY, start[1]);
            maxX = Math.max(maxX, start[0] + element.getWidth());
            maxY = Math.max(maxY, start[1] + element.getHeight());
        }

        if (minX == Integer.MAX_VALUE) {
            return null;
        }
        return new int[]{minX, minY, maxX, maxY};
    }

    private boolean isTargetWithinCurrentSelection(Object target) {
        if (target instanceof HudElement element) {
            return selectedElements.contains(element);
        }
        if (target instanceof GroupNode group) {
            return selectedElements.containsAll(group.getAllElements());
        }
        return false;
    }

    private void beginDraggingSelection(double mouseX, double mouseY) {
        isDragging = true;
        dragStartScreenX = mouseX;
        dragStartScreenY = mouseY;
        draggedElements.clear();
        draggedElements.addAll(getDragElements());
        dragStartPositions.clear();
        for (HudElement el : draggedElements) {
            dragStartPositions.put(el, new int[]{el.getX(), el.getY()});
        }
        // Detect list item drag (single element whose direct parent is a list, or a free element, or a child group in a list)
        listItemDrag = false;
        listItemDragSource = null;
        listDragGroup = null;
        listDropGhostPos = null;
        dragLeftSource = false;
        dragSourceBoundsAtStart = null;
        if (selectionTarget instanceof GroupNode group && group.parent instanceof ListGroupNode lg) {
            listItemDrag = true;
            listItemDragSource = lg;
            listDragGroup = group;
        } else if (selectionTarget instanceof ListGroupNode lg) {
            // Entire list — may be dropped into another list
            listItemDrag = true;
            listItemDragSource = null;
            listDragGroup = lg;
        } else if (selectionTarget instanceof GroupNode group) {
            // Non-list group not in a list — may be dropped into a list
            listItemDrag = true;
            listItemDragSource = null;
            listDragGroup = group;
        } else if (selectionTarget instanceof HudElement el) {
            GroupNode directParent = findDirectParentGroup(el);
            if (directParent instanceof ListGroupNode lg) {
                listItemDrag = true;
                listItemDragSource = lg;
            } else if (!isElementGrouped(el)) {
                // Free element — may be dropped into a list
                listItemDrag = true;
                listItemDragSource = null;
            }
        } else if (selectionTarget == null && draggedElements.size() == 1) {
            HudElement singleEl = draggedElements.iterator().next();
            if (!isElementGrouped(singleEl)) {
                listItemDrag = true;
                listItemDragSource = null;
            }
        }
        // Snapshot source list bounds (excluding dragged) so dragLeftSource can
        // be tested against a stable rectangle, not one that grows with the gap.
        if (listItemDragSource != null) {
            dragSourceBoundsAtStart = getGroupBoundsExcluding(listItemDragSource, draggedElements);
        }
    }

    private void clearPendingLeftClickSelection() {
        pendingLeftClickSelection = false;
        pendingLeftClickHierarchy = List.of();
        pendingLeftClickWithinSelection = false;
    }

    private void applyPendingLeftClickSelection() {
        if (!pendingLeftClickSelection || pendingLeftClickHierarchy.isEmpty()) {
            clearPendingLeftClickSelection();
            return;
        }

        setSelectionTarget(getNextSelectionTarget(pendingLeftClickHierarchy));
        lastDrillPath = List.copyOf(pendingLeftClickHierarchy);
        clearPendingLeftClickSelection();
    }

    // ─── Editor mouse handling ───

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        clearPendingLeftClickSelection();

        if (settingsOpen && !isPropertiesTargetValid()) {
            closePropertiesWindow();
        }

        if (settingsOpen && button == 0) {
            float ps = getPropScale();
            double pmx = mouseX / ps;
            double pmy = mouseY / ps;
            Font font = screen.getFont();
            int[] bounds = getPropertiesBounds(font);
            // Handle active modal (dropdown / color picker overlay) before bounds check
            if (handleModalClick(font, pmx, pmy)) {
                return true;
            }
            if (isWithin(bounds, pmx, pmy)) {
                if (numericEditLabel != null) applyGenericNumericField();
                if (isWithin(getPropertiesCloseBounds(font), pmx, pmy)) {
                    closePropertiesWindow();
                    return true;
                }
                boolean inBody = isWithin(getPropertiesBodyBounds(font), pmx, pmy);
                if (inBody) {
                    if (handlePropertyClick(font, pmx, pmy)) {
                        return true;
                    }
                    // ── Condition section click handling ──
                    if (propertiesTarget instanceof HudElement element) {
                        int condCount = element.getConditions().size();

                        // Condition value field click
                        if (conditionValueEditing) {
                            int[] vf = getConditionValueFieldBounds(font, condCount);
                            if (isWithin(vf, pmx, pmy)) {
                                // Click in value field — position cursor
                                String text = conditionValueBuffer.toString();
                                int textPad = 4;
                                int relX = (int) pmx - vf[0] - textPad;
                                int cursor = 0;
                                for (int ci = 1; ci <= text.length(); ci++) {
                                    if (font.width(text.substring(0, ci)) > relX) break;
                                    cursor = ci;
                                }
                                conditionValueCursor = cursor;
                                return true;
                            }
                        }

                        // Condition type picker clicks
                        if (conditionPickerOpen) {
                            HudElement.ConditionType[] types = HudElement.ConditionType.values();
                            for (int ti = 0; ti < types.length; ti++) {
                                if (isWithin(getConditionPickerItemBounds(font, condCount, ti), pmx, pmy)) {
                                    HudElement.ConditionType type = types[ti];
                                    conditionPickerOpen = false;
                                    // All types need a value — open value editor
                                    pendingConditionType = type;
                                    conditionValueEditing = true;
                                    conditionValueBuffer.setLength(0);
                                    conditionValueCursor = 0;
                                    return true;
                                }
                            }
                            // Click outside picker closes it
                            conditionPickerOpen = false;
                            return true;
                        }

                        // Remove condition button
                        for (int ci = 0; ci < condCount; ci++) {
                            if (isWithin(getConditionRemoveBounds(font, ci), pmx, pmy)) {
                                element.removeCondition(ci);
                                return true;
                            }
                        }

                        // "+ Add Condition" button
                        if (isWithin(getConditionAddBounds(font, condCount), pmx, pmy)) {
                            conditionPickerOpen = !conditionPickerOpen;
                            conditionValueEditing = false;
                            pendingConditionType = null;
                            return true;
                        }
                    }
                }
                if (pmy < bounds[1] + PROP_HEADER_HEIGHT) {
                    propertiesDragging = true;
                    propertiesDragOffsetX = (int) pmx - propertiesWindowX;
                    propertiesDragOffsetY = (int) pmy - propertiesWindowY;
                }
                return true;
            }
        }

        // Block any clicks (including right-click) that land on the properties window
        if (settingsOpen && button != 0) {
            float ps = getPropScale();
            double pmx = mouseX / ps;
            double pmy = mouseY / ps;
            if (isWithin(getPropertiesBounds(screen.getFont()), pmx, pmy)) {
                return true;
            }
        }

        float hs = getElementScale();
        double smx = mouseX / hs, smy = mouseY / hs;
        List<Object> hierarchy = getSelectionHierarchyAt(smx, smy);
        Object clickedTarget = hierarchy.isEmpty() ? null : hierarchy.getLast();

        // Context menus close on off-menu clicks, but right-click still retargets and reopens.
        if (contextMenuOpen) {
            if (button == 0) {
                Object[] contextEntries = getContextMenuEntries();
                int presetHit = presetSubmenuOpen ? presetSubmenuHitTest(mouseX, mouseY) : -1;
                if (presetHit >= 0) {
                    onPresetSubmenuItemClicked(PRESET_CTX_MENU[presetHit]);
                    contextMenuOpen = false;
                    newSubmenuOpen = false;
                    presetSubmenuOpen = false;
                    return true;
                }
                int submenuHit = newSubmenuOpen ? newSubmenuHitTest(mouseX, mouseY) : -1;
                if (submenuHit >= 0) {
                    CtxEntry entry = (CtxEntry) NEW_CTX_MENU[submenuHit];
                    if ("Preset".equals(entry.label())) {
                        presetSubmenuOpen = true;
                    } else {
                        onNewSubmenuItemClicked(entry);
                        contextMenuOpen = false;
                        newSubmenuOpen = false;
                        presetSubmenuOpen = false;
                    }
                    return true;
                }

                int hit = contextMenuHitTest(mouseX, mouseY);
                if (hit >= 0) {
                    CtxEntry entry = (CtxEntry) contextEntries[hit];
                    if ("New".equals(entry.label())) {
                        newSubmenuOpen = true;
                    } else {
                        onContextMenuItemClicked(entry);
                        contextMenuOpen = false;
                        newSubmenuOpen = false;
                        presetSubmenuOpen = false;
                    }
                    return true;
                }

                contextMenuOpen = false;
                newSubmenuOpen = false;
                presetSubmenuOpen = false;
            } else if (button == 1) {
                contextMenuOpen = false;
                newSubmenuOpen = false;
                presetSubmenuOpen = false;
            } else {
                contextMenuOpen = false;
                newSubmenuOpen = false;
                presetSubmenuOpen = false;
                return true;
            }
        }

        // Right-click opens the context menu at the new location and updates selection/context first.
        if (button == 1) {
            contextMenuHierarchy = List.copyOf(hierarchy);
            if (clickedTarget != null) {
                if (!isTargetWithinCurrentSelection(clickedTarget)) {
                    setSelectionTarget(getNextSelectionTarget(hierarchy));
                    lastDrillPath = List.copyOf(hierarchy);
                }
            } else if (!(selectedElements.size() > 1 && isInsideGroupBounds(smx, smy))) {
                selectedElements.clear();
                selectionTarget = null;
                lastDrillPath = List.of();
            }

            openContextMenu(mouseX, mouseY);
            return true;
        }

        if (button != 0) return false;

        if (clickedTarget != null) {
            pendingLeftClickSelection = true;
            pendingLeftClickX = mouseX;
            pendingLeftClickY = mouseY;
            pendingLeftClickHierarchy = List.copyOf(hierarchy);
            pendingLeftClickWithinSelection = isTargetWithinCurrentSelection(clickedTarget);
            return true;
        } else if (selectedElements.size() > 1 && isInsideGroupBounds(smx, smy)) {
            // Clicked inside the group bounding box – drag all selected elements
            pendingLeftClickSelection = true;
            pendingLeftClickX = mouseX;
            pendingLeftClickY = mouseY;
            pendingLeftClickHierarchy = List.of();
            pendingLeftClickWithinSelection = true;
            return true;
        } else {
            // Clicked empty space – clear selection and start box selection
            selectedElements.clear();
            selectionTarget = null;
            lastDrillPath = List.of();
            boxSelecting = true;
            boxStartX = mouseX;
            boxStartY = mouseY;
            boxCurrentX = mouseX;
            boxCurrentY = mouseY;
            return true;
        }
    }

    private HudElement findTopElementAt(double mouseX, double mouseY) {
        var elements = getElements();
        for (int i = elements.size() - 1; i >= 0; i--) {
            HudElement element = elements.get(i);
            if (element.contains(mouseX, mouseY)) {
                return element;
            }
        }
        return null;
    }

    private void openContextMenu(double mouseX, double mouseY) {
        contextMenuOpen = true;
        newSubmenuOpen = false;
        presetSubmenuOpen = false;
        contextMenuX = (int) mouseX;
        contextMenuY = (int) mouseY;
    }

    public boolean mouseDragged(double mouseX, double mouseY) {
        if (propertiesTextDragging && propertiesTextEditing && activeTextLabel != null) {
            float ps = getPropScale();
            double pmx = mouseX / ps;
            Font font = screen.getFont();
            int[] tf = getActiveTextFieldBoundsFromProps(font);
            if (tf != null) {
                int newPos = propTextCursorFromMouseAt(font, pmx, tf);
                if (propertiesTextSelStart < 0) propertiesTextSelStart = propertiesTextCursor;
                propertiesTextCursor = newPos;
            }
            return true;
        }

        if (propertiesDragging) {
            float ps = getPropScale();
            propertiesWindowX = (int) (mouseX / ps) - propertiesDragOffsetX;
            propertiesWindowY = (int) (mouseY / ps) - propertiesDragOffsetY;
            clampPropertiesWindowToScreen();
            return true;
        }

        if (activeSliderLabel != null && activeSliderApply != null) {
            float ps = getPropScale();
            double pmx = mouseX / ps;
            Font font = screen.getFont();
            // Find the slider bounds for the active slider
            List<HudProperty> props = buildPropertyList();
            int[] bounds = getPropertiesBounds(font);
            int y = getPropertiesBodyStartY(font);
            for (int i = 0; i < props.size(); i++) {
                if (props.get(i).label().equals(activeSliderLabel)) {
                    int[] sb = getSliderBoundsForRow(y, bounds);
                    applySliderFromMouse(pmx, sb);
                    break;
                }
                y += getPropertyHeight(props.get(i), font);
                if (i < props.size() - 1) y += PROP_ROW_GAP;
            }
            return true;
        }

        if (cpDrag != null && activeColorPickerLabel != null) {
            float ps = getPropScale();
            double pmx = mouseX / ps, pmy = mouseY / ps;
            Font font = screen.getFont();
            List<HudProperty> props = buildPropertyList();
            int[] bounds = getPropertiesBounds(font);
            int cY = getPropertiesBodyStartY(font);
            for (int i = 0; i < props.size(); i++) {
                HudProperty prop = props.get(i);
                if (prop.label().equals(activeColorPickerLabel) && prop instanceof HudProperty.Color color) {
                    int startY = cY + PROP_ROW_HEIGHT;
                    int padX = bounds[0] + PROP_PAD;
                    int padW = bounds[2] - bounds[0] - PROP_PAD * 2;
                    int svX = padX + CP_PAD, svW = padW - CP_PAD * 2;
                    int svY2 = startY + CP_PAD;
                    switch (cpDrag) {
                        case SV -> {
                            applyCpSvFromMouse(pmx, pmy, svX, svY2, svW, CP_SV_HEIGHT);
                            cpApplyColor(color.setter());
                        }
                        case HUE -> {
                            int barX = svX;
                            cpHue = Math.max(0, Math.min(360, (float) (pmx - barX) / (svW - 1) * 360));
                            cpApplyColor(color.setter());
                        }
                        case CONTROL -> {
                            applyCpControlFromMouse(pmx, color, padX, padW, cpControlDragRow);
                        }
                    }
                    break;
                }
                cY += getPropertyHeight(prop, font);
                if (i < props.size() - 1) cY += PROP_ROW_GAP;
            }
            return true;
        }

        if (pendingLeftClickSelection) {
            if (!pendingLeftClickHierarchy.isEmpty()) {
                Object last = pendingLeftClickHierarchy.getLast();
                if (last instanceof HudElement el && findDirectParentGroup(el) instanceof ListGroupNode
                        && selectionTarget == el) {
                    // Already drilled to this specific list element: keep it selected for reorder
                    setSelectionTarget(el);
                    lastDrillPath = List.copyOf(pendingLeftClickHierarchy);
                } else if (!pendingLeftClickWithinSelection) {
                    setSelectionTarget(getNextSelectionTarget(pendingLeftClickHierarchy));
                    lastDrillPath = List.copyOf(pendingLeftClickHierarchy);
                }
            }
            beginDraggingSelection(pendingLeftClickX, pendingLeftClickY);
            clearPendingLeftClickSelection();
        }

        if (isDragging && !selectedElements.isEmpty()) {
            float hs = getElementScale();
            int deltaX = (int) ((mouseX - dragStartScreenX) / hs);
            int deltaY = (int) ((mouseY - dragStartScreenY) / hs);
            int scaledW = (int) (screen.getScreenWidth() / hs);
            int scaledH = (int) (screen.getScreenHeight() / hs);
            int[] draggedBounds = getDraggedBoundsFromStart();
            int margin = HudManager.get().getScreenMargin();
            if (draggedBounds != null) {
                int minShiftX = margin - draggedBounds[0];
                int maxShiftX = scaledW - margin - draggedBounds[2];
                int minShiftY = margin - draggedBounds[1];
                int maxShiftY = scaledH - margin - draggedBounds[3];
                deltaX = Math.max(minShiftX, Math.min(deltaX, maxShiftX));
                deltaY = Math.max(minShiftY, Math.min(deltaY, maxShiftY));
            }

            // ─── Snapping ───
            snapLinesH.clear();
            snapLinesV.clear();
            if (HudManager.get().isSnapping() && draggedBounds != null) {
                int snapDist = HudManager.get().getSnapDistance();
                int bx1 = draggedBounds[0] + deltaX, by1 = draggedBounds[1] + deltaY;
                int bx2 = draggedBounds[2] + deltaX, by2 = draggedBounds[3] + deltaY;
                int bcx = (bx1 + bx2) / 2, bcy = (by1 + by2) / 2;
                int bestSnapX = Integer.MAX_VALUE, snapDX = 0;
                int bestSnapY = Integer.MAX_VALUE, snapDY = 0;

                // Collect snap targets: screen edges (at margin), screen center, other elements
                List<int[]> xTargets = new ArrayList<>(); // {value, lineY1, lineY2}
                List<int[]> yTargets = new ArrayList<>(); // {value, lineX1, lineX2}
                xTargets.add(new int[]{margin, 0, scaledH});
                xTargets.add(new int[]{scaledW - margin, 0, scaledH});
                xTargets.add(new int[]{scaledW / 2, 0, scaledH});
                yTargets.add(new int[]{margin, 0, scaledW});
                yTargets.add(new int[]{scaledH - margin, 0, scaledW});
                yTargets.add(new int[]{scaledH / 2, 0, scaledW});
                for (HudElement other : getElements()) {
                    if (draggedElements.contains(other)) continue;
                    int ox = other.getX(), oy = other.getY();
                    int ow = other.getWidth(), oh = other.getHeight();
                    int ocx = ox + ow / 2, ocy = oy + oh / 2;
                    xTargets.add(new int[]{ox, oy, oy + oh});
                    xTargets.add(new int[]{ox + ow, oy, oy + oh});
                    xTargets.add(new int[]{ocx, oy, oy + oh});
                    yTargets.add(new int[]{oy, ox, ox + ow});
                    yTargets.add(new int[]{oy + oh, ox, ox + ow});
                    yTargets.add(new int[]{ocy, ox, ox + ow});
                }

                // Test X snaps: dragged left/right/center vs each target X
                for (int[] target : xTargets) {
                    int tx = target[0];
                    for (int edge : new int[]{bx1, bx2, bcx}) {
                        int diff = tx - edge;
                        int absDiff = Math.abs(diff);
                        if (absDiff <= snapDist && absDiff < bestSnapX) {
                            bestSnapX = absDiff;
                            snapDX = diff;
                        }
                    }
                }
                // Test Y snaps: dragged top/bottom/center vs each target Y
                for (int[] target : yTargets) {
                    int ty = target[0];
                    for (int edge : new int[]{by1, by2, bcy}) {
                        int diff = ty - edge;
                        int absDiff = Math.abs(diff);
                        if (absDiff <= snapDist && absDiff < bestSnapY) {
                            bestSnapY = absDiff;
                            snapDY = diff;
                        }
                    }
                }

                if (bestSnapX != Integer.MAX_VALUE) deltaX += snapDX;
                if (bestSnapY != Integer.MAX_VALUE) deltaY += snapDY;

                // Re-clamp after snap adjustment
                if (draggedBounds != null) {
                    int minShiftX2 = margin - draggedBounds[0];
                    int maxShiftX2 = scaledW - margin - draggedBounds[2];
                    int minShiftY2 = margin - draggedBounds[1];
                    int maxShiftY2 = scaledH - margin - draggedBounds[3];
                    deltaX = Math.max(minShiftX2, Math.min(deltaX, maxShiftX2));
                    deltaY = Math.max(minShiftY2, Math.min(deltaY, maxShiftY2));
                }

                // Build snap guide lines for rendering
                int fbx1 = draggedBounds[0] + deltaX, fby1 = draggedBounds[1] + deltaY;
                int fbx2 = draggedBounds[2] + deltaX, fby2 = draggedBounds[3] + deltaY;
                int fbcx = (fbx1 + fbx2) / 2, fbcy = (fby1 + fby2) / 2;
                for (int[] target : xTargets) {
                    int tx = target[0];
                    if (tx == fbx1 || tx == fbx2 || tx == fbcx) {
                        int ly1 = Math.min(target[1], fby1);
                        int ly2 = Math.max(target[2], fby2);
                        snapLinesV.add(new int[]{tx, ly1, ly2});
                    }
                }
                for (int[] target : yTargets) {
                    int ty = target[0];
                    if (ty == fby1 || ty == fby2 || ty == fbcy) {
                        int lx1 = Math.min(target[1], fbx1);
                        int lx2 = Math.max(target[2], fbx2);
                        snapLinesH.add(new int[]{ty, lx1, lx2});
                    }
                }
            }

            for (HudElement el : draggedElements) {
                int[] start = dragStartPositions.get(el);
                if (start != null) {
                    el.setPosition(start[0] + deltaX, start[1] + deltaY);
                }
            }
            applyDragCrossAlignment(scaledW, scaledH);
            return true;
        }
        if (boxSelecting) {
            boxCurrentX = mouseX;
            boxCurrentY = mouseY;
            float hs = getElementScale();
            double minX = Math.min(boxStartX, boxCurrentX) / hs;
            double minY = Math.min(boxStartY, boxCurrentY) / hs;
            double maxX = Math.max(boxStartX, boxCurrentX) / hs;
            double maxY = Math.max(boxStartY, boxCurrentY) / hs;
            updateBoxSelection(minX, minY, maxX, maxY);
            return true;
        }
        return false;
    }

    public void mouseReleased() {
        propertiesDragging = false;
        propertiesTextDragging = false;
        activeSliderLabel = null;
        activeSliderApply = null;
        cpDrag = null;
        cpControlDragRow = -1;
        if (pendingLeftClickSelection) {
            applyPendingLeftClickSelection();
        }
        if (isDragging) {
            float hs = getElementScale();
            int scaledW = (int) (screen.getScreenWidth() / hs);
            int scaledH = (int) (screen.getScreenHeight() / hs);

            // Handle list item drag: reorder / drag-in / drag-out
            if (listItemDrag && listDragGroup != null) {
                ListGroupNode targetList = listDropTarget;
                int insertIdx = listDropInsertIdx;
                if (targetList != null && targetList == listItemDragSource && insertIdx >= 0) {
                    // Reorder within the same list
                    ArrayList<GroupNode> ordered = new ArrayList<>();
                    for (Object child : getOrderedGroupChildren(targetList)) {
                        if (child instanceof GroupNode g && g != listDragGroup) ordered.add(g);
                    }
                    insertIdx = Math.min(insertIdx, ordered.size());
                    ordered.add(insertIdx, listDragGroup);
                    targetList.childGroups.clear();
                    targetList.childGroups.addAll(ordered);
                    insertIntoChildOrder(targetList, listDragGroup, insertIdx);
                } else if (targetList != null && targetList != listItemDragSource) {
                    // Drag group into a different list
                    detachGroup(listDragGroup);
                    listDragGroup.parent = targetList;
                    // Snap the dropped group to the targetList's existing origin so
                    // its stale cursor-relative position doesn't extend the list's
                    // bounds and shift every other child by the offset.
                    LinkedHashSet<HudElement> dgElements = new LinkedHashSet<>(((GroupNode) listDragGroup).getAllElements());
                    int[] tlBounds = getGroupBoundsExcluding(targetList, dgElements);
                    int[] dgBounds = getGroupBounds(listDragGroup);
                    if (tlBounds != null && dgBounds != null) {
                        moveGroupBy(listDragGroup, tlBounds[0] - dgBounds[0], tlBounds[1] - dgBounds[1], false);
                    }
                    if (insertIdx >= 0) {
                        ArrayList<GroupNode> ordered = new ArrayList<>();
                        for (Object child : getOrderedGroupChildren(targetList)) {
                            if (child instanceof GroupNode g) ordered.add(g);
                        }
                        insertIdx = Math.min(insertIdx, ordered.size());
                        ordered.add(insertIdx, listDragGroup);
                        targetList.childGroups.clear();
                        targetList.childGroups.addAll(ordered);
                    } else {
                        targetList.childGroups.add(listDragGroup);
                    }
                    insertIntoChildOrder(targetList, listDragGroup, insertIdx);
                    pruneGroups();
                } else if (targetList == null && listItemDragSource != null) {
                    // Drag group out of list to become a root group
                    listItemDragSource.childGroups.remove(listDragGroup);
                    listItemDragSource.childOrder.remove(listDragGroup);
                    listDragGroup.parent = null;
                    rootGroups.add(listDragGroup);
                    pruneGroups();
                }
            } else if (listItemDrag && draggedElements.size() == 1) {
                HudElement draggedEl = draggedElements.iterator().next();

                // Use the drop target computed during the last render frame if available;
                // fall back to hit-testing the element center.
                ListGroupNode targetList = listDropTarget;
                int insertIdx = listDropInsertIdx;
                if (targetList == null) {
                    int elCX = draggedEl.getX() + draggedEl.getWidth() / 2;
                    int elCY = draggedEl.getY() + draggedEl.getHeight() / 2;
                    targetList = findListGroupAt(elCX, elCY, draggedElements);
                    insertIdx = -1;
                }

                if (targetList != null && targetList == listItemDragSource && insertIdx >= 0) {
                    // Reorder within the same list using position-sorted order
                    ArrayList<HudElement> ordered = new ArrayList<>();
                    for (Object child : getOrderedGroupChildren(targetList)) {
                        if (child instanceof HudElement el && el != draggedEl) ordered.add(el);
                    }
                    insertIdx = Math.min(insertIdx, ordered.size());
                    ordered.add(insertIdx, draggedEl);
                    targetList.directElements.clear();
                    targetList.directElements.addAll(ordered);
                    insertIntoChildOrder(targetList, draggedEl, insertIdx);
                } else if (targetList != null && targetList != listItemDragSource) {
                    // Drag into a different list (or from free into a list)
                    if (listItemDragSource != null) {
                        listItemDragSource.directElements.remove(draggedEl);
                        listItemDragSource.childOrder.remove(draggedEl);
                    }
                    // Snap the dropped element to the targetList's existing origin so
                    // its stale cursor-relative position doesn't extend the list's
                    // bounds (which would shift every child right/down by the offset).
                    int[] tlBounds = getGroupBoundsExcluding(targetList, java.util.Set.of(draggedEl));
                    if (tlBounds != null) {
                        draggedEl.setPosition(tlBounds[0], tlBounds[1]);
                    }
                    if (insertIdx >= 0) {
                        ArrayList<HudElement> ordered = new ArrayList<>();
                        for (Object child : getOrderedGroupChildren(targetList)) {
                            if (child instanceof HudElement el) ordered.add(el);
                        }
                        insertIdx = Math.min(insertIdx, ordered.size());
                        ordered.add(insertIdx, draggedEl);
                        targetList.directElements.clear();
                        targetList.directElements.addAll(ordered);
                    } else {
                        targetList.directElements.add(draggedEl);
                    }
                    insertIntoChildOrder(targetList, draggedEl, insertIdx);
                    pruneGroups();
                } else if (targetList == null && listItemDragSource != null) {
                    // Drag out of a list to become free
                    listItemDragSource.directElements.remove(draggedEl);
                    listItemDragSource.childOrder.remove(draggedEl);
                    pruneGroups();
                }
            }

            listItemDrag = false;
            listItemDragSource = null;
            listDragGroup = null;
            listDropGhostPos = null;
            listDropTarget = null;
            listDropInsertIdx = -1;
            dragLeftSource = false;
            dragSourceBoundsAtStart = null;

            // Snapshot dragged elements, then clear drag state so the next layout
            // pass treats them as normal members of their (possibly new) parent
            // list — this reflows the target list so dropped items snap into their
            // proper slot and the source list re-packs without them.
            List<HudElement> toSave = new ArrayList<>(draggedElements);
            isDragging = false;
            draggedElements.clear();
            dragStartPositions.clear();
            applyGroupLayouts(false);

            for (HudElement el : toSave) {
                el.savePosition(scaledW, scaledH);
            }
            saveHudEditorState(false);
            snapLinesH.clear();
            snapLinesV.clear();
        }
        if (boxSelecting) {
            boxSelecting = false;
        }
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (settingsOpen && activeExcludeListLabel != null) {
            List<HudProperty> props = buildPropertyList();
            HudProperty.ExcludeList el = null;
            for (HudProperty p : props) {
                if (p.label().equals(activeExcludeListLabel) && p instanceof HudProperty.ExcludeList e) {
                    el = e; break;
                }
            }
            if (el != null) {
                int maxVisible = 12;
                int total = el.allOptions().get().size();
                int maxScroll = Math.max(0, total - maxVisible);
                excludeListScroll = Math.max(0, Math.min(maxScroll, excludeListScroll - (int) amount));
                return true;
            }
        }
        if (settingsOpen && isPropertiesTargetValid()) {
            float ps = getPropScale();
            double pmx = mouseX / ps;
            double pmy = mouseY / ps;
            Font font = screen.getFont();
            int[] body = getPropertiesBodyBounds(font);
            if (isWithin(body, pmx, pmy)) {
                int maxScroll = getPropertiesMaxScroll(font);
                if (maxScroll > 0) {
                    propertiesScroll -= Math.round(amount * 18.0f);
                    clampPropertiesScroll(font);
                    activeDropdownLabel = null;
                    activeColorPickerLabel = null;
                    activeExcludeListLabel = null;
                    activeHelpLabel = null;
                    return true;
                }
            }
        }
        if (settingsOpen && isPropertiesTargetValid() && propertiesTarget == BACKGROUND_TARGET) {
            float ps = getPropScale();
            double pmx = mouseX / ps;
            double pmy = mouseY / ps;
            var font = screen.getFont();
            int[] bounds = getPropertiesBounds(font);
            if (pmx >= bounds[0] && pmx < bounds[2] && pmy >= bounds[1] && pmy < bounds[3]) {
                // Scale row — scroll to adjust scale
                int scaleY = getPropertyYByLabel("Scale", font);
                if (scaleY >= 0 && pmy >= scaleY && pmy < scaleY + PROP_ROW_HEIGHT) {
                    float increment = HudManager.get().isFractionalScaling() ? 0.05f : 1.0f;
                    HudManager.get().setTextScale(HudManager.get().getTextScaleSetting() + (float) amount * increment);
                    return true;
                }
                // Snap distance row — scroll to adjust
                int snapY = getPropertyYByLabel("Snap Dist", font);
                if (snapY >= 0 && pmy >= snapY && pmy < snapY + PROP_ROW_HEIGHT) {
                    HudManager.get().setSnapDistance(HudManager.get().getSnapDistance() + (amount > 0 ? 1 : -1));
                    return true;
                }
                // Margin row — scroll to adjust
                int marginY = getPropertyYByLabel("Margin", font);
                if (marginY >= 0 && pmy >= marginY && pmy < marginY + PROP_ROW_HEIGHT) {
                    HudManager.get().setScreenMargin(HudManager.get().getScreenMargin() + (amount > 0 ? 1 : -1));
                    return true;
                }
            }
        }
        return false;
    }

    /** Check if a point (in scaled HUD space) is inside the bounding box of all selected elements. */
    private boolean isInsideGroupBounds(double mx, double my) {
        int[] bounds = selectionTarget instanceof GroupNode group
            ? getGroupBounds(group)
            : getSelectionBounds(selectedElements);
        return bounds != null && contains(bounds, mx, my);
    }

    private int[] getSelectionBounds(Collection<HudElement> elements) {
        if (elements.isEmpty()) {
            return null;
        }

        int x1 = Integer.MAX_VALUE;
        int y1 = Integer.MAX_VALUE;
        int x2 = Integer.MIN_VALUE;
        int y2 = Integer.MIN_VALUE;
        for (HudElement element : elements) {
            x1 = Math.min(x1, element.getX());
            y1 = Math.min(y1, element.getY());
            x2 = Math.max(x2, element.getX() + element.getWidth());
            y2 = Math.max(y2, element.getY() + element.getHeight());
        }
        return new int[]{x1, y1, x2, y2};
    }

    private int[] getGroupBounds(GroupNode group) {
        return getSelectionBounds(group.getAllElements());
    }

    private int[] getGroupBoundsExcluding(GroupNode group, Set<HudElement> excluded) {
        LinkedHashSet<HudElement> elements = new LinkedHashSet<>(group.getAllElements());
        elements.removeAll(excluded);
        return getSelectionBounds(elements);
    }

    private boolean contains(int[] bounds, double mouseX, double mouseY) {
        return mouseX >= bounds[0] && mouseX < bounds[2] && mouseY >= bounds[1] && mouseY < bounds[3];
    }

    private boolean intersects(int[] bounds, double minX, double minY, double maxX, double maxY) {
        return bounds[2] > minX && bounds[0] < maxX && bounds[3] > minY && bounds[1] < maxY;
    }

    private void drawGroupBounds(GuiGraphics graphics, List<GroupNode> groups, float hudScale, float guiScale,
                                  List<int[]> deferredSelected, boolean parentSelected) {
        for (GroupNode group : groups) {
            int[] bounds = getGroupBounds(group);
            int[] layoutBounds = (isDragging && listItemDrag && !draggedElements.isEmpty())
                    ? getGroupBoundsExcluding(group, draggedElements)
                    : bounds;
            int px = 0, py = 0, pr = 0, pb = 0;
            boolean isSelected = selectionTarget == group || parentSelected;
            if (bounds != null) {
                // Extend the drop target bounding box to encompass the ghost preview
                if (isDragging && listItemDrag && group == listDropTarget && listDropGhostPos != null && layoutBounds != null) {
                    int ghostX = listDropGhostPos[0];
                    int ghostY = listDropGhostPos[1];
                    int ghostW = 0, ghostH = 0;
                    if (listDragGroup != null) {
                        int[] db = getGroupBounds(listDragGroup);
                        if (db != null) { ghostW = db[2] - db[0]; ghostH = db[3] - db[1]; }
                    } else if (draggedElements.size() == 1) {
                        HudElement de = draggedElements.iterator().next();
                        ghostW = de.getWidth();
                        ghostH = de.getHeight();
                    }
                    layoutBounds[0] = Math.min(layoutBounds[0], ghostX);
                    layoutBounds[1] = Math.min(layoutBounds[1], ghostY);
                    layoutBounds[2] = Math.max(layoutBounds[2], ghostX + ghostW);
                    layoutBounds[3] = Math.max(layoutBounds[3], ghostY + ghostH);
                }
                // Use layoutBounds (which includes ghost extension and excludes dragged elements)
                // for the border so the list visually expands to encompass the drop preview.
                int[] borderBounds = layoutBounds != null ? layoutBounds : bounds;
                px = Math.round(borderBounds[0] * hudScale * guiScale);
                py = Math.round(borderBounds[1] * hudScale * guiScale);
                pr = Math.round(borderBounds[2] * hudScale * guiScale);
                pb = Math.round(borderBounds[3] * hudScale * guiScale);
                // Diagonal lines pattern background for groups
                {
                    List<int[]> cutouts = new ArrayList<>();
                    // Only skip dragged elements from cutouts when this group is the
                    // drag source (item being reordered out of it). When the group
                    // itself is being moved as a unit, keep all element cutouts.
                    boolean isReorderSource = isDragging && listItemDrag && group == listItemDragSource;
                    for (HudElement el : group.directElements) {
                        if (isReorderSource && draggedElements.contains(el)) continue;
                        cutouts.add(new int[]{
                            Math.round(el.getX() * hudScale * guiScale),
                            Math.round(el.getY() * hudScale * guiScale),
                            Math.round((el.getX() + el.getWidth()) * hudScale * guiScale),
                            Math.round((el.getY() + el.getHeight()) * hudScale * guiScale)
                        });
                    }
                    for (GroupNode child : group.childGroups) {
                        // Use excluding bounds only when this group is the reorder source
                        // and the child is a non-list group (to show the gap).
                        // Always use full bounds for child list cutouts to prevent
                        // opacity stacking when nested list patterns overlap during drag.
                        int[] cb = (isReorderSource && !draggedElements.isEmpty()
                                    && !(child instanceof ListGroupNode))
                                ? getGroupBoundsExcluding(child, draggedElements)
                                : getGroupBounds(child);
                        if (cb != null) {
                            cutouts.add(new int[]{
                                Math.round(cb[0] * hudScale * guiScale),
                                Math.round(cb[1] * hudScale * guiScale),
                                Math.round(cb[2] * hudScale * guiScale),
                                Math.round(cb[3] * hudScale * guiScale)
                            });
                        }
                    }
                    int patColor = isSelected ? EDITOR_BORDER_SELECTED : GROUP_BORDER_DEFAULT;
                    drawListDiagonalPattern(graphics, px, py, pr, pb, patColor, cutouts, guiScale);
                }
                if (isSelected) {
                    // Defer selected borders so they render on top of everything
                    deferredSelected.add(new int[]{px, py, pr - px, pb - py});
                } else {
                    drawRect1px(graphics, px, py, pr - px, pb - py, GROUP_BORDER_DEFAULT);
                }
            }
            drawGroupBounds(graphics, group.childGroups, hudScale, guiScale, deferredSelected, isSelected);
            // Expand-anchor debug marker for list groups — drawn after child groups so it's always on top
            if (bounds != null && group instanceof ListGroupNode listGroup) {
                int screenW = (int) (screen.getScreenWidth() / hudScale);
                int screenH = (int) (screen.getScreenHeight() / hudScale);
                HudElement.ExpandAnchorX eax = listGroup.expandAnchorX;
                if (eax == HudElement.ExpandAnchorX.AUTO) {
                    int bcx = (bounds[0] + bounds[2]) / 2;
                    if (bcx < screenW / 3) eax = HudElement.ExpandAnchorX.LEFT;
                    else if (bcx > 2 * screenW / 3) eax = HudElement.ExpandAnchorX.RIGHT;
                    else eax = HudElement.ExpandAnchorX.CENTER;
                }
                HudElement.ExpandAnchorY eay = listGroup.expandAnchorY;
                if (eay == HudElement.ExpandAnchorY.AUTO) {
                    int bcy = (bounds[1] + bounds[3]) / 2;
                    if (bcy < screenH / 3) eay = HudElement.ExpandAnchorY.TOP;
                    else if (bcy > 2 * screenH / 3) eay = HudElement.ExpandAnchorY.BOTTOM;
                    else eay = HudElement.ExpandAnchorY.CENTER;
                }
                int markX = switch (eax) {
                    case LEFT   -> px;
                    case CENTER -> px + (pr - px) / 2 - 1;
                    case RIGHT  -> pr - 3;
                    default     -> px;
                };
                int markY = switch (eay) {
                    case TOP    -> py;
                    case CENTER -> py + (pb - py) / 2 - 1;
                    case BOTTOM -> pb - 3;
                    default     -> py;
                };
                graphics.fill(markX, markY, markX + 3, markY + 3, 0xFFFF0000);
            }
        }
    }

    // ─── Editor rendering ───

    public void render(GuiGraphics graphics) {
        int w = screen.getScreenWidth();
        int h = screen.getScreenHeight();
        double guiScale = screen.getMinecraft().getWindow().getGuiScale();

        // Two vertical guides (at 1/3 and 2/3 width) – full height
        drawDashedVerticalLine(graphics, w / 3.0, 0, h, guiScale, GRID_COLOR);
        drawDashedVerticalLine(graphics, 2.0 * w / 3.0, 0, h, guiScale, GRID_COLOR);

        // Two horizontal guides (at 1/3 and 2/3 height) – full width
        drawDashedHorizontalLine(graphics, 0, h / 3.0, w, guiScale, GRID_COLOR);
        drawDashedHorizontalLine(graphics, 0, 2.0 * h / 3.0, w, guiScale, GRID_COLOR);

        // ─── HUD elements (content) ───
        var font = screen.getFont();
        float hs = getElementScale();
        int scaledW = (int) (w / hs);
        int scaledH = (int) (h / hs);
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(hs, hs);
        for (HudElement element : getElements()) {
            if (!isDragging || !draggedElements.contains(element)) {
                element.resolve(scaledW, scaledH);
            }
            element.updateEditorSize(font);
        }
        listDropGhostPos = null;

        // Compute drop target info BEFORE layout so applyGroupLayout can reserve a gap
        ListGroupNode prevDropTarget = listDropTarget;
        listDropTarget = null;
        listDropInsertIdx = -1;
        if (isDragging && listItemDrag) {
            // Use mouse cursor position (in HUD-scaled space) for target list detection.
            // This prevents large dragged groups from failing detection when their center
            // is outside the target list's bounds.
            var mc = screen.getMinecraft();
            double rawMouseX = mc.mouseHandler.xpos() * (double) w / mc.getWindow().getScreenWidth();
            double rawMouseY = mc.mouseHandler.ypos() * (double) h / mc.getWindow().getScreenHeight();
            int mouseCX = (int) (rawMouseX / hs);
            int mouseCY = (int) (rawMouseY / hs);

            // Compute center of the dragged item for insertion index calculation
            int elCX, elCY;
            if (listDragGroup != null) {
                int[] db = getGroupBounds(listDragGroup);
                if (db != null) {
                    elCX = (db[0] + db[2]) / 2;
                    elCY = (db[1] + db[3]) / 2;
                } else {
                    elCX = elCY = 0;
                }
            } else if (draggedElements.size() == 1) {
                HudElement draggedEl = draggedElements.iterator().next();
                elCX = draggedEl.getX() + draggedEl.getWidth() / 2;
                elCY = draggedEl.getY() + draggedEl.getHeight() / 2;
            } else {
                elCX = elCY = 0;
            }
            // Latch dragLeftSource once the CURSOR leaves the source list's snapshot
            // bounds. Using cursor (not the dragged element's bbox) fires the latch
            // immediately when the user drags out — the bbox-overlap test lags behind
            // because the source list's drop-ghost extension keeps growing its bounds
            // toward the cursor, creating a flicker. Once latched, the source list is
            // excluded from drop-target eligibility and treats the dragged item as detached.
            if (!dragLeftSource && listItemDragSource != null) {
                int[] srcBounds = dragSourceBoundsAtStart != null
                        ? dragSourceBoundsAtStart
                        : getGroupBoundsExcluding(listItemDragSource, draggedElements);
                if (srcBounds != null) {
                    boolean cursorInside = mouseCX >= srcBounds[0] && mouseCX < srcBounds[2]
                                        && mouseCY >= srcBounds[1] && mouseCY < srcBounds[3];
                    if (!cursorInside) dragLeftSource = true;
                }
            }
            ListGroupNode targetList = findListGroupAt(mouseCX, mouseCY, draggedElements);
            if (dragLeftSource && targetList == listItemDragSource) targetList = null;
            // If detection missed but cursor is still near the previous drop target,
            // keep it so the list doesn't flicker when the cursor slides past an edge
            // (e.g. dropping at the first or last position).
            if (targetList == null && prevDropTarget != null
                    && !(dragLeftSource && prevDropTarget == listItemDragSource)) {
                int[] prevBounds = getGroupBoundsExcluding(prevDropTarget, draggedElements);
                if (prevBounds != null) {
                    float pts = HudManager.get().getTextScale();
                    int margin = Math.round((prevDropTarget.listGap + 1) * pts);
                    if (prevDropTarget.horizontal) {
                        prevBounds[0] -= margin; prevBounds[2] += margin;
                    } else {
                        prevBounds[1] -= margin; prevBounds[3] += margin;
                    }
                    if (contains(prevBounds, mouseCX, mouseCY)) {
                        targetList = prevDropTarget;
                    }
                }
            }
            // Don't allow dropping a group into itself or one of its descendants
            if (listDragGroup != null && targetList != null && targetList != listItemDragSource) {
                // Check targetList isn't the dragged group itself or inside it
                GroupNode walk = targetList;
                while (walk != null) {
                    if (walk == listDragGroup) { targetList = null; break; }
                    walk = walk.parent;
                }
            }
            if (targetList != null) {
                boolean horiz = targetList.horizontal;
                List<Object> children = getOrderedGroupChildren(targetList);
                float ts = HudManager.get().getTextScale();
                int scaledGap = Math.round((targetList.listGap + 1) * ts);
                int insertIdx = 0;
                int nonDragIdx = 0;
                int elCenter = horiz ? elCX : elCY;

                // Find the first non-dragged child's position as origin, then compute
                // synthetic midpoints by accumulating sizes + gaps from that origin.
                // This is immune to gap reservation shifts from the previous frame.
                Integer origin = null;
                for (Object child : children) {
                    if (child == listDragGroup || (listDragGroup == null && draggedElements.size() == 1 && child == draggedElements.iterator().next())) continue;
                    origin = horiz ? getChildLeft(child) : getChildTop(child);
                    break;
                }

                if (origin != null) {
                    int current = origin;
                    for (Object child : children) {
                        if (child == listDragGroup || (listDragGroup == null && draggedElements.size() == 1 && child == draggedElements.iterator().next())) continue;
                        int childSize;
                        if (child instanceof HudElement el) {
                            childSize = Math.round((horiz ? el.getWidth() : el.getHeight()) * ts);
                        } else {
                            childSize = horiz ? getChildWidth(child) : getChildHeight(child);
                        }
                        int mid = current + childSize / 2;
                        if (elCenter >= mid) {
                            insertIdx = nonDragIdx + 1;
                        }
                        current += childSize + scaledGap;
                        nonDragIdx++;
                    }
                }

                listDropTarget = targetList;
                listDropInsertIdx = insertIdx;
            }
        }

        // Capture positions before layout so we can detect alignment changes during drag
        Map<HudElement, int[]> preDragLayoutPos = null;
        if (isDragging && !listItemDrag && !dragStartPositions.isEmpty()) {
            preDragLayoutPos = new HashMap<>();
            for (HudElement el : draggedElements) {
                preDragLayoutPos.put(el, new int[]{el.getX(), el.getY()});
            }
        }

        applyGroupLayouts(false);

        // After layout adjusts nested list alignment during drag, update drag start
        // positions so the next mouseDragged doesn't revert the alignment change.
        if (preDragLayoutPos != null) {
            for (HudElement el : draggedElements) {
                int[] start = dragStartPositions.get(el);
                int[] pre = preDragLayoutPos.get(el);
                if (start != null && pre != null) {
                    int dx = el.getX() - pre[0];
                    int dy = el.getY() - pre[1];
                    if (dx != 0 || dy != 0) {
                        start[0] += dx;
                        start[1] += dy;
                    }
                }
            }
        }

        // ─── Debug: POST-LAYOUT ───
        if (editorDebugFrames < EDITOR_DEBUG_MAX) {
            HackwareClient.LOGGER.info("[Editor-Debug] ═══ FRAME {} POST-LAYOUT ═══", editorDebugFrames);
            for (GroupNode g : rootGroups) logEditorGroupTree(g, "  ");
            editorDebugFrames++;
        }

        // Compute ghost preview position from the gap that applyGroupLayout reserved
        if (listDropTarget != null && isDragging && (draggedElements.size() == 1 || listDragGroup != null)) {
            boolean horiz = listDropTarget.horizontal;
            float ts = HudManager.get().getTextScale();
            int scaledGap = Math.round((listDropTarget.listGap + 1) * ts);
            int[] groupBounds = getGroupBoundsExcluding(listDropTarget, draggedElements);
            if (groupBounds != null) {
                List<Object> children = getOrderedGroupChildren(listDropTarget);
                // Build a list of non-drag children positions (post-layout)
                List<int[]> nonDragPositions = new ArrayList<>(); // {start, end} on main axis
                for (Object child : children) {
                    if (child == listDragGroup || (listDragGroup == null && draggedElements.size() == 1 && child == draggedElements.iterator().next())) continue;
                    int start = horiz ? getChildLeft(child) : getChildTop(child);
                    int size = horiz ? getChildWidth(child) : getChildHeight(child);
                    nonDragPositions.add(new int[]{start, start + size});
                }

                int gapStart;
                if (listDropInsertIdx <= 0 && !nonDragPositions.isEmpty()) {
                    // Inserting before the first child: ghost goes at start of gap
                    int firstChildStart = nonDragPositions.getFirst()[0];
                    int gapSize = 0;
                    if (listDragGroup != null) {
                        int[] db = getGroupBounds(listDragGroup);
                        gapSize = db != null ? (horiz ? (db[2] - db[0]) : (db[3] - db[1])) : 0;
                    } else if (draggedElements.size() == 1) {
                        HudElement de = draggedElements.iterator().next();
                        gapSize = horiz ? de.getWidth() : de.getHeight();
                    }
                    gapStart = firstChildStart - scaledGap - gapSize;
                } else if (listDropInsertIdx >= nonDragPositions.size()) {
                    // Inserting after the last child
                    if (!nonDragPositions.isEmpty()) {
                        gapStart = nonDragPositions.getLast()[1] + scaledGap;
                    } else {
                        gapStart = horiz ? groupBounds[0] : groupBounds[1];
                    }
                } else {
                    // Inserting between children: place after the preceding child
                    gapStart = nonDragPositions.get(listDropInsertIdx - 1)[1] + scaledGap;
                }
                if (listDragGroup != null) {
                    // Ghost for a dragged child group: compute cross-axis alignment
                    int[] dragBounds = getGroupBounds(listDragGroup);
                    ListAlign crossAlign = horiz ? listDropTarget.vAlign : listDropTarget.hAlign;
                    int crossStart = horiz ? groupBounds[1] : groupBounds[0];
                    int crossSize = horiz
                            ? (groupBounds[3] - groupBounds[1])
                            : (groupBounds[2] - groupBounds[0]);
                    int groupCross = 0;
                    if (dragBounds != null) {
                        groupCross = horiz ? (dragBounds[3] - dragBounds[1]) : (dragBounds[2] - dragBounds[0]);
                    }
                    int crossPos = alignedCrossPos(crossAlign, crossStart, crossSize, groupCross);
                    if (horiz) {
                        listDropGhostPos = new int[]{gapStart, crossPos};
                    } else {
                        listDropGhostPos = new int[]{crossPos, gapStart};
                    }
                } else {
                    HudElement draggedEl = draggedElements.iterator().next();
                    // Cross-axis position: match the list's alignment
                    ListAlign crossAlign = horiz ? listDropTarget.vAlign : listDropTarget.hAlign;
                    int crossStart = horiz ? groupBounds[1] : groupBounds[0];
                    int crossSize = horiz
                            ? (groupBounds[3] - groupBounds[1])
                            : (groupBounds[2] - groupBounds[0]);
                    int elCross = horiz ? draggedEl.getHeight() : draggedEl.getWidth();
                    int crossPos = alignedCrossPos(crossAlign, crossStart, crossSize, elCross);
                    if (horiz) {
                        listDropGhostPos = new int[]{gapStart, crossPos};
                    } else {
                        listDropGhostPos = new int[]{crossPos, gapStart};
                    }
                }
            }
        }

        Map<String, int[]> groupInfoMap = collectListMemberGroupInfo(scaledW, scaledH);
        for (HudElement element : getElements()) {
            boolean conditionsMet = element.areConditionsMet();
            float alpha = conditionsMet ? 1.0f : 0.5f;
            if (isDragging && listItemDrag && draggedElements.contains(element)) {
                // Dragged copy stays at full opacity; ghost at drop target is transparent
            }
            int[] info = groupInfoMap.get(element.getId());
            if (info != null) {
                element.setClampSides(info[0]==1, info[1]==1, info[2]==1, info[3]==1);
                element.setExpandOverrides(intToExpandX(info[4]), intToExpandY(info[5]));
            }
            element.setEditorAlpha(alpha);
            element.renderEditor(graphics, font, getTextScale());
            element.setEditorAlpha(1.0f);
            if (info != null) {
                element.resetClampSides();
                element.clearExpandOverrides();
            }

            // Render ghost preview at the drop position (single element drag)
            if (listDropGhostPos != null && isDragging && listItemDrag && listDragGroup == null && draggedElements.contains(element)) {
                int origX = element.getX(), origY = element.getY();
                element.setPosition(listDropGhostPos[0], listDropGhostPos[1]);
                element.setEditorAlpha(0.35f);
                element.renderEditor(graphics, font, getTextScale());
                element.setEditorAlpha(1.0f);
                element.setPosition(origX, origY);
            }
        }

        // Render ghost preview for dragged child group
        if (listDropGhostPos != null && isDragging && listItemDrag && listDragGroup != null && listDropTarget != null) {
            int[] dragBounds = getGroupBounds(listDragGroup);
            if (dragBounds != null) {
                boolean horiz = listDropTarget.horizontal;
                int offsetMain = horiz
                        ? listDropGhostPos[0] - dragBounds[0]
                        : listDropGhostPos[1] - dragBounds[1];
                int offsetCross = horiz
                        ? listDropGhostPos[1] - dragBounds[1]
                        : listDropGhostPos[0] - dragBounds[0];
                for (HudElement element : listDragGroup.getAllElements()) {
                    int origX = element.getX(), origY = element.getY();
                    if (horiz) {
                        element.setPosition(origX + offsetMain, origY + offsetCross);
                    } else {
                        element.setPosition(origX + offsetCross, origY + offsetMain);
                    }
                    element.setEditorAlpha(0.35f);
                    element.renderEditor(graphics, font, getTextScale());
                    element.setEditorAlpha(1.0f);
                    element.setPosition(origX, origY);
                }
            }
        }
        pose.popMatrix();

        // ─── 1px borders (physical pixel space) ───
        float sf = (float) guiScale;
        float d = 1.0f / sf;
        pose.pushMatrix();
        pose.scale(d, d);

        // Group bounds first so element selection outlines render on top
        List<int[]> deferredSelectedGroups = new ArrayList<>();
        drawGroupBounds(graphics, rootGroups, hs, sf, deferredSelectedGroups, false);

        // Collect elements that are children of the selected group (for selected-state propagation)
        Set<HudElement> selectedGroupElements = Collections.emptySet();
        if (selectionTarget instanceof GroupNode selectedGroup) {
            selectedGroupElements = selectedGroup.getAllElements();
        }

        // Per-element borders
        for (HudElement element : getElements()) {
            boolean selected = selectionTarget instanceof HudElement selectedElement
                ? element == selectedElement
                : selectedGroupElements.contains(element)
                    || (selectionTarget == null && selectedElements.contains(element));
            int bc = selected ? EDITOR_BORDER_SELECTED : EDITOR_BORDER_DEFAULT;
            if (!element.areConditionsMet()) {
                int a = ((bc >>> 24) & 0xFF) / 2;
                bc = (a << 24) | (bc & 0x00FFFFFF);
            }
            int px = Math.round(element.getX() * hs * sf);
            int py = Math.round(element.getY() * hs * sf);
            int pw = Math.round(element.getWidth() * hs * sf);
            int ph = Math.round(element.getHeight() * hs * sf);
            drawRect1px(graphics, px, py, pw, ph, bc);

            // Expand-anchor debug marker (red 3×3 square at the anchor corner) — only for standalone elements
            if (!(findDirectParentGroup(element) instanceof ListGroupNode)) {
                int screenW = (int) (screen.getScreenWidth() / hs);
                int screenH = (int) (screen.getScreenHeight() / hs);
                var eax = element.resolvedExpandX(screenW);
                var eay = element.resolvedExpandY(screenH);
                int markX = switch (eax) {
                    case LEFT   -> px;
                    case CENTER -> px + pw / 2 - 1;
                    case RIGHT  -> px + pw - 3;
                    default     -> px; // AUTO already resolved
                };
                int markY = switch (eay) {
                    case TOP    -> py;
                    case CENTER -> py + ph / 2 - 1;
                    case BOTTOM -> py + ph - 3;
                    default     -> py;
                };
                graphics.fill(markX, markY, markX + 3, markY + 3, 0xFFFF0000);
            }
        }

        // Draw selected group borders on top of both child group and element borders
        for (int[] r : deferredSelectedGroups) {
            drawRect1px(graphics, r[0], r[1], r[2], r[3], EDITOR_BORDER_SELECTED);
        }

        if (selectionTarget == null && selectedElements.size() > 1) {
            int[] selectedBounds = getSelectionBounds(selectedElements);
            if (selectedBounds != null) {
                int gx1 = Math.round(selectedBounds[0] * hs * sf);
                int gy1 = Math.round(selectedBounds[1] * hs * sf);
                int gx2 = Math.round(selectedBounds[2] * hs * sf);
                int gy2 = Math.round(selectedBounds[3] * hs * sf);
                drawRect1px(graphics, gx1, gy1, gx2 - gx1, gy2 - gy1, EDITOR_BORDER_SELECTED);
            }
        }

        // Box selection rectangle
        if (boxSelecting) {
            int bx1 = Math.round((float) Math.min(boxStartX, boxCurrentX) * sf);
            int by1 = Math.round((float) Math.min(boxStartY, boxCurrentY) * sf);
            int bx2 = Math.round((float) Math.max(boxStartX, boxCurrentX) * sf);
            int by2 = Math.round((float) Math.max(boxStartY, boxCurrentY) * sf);
            graphics.fill(bx1, by1, bx2, by2, SEL_BOX_FILL);
            drawRect1px(graphics, bx1, by1, bx2 - bx1, by2 - by1, SEL_BOX_BORDER);
        }

        // Snap guide lines
        if (isDragging) {
            for (int[] line : snapLinesV) { // {x, y1, y2}
                int lx = Math.round(line[0] * hs * sf);
                int ly1 = Math.round(line[1] * hs * sf);
                int ly2 = Math.round(line[2] * hs * sf);
                graphics.fill(lx, ly1, lx + 1, ly2, SNAP_LINE_COLOR);
            }
            for (int[] line : snapLinesH) { // {y, x1, x2}
                int ly = Math.round(line[0] * hs * sf);
                int lx1 = Math.round(line[1] * hs * sf);
                int lx2 = Math.round(line[2] * hs * sf);
                graphics.fill(lx1, ly, lx2, ly + 1, SNAP_LINE_COLOR);
            }
        }

        pose.popMatrix();

        // ─── Context menu ───
        if (contextMenuOpen) {
            renderContextMenu(graphics, font);
        }

        if (settingsOpen && isPropertiesTargetValid()) {
            renderPropertiesWindow(graphics, font);
        }
    }

    private void renderPropertiesWindow(GuiGraphics graphics, Font font) {
        long now = System.nanoTime();
        float deltaMs = lastRenderNanos == 0 ? 16f : (now - lastRenderNanos) / 1_000_000f;
        lastRenderNanos = now;
        float ps = getPropScale();
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(ps, ps);

        int[] bounds = getPropertiesBounds(font);
        int[] closeBounds = getPropertiesCloseBounds(font);
        int rawMX = (int) (screen.getMinecraft().mouseHandler.xpos() * screen.getScreenWidth() / screen.getMinecraft().getWindow().getWidth());
        int rawMY = (int) (screen.getMinecraft().mouseHandler.ypos() * screen.getScreenHeight() / screen.getMinecraft().getWindow().getHeight());
        double mouseX = rawMX / ps;
        double mouseY = rawMY / ps;

        int x1 = bounds[0], y1 = bounds[1], x2 = bounds[2], y2 = bounds[3];

        // ── Background ──
        fillRoundedRect(graphics, x1 + 3, y1 + 4, x2 + 3, y2 + 4, 7, PROP_SHADOW);
        fillRoundedRect(graphics, x1, y1, x2, y2, 7, PROP_BG);
        graphics.fill(x1, y1 + 7, x2, y2 - 7, PROP_BG);
        graphics.fill(x1 + 7, y1, x2 - 7, y2, PROP_BG);
        graphics.fill(x1, y1 + PROP_HEADER_HEIGHT, x1 + 2, y2 - 1, PROP_ACCENT_DIM);

        // ── Header ──
        fillRoundedRect(graphics, x1, y1, x2, y1 + PROP_HEADER_HEIGHT, 7, PROP_HEADER_BG);
        graphics.fill(x1, y1 + PROP_HEADER_HEIGHT - 7, x2, y1 + PROP_HEADER_HEIGHT, PROP_HEADER_BG);
        graphics.fill(x1 + PROP_PAD, y1 + PROP_HEADER_HEIGHT - 2, x2 - PROP_PAD, y1 + PROP_HEADER_HEIGHT, PROP_ACCENT);
        graphics.fillGradient(x1 + 2, y1 + 1, x2 - 2, y1 + PROP_HEADER_HEIGHT - 2, 0x35FF0080, 0x00101010);

        // Title — vertically centered in header (MC font has ~1px internal top padding)
        int titleY = y1 + (PROP_HEADER_HEIGHT - font.lineHeight) / 2 + 1;
        graphics.drawString(font, getPropertiesTitle(), x1 + PROP_PAD + 2, titleY, PROP_VALUE_COL, false);

        // Close button
        boolean closeHover = isWithin(closeBounds, mouseX, mouseY);
        if (closeHover) {
            fillRoundedRect(graphics, closeBounds[0] + 3, closeBounds[1] + 4, closeBounds[2] - 4, closeBounds[3] - 4, 4, PROP_BUTTON_HOVER);
        }
        String closeIcon = "x";
        int closeIconW = font.width(closeIcon);
        int cbW = closeBounds[2] - closeBounds[0];
        int cbH = closeBounds[3] - closeBounds[1];
        int closeX = closeBounds[0] + (cbW - closeIconW) / 2;
        int closeY = closeBounds[1] + (cbH - font.lineHeight) / 2 + 1;
        pose.pushMatrix();
        pose.translate(0.5f, -0.5f);
        graphics.drawString(font, closeIcon, closeX, closeY,
                closeHover ? 0xFFFFFFFF : 0xFFAAAAAA, false);
        pose.popMatrix();

        pose.popMatrix();

        // ── 0.5px physical-pixel border ──
        double guiScale = screen.getMinecraft().getWindow().getGuiScale();
        var borderPose = graphics.pose();
        borderPose.pushMatrix();
        float invGui = 1.0f / (float) guiScale;
        borderPose.scale(invGui, invGui);
        int px1 = (int) Math.floor(x1 * ps * guiScale);
        int py1 = (int) Math.floor(y1 * ps * guiScale);
        int px2 = (int) Math.ceil(x2 * ps * guiScale);
        int py2 = (int) Math.ceil(y2 * ps * guiScale);
        graphics.fill(px1, py1, px2, py1 + 1, PROP_BORDER);
        graphics.fill(px1, py2 - 1, px2, py2, PROP_BORDER);
        graphics.fill(px1, py1, px1 + 1, py2, PROP_BORDER);
        graphics.fill(px2 - 1, py1, px2, py2, PROP_BORDER);
        borderPose.popMatrix();

        // Re-enter panelScale space for property rows
        pose.pushMatrix();
        pose.scale(ps, ps);

        int[] bodyBounds = getPropertiesBodyBounds(font);
        screen.enablePanelScissor(graphics, bodyBounds[0], bodyBounds[1], bodyBounds[2], bodyBounds[3]);

        // ── Property rows (generic) ──
        {
            List<HudProperty> props = buildPropertyList();
            int propY = getPropertiesBodyStartY(font);
            for (int pi = 0; pi < props.size(); pi++) {
                renderPropertyAtY(graphics, font, props.get(pi), propY, mouseX, mouseY, deltaMs);
                propY += getPropertyHeight(props.get(pi), font);
                if (pi < props.size() - 1) propY += PROP_ROW_GAP;
            }
        }
        if (propertiesTarget instanceof HudElement element) {
            renderConditionsSection(graphics, font, element, mouseX, mouseY);
        }
        graphics.disableScissor();

        renderPropertiesScrollbar(graphics, font, bounds);

        // ── Modal overlays (dropdown / color picker) — rendered on top ──
        renderPropertyModals(graphics, font, mouseX, mouseY, deltaMs);
        renderTextHelpPopup(graphics, font, mouseX, mouseY);

        pose.popMatrix();
    }

    private void renderPropertiesScrollbar(GuiGraphics graphics, Font font, int[] bounds) {
        int maxScroll = getPropertiesMaxScroll(font);
        if (maxScroll <= 0) return;

        int[] body = getPropertiesBodyBounds(font);
        int trackX = bounds[2] - PROP_SCROLLBAR_W - 2;
        int trackTop = body[1] + 2;
        int trackBottom = body[3] - 2;
        int trackH = Math.max(1, trackBottom - trackTop);
        int thumbH = Math.max(12, trackH * getPropertiesBodyViewportHeight(font) / Math.max(1, getPropertiesBodyContentHeight(font)));
        int thumbY = trackTop + Math.round((trackH - thumbH) * (propertiesScroll / (float) maxScroll));
        fillRoundedRect(graphics, trackX, trackTop, trackX + PROP_SCROLLBAR_W, trackBottom, 2, 0x30101010);
        fillRoundedRect(graphics, trackX, thumbY, trackX + PROP_SCROLLBAR_W, thumbY + thumbH, 2, PROP_ACCENT_DIM);
    }

    /**
     * Compute the Y position where the conditions section starts (in panelScale-space).
     * Uses the declarative property list to compute total height.
     */
    private int getConditionsSectionY(Font font) {
        return getPropertiesBodyStartY(font) + getPropertyListHeight(font);
    }

    /** Render the conditions section below properties for any HudElement. */
    private void renderConditionsSection(GuiGraphics graphics, Font font, HudElement element, double mouseX, double mouseY) {
        int[] bounds = getPropertiesBounds(font);
        int left = bounds[0] + PROP_PAD;
        int right = bounds[2] - PROP_PAD;
        int y = getConditionsSectionY(font) + PROP_SECTION_GAP;

        // Section label
        int midY = y + font.lineHeight / 2 + 4;
        graphics.fill(left, midY, right, midY + 1, PROP_DIVIDER);
        graphics.fill(left, y + 1, left + font.width("CONDITIONS") + 8, y + font.lineHeight + 5, PROP_BG);
        graphics.drawString(font, "CONDITIONS", left + 4, y + 4, PROP_ACCENT, false);
        y += font.lineHeight + 8;

        // Each existing condition as a row
        List<HudElement.VisibilityCondition> conditions = element.getConditions();
        int condRowH = font.lineHeight + 4;
        for (int i = 0; i < conditions.size(); i++) {
            HudElement.VisibilityCondition cond = conditions.get(i);
            String label = cond.type().getLabel();
            if (cond.value() != null && !cond.value().isEmpty()) {
                label += ": " + cond.value();
            }
            boolean rowHover = mouseX >= left && mouseX < right && mouseY >= y && mouseY < y + condRowH;
            fillRoundedRect(graphics, left, y, right, y + condRowH, 4, rowHover ? PROP_CARD_HOVER : PROP_CARD_BG);
            int textY = y + 2;
            graphics.drawString(font, label, left + 5, textY, PROP_VALUE_COL, false);

            // Remove "×" button on the right
            int btnSize = font.lineHeight + 2;
            int btnX = right - btnSize;
            int[] removeBounds = {btnX, y, right, y + condRowH};
            boolean removeHover = isWithin(removeBounds, mouseX, mouseY);
            fillRoundedRect(graphics, removeBounds[0], removeBounds[1] + 2, removeBounds[2], removeBounds[3] - 2,
                    3, removeHover ? PROP_BUTTON_HOVER : PROP_BUTTON_BG);
            int xCharW = font.width("\u00D7");
            graphics.drawString(font, "\u00D7", btnX + (btnSize - xCharW) / 2, textY,
                    removeHover ? 0xFFFFFFFF : PROP_VALUE_COL, false);

            y += condRowH;
        }

        // "+ Add" button
        int addBtnH = font.lineHeight + 6;
        int[] addBounds = {left, y, right, y + addBtnH};
        boolean addHover = isWithin(addBounds, mouseX, mouseY);
        fillRoundedRect(graphics, addBounds[0], addBounds[1], addBounds[2], addBounds[3],
            4, addHover ? PROP_BUTTON_HOVER : PROP_BUTTON_BG);
        String addLabel = "+ Add Condition";
        int addLabelW = font.width(addLabel);
        graphics.drawString(font, addLabel, left + (right - left - addLabelW) / 2,
                y + (addBtnH - font.lineHeight) / 2, addHover ? 0xFFFFFFFF : PROP_VALUE_COL, false);
        y += addBtnH;

        // Condition type picker dropdown (if open)
        if (conditionPickerOpen) {
            HudElement.ConditionType[] types = HudElement.ConditionType.values();
            int itemH = font.lineHeight + 4;
            int pickerY = y + 2;
            for (int i = 0; i < types.length; i++) {
                int iy = pickerY + i * itemH;
                int[] itemBounds = {left, iy, right, iy + itemH};
                boolean itemHover = isWithin(itemBounds, mouseX, mouseY);
                fillRoundedRect(graphics, itemBounds[0], itemBounds[1], itemBounds[2], itemBounds[3],
                    3, itemHover ? PROP_BUTTON_HOVER : PROP_FIELD_BG);
                graphics.drawString(font, types[i].getLabel(), left + 4, iy + 2,
                        itemHover ? 0xFFFFFFFF : PROP_VALUE_COL, false);
            }
        }

        // Condition value input field (if editing value for KEY_HELD / MODULE_ENABLED / MODULE_DISABLED)
        if (conditionValueEditing && pendingConditionType != null) {
            int fieldY = y + 2;
            if (conditionPickerOpen) {
                // Should not happen, but just in case
                fieldY += HudElement.ConditionType.values().length * (font.lineHeight + 4) + 2;
            }
            int[] vf = {left, fieldY, right, fieldY + PROP_TEXT_FIELD_HEIGHT};
            graphics.fill(vf[0], vf[1], vf[2], vf[3], PROP_FIELD_BG);
            int vfBorder = PROP_ACCENT;
            graphics.fill(vf[0], vf[1], vf[2], vf[1] + 1, vfBorder);
            graphics.fill(vf[0], vf[3] - 1, vf[2], vf[3], vfBorder);
            graphics.fill(vf[0], vf[1], vf[0] + 1, vf[3], vfBorder);
            graphics.fill(vf[2] - 1, vf[1], vf[2], vf[3], vfBorder);
            int textPad = 4;
            int textY = vf[1] + (PROP_TEXT_FIELD_HEIGHT - font.lineHeight) / 2;
            String valText = conditionValueBuffer.toString();
            // Placeholder
            if (valText.isEmpty()) {
                String placeholder = switch (pendingConditionType) {
                    case KEY_HELD -> "Key name (e.g. H, LEFT_SHIFT)";
                    case MODULE_ENABLED, MODULE_DISABLED -> "Module name";
                    case CUSTOM -> "e.g. player.isFlying == true";
                    default -> "";
                };
                graphics.drawString(font, placeholder, vf[0] + textPad, textY, 0xFF555555, false);
            } else {
                drawHighlightedExpression(graphics, font, valText, vf[0] + textPad, textY);
            }
            // Cursor
            if (!valText.isEmpty() || (System.currentTimeMillis() / 500) % 2 == 0) {
                String beforeCursor = valText.substring(0, Math.min(conditionValueCursor, valText.length()));
                int cursorX = vf[0] + textPad + font.width(beforeCursor);
                if ((System.currentTimeMillis() / 500) % 2 == 0) {
                    graphics.fill(cursorX, vf[1] + 3, cursorX + 1, vf[3] - 3, PROP_ACCENT);
                }
            }
        }
    }

    // ── Syntax highlighting colors ──
    private static final int HL_BRACKET = 0xFFFFD700;   // gold for { } ( )
    private static final int HL_FUNC    = 0xFFA6E22E;   // green for function names
    private static final int HL_VAR     = 0xFF66D9EF;   // light blue for variables
    private static final int HL_OP      = 0xFFF92672;   // pink for operators
    private static final int HL_LITERAL = 0xFFE6DB74;   // yellow for literals

    /**
     * Draw template text with syntax highlighting for {variable} and {func(variable)} patterns.
     */
    private void drawHighlightedTemplate(GuiGraphics graphics, Font font, String text, int x, int y) {
        int i = 0;
        int drawX = x;
        while (i < text.length()) {
            int open = text.indexOf('{', i);
            if (open < 0) {
                graphics.drawString(font, text.substring(i), drawX, y, PROP_VALUE_COL, false);
                break;
            }
            if (open > i) {
                String before = text.substring(i, open);
                graphics.drawString(font, before, drawX, y, PROP_VALUE_COL, false);
                drawX += font.width(before);
            }
            int close = text.indexOf('}', open);
            if (close < 0) {
                graphics.drawString(font, text.substring(open), drawX, y, PROP_VALUE_COL, false);
                break;
            }
            String inner = text.substring(open + 1, close);
            graphics.drawString(font, "{", drawX, y, HL_BRACKET, false);
            drawX += font.width("{");
            int paren = inner.indexOf('(');
            if (paren > 0 && inner.endsWith(")")) {
                String funcName = inner.substring(0, paren);
                String arg = inner.substring(paren + 1, inner.length() - 1);
                graphics.drawString(font, funcName, drawX, y, HL_FUNC, false);
                drawX += font.width(funcName);
                graphics.drawString(font, "(", drawX, y, HL_BRACKET, false);
                drawX += font.width("(");
                graphics.drawString(font, arg, drawX, y, HL_VAR, false);
                drawX += font.width(arg);
                graphics.drawString(font, ")", drawX, y, HL_BRACKET, false);
                drawX += font.width(")");
            } else {
                graphics.drawString(font, inner, drawX, y, HL_VAR, false);
                drawX += font.width(inner);
            }
            graphics.drawString(font, "}", drawX, y, HL_BRACKET, false);
            drawX += font.width("}");
            i = close + 1;
        }
    }

    /**
     * Draw a condition expression with syntax highlighting for variable, operator, and literal.
     */
    private void drawHighlightedExpression(GuiGraphics graphics, Font font, String text, int x, int y) {
        String[] ops = {"!=", "==", ">=", "<=", ">", "<"};
        String op = null;
        int opIdx = -1;
        for (String candidate : ops) {
            int idx = text.indexOf(candidate);
            if (idx > 0) { op = candidate; opIdx = idx; break; }
        }
        if (op == null) {
            drawHighlightedVarOrFunc(graphics, font, text, x, y);
            return;
        }
        String left = text.substring(0, opIdx);
        String right = text.substring(opIdx + op.length());
        int drawX = drawHighlightedVarOrFunc(graphics, font, left, x, y);
        graphics.drawString(font, op, drawX, y, HL_OP, false);
        drawX += font.width(op);
        graphics.drawString(font, right, drawX, y, HL_LITERAL, false);
    }

    /**
     * Draw a variable name or function call (e.g. "player.pos.x" or "comma(player.pos.x)") with highlighting.
     * Returns the x position after drawing.
     */
    private int drawHighlightedVarOrFunc(GuiGraphics graphics, Font font, String text, int x, int y) {
        // Preserve leading/trailing whitespace as plain text
        int leadLen = 0;
        while (leadLen < text.length() && text.charAt(leadLen) == ' ') leadLen++;
        int trailStart = text.length();
        while (trailStart > leadLen && text.charAt(trailStart - 1) == ' ') trailStart--;
        String trimmed = text.substring(leadLen, trailStart);

        int drawX = x;
        if (leadLen > 0) {
            String lead = text.substring(0, leadLen);
            graphics.drawString(font, lead, drawX, y, PROP_VALUE_COL, false);
            drawX += font.width(lead);
        }
        int paren = trimmed.indexOf('(');
        if (paren > 0 && trimmed.endsWith(")")) {
            String funcName = trimmed.substring(0, paren);
            String arg = trimmed.substring(paren + 1, trimmed.length() - 1);
            graphics.drawString(font, funcName, drawX, y, HL_FUNC, false);
            drawX += font.width(funcName);
            graphics.drawString(font, "(", drawX, y, HL_BRACKET, false);
            drawX += font.width("(");
            graphics.drawString(font, arg, drawX, y, HL_VAR, false);
            drawX += font.width(arg);
            graphics.drawString(font, ")", drawX, y, HL_BRACKET, false);
            drawX += font.width(")");
        } else {
            graphics.drawString(font, trimmed, drawX, y, HL_VAR, false);
            drawX += font.width(trimmed);
        }
        if (trailStart < text.length()) {
            String trail = text.substring(trailStart);
            graphics.drawString(font, trail, drawX, y, PROP_VALUE_COL, false);
            drawX += font.width(trail);
        }
        return drawX;
    }

    /**
     * Get bounds for the condition remove button at the given condition index.
     */
    private int[] getConditionRemoveBounds(Font font, int index) {
        int[] bounds = getPropertiesBounds(font);
        int right = bounds[2] - PROP_PAD;
        int y = getConditionsSectionY(font) + PROP_SECTION_GAP + font.lineHeight + 8;
        int condRowH = font.lineHeight + 4;
        int btnSize = font.lineHeight + 2;
        int iy = y + index * condRowH;
        return new int[]{right - btnSize, iy, right, iy + condRowH};
    }

    /**
     * Get bounds for the "+ Add Condition" button.
     */
    private int[] getConditionAddBounds(Font font, int condCount) {
        int[] bounds = getPropertiesBounds(font);
        int left = bounds[0] + PROP_PAD;
        int right = bounds[2] - PROP_PAD;
        int y = getConditionsSectionY(font) + PROP_SECTION_GAP + font.lineHeight + 8;
        int condRowH = font.lineHeight + 4;
        y += condCount * condRowH;
        int addBtnH = font.lineHeight + 6;
        return new int[]{left, y, right, y + addBtnH};
    }

    /**
     * Get bounds for a condition type picker item.
     */
    private int[] getConditionPickerItemBounds(Font font, int condCount, int typeIndex) {
        int[] addBounds = getConditionAddBounds(font, condCount);
        int left = addBounds[0];
        int right = addBounds[2];
        int itemH = font.lineHeight + 4;
        int pickerY = addBounds[3] + 2 + typeIndex * itemH;
        return new int[]{left, pickerY, right, pickerY + itemH};
    }

    /**
     * Get bounds for the condition value input field.
     */
    private int[] getConditionValueFieldBounds(Font font, int condCount) {
        int[] addBounds = getConditionAddBounds(font, condCount);
        int left = addBounds[0];
        int right = addBounds[2];
        int y = addBounds[3] + 2;
        if (conditionPickerOpen) {
            y += HudElement.ConditionType.values().length * (font.lineHeight + 4) + 2;
        }
        return new int[]{left, y, right, y + PROP_TEXT_FIELD_HEIGHT};
    }

    // ─── Context menu ───

    private void renderContextMenu(GuiGraphics graphics, Font font) {
        float hs = HudElement.hudScale();
        double guiScale = screen.getMinecraft().getWindow().getGuiScale();
        Object[] contextEntries = getContextMenuEntries();
        MenuMetrics mainMenu = getContextMenuMetrics(font, contextEntries);

        // Mouse in scaled space for hover detection
        var mc = screen.getMinecraft();
        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();
        double rawMX = mc.mouseHandler.xpos() * sw / mc.getWindow().getWidth() / hs;
        double rawMY = mc.mouseHandler.ypos() * sh / mc.getWindow().getHeight() / hs;
        boolean hoveredNew = false;
        boolean hoveredAnyParentItem = false;

        // Render at hudScale
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(hs, hs);

        int mainLeft = (int) Math.floor(mainMenu.x());
        int mainTop = (int) Math.floor(mainMenu.y());
        int mainRight = (int) Math.ceil(mainMenu.x() + mainMenu.width());
        int mainBottom = (int) Math.ceil(mainMenu.y() + mainMenu.height());

        // Background
        graphics.fill(mainLeft, mainTop, mainRight, mainBottom, CTX_BG);

        // Items and separators
        int cy = mainMenu.y() + CTX_MENU_PAD_V;
        for (Object entry : contextEntries) {
            if (entry == null) {
                cy += mainMenu.sepHeight();
            } else {
                CtxEntry e = (CtxEntry) entry;
                boolean enabled = isCtxItemEnabled(e);
                boolean hovered = enabled
                        && rawMX >= mainMenu.x() && rawMX < mainMenu.x() + mainMenu.width()
                        && rawMY >= cy && rawMY < cy + mainMenu.itemHeight();
                if (hovered) {
                    hoveredAnyParentItem = true;
                    graphics.fill(mainLeft, cy, mainRight, cy + mainMenu.itemHeight(), CTX_HOVER_BG);
                    if ("New".equals(e.label())) {
                        hoveredNew = true;
                    }
                }
                int textY = cy + (mainMenu.itemHeight() - font.lineHeight) / 2;
                int labelColor = enabled ? CTX_TEXT : CTX_TEXT_DISABLED;
                pose.pushMatrix();
                pose.translate(0, 0.5f);
                graphics.drawString(font, e.label(), mainLeft + CTX_ITEM_PAD_H, textY, labelColor, false);
                if (e.hint() != null && enabled) {
                    int hintX = mainRight - CTX_ITEM_PAD_H - font.width(e.hint());
                    graphics.drawString(font, e.hint(), hintX, textY, CTX_TEXT_DIM, false);
                }
                pose.popMatrix();
                cy += mainMenu.itemHeight();
            }
        }

        MenuMetrics submenu = getNewSubmenuMetrics(font, mainMenu, hs, (float) guiScale);
        int subMenuLeft = (int) Math.floor(submenu.x());
        int subMenuTop = (int) Math.floor(submenu.y());
        int subMenuRight = (int) Math.ceil(submenu.x() + submenu.width());
        int subMenuBottom = (int) Math.ceil(submenu.y() + submenu.height());
        boolean submenuCanReceivePointer = hoveredNew || newSubmenuOpen;
        boolean submenuHovered = submenuCanReceivePointer
            && rawMX >= submenu.x() && rawMX < submenu.x() + submenu.width()
            && rawMY >= submenu.y() && rawMY < submenu.y() + submenu.height();

        // Compute preset submenu bounds early so we can check if mouse is over it
        MenuMetrics presetMenu = getPresetSubmenuMetrics(font, submenu, hs, (float) guiScale);
        int presetLeft = (int) Math.floor(presetMenu.x());
        int presetTop = (int) Math.floor(presetMenu.y());
        int presetRight = (int) Math.ceil(presetMenu.x() + presetMenu.width());
        int presetBottom = (int) Math.ceil(presetMenu.y() + presetMenu.height());
        boolean presetAreaHovered = presetSubmenuOpen
            && rawMX >= presetMenu.x() && rawMX < presetMenu.x() + presetMenu.width()
            && rawMY >= presetMenu.y() && rawMY < presetMenu.y() + presetMenu.height();

        // Keep new submenu open if preset submenu is hovered
        newSubmenuOpen = hoveredNew || submenuHovered || presetAreaHovered || (newSubmenuOpen && !hoveredAnyParentItem);

        boolean hoveredPreset = false;
        boolean hoveredAnyNewItem = false;

        if (newSubmenuOpen) {
            graphics.fill(subMenuLeft, subMenuTop, subMenuRight, subMenuBottom, CTX_BG);

            int submenuY = submenu.y() + CTX_MENU_PAD_V;
            for (Object newEntry : NEW_CTX_MENU) {
                if (newEntry == null) {
                    submenuY += submenu.sepHeight();
                    continue;
                }
                CtxEntry e = (CtxEntry) newEntry;
                boolean hovered = rawMX >= submenu.x() && rawMX < submenu.x() + submenu.width()
                        && rawMY >= submenuY && rawMY < submenuY + submenu.itemHeight();
                if (hovered) {
                    hoveredAnyNewItem = true;
                    graphics.fill(subMenuLeft, submenuY, subMenuRight, submenuY + submenu.itemHeight(), CTX_HOVER_BG);
                    if ("Preset".equals(e.label())) {
                        hoveredPreset = true;
                    }
                }

                int textY = submenuY + (submenu.itemHeight() - font.lineHeight) / 2;
                pose.pushMatrix();
                pose.translate(0, 0.5f);
                graphics.drawString(font, e.label(), subMenuLeft + CTX_ITEM_PAD_H, textY, CTX_TEXT, false);
                if (e.hint() != null) {
                    int hintX = subMenuRight - CTX_ITEM_PAD_H - font.width(e.hint());
                    graphics.drawString(font, e.hint(), hintX, textY, CTX_TEXT_DIM, false);
                }
                pose.popMatrix();
                submenuY += submenu.itemHeight();
            }
        }

        // Preset submenu (third level)
        presetSubmenuOpen = newSubmenuOpen && (hoveredPreset || presetAreaHovered || (presetSubmenuOpen && !hoveredAnyNewItem));

        if (presetSubmenuOpen) {
            graphics.fill(presetLeft, presetTop, presetRight, presetBottom, CTX_BG);

            int presetY = presetMenu.y() + CTX_MENU_PAD_V;
            for (CtxEntry entry : PRESET_CTX_MENU) {
                boolean hovered = rawMX >= presetMenu.x() && rawMX < presetMenu.x() + presetMenu.width()
                        && rawMY >= presetY && rawMY < presetY + presetMenu.itemHeight();
                if (hovered) {
                    graphics.fill(presetLeft, presetY, presetRight, presetY + presetMenu.itemHeight(), CTX_HOVER_BG);
                }

                int textY = presetY + (presetMenu.itemHeight() - font.lineHeight) / 2;
                pose.pushMatrix();
                pose.translate(0, 0.5f);
                graphics.drawString(font, entry.label(), presetLeft + CTX_ITEM_PAD_H, textY, CTX_TEXT, false);
                pose.popMatrix();
                presetY += presetMenu.itemHeight();
            }
        }

        pose.popMatrix();

        // 1px physical border + 1px-physical separator lines
        // Derive physical pixel coords from the same int coords used for background fill
        // so the border always aligns with the background edges.
        float sf = (float) guiScale;
        float d = 1.0f / sf;
        pose.pushMatrix();
        pose.scale(d, d);
        int px = Math.round(mainLeft * hs * sf);
        int py = Math.round(mainTop * hs * sf);
        int pr = Math.round(mainRight * hs * sf);
        int pb = Math.round(mainBottom * hs * sf);
        graphics.fill(px, py, pr, py + 1, CTX_BORDER);
        graphics.fill(px, pb - 1, pr, pb, CTX_BORDER);
        graphics.fill(px, py, px + 1, pb, CTX_BORDER);
        graphics.fill(pr - 1, py, pr, pb, CTX_BORDER);
        // Separator lines (1 physical pixel centered in separator slot, inset by CTX_ITEM_PAD_H)
        int sepInset = Math.round(CTX_ITEM_PAD_H * hs * sf);
        int scy = mainMenu.y() + CTX_MENU_PAD_V;
        for (Object entry : contextEntries) {
            if (entry == null) {
                int sepY = Math.round((scy + CTX_SEP_MARGIN) * hs * sf);
                graphics.fill(px + sepInset, sepY, pr - sepInset, sepY + 1, CTX_BORDER);
                scy += mainMenu.sepHeight();
            } else {
                scy += mainMenu.itemHeight();
            }
        }

        if (newSubmenuOpen) {
            int subLeft = Math.round(subMenuLeft * hs * sf);
            int subTop = Math.round(subMenuTop * hs * sf);
            int subRight = Math.round(subMenuRight * hs * sf);
            int subBottom = Math.round(subMenuBottom * hs * sf);
            graphics.fill(subLeft, subTop, subRight, subTop + 1, CTX_BORDER);
            graphics.fill(subLeft, subBottom - 1, subRight, subBottom, CTX_BORDER);
            graphics.fill(subLeft, subTop, subLeft + 1, subBottom, CTX_BORDER);
            graphics.fill(subRight - 1, subTop, subRight, subBottom, CTX_BORDER);
            // New submenu separator lines
            int subSepInset = Math.round(CTX_ITEM_PAD_H * hs * sf);
            int subScy = submenu.y() + CTX_MENU_PAD_V;
            for (Object entry : NEW_CTX_MENU) {
                if (entry == null) {
                    int sepY = Math.round((subScy + CTX_SEP_MARGIN) * hs * sf);
                    graphics.fill(subLeft + subSepInset, sepY, subRight - subSepInset, sepY + 1, CTX_BORDER);
                    subScy += submenu.sepHeight();
                } else {
                    subScy += submenu.itemHeight();
                }
            }
        }
        if (presetSubmenuOpen) {
            int pLeft = Math.round(presetLeft * hs * sf);
            int pTop = Math.round(presetTop * hs * sf);
            int pRight = Math.round(presetRight * hs * sf);
            int pBottom = Math.round(presetBottom * hs * sf);
            graphics.fill(pLeft, pTop, pRight, pTop + 1, CTX_BORDER);
            graphics.fill(pLeft, pBottom - 1, pRight, pBottom, CTX_BORDER);
            graphics.fill(pLeft, pTop, pLeft + 1, pBottom, CTX_BORDER);
            graphics.fill(pRight - 1, pTop, pRight, pBottom, CTX_BORDER);
        }
        pose.popMatrix();
    }

    /** Returns the index into {@link #CTX_MENU} of the item under the mouse, or -1. */
    private int contextMenuHitTest(double mouseX, double mouseY) {
        float hs = HudElement.hudScale();
        Object[] contextEntries = getContextMenuEntries();
        MenuMetrics menu = getContextMenuMetrics(screen.getFont(), contextEntries);
        double smx = mouseX / hs;
        double smy = mouseY / hs;
        if (smx < menu.x() || smx >= menu.x() + menu.width() || smy < menu.y() || smy >= menu.y() + menu.height()) return -1;

        int cy = menu.y() + CTX_MENU_PAD_V;
        for (int i = 0; i < contextEntries.length; i++) {
            if (contextEntries[i] == null) {
                cy += menu.sepHeight();
            } else {
                if (smy >= cy && smy < cy + menu.itemHeight()) {
                    return isCtxItemEnabled((CtxEntry) contextEntries[i]) ? i : -1;
                }
                cy += menu.itemHeight();
            }
        }
        return -1;
    }

    private int newSubmenuHitTest(double mouseX, double mouseY) {
        float hs = HudElement.hudScale();
        MenuMetrics submenu = getNewSubmenuMetrics(screen.getFont(), getContextMenuMetrics(screen.getFont(), getContextMenuEntries()), HudElement.hudScale(), (float) screen.getMinecraft().getWindow().getGuiScale());
        double smx = mouseX / hs;
        double smy = mouseY / hs;
        if (smx < submenu.x() || smx >= submenu.x() + submenu.width() || smy < submenu.y() || smy >= submenu.y() + submenu.height()) return -1;

        int cy = submenu.y() + CTX_MENU_PAD_V;
        for (int i = 0; i < NEW_CTX_MENU.length; i++) {
            if (NEW_CTX_MENU[i] == null) {
                cy += submenu.sepHeight();
            } else {
                if (smy >= cy && smy < cy + submenu.itemHeight()) {
                    return i;
                }
                cy += submenu.itemHeight();
            }
        }
        return -1;
    }

    private int presetSubmenuHitTest(double mouseX, double mouseY) {
        float hs = HudElement.hudScale();
        MenuMetrics newSubmenu = getNewSubmenuMetrics(screen.getFont(), getContextMenuMetrics(screen.getFont(), getContextMenuEntries()), HudElement.hudScale(), (float) screen.getMinecraft().getWindow().getGuiScale());
        MenuMetrics preset = getPresetSubmenuMetrics(screen.getFont(), newSubmenu, HudElement.hudScale(), (float) screen.getMinecraft().getWindow().getGuiScale());
        double smx = mouseX / hs;
        double smy = mouseY / hs;
        if (smx < preset.x() || smx >= preset.x() + preset.width() || smy < preset.y() || smy >= preset.y() + preset.height()) return -1;

        int cy = preset.y() + CTX_MENU_PAD_V;
        for (int i = 0; i < PRESET_CTX_MENU.length; i++) {
            if (smy >= cy && smy < cy + preset.itemHeight()) {
                return i;
            }
            cy += preset.itemHeight();
        }
        return -1;
    }

    private boolean isCtxItemEnabled(CtxEntry entry) {
        GroupSelection selection = getSelectedGroupingItems();
        return switch (entry.label()) {
            case "New" -> true;
            case "Select all" -> !getElements().isEmpty();
            case "Group selection" -> selection.itemCount() > 1;
            case "Ungroup selection" -> !selection.groups().isEmpty();
            case "Remove from group" -> isSingleGroupedElementSelected() || (getContextClickedElement() != null && isElementGrouped(getContextClickedElement()));
            case "Make list" -> findMakeListTarget() != null;
            case "Properties" -> true;
            case "Reset to default" -> getResetTarget() != null;
            case "Cut", "Copy", "Delete" -> !selectedElements.isEmpty();
            case "Paste" -> !hudClipboard.isEmpty();
            case "Undo" -> !undoStack.isEmpty();
            case "Redo" -> !redoStack.isEmpty();
            default -> false;
        };
    }

    private void onContextMenuItemClicked(CtxEntry entry) {
        switch (entry.label()) {
            case "Select all" -> selectAll();
            case "Group selection" -> groupSelection();
            case "Ungroup selection" -> ungroupSelection();
            case "Remove from group" -> removeSelectionFromGroups();
            case "Make list" -> makeSelectedGroupList();
            case "Properties" -> {
                if (selectionTarget != null) {
                    openPropertiesWindow();
                } else {
                    openPropertiesWindow(BACKGROUND_TARGET);
                }
            }
            case "Cut" -> cutSelected();
            case "Copy" -> copySelected();
            case "Paste" -> pasteClipboard();
            case "Undo" -> undo();
            case "Redo" -> redo();
            case "Delete" -> deleteSelected();
            case "Reset to default" -> resetTargetToDefault();
        }
    }

    private void onNewSubmenuItemClicked(CtxEntry entry) {
        float hs = getElementScale();
        int scaledW = (int) (screen.getScreenWidth() / hs);
        int scaledH = (int) (screen.getScreenHeight() / hs);
        int elementX = Math.max(0, Math.round(contextMenuX / hs));
        int elementY = Math.max(0, Math.round(contextMenuY / hs));
        String suffix = "_" + System.nanoTime();

        HudElement element = switch (entry.label()) {
            case "Packet Limits" -> new InteractionHud("interaction" + suffix, elementX, elementY);
            case "Status Effects" -> new PotionTimersHud("potion-timers" + suffix, elementX, elementY);
            case "Target Info" -> new TargetInfoHud("target-info" + suffix, elementX, elementY);
            case "Inventory" -> new InventoryHud("inventory" + suffix, elementX, elementY);
            case "Visual Range" -> new VisualRangeHud("visual-range" + suffix, elementX, elementY);
            case "Armor" -> new ArmorHud("armor" + suffix, elementX, elementY);
            case "Entity Radar" -> new EntityRadarHud("entity-radar" + suffix, elementX, elementY);
            case "Item Drops" -> new ItemRadarHud("item-radar" + suffix, elementX, elementY);
            case "Item" -> new ItemHud("itemstack" + suffix, elementX, elementY);
            case "Active Modules" -> new ActiveModulesHud("active-modules" + suffix, elementX, elementY);
            case "Module List" -> new ModuleListHud("module-list" + suffix, elementX, elementY);
            case "Compass" -> new CompassHud("compass" + suffix, elementX, elementY);
            case "Facts" -> new FactsHud("facts" + suffix, elementX, elementY);
            case "Notifications" -> new NotificationsHud("notifications" + suffix, elementX, elementY);
            default -> new StaticTextHud("text" + suffix, elementX, elementY, "Text Element");
        };
        element.resolve(scaledW, scaledH);
        element.clamp(scaledW, scaledH);
        getElements().add(element);
        selectedElements.clear();
        selectedElements.add(element);
        selectionTarget = element;
        lastDrillPath = List.of();
        saveHudEditorState(true);
        openPropertiesWindow(element);
    }

    private void onPresetSubmenuItemClicked(CtxEntry entry) {
        float hs = getElementScale();
        int scaledW = (int) (screen.getScreenWidth() / hs);
        int scaledH = (int) (screen.getScreenHeight() / hs);
        int elementX = Math.max(0, Math.round(contextMenuX / hs));
        int elementY = Math.max(0, Math.round(contextMenuY / hs));
        String suffix = "_" + System.nanoTime();

        String template = switch (entry.label()) {
            case "Direction" -> "{player.direction} ({player.axis})";
            case "FPS" -> "FPS: {fps}";
            case "Ping" -> "Ping: {ping}ms";
            case "Speed km/h" -> "Speed: {round({player.speed} * 3.6, 1)} km/h";
            case "Speed m/s" -> "Speed: {round({player.speed}, 1)} m/s";
            case "TPS" -> "TPS: {tps}";
            case "XYZ" -> "XYZ: {player.pos.x} / {player.pos.y} / {player.pos.z}";
            case "XZ Opposite Dimension" -> "{player.oppositePos.dim}: {player.oppositePos.x} / {player.oppositePos.z}";
            default -> "Text Element";
        };

        HudElement element = new StaticTextHud("text" + suffix, elementX, elementY, template);
        element.resolve(scaledW, scaledH);
        element.clamp(scaledW, scaledH);
        getElements().add(element);
        selectedElements.clear();
        selectedElements.add(element);
        selectionTarget = element;
        lastDrillPath = List.of();
        saveHudEditorState(true);
        openPropertiesWindow(element);
    }

    private MenuMetrics getContextMenuMetrics(Font font, Object[] entries) {
        return getMenuMetrics(font, entries, (int) (contextMenuX / HudElement.hudScale()), (int) (contextMenuY / HudElement.hudScale()));
    }

    private MenuMetrics getNewSubmenuMetrics(Font font, MenuMetrics parentMenu, float hudScale, float guiScale) {
        int newRowY = getMenuItemTop(parentMenu, 0);
        int submenuWidth = getMenuDimensions(font, NEW_CTX_MENU)[0];
        int scaledSW = (int) (screen.getScreenWidth() / HudElement.hudScale());
        int preferredX = Math.round(parentMenu.x() + parentMenu.width()) + CTX_SUBMENU_GAP;
        if (preferredX + submenuWidth > scaledSW) {
            preferredX = Math.round(parentMenu.x()) - submenuWidth - CTX_SUBMENU_GAP;
        }
        MenuMetrics submenu = getMenuMetrics(font, NEW_CTX_MENU, preferredX, newRowY);
        return shiftMenuMetricsX(submenu, getSubmenuVisualOffsetX(parentMenu, submenu, hudScale, guiScale));
    }

    private MenuMetrics getPresetSubmenuMetrics(Font font, MenuMetrics newSubmenu, float hudScale, float guiScale) {
        int presetRowY = getSubmenuItemTop(newSubmenu, NEW_CTX_MENU, 0);
        int submenuWidth = getMenuDimensions(font, PRESET_CTX_MENU)[0];
        int scaledSW = (int) (screen.getScreenWidth() / HudElement.hudScale());
        int preferredX = Math.round(newSubmenu.x() + newSubmenu.width()) + CTX_SUBMENU_GAP;
        if (preferredX + submenuWidth > scaledSW) {
            preferredX = Math.round(newSubmenu.x()) - submenuWidth - CTX_SUBMENU_GAP;
        }
        MenuMetrics submenu = getMenuMetrics(font, PRESET_CTX_MENU, preferredX, presetRowY);
        return shiftMenuMetricsX(submenu, getSubmenuVisualOffsetX(newSubmenu, submenu, hudScale, guiScale));
    }

    private MenuMetrics getMenuMetrics(Font font, Object[] entries, int preferredX, int preferredY) {
        int itemH = font.lineHeight + CTX_ITEM_PAD_V * 2;
        int sepH = CTX_SEP_MARGIN * 2;
        int[] dimensions = getMenuDimensions(font, entries);
        int menuW = dimensions[0];
        int menuH = dimensions[1];
        int scaledSW = (int) (screen.getScreenWidth() / HudElement.hudScale());
        int scaledSH = (int) (screen.getScreenHeight() / HudElement.hudScale());
        int menuX = Math.max(0, Math.min(preferredX, Math.max(0, scaledSW - menuW)));
        int menuY = Math.max(0, Math.min(preferredY, Math.max(0, scaledSH - menuH)));
        return new MenuMetrics(menuX, menuY, menuW, menuH, itemH, sepH);
    }

    private int[] getMenuDimensions(Font font, Object[] entries) {
        int itemH = font.lineHeight + CTX_ITEM_PAD_V * 2;
        int sepH = CTX_SEP_MARGIN * 2;
        int maxLabelW = 0;
        int maxHintW = 0;
        int itemCount = 0;
        int sepCount = 0;

        for (Object entry : entries) {
            if (entry instanceof CtxEntry e) {
                maxLabelW = Math.max(maxLabelW, font.width(e.label()));
                if (e.hint() != null) {
                    maxHintW = Math.max(maxHintW, font.width(e.hint()));
                }
                itemCount++;
            } else {
                sepCount++;
            }
        }

        int menuW = CTX_ITEM_PAD_H + maxLabelW + (maxHintW > 0 ? CTX_SHORTCUT_GAP + maxHintW : 0) + CTX_ITEM_PAD_H;
        int menuH = itemCount * itemH + sepCount * sepH + CTX_MENU_PAD_V * 2;
        return new int[]{menuW, menuH};
    }

    private MenuMetrics shiftMenuMetricsX(MenuMetrics menu, float offsetX) {
        return new MenuMetrics(menu.x() + offsetX, menu.y(), menu.width(), menu.height(), menu.itemHeight(), menu.sepHeight());
    }

    private float getSubmenuVisualOffsetX(MenuMetrics parentMenu, MenuMetrics submenu, float hudScale, float guiScale) {
        float logicalPixelsPerPhysicalPixel = Math.max(1f, hudScale * guiScale);
        float logicalHalfPhysicalPixel = 0.5f / logicalPixelsPerPhysicalPixel;
        return submenu.x() >= parentMenu.x() + parentMenu.width() ? -logicalHalfPhysicalPixel : logicalHalfPhysicalPixel;
    }

    private int getMenuItemTop(MenuMetrics menu, int itemIndex) {
        int cy = menu.y() + CTX_MENU_PAD_V;
        int seenItems = 0;
        for (Object entry : getContextMenuEntries()) {
            if (entry == null) {
                cy += menu.sepHeight();
                continue;
            }
            if (seenItems == itemIndex) {
                return cy;
            }
            cy += menu.itemHeight();
            seenItems++;
        }
        return menu.y() + CTX_MENU_PAD_V;
    }

    /** Get the top Y of the Nth clickable item in a submenu array (accounting for null separators). */
    private static int getSubmenuItemTop(MenuMetrics menu, Object[] entries, int itemIndex) {
        int cy = menu.y() + CTX_MENU_PAD_V;
        int seenItems = 0;
        for (Object entry : entries) {
            if (entry == null) {
                cy += menu.sepHeight();
                continue;
            }
            if (seenItems == itemIndex) {
                return cy;
            }
            cy += menu.itemHeight();
            seenItems++;
        }
        return menu.y() + CTX_MENU_PAD_V;
    }

    private record MenuMetrics(float x, int y, int width, int height, int itemHeight, int sepHeight) {}

    // ─── Drawing helpers (physical pixel space) ───

    /** Draw a 1-physical-pixel rectangle outline. Must be called inside a 1/guiScale-scaled matrix. */
    private static void drawRect1px(GuiGraphics graphics, int x, int y, int w, int h, int color) {
        graphics.fill(x, y, x + w, y + 1, color);         // top
        graphics.fill(x, y + h - 1, x + w, y + h, color); // bottom
        graphics.fill(x, y, x + 1, y + h, color);         // left
        graphics.fill(x + w - 1, y, x + w, y + h, color); // right
    }

    /** Lazily decode the base64 diagonal-dot PNG into a DynamicTexture with
     *  GL_REPEAT wrap mode so a single blit call can tile the pattern. */
    private static void ensurePatternTexture() {
        if (patternTextureRegistered) return;
        patternTextureRegistered = true;
        byte[] pngBytes = java.util.Base64.getDecoder().decode(PATTERN_BASE64);
        try {
            NativeImage img = NativeImage.read(new java.io.ByteArrayInputStream(pngBytes));
            DynamicTexture tex = new DynamicTexture(PATTERN_TEXTURE::toString, img) {
                @Override public GpuSampler getSampler() {
                    return RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST);
                }
            };
            Minecraft.getInstance().getTextureManager().register(PATTERN_TEXTURE, tex);
        } catch (java.io.IOException e) {
            throw new RuntimeException("Failed to load diagonal pattern texture", e);
        }
    }

    /** Blit the tiling pattern texture into a screen-space rectangle.
     *  UV offsets are set to the screen position so the pattern stays
     *  spatially consistent across separate blit calls. */
    private static void blitPattern(GuiGraphics graphics, int x, int y, int w, int h,
                                     int tileSize, int color) {
        if (w <= 0 || h <= 0) return;
        graphics.blit(RenderPipelines.GUI_TEXTURED, PATTERN_TEXTURE,
            x, y, (float) x, (float) y, w, h, tileSize, tileSize, color);
    }

    /** Draw a 45° diagonal-dot pattern inside a rectangle, cutting out child regions.
     *  Uses a pre-rendered tiling texture for near-zero per-frame cost.
     *  Called inside a 1/guiScale-scaled pose so coords are in physical pixels. */
    private static void drawListDiagonalPattern(GuiGraphics graphics, int px, int py, int pr, int pb,
                                                 int color, List<int[]> cutouts, float guiScale) {
        int w = pr - px, h = pb - py;
        if (w <= 0 || h <= 0) return;
        ensurePatternTexture();

        int patternColor = (color & 0x00FFFFFF) | 0x99000000; // 60% opacity
        int tileSize = 4;

        if (cutouts.isEmpty()) {
            blitPattern(graphics, px, py, w, h, tileSize, patternColor);
            return;
        }

        // Scanline decomposition: collect all unique Y edges, then for each
        // horizontal band compute uncovered X segments.
        TreeSet<Integer> yEdges = new TreeSet<>();
        yEdges.add(py);
        yEdges.add(pb);
        for (int[] c : cutouts) {
            int ct = Math.max(c[1], py);
            int cb = Math.min(c[3], pb);
            if (ct < cb) { yEdges.add(ct); yEdges.add(cb); }
        }

        Integer[] ys = yEdges.toArray(new Integer[0]);
        for (int i = 0; i < ys.length - 1; i++) {
            int bandTop = ys[i], bandBot = ys[i + 1];
            if (bandBot <= bandTop) continue;

            // Collect X intervals covered by cutouts in this band
            List<int[]> covered = new ArrayList<>();
            for (int[] c : cutouts) {
                if (c[1] <= bandTop && c[3] >= bandBot) {
                    int cl = Math.max(c[0], px);
                    int cr = Math.min(c[2], pr);
                    if (cl < cr) covered.add(new int[]{cl, cr});
                }
            }

            if (covered.isEmpty()) {
                blitPattern(graphics, px, bandTop, pr - px, bandBot - bandTop, tileSize, patternColor);
                continue;
            }

            // Sort and merge overlapping X intervals
            covered.sort(Comparator.comparingInt(a -> a[0]));
            List<int[]> merged = new ArrayList<>();
            int[] cur = covered.get(0);
            for (int j = 1; j < covered.size(); j++) {
                int[] next = covered.get(j);
                if (next[0] <= cur[1]) {
                    cur[1] = Math.max(cur[1], next[1]);
                } else {
                    merged.add(cur);
                    cur = next;
                }
            }
            merged.add(cur);

            // Draw pattern in the gaps between merged intervals
            int x = px;
            int bandH = bandBot - bandTop;
            for (int[] seg : merged) {
                if (seg[0] > x) {
                    blitPattern(graphics, x, bandTop, seg[0] - x, bandH, tileSize, patternColor);
                }
                x = seg[1];
            }
            if (x < pr) {
                blitPattern(graphics, x, bandTop, pr - x, bandH, tileSize, patternColor);
            }
        }
    }

    /** Fill a circle at physical-pixel resolution for smooth edges. */
    private void fillCircle(GuiGraphics graphics, int cx, int cy, int radius, int color) {
        float ps = getPropScale();
        float res = ps * (float) screen.getMinecraft().getWindow().getGuiScale();
        var pose = graphics.pose();
        float d = 1.0f / res;
        pose.pushMatrix();
        pose.scale(d, d);
        float pcx = cx * res, pcy = cy * res, pr = radius * res;
        int ipr = (int) Math.ceil(pr);
        int icx = Math.round(pcx), icy = Math.round(pcy);
        for (int dy = -ipr; dy <= ipr; dy++) {
            float dsq = pr * pr - (float) dy * dy;
            if (dsq <= 0) continue;
            int dx = Math.round((float) Math.sqrt(dsq));
            if (dx > 0) graphics.fill(icx - dx, icy + dy, icx + dx, icy + dy + 1, color);
        }
        pose.popMatrix();
    }

    /** Fill a rounded rectangle at physical-pixel resolution for smooth edges. */
    private void fillRoundedRect(GuiGraphics graphics, int x1, int y1, int x2, int y2, int radius, int color) {
        float ps = getPropScale();
        float res = ps * (float) screen.getMinecraft().getWindow().getGuiScale();
        var pose = graphics.pose();
        float d = 1.0f / res;
        pose.pushMatrix();
        pose.scale(d, d);
        int px1 = Math.round(x1 * res), py1 = Math.round(y1 * res);
        int px2 = Math.round(x2 * res), py2 = Math.round(y2 * res);
        float pr = Math.min(radius * res, Math.min((py2 - py1) / 2.0f, (px2 - px1) / 2.0f));
        int ipr = Math.round(pr);
        // Central body
        if (px1 + ipr < px2 - ipr) {
            graphics.fill(px1 + ipr, py1, px2 - ipr, py2, color);
        }
        // Side strips
        if (ipr > 0) {
            graphics.fill(px1, py1 + ipr, px1 + ipr, py2 - ipr, color);
            graphics.fill(px2 - ipr, py1 + ipr, px2, py2 - ipr, color);
        }
        // Corner arcs
        for (int dy = 0; dy < ipr; dy++) {
            int dx = (int) Math.round(Math.sqrt((double) ipr * ipr - (double) (ipr - dy) * (ipr - dy)));
            graphics.fill(px1 + ipr - dx, py1 + dy, px1 + ipr, py1 + dy + 1, color);
            graphics.fill(px2 - ipr,      py1 + dy, px2 - ipr + dx, py1 + dy + 1, color);
            graphics.fill(px1 + ipr - dx, py2 - 1 - dy, px1 + ipr, py2 - dy, color);
            graphics.fill(px2 - ipr,      py2 - 1 - dy, px2 - ipr + dx, py2 - dy, color);
        }
        pose.popMatrix();
    }

    // ─── Dashed-line primitives (1 physical pixel wide) ───

    private void drawDashedHorizontalLine(GuiGraphics graphics, double startX, double y,
                                          double length, double guiScale, int color) {
        var pose = graphics.pose();
        float d = (float) (1.0 / guiScale);
        pose.pushMatrix();
        pose.scale(d, d);

        float sf = (float) guiScale;
        int py    = Math.round((float) (y * sf));
        int pStart = Math.round((float) (startX * sf));
        int pEnd   = Math.round((float) ((startX + length) * sf));

        int px = pStart;
        boolean on = true;
        while (px < pEnd) {
            if (on) {
                int segEnd = Math.min(px + DASH_ON, pEnd);
                graphics.fill(px, py, segEnd, py + 1, color);
            }
            px += on ? DASH_ON : DASH_OFF;
            on = !on;
        }

        pose.popMatrix();
    }

    private void drawDashedVerticalLine(GuiGraphics graphics, double x, double startY,
                                        double length, double guiScale, int color) {
        var pose = graphics.pose();
        float d = (float) (1.0 / guiScale);
        pose.pushMatrix();
        pose.scale(d, d);

        float sf = (float) guiScale;
        int px    = Math.round((float) (x * sf));
        int pStart = Math.round((float) (startY * sf));
        int pEnd   = Math.round((float) ((startY + length) * sf));

        int py = pStart;
        boolean on = true;
        while (py < pEnd) {
            if (on) {
                int segEnd = Math.min(py + DASH_ON, pEnd);
                graphics.fill(px, py, px + 1, segEnd, color);
            }
            py += on ? DASH_ON : DASH_OFF;
            on = !on;
        }

        pose.popMatrix();
    }
}
