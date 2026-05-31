package me.hackware.client.screen.clickgui.modules;

import static me.hackware.client.screen.clickgui.GuiConstants.INDENT_WIDTH;
import static me.hackware.client.screen.clickgui.GuiConstants.ENABLED_BORDER;
import static me.hackware.client.screen.clickgui.GuiConstants.ENABLED_BORDER_ALPHA;
import static me.hackware.client.screen.clickgui.GuiConstants.ENABLED_HIGHLIGHTS;
import static me.hackware.client.screen.clickgui.GuiConstants.ENABLED_LEFT_BAR;
import static me.hackware.client.screen.clickgui.GuiConstants.ENABLED_LEFT_BAR_WIDTH;
import static me.hackware.client.screen.clickgui.GuiConstants.ENABLED_TINT_ALPHA;
import static me.hackware.client.screen.clickgui.GuiConstants.MODULE_BG;
import static me.hackware.client.screen.clickgui.GuiConstants.MODULE_HEIGHT;
import static me.hackware.client.screen.clickgui.GuiConstants.MODULE_HOVER_BG;
import static me.hackware.client.screen.clickgui.GuiConstants.PANEL_WIDTH;
import static me.hackware.client.screen.clickgui.GuiConstants.PICKER_BAR_GAP;
import static me.hackware.client.screen.clickgui.GuiConstants.PICKER_BAR_HEIGHT;
import static me.hackware.client.screen.clickgui.GuiConstants.PICKER_PAD;
import static me.hackware.client.screen.clickgui.GuiConstants.PICKER_SV_HEIGHT;
import static me.hackware.client.screen.clickgui.GuiConstants.RESET_ICON;
import static me.hackware.client.screen.clickgui.GuiConstants.SETTING_BG;
import static me.hackware.client.screen.clickgui.GuiConstants.SETTING_HEIGHT;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_DARK_GRAY;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_GRAY;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_WHITE;
import static me.hackware.client.screen.clickgui.GuiUtils.animateToward;
import static me.hackware.client.screen.clickgui.GuiUtils.applyAlpha;
import static me.hackware.client.screen.clickgui.GuiUtils.easeInOutCubic;
import static me.hackware.client.screen.clickgui.GuiUtils.findWordBoundary;
import static me.hackware.client.screen.clickgui.GuiUtils.formatNumber;
import static me.hackware.client.screen.clickgui.GuiUtils.hslToRgb;
import static me.hackware.client.screen.clickgui.GuiUtils.hsvToRgb;
import static me.hackware.client.screen.clickgui.GuiUtils.lerpColor;
import static me.hackware.client.screen.clickgui.GuiUtils.rgbToHsl;
import static me.hackware.client.screen.clickgui.GuiUtils.rgbToHsv;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import me.hackware.api.util.EnumNames;
import me.hackware.client.HackwareClient;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.screen.clickgui.GuiConstants.ColorPickerDrag;
import me.hackware.client.screen.clickgui.GuiConstants.ColorPickerMode;
import me.hackware.client.screen.clickgui.TextInputState;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.ActionSetting;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.ListSetting;
import me.hackware.client.systems.modules.settings.MapSetting;
import me.hackware.client.systems.modules.settings.MultiSelectSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.Setting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

/**
 * ModuleEntry — toggle + expandable settings for a single module.
 */
public class ModuleEntry {

    final ClickGUIScreen screen;
    final Module module;
    final Category category;
    boolean settingsExpanded = false;
    NumberSetting<?> activeSlider = null;
    final Set<SettingGroup> expandedGroups = new HashSet<>();
    int contentWidth = PANEL_WIDTH;
    float dimAlpha = 0f;

    // ─── Module enabled animation ───
    float enabledProgress = 0f;

    // ─── Settings expand/collapse animation ───
    float expandProgress = 0f;
    final Map<SettingGroup, Float> groupExpandProgress = new IdentityHashMap<>();

    // Per-setting animated dim intensity
    final Map<Setting<?>, Float> settingDimAlphas = new IdentityHashMap<>();
    float headerDimAlpha = 0f;
    float keybindRowDimAlpha = 0f;
    float hideFeedbackRowDimAlpha = 0f;

    // Enum/Color expand animation
    final Map<EnumSetting<?>, Float> enumExpandProgress = new IdentityHashMap<>();
    final Map<ColorSetting, Float> colorExpandProgress = new IdentityHashMap<>();

    // Color picker state
    public ColorSetting expandedColor = null;
    float pickerHue = 0, pickerSat = 1, pickerVal = 1;
    public ColorPickerDrag colorPickerDrag = null;
    int pickerControlRow = 0;

    // ─── Multi-select expansion state ───
    public MultiSelectSetting expandedMultiSelect = null;
    final Map<MultiSelectSetting, Float> multiSelectExpandProgress = new IdentityHashMap<>();
    private static final int MULTI_SELECT_VISIBLE_ROWS = 6;

    /** Per-MultiSelectSetting UI state so two expanded lists never share data. */
    private static class MsState {
        final StringBuilder searchText = new StringBuilder();
        int searchCursor = 0;
        int searchSelStart = -1; // selection anchor (-1 = no selection)
        int searchScrollOffset = 0; // horizontal scroll in search bar
        int scrollOffset = 0;
        float smoothScroll = 0f;
        List<SelectableEntry> filteredEntries;
        String lastFilterText = "";
        int marqueeRowIdx = -1;
        int marqueeOverflow = 0;
        int marqueePhase = 0;
        long marqueePhaseStart = 0;
        float smoothListRows = MULTI_SELECT_VISIBLE_ROWS;
        int targetListRows = MULTI_SELECT_VISIBLE_ROWS;

        int[] searchSelection() {
            if (searchSelStart < 0 || searchSelStart == searchCursor) return null;
            return new int[]{Math.min(searchSelStart, searchCursor), Math.max(searchSelStart, searchCursor)};
        }

        void deleteSearchSelection() {
            int[] sel = searchSelection();
            if (sel == null) return;
            searchText.delete(sel[0], sel[1]);
            searchCursor = sel[0];
            searchSelStart = -1;
        }

        void selectAllSearch() {
            searchSelStart = 0;
            searchCursor = searchText.length();
        }
    }
    private final Map<MultiSelectSetting, MsState> msStates = new IdentityHashMap<>();
    private MsState getMsState(MultiSelectSetting ms) {
        return msStates.computeIfAbsent(ms, k -> new MsState());
    }

    // ─── ListSetting expansion state ───
    public ListSetting<?> expandedListSetting = null;
    final Map<ListSetting<?>, Float> listSettingExpandProgress = new IdentityHashMap<>();
    private static final int LIST_SETTING_VISIBLE_ROWS = 6;
    private enum ListSelectionFilter {
        ALL,
        UNSELECTED,
        SELECTED
    }

    /** Per-ListSetting UI state. */
    private static class LsState {
        final StringBuilder searchText = new StringBuilder();
        int searchCursor = 0;
        int searchSelStart = -1; // selection anchor (-1 = no selection)
        int searchScrollOffset = 0; // horizontal scroll in search bar
        int scrollOffset = 0;
        float smoothScroll = 0f;
        List<ListSettingEntry> filteredEntries;
        String lastFilterText = "";
        int marqueeRowIdx = -1;
        int marqueeOverflow = 0;
        int marqueePhase = 0;
        long marqueePhaseStart = 0;
        float smoothListRows = LIST_SETTING_VISIBLE_ROWS;
        int targetListRows = LIST_SETTING_VISIBLE_ROWS;
        ListSelectionFilter filterTab = ListSelectionFilter.ALL;
        ListSelectionFilter lastFilterTab = ListSelectionFilter.ALL;

        int[] searchSelection() {
            if (searchSelStart < 0 || searchSelStart == searchCursor) return null;
            return new int[]{Math.min(searchSelStart, searchCursor), Math.max(searchSelStart, searchCursor)};
        }

        void deleteSearchSelection() {
            int[] sel = searchSelection();
            if (sel == null) return;
            searchText.delete(sel[0], sel[1]);
            searchCursor = sel[0];
            searchSelStart = -1;
        }

        void selectAllSearch() {
            searchSelStart = 0;
            searchCursor = searchText.length();
        }
    }
    private final Map<ListSetting<?>, LsState> lsStates = new IdentityHashMap<>();
    private LsState getLsState(ListSetting<?> ls) {
        return lsStates.computeIfAbsent(ls, k -> new LsState());
    }

    /** A display entry for a ListSetting item. */
    record ListSettingEntry(String id, String displayName, Object item) {}

    // ─── Editable ListSetting expansion state ───
    public ListSetting<?> expandedStringList = null;
    final Map<ListSetting<?>, Float> stringListExpandProgress = new IdentityHashMap<>();
    private static final int STRING_LIST_VISIBLE_ROWS = 6;

    /** Per editable-ListSetting UI state. */
    private static class SlState {
        final StringBuilder inputText = new StringBuilder();
        int inputCursor = 0;
        int inputSelStart = -1;
        int inputScrollOffset = 0;
        int scrollOffset = 0;
        float smoothScroll = 0f;
        int editingIndex = -1; // -1 = adding new, >=0 = editing existing
        int marqueeRowIdx = -1;
        int marqueeOverflow = 0;
        int marqueePhase = 0;
        long marqueePhaseStart = 0;
        float smoothListRows = 1;
        int targetListRows = 1;

        int[] inputSelection() {
            if (inputSelStart < 0 || inputSelStart == inputCursor) return null;
            return new int[]{Math.min(inputSelStart, inputCursor), Math.max(inputSelStart, inputCursor)};
        }

        void deleteInputSelection() {
            int[] sel = inputSelection();
            if (sel == null) return;
            inputText.delete(sel[0], sel[1]);
            inputCursor = sel[0];
            inputSelStart = -1;
        }

        void selectAllInput() {
            inputSelStart = 0;
            inputCursor = inputText.length();
        }
    }
    private final Map<ListSetting<?>, SlState> slStates = new IdentityHashMap<>();
    private SlState getSlState(ListSetting<?> sl) {
        return slStates.computeIfAbsent(sl, k -> new SlState());
    }

    private int getStringListExpandedHeight(ListSetting<?> sl) {
        SlState st = getSlState(sl);
        int listH = Math.round(st.smoothListRows * SETTING_HEIGHT);
        return SETTING_HEIGHT + listH + PICKER_PAD * 2;
    }

    boolean isStringListVisible(ListSetting<?> sl) {
        return sl == expandedStringList || stringListExpandProgress.getOrDefault(sl, 0f) > 0f;
    }

    // ─── MapSetting expansion state ───
    public MapSetting<?, ?> expandedMapSetting = null;
    final Map<MapSetting<?, ?>, Float> mapSettingExpandProgress = new IdentityHashMap<>();
    private static final int MAP_SETTING_VISIBLE_ROWS = 6;

    /** Per-MapSetting UI state. */
    private static class MpState {
        final StringBuilder searchText = new StringBuilder();
        int searchCursor = 0;
        int searchSelStart = -1;
        int searchScrollOffset = 0;
        int scrollOffset = 0;
        float smoothScroll = 0f;
        List<ListSettingEntry> filteredEntries;
        String lastFilterText = "";
        int marqueeRowIdx = -1;
        int marqueeOverflow = 0;
        int marqueePhase = 0;
        long marqueePhaseStart = 0;
        float smoothListRows = MAP_SETTING_VISIBLE_ROWS;
        int targetListRows = MAP_SETTING_VISIBLE_ROWS;
        // Color editing for a specific entry
        String editingEntryId = null;
        float pickerHue, pickerSat, pickerVal;
        int pickerAlpha = 0xFF;
        float colorEditProgress = 0f;
        boolean mapPickerClosing = false;
        ColorPickerDrag mapColorDrag = null;
        int mapPickerControlRow = 0;
        int pickerAreaY = 0; // Set during rendering for drag coordinate calculations

        int[] searchSelection() {
            if (searchSelStart < 0 || searchSelStart == searchCursor) return null;
            return new int[]{Math.min(searchSelStart, searchCursor), Math.max(searchSelStart, searchCursor)};
        }

        void deleteSearchSelection() {
            int[] sel = searchSelection();
            if (sel == null) return;
            searchText.delete(sel[0], sel[1]);
            searchCursor = sel[0];
            searchSelStart = -1;
        }

        void selectAllSearch() {
            searchSelStart = 0;
            searchCursor = searchText.length();
        }
    }
    private final Map<MapSetting<?, ?>, MpState> mpStates = new IdentityHashMap<>();
    private MpState getMpState(MapSetting<?, ?> ms) {
        return mpStates.computeIfAbsent(ms, k -> new MpState());
    }

    // ─── Selectable entry (unified for blocks and entities) ───
    record SelectableEntry(String id, String displayName, ItemStack icon, EntityType<?> entityType) {}
    private static List<SelectableEntry> ALL_BLOCKS;
    private static List<SelectableEntry> ALL_ENTITIES;
    private static List<SelectableEntry> ALL_BREEDABLE_ENTITIES;
    private static final Map<EntityType<?>, Entity> ENTITY_CACHE = new HashMap<>();

    private static List<SelectableEntry> getAllBlocks() {
        if (ALL_BLOCKS == null) {
            ALL_BLOCKS = new ArrayList<>();
            for (Block block : BuiltInRegistries.BLOCK) {
                Identifier loc = BuiltInRegistries.BLOCK.getKey(block);
                String id = loc.toString();
                String name = block.getName().getString();
                ItemStack icon = block.asItem() != Items.AIR ? new ItemStack(block) : ItemStack.EMPTY;
                ALL_BLOCKS.add(new SelectableEntry(id, name, icon, null));
            }
            ALL_BLOCKS.sort(Comparator.comparing(SelectableEntry::displayName, String.CASE_INSENSITIVE_ORDER));
        }
        return ALL_BLOCKS;
    }

    private static List<SelectableEntry> getAllEntities() {
        if (ALL_ENTITIES == null) {
            ALL_ENTITIES = new ArrayList<>();
            for (EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
                Identifier loc = BuiltInRegistries.ENTITY_TYPE.getKey(entityType);
                String id = loc.toString();
                String name = entityType.getDescription().getString();
                ALL_ENTITIES.add(new SelectableEntry(id, name, ItemStack.EMPTY, entityType));
            }
            ALL_ENTITIES.sort(Comparator.comparing(SelectableEntry::displayName, String.CASE_INSENSITIVE_ORDER));
        }
        return ALL_ENTITIES;
    }

    private static List<SelectableEntry> getAllBreedableEntities() {
        if (ALL_BREEDABLE_ENTITIES == null) {
            ALL_BREEDABLE_ENTITIES = new ArrayList<>();
            Minecraft mc = Minecraft.getInstance();
            for (EntityType<?> entityType : BuiltInRegistries.ENTITY_TYPE) {
                if (mc.level != null) {
                    try {
                        Entity entity = entityType.create(mc.level, EntitySpawnReason.LOAD);
                        if (entity instanceof Animal) {
                            Identifier loc = BuiltInRegistries.ENTITY_TYPE.getKey(entityType);
                            String id = loc.toString();
                            String name = entityType.getDescription().getString();
                            ALL_BREEDABLE_ENTITIES.add(new SelectableEntry(id, name, ItemStack.EMPTY, entityType));
                        }
                    } catch (Exception ignored) {}
                }
            }
            ALL_BREEDABLE_ENTITIES.sort(Comparator.comparing(SelectableEntry::displayName, String.CASE_INSENSITIVE_ORDER));
        }
        return ALL_BREEDABLE_ENTITIES;
    }

    /** Get or create a cached dummy Entity for the given type. Returns null if creation fails. */
    private static Entity getCachedEntity(EntityType<?> type) {
        if (ENTITY_CACHE.containsKey(type)) return ENTITY_CACHE.get(type);
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null; // don't cache when no world — retry later
        try {
            Entity entity = type.create(mc.level, EntitySpawnReason.LOAD);
            if (entity != null) {
                ENTITY_CACHE.put(type, entity);
                return entity;
            }
        } catch (Exception e) { HackwareClient.LOGGER.debug("Failed to create cached entity for {}", type, e); }
        ENTITY_CACHE.put(type, null);
        return null;
    }

    /**
     * Render any Entity in an isometric GUI preview (top-right angle, matching block items).
     * LivingEntity uses InventoryScreen with shifted mouse for the isometric angle.
     * Non-living entities use raw submitEntityRenderState.
     */
    @SuppressWarnings("unchecked")
    private static void renderEntityInGui(GuiGraphics graphics, int x1, int y1, int x2, int y2, int scale, Entity entity) {
        if (entity instanceof LivingEntity living) {
            float cx = (x1 + x2) / 2f;
            float cy = (y1 + y2) / 2f;
            // Offset mouse to the left and below → entity turns right and looks down
            // giving us a top-right isometric view (we see the front-right from above)
            InventoryScreen.renderEntityInInventoryFollowsMouse(
                    graphics, x1, y1, x2, y2, scale, 0.0625f, cx - 40, cy + 20, living);
        } else {
            EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
            EntityRenderer<Entity, ?> renderer = (EntityRenderer<Entity, ?>) dispatcher.getRenderer(entity);
            EntityRenderState state = renderer.createRenderState(entity, 1.0f);
            state.lightCoords = 15728880; // full bright
            state.shadowPieces.clear();
            state.outlineColor = 0;
            // Same base rotation as InventoryScreen (Z-flip), with slight pitch for top-down view
            Quaternionf cameraAngle = new Quaternionf().rotateX(0.4f);
            Quaternionf rotation = new Quaternionf().rotateZ((float) Math.PI);
            rotation.mul(cameraAngle);
            rotation.mul(new Quaternionf().rotateY((float) Math.toRadians(45)));
            Vector3f offset = new Vector3f(0.0f, state.boundingBoxHeight / 2.0f + 0.0625f, 0.0f);
            graphics.submitEntityRenderState(state, scale, offset, rotation, cameraAngle, x1, y1, x2, y2);
        }
    }

    private List<SelectableEntry> getAllForMode(MultiSelectSetting.Mode mode) {
        return switch (mode) {
            case ENTITIES -> getAllEntities();
            case BREEDABLE_ENTITIES -> getAllBreedableEntities();
            case BLOCKS -> getAllBlocks();
        };
    }

    private List<SelectableEntry> getFilteredEntries(MultiSelectSetting ms) {
        MsState st = getMsState(ms);
        String search = st.searchText.toString().toLowerCase().trim();
        if (st.filteredEntries == null || !search.equals(st.lastFilterText)) {
            st.lastFilterText = search;
            List<SelectableEntry> all = getAllForMode(ms.getMode());
            if (search.isEmpty()) {
                st.filteredEntries = new ArrayList<>(all);
            } else {
                st.filteredEntries = new ArrayList<>();
                for (SelectableEntry entry : all) {
                    if (entry.displayName().toLowerCase().contains(search)
                            || entry.id().toLowerCase().contains(search)) {
                        st.filteredEntries.add(entry);
                    }
                }
            }
        }
        // Sort selected entries to the top, then alphabetical within each group
        st.filteredEntries.sort((a, b) -> {
            boolean sa = ms.isSelected(a.id());
            boolean sb = ms.isSelected(b.id());
            if (sa != sb) return sa ? -1 : 1;
            return String.CASE_INSENSITIVE_ORDER.compare(a.displayName(), b.displayName());
        });
        return st.filteredEntries;
    }    private int getMultiSelectExpandedHeight(MultiSelectSetting ms) {
        int listH = Math.round(getMsState(ms).smoothListRows * SETTING_HEIGHT);
        return SETTING_HEIGHT + listH + PICKER_PAD * 2;
    }

    /** Compute the current marquee scroll offset for the active multi-select row. */
    private float getMsMarqueeOffset(MsState st) {
        if (st.marqueeOverflow <= 0) return 0;
        long now = System.currentTimeMillis();
        long elapsed = now - st.marqueePhaseStart;
        switch (st.marqueePhase) {
            case 0: if (elapsed > MARQUEE_DELAY_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            case 1: { float offset = elapsed * MARQUEE_SPEED / 1000f; if (offset >= st.marqueeOverflow) { st.marqueePhase = 2; st.marqueePhaseStart = now; return st.marqueeOverflow; } return offset; }
            case 2: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 3; st.marqueePhaseStart = now; } return st.marqueeOverflow;
            case 3: { float offset = st.marqueeOverflow - elapsed * MARQUEE_SPEED / 1000f; if (offset <= 0) { st.marqueePhase = 4; st.marqueePhaseStart = now; return 0; } return offset; }
            case 4: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            default: return 0;
        }
    }

    private void initMsMarquee(MsState st, int rowIdx, int overflow) {
        if (st.marqueeRowIdx != rowIdx) {
            st.marqueeRowIdx = rowIdx;
            st.marqueeOverflow = overflow;
            st.marqueePhase = 0;
            st.marqueePhaseStart = System.currentTimeMillis();
        }
    }

    boolean isMultiSelectVisible(MultiSelectSetting ms) {
        return ms == expandedMultiSelect || multiSelectExpandProgress.getOrDefault(ms, 0f) > 0f;
    }

    // ─── ListSetting helpers ───

    private <T> List<ListSettingEntry> getAllListEntries(ListSetting<T> ls) {
        List<ListSettingEntry> entries = new ArrayList<>();
        for (T item : ls.getOptions()) {
            entries.add(new ListSettingEntry(ls.itemId(item), ls.displayName(item), item));
        }
        return entries;
    }

    private <T> List<ListSettingEntry> getFilteredListEntries(ListSetting<T> ls) {
        LsState st = getLsState(ls);
        String search = st.searchText.toString().toLowerCase().trim();
        if (st.filteredEntries == null || !search.equals(st.lastFilterText) || st.filterTab != st.lastFilterTab) {
            st.lastFilterText = search;
            st.lastFilterTab = st.filterTab;
            List<ListSettingEntry> all = getAllListEntries(ls);
            st.filteredEntries = new ArrayList<>();
            for (ListSettingEntry entry : all) {
                boolean textMatches = search.isEmpty()
                        || entry.displayName().toLowerCase().contains(search)
                        || entry.id().toLowerCase().contains(search);
                if (!textMatches) continue;

                boolean selected = ls.isSelectedById(entry.id());
                if (st.filterTab == ListSelectionFilter.SELECTED && !selected) continue;
                if (st.filterTab == ListSelectionFilter.UNSELECTED && selected) continue;
                st.filteredEntries.add(entry);
                }
        }
        // Keep alphabetical order
        st.filteredEntries.sort((a, b) ->
            String.CASE_INSENSITIVE_ORDER.compare(a.displayName(), b.displayName())
        );
        return st.filteredEntries;
    }

    private int getListSettingExpandedHeight(ListSetting<?> ls) {
        int listH = Math.round(getLsState(ls).smoothListRows * SETTING_HEIGHT);
        return SETTING_HEIGHT + SETTING_HEIGHT + listH + PICKER_PAD * 2;
    }

    boolean isListSettingVisible(ListSetting<?> ls) {
        return ls == expandedListSetting || listSettingExpandProgress.getOrDefault(ls, 0f) > 0f;
    }

    // ─── MapSetting helpers ───

    private <K, V> List<ListSettingEntry> getAllMapEntries(MapSetting<K, V> ms) {
        List<ListSettingEntry> entries = new ArrayList<>();
        for (K item : ms.getOptions()) {
            entries.add(new ListSettingEntry(ms.itemId(item), ms.displayName(item), item));
        }
        return entries;
    }

    private <K, V> List<ListSettingEntry> getFilteredMapEntries(MapSetting<K, V> ms) {
        MpState st = getMpState(ms);
        String search = st.searchText.toString().toLowerCase().trim();
        if (st.filteredEntries == null || !search.equals(st.lastFilterText)) {
            st.lastFilterText = search;
            List<ListSettingEntry> all = getAllMapEntries(ms);
            if (search.isEmpty()) {
                st.filteredEntries = new ArrayList<>(all);
            } else {
                st.filteredEntries = new ArrayList<>();
                for (ListSettingEntry entry : all) {
                    if (entry.displayName().toLowerCase().contains(search)
                            || entry.id().toLowerCase().contains(search)) {
                        st.filteredEntries.add(entry);
                    }
                }
            }
        }
        st.filteredEntries.sort((a, b) ->
            String.CASE_INSENSITIVE_ORDER.compare(a.displayName(), b.displayName())
        );
        return st.filteredEntries;
    }

    private int getMapSettingExpandedHeight(MapSetting<?, ?> ms) {
        MpState st = getMpState(ms);
        int listH = Math.round(st.smoothListRows * SETTING_HEIGHT);
        int h = SETTING_HEIGHT + listH + 2;
        // Add color picker height if editing an entry
        if (st.editingEntryId != null && st.colorEditProgress > 0f) {
            int pickerH = getMapColorPickerHeight(ms);
            h += Math.round(pickerH * easeInOutCubic(st.colorEditProgress));
        }
        return h;
    }

    private int getMapColorPickerHeight(MapSetting<?, ?> ms) {
        int h = PICKER_PAD + PICKER_SV_HEIGHT + PICKER_BAR_GAP + PICKER_BAR_HEIGHT;
        h += PICKER_BAR_GAP + SETTING_HEIGHT; // mode toggle row
        h += getMapControlRowCount(ms) * SETTING_HEIGHT; // control rows
        h += PICKER_PAD;
        return h;
    }

    private int getMapControlRowCount(MapSetting<?, ?> ms) {
        int rows = switch (screen.colorPickerMode) {
            case HEX -> 1;
            case RGB, HSL, RAINBOW -> 3;
        };
        if (ms.isAlphaEnabled()) rows++;
        return rows;
    }

    boolean isMapSettingVisible(MapSetting<?, ?> ms) {
        return ms == expandedMapSetting || mapSettingExpandProgress.getOrDefault(ms, 0f) > 0f;
    }

    /** Compute the current marquee scroll offset for the active map-setting row. */
    private float getMpMarqueeOffset(MpState st) {
        if (st.marqueeOverflow <= 0) return 0;
        long now = System.currentTimeMillis();
        long elapsed = now - st.marqueePhaseStart;
        switch (st.marqueePhase) {
            case 0: if (elapsed > MARQUEE_DELAY_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            case 1: { float offset = elapsed * MARQUEE_SPEED / 1000f; if (offset >= st.marqueeOverflow) { st.marqueePhase = 2; st.marqueePhaseStart = now; return st.marqueeOverflow; } return offset; }
            case 2: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 3; st.marqueePhaseStart = now; } return st.marqueeOverflow;
            case 3: { float offset = st.marqueeOverflow - elapsed * MARQUEE_SPEED / 1000f; if (offset <= 0) { st.marqueePhase = 4; st.marqueePhaseStart = now; return 0; } return offset; }
            case 4: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            default: return 0;
        }
    }

    private void initMpMarquee(MpState st, int rowIdx, int overflow) {
        if (st.marqueeRowIdx != rowIdx) {
            st.marqueeRowIdx = rowIdx;
            st.marqueeOverflow = overflow;
            st.marqueePhase = 0;
            st.marqueePhaseStart = System.currentTimeMillis();
        }
    }

    /** Compute the current marquee scroll offset for the active list-setting row. */
    private float getLsMarqueeOffset(LsState st) {
        if (st.marqueeOverflow <= 0) return 0;
        long now = System.currentTimeMillis();
        long elapsed = now - st.marqueePhaseStart;
        switch (st.marqueePhase) {
            case 0: if (elapsed > MARQUEE_DELAY_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            case 1: { float offset = elapsed * MARQUEE_SPEED / 1000f; if (offset >= st.marqueeOverflow) { st.marqueePhase = 2; st.marqueePhaseStart = now; return st.marqueeOverflow; } return offset; }
            case 2: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 3; st.marqueePhaseStart = now; } return st.marqueeOverflow;
            case 3: { float offset = st.marqueeOverflow - elapsed * MARQUEE_SPEED / 1000f; if (offset <= 0) { st.marqueePhase = 4; st.marqueePhaseStart = now; return 0; } return offset; }
            case 4: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            default: return 0;
        }
    }

    private void initLsMarquee(LsState st, int rowIdx, int overflow) {
        if (st.marqueeRowIdx != rowIdx) {
            st.marqueeRowIdx = rowIdx;
            st.marqueeOverflow = overflow;
            st.marqueePhase = 0;
            st.marqueePhaseStart = System.currentTimeMillis();
        }
    }

    // ─── Marquee scroll state ───
    private Setting<?> marqueeHovered = null;
    private int marqueeOverflow = 0;
    private int marqueePhase = 0; // 0=delay, 1=forward, 2=endPause, 3=backward, 4=startPause
    private long marqueePhaseStart = 0;
    private static final float MARQUEE_SPEED = 25f; // px/s
    private static final long MARQUEE_DELAY_MS = 600;
    private static final long MARQUEE_PAUSE_MS = 800;

    /** Clear all enum/color/multi-select animation progress (used when closing the GUI). */
    public void clearExpandAnimations() {
        enumExpandProgress.clear();
        colorExpandProgress.clear();
        multiSelectExpandProgress.clear();
    }

    /** Compute the current marquee scroll offset for the active marquee setting. */
    private float getMarqueeOffset() {
        if (marqueeOverflow <= 0) return 0;
        long now = System.currentTimeMillis();
        long elapsed = now - marqueePhaseStart;
        switch (marqueePhase) {
            case 0: // initial delay
                if (elapsed > MARQUEE_DELAY_MS) { marqueePhase = 1; marqueePhaseStart = now; }
                return 0;
            case 1: { // scroll forward
                float offset = elapsed * MARQUEE_SPEED / 1000f;
                if (offset >= marqueeOverflow) { marqueePhase = 2; marqueePhaseStart = now; return marqueeOverflow; }
                return offset;
            }
            case 2: // pause at end
                if (elapsed > MARQUEE_PAUSE_MS) { marqueePhase = 3; marqueePhaseStart = now; }
                return marqueeOverflow;
            case 3: { // scroll backward
                float offset = marqueeOverflow - elapsed * MARQUEE_SPEED / 1000f;
                if (offset <= 0) { marqueePhase = 4; marqueePhaseStart = now; return 0; }
                return offset;
            }
            case 4: // pause at start
                if (elapsed > MARQUEE_PAUSE_MS) { marqueePhase = 1; marqueePhaseStart = now; }
                return 0;
            default: return 0;
        }
    }

    /** Begin or continue marquee tracking for a truncated setting. */
    private void initMarquee(Setting<?> setting, int overflow) {
        if (marqueeHovered != setting) {
            marqueeHovered = setting;
            marqueeOverflow = overflow;
            marqueePhase = 0;
            marqueePhaseStart = System.currentTimeMillis();
        }
    }

    ModuleEntry(ClickGUIScreen screen, Module module, Category category) {
        this.screen = screen;
        this.module = module;
        this.category = category;
        this.settingsExpanded = module.isGuiExpanded();
        this.expandProgress = this.settingsExpanded ? 1f : 0f;
        this.enabledProgress = module.isEnabled() ? 1f : 0f;
        for (Setting<?> setting : module.getSettings()) {
            if (setting instanceof SettingGroup sg) {
                if (module.getExpandedGroupSlugs().contains(ConfigManager.slug(sg.getName()))) {
                    expandedGroups.add(sg);
                    groupExpandProgress.put(sg, 1f);
                }
                restoreNestedGroupExpansion(sg, ConfigManager.slug(sg.getName()), module);
            }
        }
    }

    public Module getModule() {
        return module;
    }

    public void expandForSearch(Setting<?> targetSetting) {
        settingsExpanded = true;
        expandProgress = 1f;
        if (targetSetting != null) {
            expandGroupsToSetting(module.getSettings(), targetSetting);
        }
        saveExpandedState();
    }

    private boolean expandGroupsToSetting(List<Setting<?>> settings, Setting<?> targetSetting) {
        for (Setting<?> setting : settings) {
            if (setting == targetSetting) {
                if (setting instanceof SettingGroup sg) {
                    expandedGroups.add(sg);
                    groupExpandProgress.put(sg, 1f);
                }
                return true;
            }
            if (setting instanceof SettingGroup sg && expandGroupsToSetting(sg.getChildren(), targetSetting)) {
                expandedGroups.add(sg);
                groupExpandProgress.put(sg, 1f);
                return true;
            }
        }
        return false;
    }

    void animateSearchSpotlightDims(Setting<?> targetSetting, float speed) {
        float headerTarget = targetSetting == null ? 0f : 1f;
        headerDimAlpha = animateToward(headerDimAlpha, headerTarget, speed);
        animateExactSettingDims(module.getSettings(), targetSetting, speed);
        keybindRowDimAlpha = animateToward(keybindRowDimAlpha, 1f, speed);
        hideFeedbackRowDimAlpha = animateToward(hideFeedbackRowDimAlpha, 1f, speed);
    }

    private void animateExactSettingDims(List<Setting<?>> settings, Setting<?> targetSetting, float speed) {
        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) continue;
            float target = setting == targetSetting ? 0f : 1f;
            float current = settingDimAlphas.getOrDefault(setting, 0f);
            settingDimAlphas.put(setting, animateToward(current, target, speed));
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                animateExactSettingDims(sg.getChildren(), targetSetting, speed);
            }
        }
    }

    public int getSettingOffsetForSearch(Setting<?> targetSetting) {
        if (targetSetting == null) return 0;
        Integer settingOffset = findSettingOffsetForSearch(module.getSettings(), targetSetting, 0);
        return settingOffset != null ? MODULE_HEIGHT + settingOffset : 0;
    }

    private Integer findSettingOffsetForSearch(List<Setting<?>> settings, Setting<?> targetSetting, int y) {
        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) continue;
            if (setting == targetSetting) return y;
            y += SETTING_HEIGHT;
            if (setting instanceof SettingGroup sg) {
                if (isGroupVisible(sg)) {
                    Integer child = findSettingOffsetForSearch(sg.getChildren(), targetSetting, y);
                    if (child != null) return child;
                    y += getSettingsHeight(sg.getChildren());
                }
            } else if (setting instanceof EnumSetting<?> es && isEnumVisible(es)) {
                y += Math.round(es.getValues().size() * SETTING_HEIGHT * easeInOutCubic(enumExpandProgress.getOrDefault(es, 0f)));
            } else if (setting instanceof ColorSetting cs && isColorVisible(cs)) {
                y += Math.round(getColorPickerHeight(cs) * easeInOutCubic(colorExpandProgress.getOrDefault(cs, 0f)));
            } else if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                y += Math.round(getMultiSelectExpandedHeight(ms) * easeInOutCubic(multiSelectExpandProgress.getOrDefault(ms, 0f)));
            } else if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                y += Math.round(getListSettingExpandedHeight(ls) * easeInOutCubic(listSettingExpandProgress.getOrDefault(ls, 0f)));
            } else if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                y += Math.round(getStringListExpandedHeight(sl) * easeInOutCubic(stringListExpandProgress.getOrDefault(sl, 0f)));
            } else if (setting instanceof MapSetting<?, ?> ms && isMapSettingVisible(ms)) {
                y += Math.round(getMapSettingExpandedHeight(ms) * easeInOutCubic(mapSettingExpandProgress.getOrDefault(ms, 0f)));
            }
        }
        return null;
    }

    private void restoreNestedGroupExpansion(SettingGroup parent, String parentPath, Module module) {
        for (Setting<?> child : parent.getChildren()) {
            if (child instanceof SettingGroup sg) {
                String path = parentPath + "." + ConfigManager.slug(sg.getName());
                if (module.getExpandedGroupSlugs().contains(path)) {
                    expandedGroups.add(sg);
                    groupExpandProgress.put(sg, 1f);
                }
                restoreNestedGroupExpansion(sg, path, module);
            }
        }
    }

    void animateSettingDims(SettingGroup focusedGroup, Set<Setting<?>> undimmedSettings, float speed) {
        float headerTarget = focusedGroup != null ? 1f : 0f;
        headerDimAlpha = animateToward(headerDimAlpha, headerTarget, speed);
        animateSettingDimsForList(module.getSettings(), focusedGroup, undimmedSettings, speed);
        keybindRowDimAlpha = animateToward(keybindRowDimAlpha, headerTarget, speed);
        hideFeedbackRowDimAlpha = animateToward(hideFeedbackRowDimAlpha, headerTarget, speed);
    }

    private void animateSettingDimsForList(List<Setting<?>> settings, SettingGroup fg,
                                           Set<Setting<?>> undimmed, float speed) {
        for (Setting<?> s : settings) {
            if (!s.isVisible()) continue;
            float target = (fg == null) ? 0f
                    : (undimmed != null && undimmed.contains(s)) ? 0f : 1f;
            float current = settingDimAlphas.getOrDefault(s, 0f);
            settingDimAlphas.put(s, animateToward(current, target, speed));
            if (s instanceof SettingGroup sg && isGroupVisible(sg)) {
                animateSettingDimsForList(sg.getChildren(), fg, undimmed, speed);
            }
        }
    }

    public void syncExpandedState() {
        module.setGuiExpanded(settingsExpanded);
        module.getExpandedGroupSlugs().clear();
        for (SettingGroup sg : expandedGroups) {
            String path = buildGroupPath(sg);
            module.getExpandedGroupSlugs().add(path);
        }
    }

    void saveExpandedState() {
        syncExpandedState();
        ConfigManager.get().saveStates();
    }

    private String buildGroupPath(SettingGroup target) {
        String result = findGroupPath(module.getSettings(), target, "");
        return result != null ? result : ConfigManager.slug(target.getName());
    }

    private String findGroupPath(List<Setting<?>> settings, SettingGroup target, String prefix) {
        for (Setting<?> setting : settings) {
            if (setting instanceof SettingGroup sg) {
                String path = prefix.isEmpty() ? ConfigManager.slug(sg.getName()) : prefix + "." + ConfigManager.slug(sg.getName());
                if (sg == target) return path;
                String found = findGroupPath(sg.getChildren(), target, path);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Whether a setting group should still render (expanding or collapsing). */
    boolean isGroupVisible(SettingGroup sg) {
        return expandedGroups.contains(sg) || groupExpandProgress.getOrDefault(sg, 0f) > 0f;
    }

    /** Whether an enum dropdown should still render (expanding or collapsing). */
    boolean isEnumVisible(EnumSetting<?> es) {
        return es == screen.expandedEnum || enumExpandProgress.getOrDefault(es, 0f) > 0f;
    }

    /** Whether a color picker should still render (expanding or collapsing). */
    boolean isColorVisible(ColorSetting cs) {
        return cs == expandedColor || colorExpandProgress.getOrDefault(cs, 0f) > 0f;
    }

    /** Animate all group expand/collapse progress values. */
    void animateGroupProgress(float animSpeed) {
        animateGroupProgressForList(module.getSettings(), animSpeed);
    }

    private void animateGroupProgressForList(List<Setting<?>> settings, float animSpeed) {
        for (Setting<?> setting : settings) {
            if (setting instanceof SettingGroup sg) {
                float target = expandedGroups.contains(sg) ? 1f : 0f;
                float current = groupExpandProgress.getOrDefault(sg, 0f);
                float next = animateToward(current, target, animSpeed);
                if (next > 0f || current > 0f) {
                    groupExpandProgress.put(sg, next);
                } else {
                    groupExpandProgress.remove(sg);
                }
                if (isGroupVisible(sg)) {
                    animateGroupProgressForList(sg.getChildren(), animSpeed);
                }
            }
        }
    }

    /** Animate all enum dropdown and color picker expand/collapse progress values. */
    void animateEnumColorProgress(float animSpeed) {
        animateEnumColorProgressForList(module.getSettings(), animSpeed);
    }

    private void animateEnumColorProgressForList(List<Setting<?>> settings, float animSpeed) {
        for (Setting<?> setting : settings) {
            if (setting instanceof EnumSetting<?> es) {
                float target = (es == screen.expandedEnum) ? 1f : 0f;
                float current = enumExpandProgress.getOrDefault(es, 0f);
                float next = animateToward(current, target, animSpeed);
                if (next > 0f || current > 0f) {
                    enumExpandProgress.put(es, next);
                } else {
                    enumExpandProgress.remove(es);
                }
            }
            if (setting instanceof ColorSetting cs) {
                float target = (cs == expandedColor) ? 1f : 0f;
                float current = colorExpandProgress.getOrDefault(cs, 0f);
                float next = animateToward(current, target, animSpeed);
                if (next > 0f || current > 0f) {
                    colorExpandProgress.put(cs, next);
                } else {
                    colorExpandProgress.remove(cs);
                }
            }
            if (setting instanceof MultiSelectSetting ms) {
                float target = (ms == expandedMultiSelect) ? 1f : 0f;
                float current = multiSelectExpandProgress.getOrDefault(ms, 0f);
                float next = animateToward(current, target, animSpeed);
                if (next > 0f || current > 0f) {
                    multiSelectExpandProgress.put(ms, next);
                } else {
                    multiSelectExpandProgress.remove(ms);
                }
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable()) {
                float target = (ls == expandedListSetting) ? 1f : 0f;
                float current = listSettingExpandProgress.getOrDefault(ls, 0f);
                float next = animateToward(current, target, animSpeed);
                if (next > 0f || current > 0f) {
                    listSettingExpandProgress.put(ls, next);
                } else {
                    listSettingExpandProgress.remove(ls);
                }
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable()) {
                float target = (sl == expandedStringList) ? 1f : 0f;
                float current = stringListExpandProgress.getOrDefault(sl, 0f);
                float next = animateToward(current, target, animSpeed);
                if (next > 0f || current > 0f) {
                    stringListExpandProgress.put(sl, next);
                } else {
                    stringListExpandProgress.remove(sl);
                }
            }
            if (setting instanceof MapSetting<?, ?> ms) {
                float target = (ms == expandedMapSetting) ? 1f : 0f;
                float current = mapSettingExpandProgress.getOrDefault(ms, 0f);
                float next = animateToward(current, target, animSpeed);
                if (next > 0f || current > 0f) {
                    mapSettingExpandProgress.put(ms, next);
                } else {
                    mapSettingExpandProgress.remove(ms);
                }
                // Animate color edit progress within map setting
                MpState mpSt = getMpState(ms);
                float ceTarget = (mpSt.editingEntryId != null && !mpSt.mapPickerClosing) ? 1f : 0f;
                float ceCurrent = mpSt.colorEditProgress;
                float ceNext = animateToward(ceCurrent, ceTarget, animSpeed);
                mpSt.colorEditProgress = ceNext;
                if (mpSt.mapPickerClosing && ceNext <= 0f) {
                    mpSt.editingEntryId = null;
                    mpSt.mapPickerClosing = false;
                    mpSt.mapColorDrag = null;
                }
            }
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                animateEnumColorProgressForList(sg.getChildren(), animSpeed);
            }
        }
    }

    /** Pre-render animation of list row heights so all height calculations in a frame use consistent values. */
    void animateListRowHeights() {
        animateListRowHeightsForList(module.getSettings());
    }

    private void animateListRowHeightsForList(List<Setting<?>> settings) {
        for (Setting<?> setting : settings) {
            if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                MsState st = getMsState(ms);
                List<SelectableEntry> filtered = getFilteredEntries(ms);
                st.targetListRows = Math.max(1, Math.min(filtered.size(), MULTI_SELECT_VISIBLE_ROWS));
                if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
                    float diff = st.targetListRows - st.smoothListRows;
                    if (Math.abs(diff) < 0.05f) {
                        st.smoothListRows = st.targetListRows;
                    } else {
                        st.smoothListRows += diff * Math.min(1f, screen.frameDeltaMs / 60f);
                    }
                } else {
                    st.smoothListRows = st.targetListRows;
                }
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                LsState st = getLsState(ls);
                List<ListSettingEntry> filtered = getFilteredListEntries(ls);
                st.targetListRows = Math.max(1, Math.min(filtered.size(), LIST_SETTING_VISIBLE_ROWS));
                if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
                    float diff = st.targetListRows - st.smoothListRows;
                    if (Math.abs(diff) < 0.05f) {
                        st.smoothListRows = st.targetListRows;
                    } else {
                        st.smoothListRows += diff * Math.min(1f, screen.frameDeltaMs / 60f);
                    }
                } else {
                    st.smoothListRows = st.targetListRows;
                }
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                SlState st = getSlState(sl);
                int entryCount = sl.entryCount();
                st.targetListRows = Math.max(1, Math.min(entryCount, STRING_LIST_VISIBLE_ROWS));
                if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
                    float diff = st.targetListRows - st.smoothListRows;
                    if (Math.abs(diff) < 0.05f) {
                        st.smoothListRows = st.targetListRows;
                    } else {
                        st.smoothListRows += diff * Math.min(1f, screen.frameDeltaMs / 60f);
                    }
                } else {
                    st.smoothListRows = st.targetListRows;
                }
            }
            if (setting instanceof MapSetting<?, ?> ms && isMapSettingVisible(ms)) {
                MpState st = getMpState(ms);
                List<ListSettingEntry> filtered = getFilteredMapEntries(ms);
                st.targetListRows = Math.max(1, Math.min(filtered.size(), MAP_SETTING_VISIBLE_ROWS));
                if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
                    float diff = st.targetListRows - st.smoothListRows;
                    if (Math.abs(diff) < 0.05f) {
                        st.smoothListRows = st.targetListRows;
                    } else {
                        st.smoothListRows += diff * Math.min(1f, screen.frameDeltaMs / 60f);
                    }
                } else {
                    st.smoothListRows = st.targetListRows;
                }
            }
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                animateListRowHeightsForList(sg.getChildren());
            }
        }
    }

    /** Full settings height (ignoring animation progress). */
    private int getFullSettingsHeight() {
        int h = getSettingsHeight(module.getSettings());
        if (!module.isAlwaysEnabled()) h += SETTING_HEIGHT + SETTING_HEIGHT;
        return h;
    }

    int getTotalHeight() {
        int h = MODULE_HEIGHT;
        if (expandProgress > 0f) {
            int settingsH = getFullSettingsHeight();
            h += Math.round(settingsH * easeInOutCubic(expandProgress));
        }
        return h;
    }

    int getSettingsHeight(List<Setting<?>> settings) {
        int h = 0;
        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) continue;
            h += SETTING_HEIGHT;
            if (setting instanceof EnumSetting<?> es && isEnumVisible(es)) {
                int dropdownH = es.getValues().size() * SETTING_HEIGHT;
                float progress = enumExpandProgress.getOrDefault(es, 0f);
                h += Math.round(dropdownH * easeInOutCubic(progress));
            }
            if (setting instanceof ColorSetting cs && isColorVisible(cs)) {
                int pickerH = getColorPickerHeight(cs);
                float progress = colorExpandProgress.getOrDefault(cs, 0f);
                h += Math.round(pickerH * easeInOutCubic(progress));
            }
            if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                int expandedH = getMultiSelectExpandedHeight(ms);
                float progress = multiSelectExpandProgress.getOrDefault(ms, 0f);
                h += Math.round(expandedH * easeInOutCubic(progress));
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                int expandedH = getListSettingExpandedHeight(ls);
                float progress = listSettingExpandProgress.getOrDefault(ls, 0f);
                h += Math.round(expandedH * easeInOutCubic(progress));
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                int expandedH = getStringListExpandedHeight(sl);
                float progress = stringListExpandProgress.getOrDefault(sl, 0f);
                h += Math.round(expandedH * easeInOutCubic(progress));
            }
            if (setting instanceof MapSetting<?, ?> ms && isMapSettingVisible(ms)) {
                int expandedH = getMapSettingExpandedHeight(ms);
                float progress = mapSettingExpandProgress.getOrDefault(ms, 0f);
                h += Math.round(expandedH * easeInOutCubic(progress));
            }
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                int childrenH = getSettingsHeight(sg.getChildren());
                float progress = groupExpandProgress.getOrDefault(sg, 0f);
                h += Math.round(childrenH * easeInOutCubic(progress));
            }
        }
        return h;
    }

    private int getColorPickerHeight(ColorSetting cs) {
        int h = PICKER_PAD + PICKER_SV_HEIGHT + PICKER_BAR_GAP + PICKER_BAR_HEIGHT;
        h += PICKER_BAR_GAP + SETTING_HEIGHT;
        h += getControlRowCount(cs) * SETTING_HEIGHT;
        h += PICKER_PAD;
        return h;
    }

    private int getControlRowCount(ColorSetting cs) {
        int rows = switch (screen.colorPickerMode) {
            case HEX -> 1;
            case RGB, HSL, RAINBOW -> 3;
        };
        if (cs.isAlphaEnabled()) rows++;
        return rows;
    }

    // ── Render ──

    private void drawSearchSpotlightHighlight(GuiGraphics graphics, int px, int py, int width, int height) {
        float alpha = screen.getSearchSpotlightAlpha();
        if (alpha <= 0.001f) return;
        int rgb = category.getColor() & 0x00FFFFFF;
        int pulse = (int) ((Math.sin(System.currentTimeMillis() / 85.0) + 1.0) * 14.0);
        int fillAlpha = Math.min(0x70, Math.round(0x46 * alpha) + pulse);
        graphics.fill(px, py, px + width, py + height, (fillAlpha << 24) | rgb);

        for (int i = 4; i >= 1; i--) {
            float falloff = (5 - i) / 4f;
            int glowAlpha = Math.round(0x32 * alpha * falloff * falloff);
            if (glowAlpha <= 0) continue;
            int glowColor = (glowAlpha << 24) | rgb;
            graphics.fill(px - i, py - i, px + width + i, py, glowColor);
            graphics.fill(px - i, py + height, px + width + i, py + height + i, glowColor);
            graphics.fill(px - i, py, px, py + height, glowColor);
            graphics.fill(px + width, py, px + width + i, py + height, glowColor);
        }

        int borderColor = (Math.round(0xF0 * alpha) << 24) | rgb;
        graphics.fill(px, py, px + width, py + 1, borderColor);
        graphics.fill(px, py + height - 1, px + width, py + height, borderColor);
        graphics.fill(px, py, px + 1, py + height, borderColor);
        graphics.fill(px + width - 1, py, px + width, py + height, borderColor);
    }

    void renderModuleHeader(GuiGraphics graphics, int px, int py, int mouseX, int mouseY, int dimColor) {
        var font = screen.getFont();
        boolean hovered = mouseX >= px && mouseX <= px + contentWidth
                && mouseY >= py && mouseY < py + MODULE_HEIGHT;
        boolean searchFiltering = screen.hasSearchFilter();
        boolean searchMatch = !searchFiltering || screen.moduleMatchesSearch(module);

        if (hovered) {
            screen.reportHoveredElement(module, module.getDescription());
        }

        float enabledAlpha = enabledProgress;

        graphics.fill(px, py, px + contentWidth, py + MODULE_HEIGHT, MODULE_BG);

        if (ENABLED_HIGHLIGHTS && enabledAlpha > 0.001f) {
            int alpha = Math.round((ENABLED_TINT_ALPHA & 0xFF) * enabledAlpha);
            int color = (category.getColor() & 0x00FFFFFF) | (alpha << 24);
            if (alpha > 0) graphics.fill(px, py, px + contentWidth, py + MODULE_HEIGHT, color);
        }
        if (hovered) {
            graphics.fill(px, py, px + contentWidth, py + MODULE_HEIGHT, MODULE_HOVER_BG);
        }
        if (ENABLED_HIGHLIGHTS && enabledAlpha > 0.001f) {
            if (ENABLED_LEFT_BAR) {
                int barW = Math.max(1, ENABLED_LEFT_BAR_WIDTH);
                graphics.fill(px, py, px + barW, py + MODULE_HEIGHT, category.getColor());
            }
            if (ENABLED_BORDER) {
                int bA = Math.round((ENABLED_BORDER_ALPHA & 0xFF) * enabledAlpha);
                int bColor = (category.getColor() & 0x00FFFFFF) | (bA << 24);
                int right = px + contentWidth;
                int bot = py + MODULE_HEIGHT;
                if (bA > 0) {
                    graphics.fill(px, py, right, py + 1, bColor);
                    graphics.fill(px, bot - 1, right, bot, bColor);
                    graphics.fill(px, py, px + 1, bot, bColor);
                    graphics.fill(right - 1, py, right, bot, bColor);
                }
            }
        }

        if (searchFiltering && searchMatch) {
            graphics.fill(px, py + MODULE_HEIGHT - 1, px + contentWidth, py + MODULE_HEIGHT,
                    (category.getColor() & 0x00FFFFFF) | 0xB0000000);
        }

        int textY = py + (MODULE_HEIGHT - font.lineHeight) / 2 + 1;
        int textColor = searchFiltering && !searchMatch ? TEXT_DARK_GRAY : TEXT_WHITE;
        graphics.drawString(font, module.getName(), px + 5, textY, textColor, false);

        KeybindSetting kb = module.getKeybind();
        int arrowX = px + contentWidth - font.width(">") - 4;
        int arrowBase = hovered ? TEXT_GRAY : TEXT_DARK_GRAY;
        int arrowColor = lerpColor(arrowBase, TEXT_GRAY, enabledProgress);
        screen.drawArrow(graphics, arrowX, textY, expandProgress, arrowColor);

        if (expandProgress < 1f && kb.isBound()) {
            float keyTagAlpha = 1f - easeInOutCubic(expandProgress);
            if (keyTagAlpha > 0.01f) {
                String keyName = kb.getKeyName();
                String keyTag = "[" + keyName + "]";
                int keyTagX = arrowX - font.width(keyTag) - font.width("  ");
                int bracketColor = applyAlpha(TEXT_GRAY, keyTagAlpha);
                int keyColor = applyAlpha(TEXT_WHITE, keyTagAlpha);
                int cx = keyTagX;
                graphics.drawString(font, "[", cx, textY, bracketColor, false);
                cx += font.width("[");
                graphics.drawString(font, keyName, cx, textY, keyColor, false);
                cx += font.width(keyName);
                graphics.drawString(font, "]", cx, textY, bracketColor, false);
            }
        }

        if (dimColor != 0) {
            graphics.fill(px, py, px + contentWidth, py + MODULE_HEIGHT, dimColor);
        }

        if (searchFiltering && !searchMatch) {
            graphics.fill(px, py, px + contentWidth, py + MODULE_HEIGHT, 0x66000000);
        }

        if (screen.isSearchSpotlightTarget(this, null)) {
            drawSearchSpotlightHighlight(graphics, px, py, contentWidth, MODULE_HEIGHT);
        }
    }

    void render(GuiGraphics graphics, int px, int py, int mouseX, int mouseY,
               int dimColor, SettingGroup focusedGroup, Set<Setting<?>> undimmedSettings, boolean isLastEntry) {
        var font = screen.getFont();

        int headerDim;
        if (dimColor != 0) {
            headerDim = dimColor;
        } else {
            headerDim = headerDimAlpha > 0.001f
                    ? (Math.round(0x70 * screen.getActiveSpotlightAlpha() * headerDimAlpha) << 24) : 0;
        }
        renderModuleHeader(graphics, px, py, mouseX, mouseY, headerDim);

        if (expandProgress > 0f) {
            int animatedHeight = getTotalHeight() - MODULE_HEIGHT;
            boolean expandAnimating = expandProgress < 1f;
            if (expandAnimating) {
                screen.enablePanelScissor(graphics, px, py + MODULE_HEIGHT, px + contentWidth, py + MODULE_HEIGHT + animatedHeight);
            }

            int sy = py + MODULE_HEIGHT;
            boolean[] lastAtLevel = new boolean[16];
            sy = renderSettingsList(graphics, module.getSettings(), px, sy, mouseX, mouseY, 0, lastAtLevel,
                    dimColor, focusedGroup, undimmedSettings);

            if (!module.isAlwaysEnabled()) {
                int keybindDim;
                if (dimColor != 0) {
                    keybindDim = dimColor;
                } else {
                    keybindDim = keybindRowDimAlpha > 0.001f
                            ? (Math.round(0x70 * screen.getActiveSpotlightAlpha() * keybindRowDimAlpha) << 24) : 0;
                }
                renderKeybindRow(graphics, px, sy, mouseX, mouseY, keybindDim);
                sy += SETTING_HEIGHT;

                int hfDim;
                if (dimColor != 0) {
                    hfDim = dimColor;
                } else {
                    hfDim = hideFeedbackRowDimAlpha > 0.001f
                            ? (Math.round(0x70 * screen.getActiveSpotlightAlpha() * hideFeedbackRowDimAlpha) << 24) : 0;
                }
                // Hide-feedback row
                {
                    BooleanSetting hf = module.getHideFeedback();
                    graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
                    boolean hfHovered = mouseX >= px && mouseX < px + contentWidth
                            && mouseY >= sy && mouseY < sy + SETTING_HEIGHT;
                    if (hfHovered) {
                        screen.reportHoveredElement(module.getHideFeedback(), module.getHideFeedback().getDescription());
                        graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
                    }
                    int textY = sy + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
                    int hfTextColor = TEXT_WHITE;
                    String hfName = hf.getDisplayName();
                    if (hf.get()) {
                        String check = "\u2714";
                        int checkW = font.width(check);
                        int checkX = px + contentWidth - checkW - 4;
                        int hfNameMaxW = checkX - (px + 5) - 2;
                        graphics.drawString(font, screen.ellipsize(hfName, hfNameMaxW), px + 5, textY, hfTextColor, false);
                        graphics.drawString(font, check, checkX, textY, category.getColor(), false);
                    } else {
                        int hfNameMaxW = px + contentWidth - 4 - (px + 5);
                        graphics.drawString(font, screen.ellipsize(hfName, hfNameMaxW), px + 5, textY, hfTextColor, false);
                    }
                    if (hfDim != 0) {
                        graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, hfDim);
                    }
                }
                sy += SETTING_HEIGHT;
            }

            // 1px border at the bottom of expanded section
            if (!isLastEntry) {
                double guiScale = screen.getMinecraft().getWindow().getGuiScale();
                double effectiveScale = guiScale * screen.getPanelScale();
                float d = (float) (1.0 / effectiveScale);
                float sf = (float) effectiveScale;
                var pose = graphics.pose();
                pose.pushMatrix();
                pose.scale(d, d);
                int pl = Math.round(px * sf);
                int pr = Math.round((px + contentWidth) * sf);
                int pbot = Math.round(sy * sf);
                graphics.fill(pl, pbot - 1, pr, pbot, 0x50FFFFFF);
                pose.popMatrix();
            }

            if (expandAnimating) {
                graphics.disableScissor();
            }
        }
    }

    int renderSettingsList(GuiGraphics graphics, List<Setting<?>> settings, int px, int sy, int mx, int my,
                           int indent, boolean[] lastAtLevel,
                           int dimColor, SettingGroup focusedGroup, Set<Setting<?>> undimmedSettings) {
        List<Setting<?>> visible = new ArrayList<>();
        for (Setting<?> s : settings) {
            if (s.isVisible()) visible.add(s);
        }

        for (int i = 0; i < visible.size(); i++) {
            Setting<?> setting = visible.get(i);
            boolean isLast = (i == visible.size() - 1);
            lastAtLevel[indent] = isLast;

            int settingDim;
            if (dimColor != 0) {
                settingDim = dimColor;
            } else {
                float alpha = settingDimAlphas.getOrDefault(setting, 0f);
                settingDim = alpha > 0.001f
                        ? (Math.round(0x70 * screen.getActiveSpotlightAlpha() * alpha) << 24) : 0;
            }

            renderSetting(graphics, setting, px, sy, mx, my, indent, lastAtLevel, settingDim);
            sy += SETTING_HEIGHT;
            if (setting instanceof EnumSetting<?> es && isEnumVisible(es)) {
                int dropdownFullH = es.getValues().size() * SETTING_HEIGHT;
                float progress = enumExpandProgress.getOrDefault(es, 0f);
                int animatedH = Math.round(dropdownFullH * easeInOutCubic(progress));
                if (animatedH > 0) {
                    boolean animating = progress < 1f;
                    if (animating) screen.enablePanelScissor(graphics, px, sy, px + contentWidth, sy + animatedH);
                    renderEnumDropdown(graphics, es, px, sy, mx, my, indent + 1, lastAtLevel, settingDim);
                    if (animating) graphics.disableScissor();
                }
                sy += animatedH;
            }
            if (setting instanceof ColorSetting cs && isColorVisible(cs)) {
                int pickerFullH = getColorPickerHeight(cs);
                float progress = colorExpandProgress.getOrDefault(cs, 0f);
                int animatedH = Math.round(pickerFullH * easeInOutCubic(progress));
                if (animatedH > 0) {
                    boolean animating = progress < 1f;
                    if (animating) screen.enablePanelScissor(graphics, px, sy, px + contentWidth, sy + animatedH);
                    renderColorPicker(graphics, cs, px, sy, mx, my, settingDim);
                    if (animating) graphics.disableScissor();
                }
                sy += animatedH;
            }
            if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                int expandedFullH = getMultiSelectExpandedHeight(ms);
                float progress = multiSelectExpandProgress.getOrDefault(ms, 0f);
                int animatedH = Math.round(expandedFullH * easeInOutCubic(progress));
                if (animatedH > 0) {
                    boolean animating = progress < 1f;
                    if (animating) screen.enablePanelScissor(graphics, px, sy, px + contentWidth, sy + animatedH);
                    renderMultiSelectExpanded(graphics, ms, px, sy, mx, my, settingDim);
                    if (animating) graphics.disableScissor();
                }
                sy += animatedH;
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                int expandedFullH = getListSettingExpandedHeight(ls);
                float progress = listSettingExpandProgress.getOrDefault(ls, 0f);
                int animatedH = Math.round(expandedFullH * easeInOutCubic(progress));
                if (animatedH > 0) {
                    boolean animating = progress < 1f;
                    if (animating) screen.enablePanelScissor(graphics, px, sy, px + contentWidth, sy + animatedH);
                    renderListSettingExpanded(graphics, ls, px, sy, mx, my, settingDim);
                    if (animating) graphics.disableScissor();
                }
                sy += animatedH;
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                int expandedFullH = getStringListExpandedHeight(sl);
                float progress = stringListExpandProgress.getOrDefault(sl, 0f);
                int animatedH = Math.round(expandedFullH * easeInOutCubic(progress));
                if (animatedH > 0) {
                    boolean animating = progress < 1f;
                    if (animating) screen.enablePanelScissor(graphics, px, sy, px + contentWidth, sy + animatedH);
                    renderStringListExpanded(graphics, sl, px, sy, mx, my, settingDim);
                    if (animating) graphics.disableScissor();
                }
                sy += animatedH;
            }
            if (setting instanceof MapSetting<?, ?> ms && isMapSettingVisible(ms)) {
                int expandedFullH = getMapSettingExpandedHeight(ms);
                float progress = mapSettingExpandProgress.getOrDefault(ms, 0f);
                int animatedH = Math.round(expandedFullH * easeInOutCubic(progress));
                if (animatedH > 0) {
                    boolean animating = progress < 1f;
                    if (animating) screen.enablePanelScissor(graphics, px, sy, px + contentWidth, sy + animatedH);
                    renderMapSettingExpanded(graphics, ms, px, sy, mx, my, settingDim);
                    if (animating) graphics.disableScissor();
                }
                sy += animatedH;
            }
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                int childrenFullH = getSettingsHeight(sg.getChildren());
                float progress = groupExpandProgress.getOrDefault(sg, 0f);
                int animatedH = Math.round(childrenFullH * easeInOutCubic(progress));
                if (animatedH > 0) {
                    boolean animating = progress < 1f;
                    if (animating) screen.enablePanelScissor(graphics, px, sy, px + contentWidth, sy + animatedH);
                    renderSettingsList(graphics, sg.getChildren(), px, sy, mx, my, indent + 1, lastAtLevel,
                            dimColor, focusedGroup, undimmedSettings);
                    if (animating) graphics.disableScissor();
                }
                sy += animatedH;
            }
        }
        return sy;
    }

    void renderKeybindRow(GuiGraphics graphics, int px, int sy, int mx, int my, int dimColor) {
        var font = screen.getFont();
        boolean hovered = mx >= px && mx <= px + contentWidth && my >= sy && my < sy + SETTING_HEIGHT;
        int textY = sy + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;

        if (hovered) {
            screen.reportHoveredElement(module.getKeybind(), module.getKeybind().getDescription());
        }

        graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
        if (hovered) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
        }

        KeybindSetting kb = module.getKeybind();
        boolean listening = screen.listeningKeybind == kb;
        graphics.drawString(font, "Bind", px + 5, textY, TEXT_WHITE, false);

        String keyStr = listening ? "[...]" : "[" + kb.getKeyName() + "]";
        int keyX = px + contentWidth - font.width(keyStr) - 4;
        if (listening) {
            graphics.drawString(font, keyStr, keyX, textY, category.getColor(), false);
        } else {
            int bC = TEXT_GRAY, kC = kb.isBound() ? TEXT_WHITE : TEXT_GRAY;
            int cx = keyX;
            graphics.drawString(font, "[", cx, textY, bC, false);  cx += font.width("[");
            graphics.drawString(font, kb.getKeyName(), cx, textY, kC, false);  cx += font.width(kb.getKeyName());
            graphics.drawString(font, "]", cx, textY, bC, false);
        }

        String modeStr = kb.getMode() == KeybindSetting.KeybindMode.HOLD ? "Hold" : "Toggle";
        int modeX = keyX - font.width(modeStr) - 4;
        graphics.drawString(font, modeStr, modeX, textY, TEXT_GRAY, false);

        if (dimColor != 0) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, dimColor);
        }
    }

    void renderSetting(GuiGraphics graphics, Setting<?> setting, int px, int sy, int mx, int my, int indent, boolean[] lastAtLevel, int dimColor) {
        var font = screen.getFont();
        boolean hovered = mx >= px && mx <= px + contentWidth && my >= sy && my < sy + SETTING_HEIGHT;

        if (hovered) {
            screen.reportHoveredElement(setting, setting.getDescription());
        }

        int textY = sy + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
        int treeBaseX = px + 3;
        int textX = treeBaseX + (indent + 1) * INDENT_WIDTH + 2;
        int treeColor = TEXT_DARK_GRAY;

        // Tree guide lines - hidden when marquee is active
        boolean isMarqueeActive = (marqueeHovered == setting);
        if (!isMarqueeActive) {
            for (int lvl = 0; lvl < indent; lvl++) {
                if (!lastAtLevel[lvl]) {
                    int lineX = treeBaseX + lvl * INDENT_WIDTH + INDENT_WIDTH / 2;
                    graphics.fill(lineX, sy, lineX + 1, sy + SETTING_HEIGHT, treeColor);
                }
            }
            {
                int lineX = treeBaseX + indent * INDENT_WIDTH + INDENT_WIDTH / 2;
                int midY = sy + SETTING_HEIGHT / 2;
                boolean isLast = lastAtLevel[indent];
                graphics.fill(lineX, sy, lineX + 1, isLast ? midY + 1 : sy + SETTING_HEIGHT, treeColor);
                graphics.fill(lineX, midY, lineX + INDENT_WIDTH / 2 + 1, midY + 1, treeColor);
            }
        }

        if (setting instanceof SettingGroup sg) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            boolean groupActive = sg.isToggleable() && sg.get();
            if (groupActive) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | 0x40000000;
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, activeColor);
            }
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            if (groupActive) {
                graphics.fill(px, sy, px + 1, sy + SETTING_HEIGHT, category.getColor());
            }
            int groupTextColor = TEXT_WHITE;
            float groupProgress = groupExpandProgress.getOrDefault(sg, 0f);
            int arrowX = px + contentWidth - font.width(">") - 4;
            String name = setting.getDisplayName();
            int nameW = font.width(name);
            int marqueeLeft = px + 3;
            int marqueeRight = arrowX - 2;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && nameW > staticAvailW && marqueeAvailW > 0) {
                initMarquee(setting, nameW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name, marqueeLeft - scrollPx, textY, groupTextColor, false);
                graphics.disableScissor();
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int nameMaxW = arrowX - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, groupTextColor, false);
            }
            screen.drawArrow(graphics, arrowX, textY, groupProgress, (hovered || groupActive) ? TEXT_GRAY : TEXT_DARK_GRAY);

        } else if (setting instanceof NumberSetting<?> num) {
            boolean isEditing = screen.activeInput != null && screen.activeInput.setting == num;
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered && !isEditing) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }

            if (isEditing) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, 0xFF0A0A0A);
                graphics.fill(px, sy + SETTING_HEIGHT - 1, px + contentWidth, sy + SETTING_HEIGHT, category.getColor());

                TextInputState inp = screen.activeInput;
                String txt = inp.text.toString();
                int clampedCursor = Math.min(inp.cursor, txt.length());
                int inputX = px + 2;
                int inputY = textY;

                int resetBoxSize = SETTING_HEIGHT;
                int resetBoxX = px + contentWidth - resetBoxSize;
                int iconW = font.width(RESET_ICON);
                int iconDrawX = resetBoxX + (resetBoxSize - iconW) / 2;
                int iconDrawY = sy + (SETTING_HEIGHT - font.lineHeight) / 2;
                int textClipRight = resetBoxX;
                int visibleWidth = textClipRight - inputX;

                int cursorPixelX = font.width(txt.substring(0, clampedCursor));
                if (cursorPixelX - inp.scrollOffset > visibleWidth) inp.scrollOffset = cursorPixelX - visibleWidth;
                if (cursorPixelX - inp.scrollOffset < 0) inp.scrollOffset = cursorPixelX;
                if (inp.scrollOffset < 0) inp.scrollOffset = 0;
                int totalTextW = font.width(txt);
                if (totalTextW <= visibleWidth) inp.scrollOffset = 0;

                int scrolledInputX = inputX - inp.scrollOffset;

                graphics.enableScissor(px, sy, textClipRight, sy + SETTING_HEIGHT);
                int[] sel = inp.selection();
                if (sel != null) {
                    int selStartX = scrolledInputX + font.width(txt.substring(0, Math.min(sel[0], txt.length())));
                    int selEndX = scrolledInputX + font.width(txt.substring(0, Math.min(sel[1], txt.length())));
                    graphics.fill(selStartX, sy + 1, selEndX, sy + SETTING_HEIGHT - 1,
                            (category.getColor() & 0x00FFFFFF) | 0x60000000);
                }
                graphics.drawString(font, txt, scrolledInputX, inputY, TEXT_WHITE, false);
                long time = System.currentTimeMillis();
                if ((time / 500) % 2 == 0) {
                    int cursorX = scrolledInputX + font.width(txt.substring(0, clampedCursor));
                    graphics.fill(cursorX, sy + 2, cursorX + 1, sy + SETTING_HEIGHT - 2, TEXT_WHITE);
                }
                graphics.disableScissor();

                boolean resetHovered = mx >= resetBoxX && mx < resetBoxX + resetBoxSize && my >= sy && my < sy + SETTING_HEIGHT;
                graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, resetHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
            } else {
                double ratio = (num.doubleValue() - num.minDouble()) / (num.maxDouble() - num.minDouble());
                int fillWidth = (int) (contentWidth * ratio);
                int fillColor = (category.getColor() & 0x00FFFFFF) | 0x40000000;
                graphics.fill(px, sy, px + fillWidth, sy + SETTING_HEIGHT, fillColor);

                String name = setting.getDisplayName();
                String val = formatNumber(num.doubleValue(), num.stepDouble());
                String combined = name + "  " + val;
                int fullCombinedW = font.width(combined);
                int marqueeLeft = px + 3;
                int marqueeRight = px + contentWidth - 4;
                int marqueeAvailW = marqueeRight - marqueeLeft;
                int staticAvailW = marqueeRight - textX;
                if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                    initMarquee(setting, fullCombinedW - marqueeAvailW);
                    int scrollPx = (int) getMarqueeOffset();
                    screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                    graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                    graphics.drawString(font, val, marqueeLeft - scrollPx + font.width(name + "  "), textY, category.getColor(), false);
                    graphics.disableScissor();
                } else if (hovered && fullCombinedW > staticAvailW) {
                    marqueeHovered = setting;
                    int valWidth = font.width(val);
                    int valX = px + contentWidth - valWidth - 4;
                    graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                    graphics.drawString(font, val, valX, textY, category.getColor(), false);
                } else {
                    if (hovered && marqueeHovered == setting) marqueeHovered = null;
                    int valWidth = font.width(val);
                    int valX = px + contentWidth - valWidth - 4;
                    int nameMaxW = valX - textX - 2;
                    graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, TEXT_WHITE, false);
                    graphics.drawString(font, val, valX, textY, category.getColor(), false);
                }
            }

        } else if (setting instanceof BooleanSetting bool) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (bool.get()) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | 0x40000000;
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, activeColor);
            }
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            if (bool.get()) {
                graphics.fill(px, sy, px + 1, sy + SETTING_HEIGHT, category.getColor());
            }
            int boolTextColor = TEXT_WHITE;
            String check = "\u2714";
            String name = setting.getDisplayName();
            int marqueeLeft = px + 3;
            int marqueeRight = px + contentWidth - 4;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (bool.get()) {
                String combined = name + "  " + check;
                int fullCombinedW = font.width(combined);
                if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                    initMarquee(setting, fullCombinedW - marqueeAvailW);
                    int scrollPx = (int) getMarqueeOffset();
                    screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                    graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, boolTextColor, false);
                    graphics.drawString(font, check, marqueeLeft - scrollPx + font.width(name + "  "), textY, category.getColor(), false);
                    graphics.disableScissor();
                } else if (hovered && fullCombinedW > staticAvailW) {
                    marqueeHovered = setting;
                    int checkW = font.width(check);
                    int checkX = px + contentWidth - checkW - 4;
                    graphics.drawString(font, name, marqueeLeft, textY, boolTextColor, false);
                    graphics.drawString(font, check, checkX, textY, category.getColor(), false);
                } else {
                    if (hovered && marqueeHovered == setting) marqueeHovered = null;
                    int checkW = font.width(check);
                    int checkX = px + contentWidth - checkW - 4;
                    int nameMaxW = checkX - textX - 2;
                    graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, boolTextColor, false);
                    graphics.drawString(font, check, checkX, textY, category.getColor(), false);
                }
            } else {
                int nameW = font.width(name);
                int nameAvailW = px + contentWidth - 4 - textX;
                if (hovered && nameW > nameAvailW && marqueeAvailW > 0) {
                    initMarquee(setting, nameW - marqueeAvailW);
                    int scrollPx = (int) getMarqueeOffset();
                    screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                    graphics.drawString(font, name, marqueeLeft - scrollPx, textY, boolTextColor, false);
                    graphics.disableScissor();
                } else {
                    if (hovered && marqueeHovered == setting) marqueeHovered = null;
                    graphics.drawString(font, screen.ellipsize(name, nameAvailW), textX, textY, boolTextColor, false);
                }
            }

        } else if (setting instanceof EnumSetting<?> enumSetting) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            String name = setting.getDisplayName();
            String val = EnumNames.of(enumSetting.get());
            String combined = name + "  " + val;
            int fullCombinedW = font.width(combined);
            int marqueeLeft = px + 3;
            int marqueeRight = px + contentWidth - 4;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                initMarquee(setting, fullCombinedW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                graphics.drawString(font, val, marqueeLeft - scrollPx + font.width(name + "  "), textY, category.getColor(), false);
                graphics.disableScissor();
            } else if (hovered && fullCombinedW > staticAvailW) {
                marqueeHovered = setting;
                int valWidth = font.width(val);
                int valX = px + contentWidth - valWidth - 4;
                graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                graphics.drawString(font, val, valX, textY, category.getColor(), false);
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int valWidth = font.width(val);
                int valX = px + contentWidth - valWidth - 4;
                int nameMaxW = valX - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, TEXT_WHITE, false);
                graphics.drawString(font, val, valX, textY, category.getColor(), false);
            }

        } else if (setting instanceof StringSetting strSetting) {
            boolean isEditing = screen.activeInput != null && screen.activeInput.setting == strSetting;
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered && !isEditing) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }

            if (isEditing) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, 0xFF0A0A0A);
                graphics.fill(px, sy + SETTING_HEIGHT - 1, px + contentWidth, sy + SETTING_HEIGHT, category.getColor());

                TextInputState inp = screen.activeInput;
                String txt = inp.text.toString();
                int clampedCursor = Math.min(inp.cursor, txt.length());
                int inputX = px + 2;
                int inputY = textY;

                int resetBoxSize = SETTING_HEIGHT;
                int resetBoxX = px + contentWidth - resetBoxSize;
                int iconW = font.width(RESET_ICON);
                int iconDrawX = resetBoxX + (resetBoxSize - iconW) / 2;
                int iconDrawY = sy + (SETTING_HEIGHT - font.lineHeight) / 2;
                int textClipRight = resetBoxX;
                int visibleWidth = textClipRight - inputX;

                int cursorPixelX = font.width(txt.substring(0, clampedCursor));
                if (cursorPixelX - inp.scrollOffset > visibleWidth) inp.scrollOffset = cursorPixelX - visibleWidth;
                if (cursorPixelX - inp.scrollOffset < 0) inp.scrollOffset = cursorPixelX;
                if (inp.scrollOffset < 0) inp.scrollOffset = 0;
                int totalTextW = font.width(txt);
                if (totalTextW <= visibleWidth) inp.scrollOffset = 0;

                int scrolledInputX = inputX - inp.scrollOffset;

                graphics.enableScissor(px, sy, textClipRight, sy + SETTING_HEIGHT);
                int[] sel = inp.selection();
                if (sel != null) {
                    int selStartX = scrolledInputX + font.width(txt.substring(0, Math.min(sel[0], txt.length())));
                    int selEndX = scrolledInputX + font.width(txt.substring(0, Math.min(sel[1], txt.length())));
                    graphics.fill(selStartX, sy + 1, selEndX, sy + SETTING_HEIGHT - 1,
                            (category.getColor() & 0x00FFFFFF) | 0x60000000);
                }
                graphics.drawString(font, txt, scrolledInputX, inputY, TEXT_WHITE, false);
                long time = System.currentTimeMillis();
                if ((time / 500) % 2 == 0) {
                    int cursorX = scrolledInputX + font.width(txt.substring(0, clampedCursor));
                    graphics.fill(cursorX, sy + 2, cursorX + 1, sy + SETTING_HEIGHT - 2, TEXT_WHITE);
                }
                graphics.disableScissor();

                boolean resetHovered = mx >= resetBoxX && mx < resetBoxX + resetBoxSize && my >= sy && my < sy + SETTING_HEIGHT;
                graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, resetHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
            } else {
                String name = setting.getDisplayName();
                String val = strSetting.get() != null ? strSetting.get() : "";
                String combined = name + "  " + val;
                int fullCombinedW = font.width(combined);
                int marqueeLeft = px + 3;
                int marqueeRight = px + contentWidth - 4;
                int marqueeAvailW = marqueeRight - marqueeLeft;
                int staticAvailW = marqueeRight - textX;
                if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                    initMarquee(setting, fullCombinedW - marqueeAvailW);
                    int scrollPx = (int) getMarqueeOffset();
                    screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                    graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                    graphics.drawString(font, val, marqueeLeft - scrollPx + font.width(name + "  "), textY, category.getColor(), false);
                    graphics.disableScissor();
                } else if (hovered && fullCombinedW > staticAvailW) {
                    marqueeHovered = setting;
                    int valWidth = font.width(val);
                    int valX = px + contentWidth - valWidth - 4;
                    graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                    graphics.drawString(font, val, valX, textY, category.getColor(), false);
                } else {
                    if (hovered && marqueeHovered == setting) marqueeHovered = null;
                    int nameW = font.width(name);
                    int maxValW = px + contentWidth - 4 - textX - nameW - 4;
                    String displayVal = screen.ellipsize(val, maxValW);
                    int valWidth = font.width(displayVal);
                    graphics.drawString(font, name, textX, textY, TEXT_WHITE, false);
                    graphics.drawString(font, displayVal, px + contentWidth - valWidth - 4, textY, category.getColor(), false);
                }
            }

        } else if (setting instanceof ActionSetting) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            String name = setting.getDisplayName();
            int nameMaxW = px + contentWidth - 4 - textX;
            graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, hovered ? category.getColor() : TEXT_GRAY, false);

        } else if (setting instanceof ColorSetting colorSetting) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            boolean colorActive = colorSetting.isToggleable() && colorSetting.isEnabled();
            if (colorActive) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | 0x40000000;
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, activeColor);
            }
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            if (colorActive) {
                graphics.fill(px, sy, px + 1, sy + SETTING_HEIGHT, category.getColor());
            }
            int colorTextColor = TEXT_WHITE;

            int cbY = sy + 3;
            int swatchColor = colorSetting.toARGB();
            int swatchX = px + contentWidth - 12;
            String name = setting.getDisplayName();
            int nameW = font.width(name);
            int marqueeLeft = px + 3;
            int marqueeRight = swatchX - 2;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && nameW > staticAvailW && marqueeAvailW > 0) {
                initMarquee(setting, nameW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name, marqueeLeft - scrollPx, textY, colorTextColor, false);
                graphics.disableScissor();
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int nameMaxW = swatchX - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, colorTextColor, false);
            }
            if (colorSetting.isAlphaEnabled()) {
                for (int cy = 0; cy < 8; cy += 2) {
                    for (int cx = 0; cx < 8; cx += 2) {
                        int checker = ((cx + cy) % 4 == 0) ? 0xFF999999 : 0xFF666666;
                        graphics.fill(swatchX + cx, cbY + cy, swatchX + cx + 2, cbY + cy + 2, checker);
                    }
                }
            }
            graphics.fill(swatchX, cbY, swatchX + 8, cbY + 8, swatchColor);

        } else if (setting instanceof MultiSelectSetting msSetting) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            String name = setting.getDisplayName();
            String countStr = msSetting.selectedCount() + " selected";
            float msProgress = multiSelectExpandProgress.getOrDefault(msSetting, 0f);
            int arrowX = px + contentWidth - font.width(">") - 4;
            int countArrowGap = 8;
            screen.drawArrow(graphics, arrowX, textY, msProgress, hovered ? TEXT_GRAY : TEXT_DARK_GRAY);
            String combined = name + "  " + countStr;
            int fullCombinedW = font.width(combined);
            int marqueeLeft = px + 3;
            int marqueeRight = arrowX - countArrowGap;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                initMarquee(setting, fullCombinedW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, marqueeLeft - scrollPx + font.width(name + "  "), textY, TEXT_DARK_GRAY, false);
                graphics.disableScissor();
            } else if (hovered && fullCombinedW > staticAvailW) {
                marqueeHovered = setting;
                int countW = font.width(countStr);
                int countX = arrowX - countArrowGap - countW;
                graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, countX, textY, TEXT_DARK_GRAY, false);
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int maxCountW = Math.max(0, arrowX - countArrowGap - textX - font.width(name) - 6);
                if (maxCountW > 0) {
                    String displayCount = screen.ellipsize(countStr, maxCountW);
                    int displayCountW = font.width(displayCount);
                    int countX = arrowX - countArrowGap - displayCountW;
                    graphics.drawString(font, displayCount, countX, textY, TEXT_DARK_GRAY, false);
                }
                int nameMaxW = arrowX - countArrowGap - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, TEXT_WHITE, false);
            }

        } else if (setting instanceof ListSetting<?> lsSetting && !lsSetting.isEditable()) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            String name = setting.getDisplayName();
            String countStr = lsSetting.selectedCount() + " selected";
            float lsProgress = listSettingExpandProgress.getOrDefault(lsSetting, 0f);
            int arrowX = px + contentWidth - font.width(">") - 4;
            int countArrowGap = 8;
            screen.drawArrow(graphics, arrowX, textY, lsProgress, hovered ? TEXT_GRAY : TEXT_DARK_GRAY);
            String combined = name + "  " + countStr;
            int fullCombinedW = font.width(combined);
            int marqueeLeft = px + 3;
            int marqueeRight = arrowX - countArrowGap;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                initMarquee(setting, fullCombinedW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, marqueeLeft - scrollPx + font.width(name + "  "), textY, TEXT_DARK_GRAY, false);
                graphics.disableScissor();
            } else if (hovered && fullCombinedW > staticAvailW) {
                marqueeHovered = setting;
                int countW = font.width(countStr);
                int countX = arrowX - countArrowGap - countW;
                graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, countX, textY, TEXT_DARK_GRAY, false);
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int maxCountW = Math.max(0, arrowX - countArrowGap - textX - font.width(name) - 6);
                if (maxCountW > 0) {
                    String displayCount = screen.ellipsize(countStr, maxCountW);
                    int displayCountW = font.width(displayCount);
                    int countX = arrowX - countArrowGap - displayCountW;
                    graphics.drawString(font, displayCount, countX, textY, TEXT_DARK_GRAY, false);
                }
                int nameMaxW = arrowX - countArrowGap - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, TEXT_WHITE, false);
            }

        } else if (setting instanceof ListSetting<?> slSetting && slSetting.isEditable()) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            String name = setting.getDisplayName();
            String countStr = slSetting.entryCount() + " entries";
            float slProgress = stringListExpandProgress.getOrDefault(slSetting, 0f);
            int arrowX = px + contentWidth - font.width(">") - 4;
            screen.drawArrow(graphics, arrowX, textY, slProgress, hovered ? TEXT_GRAY : TEXT_DARK_GRAY);
            String combined = name + "  " + countStr;
            int fullCombinedW = font.width(combined);
            int marqueeLeft = px + 3;
            int marqueeRight = arrowX - 2;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                initMarquee(setting, fullCombinedW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, marqueeLeft - scrollPx + font.width(name + "  "), textY, TEXT_DARK_GRAY, false);
                graphics.disableScissor();
            } else if (hovered && fullCombinedW > staticAvailW) {
                marqueeHovered = setting;
                int countW = font.width(countStr);
                graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, arrowX - countW - 2, textY, TEXT_DARK_GRAY, false);
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int countW = font.width(countStr);
                int maxCountW = arrowX - textX - font.width(name) - 6;
                if (maxCountW > 0) {
                    graphics.drawString(font, screen.ellipsize(countStr, maxCountW),
                            arrowX - Math.min(countW, maxCountW) - 2, textY, TEXT_DARK_GRAY, false);
                }
                int nameMaxW = arrowX - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, TEXT_WHITE, false);
            }

        } else if (setting instanceof MapSetting<?, ?> mapSetting) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            String name = setting.getDisplayName();
            String countStr = mapSetting.entryCount() + " entries";
            float mpProgress = mapSettingExpandProgress.getOrDefault(mapSetting, 0f);
            int arrowX = px + contentWidth - font.width(">") - 4;
            screen.drawArrow(graphics, arrowX, textY, mpProgress, hovered ? TEXT_GRAY : TEXT_DARK_GRAY);
            String combined = name + "  " + countStr;
            int fullCombinedW = font.width(combined);
            int marqueeLeft = px + 3;
            int marqueeRight = arrowX - 2;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                initMarquee(setting, fullCombinedW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, marqueeLeft - scrollPx + font.width(name + "  "), textY, TEXT_DARK_GRAY, false);
                graphics.disableScissor();
            } else if (hovered && fullCombinedW > staticAvailW) {
                marqueeHovered = setting;
                int countW = font.width(countStr);
                graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                graphics.drawString(font, countStr, arrowX - countW - 2, textY, TEXT_DARK_GRAY, false);
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int countW = font.width(countStr);
                int maxCountW = arrowX - textX - font.width(name) - 6;
                if (maxCountW > 0) {
                    graphics.drawString(font, screen.ellipsize(countStr, maxCountW),
                            arrowX - Math.min(countW, maxCountW) - 2, textY, TEXT_DARK_GRAY, false);
                }
                int nameMaxW = arrowX - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, TEXT_WHITE, false);
            }

        } else if (setting instanceof KeybindSetting kbSetting) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            boolean listening = screen.listeningKeybind == kbSetting;
            String name = setting.getDisplayName();
            String kbName = kbSetting.getKeyName();
            String keyStr = listening ? "[...]" : "[" + kbName + "]";
            int bracketColor = listening ? category.getColor() : TEXT_GRAY;
            int keyColor = listening ? category.getColor() : (kbSetting.isBound() ? TEXT_WHITE : TEXT_GRAY);
            String combined = name + "  " + keyStr;
            int fullCombinedW = font.width(combined);
            int marqueeLeft = px + 3;
            int marqueeRight = px + contentWidth - 4;
            int marqueeAvailW = marqueeRight - marqueeLeft;
            int staticAvailW = marqueeRight - textX;
            if (hovered && fullCombinedW > marqueeAvailW && marqueeAvailW > 0) {
                initMarquee(setting, fullCombinedW - marqueeAvailW);
                int scrollPx = (int) getMarqueeOffset();
                screen.enablePanelScissor(graphics, marqueeLeft, sy, marqueeRight, sy + SETTING_HEIGHT);
                graphics.drawString(font, name + "  ", marqueeLeft - scrollPx, textY, TEXT_WHITE, false);
                int kbBaseX = marqueeLeft - scrollPx + font.width(name + "  ");
                graphics.drawString(font, "[", kbBaseX, textY, bracketColor, false);
                graphics.drawString(font, kbName, kbBaseX + font.width("["), textY, keyColor, false);
                graphics.drawString(font, "]", kbBaseX + font.width("[" + kbName), textY, bracketColor, false);
                graphics.disableScissor();
            } else if (hovered && fullCombinedW > staticAvailW) {
                marqueeHovered = setting;
                int keyW = font.width(keyStr);
                int keyX = px + contentWidth - keyW - 4;
                graphics.drawString(font, name, marqueeLeft, textY, TEXT_WHITE, false);
                int cx2 = keyX;
                graphics.drawString(font, "[", cx2, textY, bracketColor, false);  cx2 += font.width("[");
                graphics.drawString(font, kbName, cx2, textY, keyColor, false);  cx2 += font.width(kbName);
                graphics.drawString(font, "]", cx2, textY, bracketColor, false);
            } else {
                if (hovered && marqueeHovered == setting) marqueeHovered = null;
                int keyW = font.width(keyStr);
                int keyX = px + contentWidth - keyW - 4;
                int nameMaxW = keyX - textX - 2;
                graphics.drawString(font, screen.ellipsize(name, nameMaxW), textX, textY, TEXT_WHITE, false);
                int cx3 = keyX;
                graphics.drawString(font, "[", cx3, textY, bracketColor, false);  cx3 += font.width("[");
                graphics.drawString(font, kbName, cx3, textY, keyColor, false);  cx3 += font.width(kbName);
                graphics.drawString(font, "]", cx3, textY, bracketColor, false);
            }
        }

        // Clear marquee when no longer hovering the tracked setting
        if (!hovered && marqueeHovered == setting) {
            marqueeHovered = null;
        }

        if (dimColor != 0) {
            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, dimColor);
        }

        if (screen.isSearchSpotlightTarget(this, setting)) {
            drawSearchSpotlightHighlight(graphics, px, sy, contentWidth, SETTING_HEIGHT);
        }
    }

    int renderEnumDropdown(GuiGraphics graphics, EnumSetting<?> es, int px, int sy,
                           int mx, int my, int indent, boolean[] lastAtLevel, int dimColor) {
        var font = screen.getFont();
        var values = es.getValues();
        for (int j = 0; j < values.size(); j++) {
            Enum<?> option = values.get(j);
            boolean isLast = (j == values.size() - 1);
            lastAtLevel[indent] = isLast;

            boolean hovered = mx >= px && mx <= px + contentWidth && my >= sy && my < sy + SETTING_HEIGHT;
            int textY = sy + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            int treeBaseX = px + 3;
            int textX = treeBaseX + (indent + 1) * INDENT_WIDTH + 2;
            int treeColor = TEXT_DARK_GRAY;

            for (int lvl = 0; lvl < indent; lvl++) {
                if (!lastAtLevel[lvl]) {
                    int lineX = treeBaseX + lvl * INDENT_WIDTH + INDENT_WIDTH / 2;
                    graphics.fill(lineX, sy, lineX + 1, sy + SETTING_HEIGHT, treeColor);
                }
            }
            {
                int lineX = treeBaseX + indent * INDENT_WIDTH + INDENT_WIDTH / 2;
                int midY = sy + SETTING_HEIGHT / 2;
                graphics.fill(lineX, sy, lineX + 1, isLast ? midY + 1 : sy + SETTING_HEIGHT, treeColor);
                graphics.fill(lineX, midY, lineX + INDENT_WIDTH / 2 + 1, midY + 1, treeColor);
            }

            graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, SETTING_BG);
            boolean selected = option == es.get();
            if (selected) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | 0x40000000;
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, activeColor);
            }
            if (hovered) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            int textColor = selected ? category.getColor() : (hovered ? TEXT_WHITE : TEXT_GRAY);
            graphics.drawString(font, EnumNames.of(option), textX, textY, textColor, false);

            if (dimColor != 0) {
                graphics.fill(px, sy, px + contentWidth, sy + SETTING_HEIGHT, dimColor);
            }
            sy += SETTING_HEIGHT;
        }
        return sy;
    }

    // ── Color Picker ──

    int renderColorPicker(GuiGraphics graphics, ColorSetting cs, int px, int sy, int mx, int my, int dimColor) {
        var font = screen.getFont();
        int startY = sy;
        int cw = contentWidth;
        int totalH = getColorPickerHeight(cs);
        graphics.fill(px, sy, px + cw, sy + totalH, SETTING_BG);

        sy += PICKER_PAD;

        // SV area
        int svX = px + PICKER_PAD;
        int svY = sy;
        int svW = cw - PICKER_PAD * 2;
        int svH = PICKER_SV_HEIGHT;

        int hueColor = hsvToRgb(pickerHue, 1, 1);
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

        int cursorX = svX + (int) (pickerSat * (svW - 1));
        int cursorY = svY + (int) ((1 - pickerVal) * (svH - 1));
        graphics.fill(cursorX - 2, cursorY, cursorX + 3, cursorY + 1, 0xFFFFFFFF);
        graphics.fill(cursorX, cursorY - 2, cursorX + 1, cursorY + 3, 0xFFFFFFFF);
        graphics.fill(cursorX - 1, cursorY, cursorX + 2, cursorY + 1, 0xFF000000);
        graphics.fill(cursorX, cursorY - 1, cursorX + 1, cursorY + 2, 0xFF000000);

        sy += svH + PICKER_BAR_GAP;

        // Hue bar
        int barX = px + PICKER_PAD;
        int barW = cw - PICKER_PAD * 2;
        int hueY = sy;
        for (int col = 0; col < barW; col++) {
            float h = (float) col / (barW - 1) * 360;
            int c = hsvToRgb(h, 1, 1);
            graphics.fill(barX + col, hueY, barX + col + 1, hueY + PICKER_BAR_HEIGHT, 0xFF000000 | c);
        }
        int hueInd = barX + (int) (pickerHue / 360 * (barW - 1));
        graphics.fill(hueInd, hueY - 1, hueInd + 1, hueY + PICKER_BAR_HEIGHT + 1, 0xFFFFFFFF);

        sy += PICKER_BAR_HEIGHT + PICKER_BAR_GAP;

        // Mode toggle row
        int modeY = sy;
        String[] modes = {"HEX", "RGB", "HSL", "RNB"};
        ColorPickerMode[] modeValues = ColorPickerMode.values();
        int modeButtonW = (cw - PICKER_PAD * 2) / 4;
        for (int i = 0; i < 4; i++) {
            int bx = px + PICKER_PAD + i * modeButtonW;
            int bw = (i == 3) ? (cw - PICKER_PAD * 2 - 3 * modeButtonW) : modeButtonW;
            boolean active = screen.colorPickerMode == modeValues[i];
            boolean modeHovered = mx >= bx && mx < bx + bw && my >= modeY && my < modeY + SETTING_HEIGHT;

            graphics.fill(bx, modeY, bx + bw, modeY + SETTING_HEIGHT,
                    active ? ((category.getColor() & 0x00FFFFFF) | 0x60000000) : 0xFF1A1A1A);
            if (modeHovered) {
                graphics.fill(bx, modeY, bx + bw, modeY + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            int tw = font.width(modes[i]);
            int textY = modeY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            graphics.drawString(font, modes[i], bx + (bw - tw) / 2, textY, active ? TEXT_WHITE : TEXT_GRAY, false);
        }
        sy += SETTING_HEIGHT;

        // Control rows
        int rgb = hsvToRgb(pickerHue, pickerSat, pickerVal);
        int accent = (category.getColor() & 0x00FFFFFF) | 0x50000000;
        int padX = px + PICKER_PAD;
        int padW = cw - PICKER_PAD * 2;

        int editingRow = -1;
        if (screen.activeInput != null && screen.activeInput.setting == cs && screen.activeInput.colorPickerRow >= 0) {
            editingRow = screen.activeInput.colorPickerRow;
        }

        int rowIdx = 0;
        switch (screen.colorPickerMode) {
            case HEX -> {
                String hexStr = String.format("#%06X", rgb & 0xFFFFFF);
                if (editingRow == 0) {
                    sy = renderControlTextInput(graphics, cs, padX, sy, padW, mx, my);
                } else {
                    graphics.fill(padX, sy, padX + padW, sy + SETTING_HEIGHT, 0xFF1A1A1A);
                    boolean hexHover = mx >= padX && mx < padX + padW && my >= sy && my < sy + SETTING_HEIGHT;
                    if (hexHover) graphics.fill(padX, sy, padX + padW, sy + SETTING_HEIGHT, MODULE_HOVER_BG);
                    int textY = sy + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
                    graphics.drawString(font, hexStr, padX + 2, textY, TEXT_WHITE, false);

                    // Reset icon
                    int resetBoxSize = SETTING_HEIGHT;
                    int resetBoxX = padX + padW - resetBoxSize;
                    int iconW = font.width(RESET_ICON);
                    int iconDrawX = resetBoxX + (resetBoxSize - iconW) / 2;
                    int iconDrawY = sy + (SETTING_HEIGHT - font.lineHeight) / 2;
                    boolean resetHovered = mx >= resetBoxX && mx < resetBoxX + resetBoxSize && my >= sy && my < sy + SETTING_HEIGHT;
                    graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, resetHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
                    sy += SETTING_HEIGHT;
                }
                rowIdx = 1;
            }
            case RGB -> {
                sy = renderControlSlider(graphics, cs, "Red", getColorControlSetting(cs, 0), padX, sy, padW, accent, mx, my, editingRow == 0);
                sy = renderControlSlider(graphics, cs, "Green", getColorControlSetting(cs, 1), padX, sy, padW, accent, mx, my, editingRow == 1);
                sy = renderControlSlider(graphics, cs, "Blue", getColorControlSetting(cs, 2), padX, sy, padW, accent, mx, my, editingRow == 2);
                rowIdx = 3;
            }
            case HSL -> {
                sy = renderControlSlider(graphics, cs, "Hue", getColorControlSetting(cs, 0), padX, sy, padW, accent, mx, my, editingRow == 0);
                sy = renderControlSlider(graphics, cs, "Saturation", getColorControlSetting(cs, 1), padX, sy, padW, accent, mx, my, editingRow == 1);
                sy = renderControlSlider(graphics, cs, "Lightness", getColorControlSetting(cs, 2), padX, sy, padW, accent, mx, my, editingRow == 2);
                rowIdx = 3;
            }
            case RAINBOW -> {
                sy = renderControlSlider(graphics, cs, "Speed", getColorControlSetting(cs, 0), padX, sy, padW, accent, mx, my, editingRow == 0);
                sy = renderControlSlider(graphics, cs, "Saturation", getColorControlSetting(cs, 1), padX, sy, padW, accent, mx, my, editingRow == 1);
                sy = renderControlSlider(graphics, cs, "Lightness", getColorControlSetting(cs, 2), padX, sy, padW, accent, mx, my, editingRow == 2);
                rowIdx = 3;
            }
        }
        if (cs.isAlphaEnabled()) {
            sy = renderControlSlider(graphics, cs, "Alpha", getColorControlSetting(cs, rowIdx), padX, sy, padW, accent, mx, my, editingRow == rowIdx);
        }

        sy += PICKER_PAD;

        if (dimColor != 0) {
            graphics.fill(px, startY, px + cw, sy, dimColor);
        }
        return sy;
    }

    private NumberSetting<Integer> getColorControlSetting(ColorSetting cs, int row) {
        int rgb = hsvToRgb(pickerHue, pickerSat, pickerVal);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;

        return switch (screen.colorPickerMode) {
            case HEX -> {
                if (row == 1 && cs.isAlphaEnabled()) {
                    yield new NumberSetting<Integer>("Alpha", cs.getAlpha()).min(0).max(255).step(1);
                }
                yield null;
            }
            case RGB -> {
                yield switch (row) {
                    case 0 -> new NumberSetting<Integer>("Red", r).min(0).max(255).step(1);
                    case 1 -> new NumberSetting<Integer>("Green", g).min(0).max(255).step(1);
                    case 2 -> new NumberSetting<Integer>("Blue", b).min(0).max(255).step(1);
                    case 3 -> cs.isAlphaEnabled()
                            ? new NumberSetting<Integer>("Alpha", cs.getAlpha()).min(0).max(255).step(1)
                            : null;
                    default -> null;
                };
            }
            case HSL -> {
                float[] hsl = rgbToHsl(r, g, b);
                yield switch (row) {
                    case 0 -> new NumberSetting<Integer>("Hue", (int) hsl[0]).min(0).max(360).step(1);
                    case 1 -> new NumberSetting<Integer>("Saturation", (int) (hsl[1] * 100)).min(0).max(100).step(1);
                    case 2 -> new NumberSetting<Integer>("Lightness", (int) (hsl[2] * 100)).min(0).max(100).step(1);
                    case 3 -> cs.isAlphaEnabled()
                            ? new NumberSetting<Integer>("Alpha", cs.getAlpha()).min(0).max(255).step(1)
                            : null;
                    default -> null;
                };
            }
            case RAINBOW -> {
                yield switch (row) {
                    case 0 -> new NumberSetting<Integer>("Speed", cs.getRainbowSpeed()).min(1).max(200).step(1);
                    case 1 -> new NumberSetting<Integer>("Saturation", cs.getRainbowSaturation()).min(0).max(100).step(1);
                    case 2 -> new NumberSetting<Integer>("Lightness", cs.getRainbowLightness()).min(0).max(100).step(1);
                    case 3 -> cs.isAlphaEnabled()
                            ? new NumberSetting<Integer>("Alpha", cs.getAlpha()).min(0).max(255).step(1)
                            : null;
                    default -> null;
                };
            }
        };
    }

    private int renderControlSlider(GuiGraphics graphics, ColorSetting cs, String label, NumberSetting<Integer> control,
                                    int px, int y, int w, int accent, int mx, int my, boolean isEditing) {
        var font = screen.getFont();
        if (isEditing) {
            return renderControlTextInput(graphics, cs, px, y, w, mx, my);
        }
        if (control == null) return y + SETTING_HEIGHT;

        boolean hovered = mx >= px && mx < px + w && my >= y && my < y + SETTING_HEIGHT;
        graphics.fill(px, y, px + w, y + SETTING_HEIGHT, 0xFF1A1A1A);
        double range = control.maxDouble() - control.minDouble();
        float ratio = range > 0 ? (float) ((control.doubleValue() - control.minDouble()) / range) : 0f;
        int fillW = (int) (ratio * w);
        if (fillW > 0) {
            graphics.fill(px, y, px + fillW, y + SETTING_HEIGHT, accent);
        }
        if (hovered) {
            graphics.fill(px, y, px + w, y + SETTING_HEIGHT, MODULE_HOVER_BG);
        }
        int textY = y + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
        graphics.drawString(font, label, px + 2, textY, TEXT_GRAY, false);
        String valStr = formatNumber(control.doubleValue(), control.stepDouble());
        int valW = font.width(valStr);
        graphics.drawString(font, valStr, px + w - valW - 2, textY, TEXT_WHITE, false);
        return y + SETTING_HEIGHT;
    }

    private int renderControlTextInput(GuiGraphics graphics, ColorSetting cs, int px, int y, int w, int mx, int my) {
        var font = screen.getFont();
        graphics.fill(px, y, px + w, y + SETTING_HEIGHT, 0xFF0A0A0A);
        graphics.fill(px, y + SETTING_HEIGHT - 1, px + w, y + SETTING_HEIGHT, category.getColor());

        TextInputState inp = screen.activeInput;
        if (inp == null) return y + SETTING_HEIGHT;
        String txt = inp.text.toString();
        int clampedCursor = Math.min(inp.cursor, txt.length());
        int inputX = px + 2;
        int textY = y + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;

        int resetBoxSize = SETTING_HEIGHT;
        int resetBoxX = px + w - resetBoxSize;
        int textClipRight = resetBoxX;
        int visibleWidth = textClipRight - inputX;

        int cursorPixelX = font.width(txt.substring(0, clampedCursor));
        if (cursorPixelX - inp.scrollOffset > visibleWidth) inp.scrollOffset = cursorPixelX - visibleWidth;
        if (cursorPixelX - inp.scrollOffset < 0) inp.scrollOffset = cursorPixelX;
        if (inp.scrollOffset < 0) inp.scrollOffset = 0;
        int totalTextW = font.width(txt);
        if (totalTextW <= visibleWidth) inp.scrollOffset = 0;

        int scrolledInputX = inputX - inp.scrollOffset;

        graphics.enableScissor(px, y, textClipRight, y + SETTING_HEIGHT);
        int[] sel = inp.selection();
        if (sel != null) {
            int selStartX = scrolledInputX + font.width(txt.substring(0, Math.min(sel[0], txt.length())));
            int selEndX = scrolledInputX + font.width(txt.substring(0, Math.min(sel[1], txt.length())));
            graphics.fill(selStartX, y + 1, selEndX, y + SETTING_HEIGHT - 1,
                    (category.getColor() & 0x00FFFFFF) | 0x60000000);
        }
        graphics.drawString(font, txt, scrolledInputX, textY, TEXT_WHITE, false);
        if ((System.currentTimeMillis() / 500) % 2 == 0) {
            int cursorX = scrolledInputX + font.width(txt.substring(0, clampedCursor));
            graphics.fill(cursorX, y + 2, cursorX + 1, y + SETTING_HEIGHT - 2, TEXT_WHITE);
        }
        graphics.disableScissor();

        // Reset icon
        int iconW = font.width(RESET_ICON);
        int iconDrawX = resetBoxX + (resetBoxSize - iconW) / 2;
        int iconDrawY = y + (SETTING_HEIGHT - font.lineHeight) / 2;
        boolean resetHovered = mx >= resetBoxX && mx < resetBoxX + resetBoxSize && my >= y && my < y + SETTING_HEIGHT;
        graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, resetHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
        return y + SETTING_HEIGHT;
    }

    // ── Multi-select expanded area ──

    private int renderMultiSelectExpanded(GuiGraphics graphics, MultiSelectSetting ms,
                                          int px, int sy, int mx, int my, int dimColor) {
        var font = screen.getFont();
        MsState st = getMsState(ms);
        int cw = contentWidth;
        int outerX = px;
        int outerW = cw;
        int startY = sy;
        int totalH = getMultiSelectExpandedHeight(ms);

        // Background
        graphics.fill(px, sy, px + cw, sy + totalH, SETTING_BG);
        px += PICKER_PAD;
        cw -= PICKER_PAD * 2;
        sy += PICKER_PAD;

        // Search bar
        int searchY = sy;
        graphics.fill(px, searchY, px + cw, searchY + SETTING_HEIGHT, 0xFF1A1A1A);
        graphics.fill(px, searchY + SETTING_HEIGHT - 1, px + cw, searchY + SETTING_HEIGHT, category.getColor());

        int searchTextY = searchY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
        String searchStr = st.searchText.toString();
        st.searchCursor = Math.min(st.searchCursor, searchStr.length());
        int inputX = px + 3;
        int clearBoxSize = SETTING_HEIGHT;
        int clearBoxX = px + cw - clearBoxSize;
        int textClipRight = searchStr.isEmpty() ? px + cw : clearBoxX;
        int visibleSearchW = textClipRight - inputX;

        // Update scroll offset to keep cursor visible
        if (expandedMultiSelect == ms && !searchStr.isEmpty()) {
            int cursorPixelX = font.width(searchStr.substring(0, st.searchCursor));
            if (cursorPixelX - st.searchScrollOffset > visibleSearchW)
                st.searchScrollOffset = cursorPixelX - visibleSearchW;
            if (cursorPixelX - st.searchScrollOffset < 0)
                st.searchScrollOffset = cursorPixelX;
            if (st.searchScrollOffset < 0) st.searchScrollOffset = 0;
            int totalSearchW = font.width(searchStr);
            if (totalSearchW <= visibleSearchW) st.searchScrollOffset = 0;
        } else {
            st.searchScrollOffset = 0;
        }

        int scrolledInputX = inputX - st.searchScrollOffset;

        if (searchStr.isEmpty()) {
            graphics.drawString(font, "Filter", inputX, searchTextY, TEXT_DARK_GRAY, false);
        } else {
            graphics.enableScissor(px, searchY, textClipRight, searchY + SETTING_HEIGHT);
            // Selection highlight
            int[] sel = st.searchSelection();
            if (sel != null) {
                int selStartX = scrolledInputX + font.width(searchStr.substring(0, sel[0]));
                int selEndX = scrolledInputX + font.width(searchStr.substring(0, sel[1]));
                graphics.fill(selStartX, searchY + 1, selEndX, searchY + SETTING_HEIGHT - 1,
                        (category.getColor() & 0x00FFFFFF) | 0x60000000);
            }
            graphics.drawString(font, searchStr, scrolledInputX, searchTextY, TEXT_WHITE, false);
            graphics.disableScissor();
        }
        // Cursor blink
        if (expandedMultiSelect == ms) {
            long time = System.currentTimeMillis();
            if ((time / 500) % 2 == 0) {
                int cursorX = scrolledInputX + font.width(searchStr.substring(0, st.searchCursor));
                graphics.fill(cursorX, searchY + 2, cursorX + 1, searchY + SETTING_HEIGHT - 2, TEXT_WHITE);
            }
        }
        // Clear button (only shown when there is text)
        if (!searchStr.isEmpty()) {
            int iconW = font.width(RESET_ICON);
            int iconDrawX = clearBoxX + (clearBoxSize - iconW) / 2 + 1;
            int iconDrawY = searchY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            boolean clearHovered = mx >= clearBoxX && mx < clearBoxX + clearBoxSize
                    && my >= searchY && my < searchY + SETTING_HEIGHT;
            graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, clearHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
        }
        sy += SETTING_HEIGHT;

        // Entry list
        List<SelectableEntry> filtered = getFilteredEntries(ms);

        int listH = Math.round(st.smoothListRows * SETTING_HEIGHT);

        int maxScrollPx = Math.max(0, (filtered.size() - MULTI_SELECT_VISIBLE_ROWS) * SETTING_HEIGHT);
        st.scrollOffset = Mth.clamp(st.scrollOffset, 0, maxScrollPx);

        // Smooth scroll
        if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
            float diff = st.scrollOffset - st.smoothScroll;
            if (Math.abs(diff) < 0.5f) {
                st.smoothScroll = st.scrollOffset;
            } else {
                st.smoothScroll += diff * Math.min(1f, screen.frameDeltaMs / 40f);
            }
        } else {
            st.smoothScroll = st.scrollOffset;
        }
        int scrollPx = Math.round(st.smoothScroll);

        int listAreaTop = sy;
        int listAreaBottom = sy + listH;

        // Panel background (matches color picker panel treatment)
        graphics.fill(px, listAreaTop, px + cw, listAreaBottom, 0xFF1A1A1A);

        screen.enablePanelScissor(graphics, px, listAreaTop, px + cw, listAreaBottom);

        for (int i = 0; i < filtered.size(); i++) {
            SelectableEntry entry = filtered.get(i);
            int rowY = listAreaTop + i * SETTING_HEIGHT - scrollPx;

            if (rowY + SETTING_HEIGHT < listAreaTop || rowY > listAreaBottom) continue;

            boolean selected = ms.isSelected(entry.id());
            boolean rowHovered = mx >= px && mx < px + cw
                    && my >= Math.max(rowY, listAreaTop) && my < Math.min(rowY + SETTING_HEIGHT, listAreaBottom);

            // Row background
            if (selected) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | 0x30000000;
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, activeColor);
            }
            if (rowHovered) {
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            if (selected) {
                graphics.fill(px, rowY, px + 1, rowY + SETTING_HEIGHT, category.getColor());
            }

            // Icon (scaled to 10x10) — all icons on left
            int iconSize = 10;
            int iconX = px + 2;
            int iconDrawY = rowY + (SETTING_HEIGHT - iconSize) / 2;
            boolean hasIcon = !entry.icon().isEmpty();
            boolean hasEntityIcon = false;

            if (entry.entityType() != null) {
                // Isometric entity preview on the left
                Entity dummy = getCachedEntity(entry.entityType());
                if (dummy != null) {
                    hasEntityIcon = true;
                    int ex1 = iconX;
                    int ey1 = rowY + 1;
                    int ex2 = iconX + iconSize;
                    int ey2 = rowY + SETTING_HEIGHT - 1;
                    ScreenRectangle guiRect = new ScreenRectangle(ex1, ey1, ex2 - ex1, ey2 - ey1)
                            .transformAxisAligned(graphics.pose());
                    int scale = Math.max(1, (int)(iconSize / Math.max(dummy.getBbWidth(), dummy.getBbHeight())));
                    try {
                        renderEntityInGui(graphics, guiRect.left(), guiRect.top(), guiRect.right(), guiRect.bottom(), scale, dummy);
                    } catch (Exception e) { HackwareClient.LOGGER.trace("Entity GUI render failed", e); }
                }
            } else if (hasIcon) {
                var pose = graphics.pose();
                float iconScale = iconSize / 16f;
                pose.pushMatrix();
                pose.translate(iconX, iconDrawY);
                pose.scale(iconScale, iconScale);
                try {
                    graphics.renderItem(entry.icon(), 0, 0);
                } catch (Exception e) { HackwareClient.LOGGER.trace("Item icon render failed", e); }
                pose.popMatrix();
            }

            // Entry name
            int nameX = (hasIcon || hasEntityIcon) ? px + 2 + iconSize + 2 : px + 4;
            int nameTextY = rowY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            int nameColor = selected ? TEXT_WHITE : (rowHovered ? TEXT_WHITE : TEXT_GRAY);
            int checkWidth = selected ? 14 : 4;
            int maxNameWidth = cw - (nameX - px) - checkWidth;
            int fullNameW = font.width(entry.displayName());
            if (rowHovered && fullNameW > maxNameWidth && maxNameWidth > 0) {
                initMsMarquee(st, i, fullNameW - maxNameWidth);
                int mScrollPx = (int) getMsMarqueeOffset(st);
                int sLeft = Math.max(nameX, px);
                int sTop = Math.max(rowY, listAreaTop);
                int sRight = Math.min(px + cw - checkWidth, px + cw);
                int sBottom = Math.min(rowY + SETTING_HEIGHT, listAreaBottom);
                screen.enablePanelScissor(graphics, sLeft, sTop, sRight, sBottom);
                graphics.drawString(font, entry.displayName(), nameX - mScrollPx, nameTextY, nameColor, false);
                graphics.disableScissor();
            } else {
                if (rowHovered && st.marqueeRowIdx == i) st.marqueeRowIdx = -1;
                graphics.drawString(font, screen.ellipsize(entry.displayName(), maxNameWidth), nameX, nameTextY, nameColor, false);
            }

            // Checkmark if selected
            if (selected) {
                String check = "\u2714";
                int checkW = font.width(check);
                graphics.drawString(font, check, px + cw - checkW - 4, nameTextY, category.getColor(), false);
            }
        }

        // Reset marquee if not hovering any row
        boolean anyRowHovered = mx >= px && mx < px + cw && my >= listAreaTop && my < listAreaBottom;
        if (!anyRowHovered) st.marqueeRowIdx = -1;

        if (filtered.isEmpty()) {
            int noResY = listAreaTop + (listH - font.lineHeight) / 2 + 1;
            String msg = "No results";
            int msgW = font.width(msg);
            graphics.drawString(font, msg, px + (cw - msgW) / 2, noResY, TEXT_DARK_GRAY, false);
        }

        graphics.disableScissor();

        // Mini scrollbar
        if (filtered.size() > MULTI_SELECT_VISIBLE_ROWS) {
            int scrollbarX = px + cw - 2;
            int scrollbarH = listAreaBottom - listAreaTop;
            float thumbRatio = (float) MULTI_SELECT_VISIBLE_ROWS / filtered.size();
            int thumbH = Math.max(4, (int) (scrollbarH * thumbRatio));
            float scrollRatio = maxScrollPx > 0 ? st.smoothScroll / maxScrollPx : 0;
            int thumbY = listAreaTop + (int) ((scrollbarH - thumbH) * scrollRatio);
            graphics.fill(scrollbarX, thumbY, scrollbarX + 2, thumbY + thumbH, 0x60FFFFFF);
        }

        sy = listAreaBottom + PICKER_PAD;

        if (dimColor != 0) {
            graphics.fill(outerX, startY, outerX + outerW, sy, dimColor);
        }
        return sy;
    }

    private <T> int renderListSettingExpanded(GuiGraphics graphics, ListSetting<T> ls,
                                              int px, int sy, int mx, int my, int dimColor) {
        var font = screen.getFont();
        LsState st = getLsState(ls);
        int cw = contentWidth;
        int outerX = px;
        int outerW = cw;
        int startY = sy;
        int totalH = getListSettingExpandedHeight(ls);

        // Background
        graphics.fill(px, sy, px + cw, sy + totalH, SETTING_BG);
        px += PICKER_PAD;
        cw -= PICKER_PAD * 2;
        sy += PICKER_PAD;

        // Search bar
        int searchY = sy;
        graphics.fill(px, searchY, px + cw, searchY + SETTING_HEIGHT, 0xFF1A1A1A);
        graphics.fill(px, searchY + SETTING_HEIGHT - 1, px + cw, searchY + SETTING_HEIGHT, category.getColor());

        int searchTextY = searchY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
        String searchStr = st.searchText.toString();
        st.searchCursor = Math.min(st.searchCursor, searchStr.length());
        int inputX = px + 3;
        int clearBoxSize = SETTING_HEIGHT;
        int clearBoxX = px + cw - clearBoxSize;
        int textClipRight = searchStr.isEmpty() ? px + cw : clearBoxX;
        int visibleSearchW = textClipRight - inputX;

        // Update scroll offset to keep cursor visible
        if (expandedListSetting == ls && !searchStr.isEmpty()) {
            int cursorPixelX = font.width(searchStr.substring(0, st.searchCursor));
            if (cursorPixelX - st.searchScrollOffset > visibleSearchW)
                st.searchScrollOffset = cursorPixelX - visibleSearchW;
            if (cursorPixelX - st.searchScrollOffset < 0)
                st.searchScrollOffset = cursorPixelX;
            if (st.searchScrollOffset < 0) st.searchScrollOffset = 0;
            int totalSearchW = font.width(searchStr);
            if (totalSearchW <= visibleSearchW) st.searchScrollOffset = 0;
        } else {
            st.searchScrollOffset = 0;
        }

        int scrolledInputX = inputX - st.searchScrollOffset;

        if (searchStr.isEmpty()) {
            graphics.drawString(font, "Search...", inputX, searchTextY, TEXT_DARK_GRAY, false);
        } else {
            graphics.enableScissor(px, searchY, textClipRight, searchY + SETTING_HEIGHT);
            // Selection highlight
            int[] sel = st.searchSelection();
            if (sel != null) {
                int selStartX = scrolledInputX + font.width(searchStr.substring(0, sel[0]));
                int selEndX = scrolledInputX + font.width(searchStr.substring(0, sel[1]));
                graphics.fill(selStartX, searchY + 1, selEndX, searchY + SETTING_HEIGHT - 1,
                        (category.getColor() & 0x00FFFFFF) | 0x60000000);
            }
            graphics.drawString(font, searchStr, scrolledInputX, searchTextY, TEXT_WHITE, false);
            graphics.disableScissor();
        }
        // Cursor blink
        if (expandedListSetting == ls) {
            long time = System.currentTimeMillis();
            if ((time / 500) % 2 == 0) {
                int cursorX = scrolledInputX + font.width(searchStr.substring(0, st.searchCursor));
                graphics.fill(cursorX, searchY + 2, cursorX + 1, searchY + SETTING_HEIGHT - 2, TEXT_WHITE);
            }
        }
        // Clear button (only shown when there is text)
        if (!searchStr.isEmpty()) {
            int iconW = font.width(RESET_ICON);
            int iconDrawX = clearBoxX + (clearBoxSize - iconW) / 2 + 1;
            int iconDrawY = searchY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            boolean clearHovered = mx >= clearBoxX && mx < clearBoxX + clearBoxSize
                    && my >= searchY && my < searchY + SETTING_HEIGHT;
            graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, clearHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
        }
        sy += SETTING_HEIGHT;

        // Selection filter tabs
        int tabY = sy;
        String[] tabLabels = {"ALL", "UNSELECTED", "SELECTED"};
        ListSelectionFilter[] tabValues = ListSelectionFilter.values();
        int tabW = cw / 3;
        for (int i = 0; i < 3; i++) {
            int bx = px + i * tabW;
            int bw = (i == 2) ? (cw - tabW * 2) : tabW;
            boolean active = st.filterTab == tabValues[i];
            boolean tabHovered = mx >= bx && mx < bx + bw && my >= tabY && my < tabY + SETTING_HEIGHT;

            graphics.fill(bx, tabY, bx + bw, tabY + SETTING_HEIGHT,
                    active ? ((category.getColor() & 0x00FFFFFF) | 0x60000000) : 0xFF1A1A1A);
            if (tabHovered) {
                graphics.fill(bx, tabY, bx + bw, tabY + SETTING_HEIGHT, MODULE_HOVER_BG);
            }

            int textPad = 4;
            int tabTextMaxW = Math.max(0, bw - textPad * 2);
            String label = screen.ellipsize(tabLabels[i], tabTextMaxW);
            int tw = font.width(label);
            int ty = tabY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            graphics.drawString(font, label, bx + (bw - tw) / 2, ty, active ? TEXT_WHITE : TEXT_GRAY, false);
        }
        sy += SETTING_HEIGHT;

        // Entry list
        List<ListSettingEntry> filtered = getFilteredListEntries(ls);

        int listH = Math.round(st.smoothListRows * SETTING_HEIGHT);

        int maxScrollPx = Math.max(0, (filtered.size() - LIST_SETTING_VISIBLE_ROWS) * SETTING_HEIGHT);
        st.scrollOffset = Mth.clamp(st.scrollOffset, 0, maxScrollPx);

        // Smooth scroll
        if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
            float diff = st.scrollOffset - st.smoothScroll;
            if (Math.abs(diff) < 0.5f) {
                st.smoothScroll = st.scrollOffset;
            } else {
                st.smoothScroll += diff * Math.min(1f, screen.frameDeltaMs / 40f);
            }
        } else {
            st.smoothScroll = st.scrollOffset;
        }
        int scrollPx = Math.round(st.smoothScroll);

        int listAreaTop = sy;
        int listAreaBottom = sy + listH;

        // Panel background (matches color picker panel treatment)
        graphics.fill(px, listAreaTop, px + cw, listAreaBottom, 0xFF1A1A1A);

        screen.enablePanelScissor(graphics, px, listAreaTop, px + cw, listAreaBottom);

        for (int i = 0; i < filtered.size(); i++) {
            ListSettingEntry entry = filtered.get(i);
            int rowY = listAreaTop + i * SETTING_HEIGHT - scrollPx;

            if (rowY + SETTING_HEIGHT < listAreaTop || rowY > listAreaBottom) continue;

            boolean selected = ls.isSelectedById(entry.id());
            boolean rowHovered = mx >= px && mx < px + cw
                    && my >= Math.max(rowY, listAreaTop) && my < Math.min(rowY + SETTING_HEIGHT, listAreaBottom);

            // Row background
            if (selected) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | 0x30000000;
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, activeColor);
            }
            if (rowHovered) {
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, MODULE_HOVER_BG);
            }

            // Item icon (scaled to 10x10) if the entry is an Item or Block
            int iconSize = 10;
            int iconX = px + 2;
            int iconDrawY = rowY + (SETTING_HEIGHT - iconSize) / 2;
            boolean hasIcon = false;
            Object rawItem = entry.item();
            if (rawItem instanceof Item itemObj) {
                hasIcon = true;
                var pose = graphics.pose();
                float iconScale = iconSize / 16f;
                pose.pushMatrix();
                pose.translate(iconX, iconDrawY);
                pose.scale(iconScale, iconScale);
                try {
                    graphics.renderItem(new ItemStack(itemObj), 0, 0);
                } catch (Exception e) { HackwareClient.LOGGER.trace("Item render failed", e); }
                pose.popMatrix();
            } else if (rawItem instanceof Block blockObj && blockObj.asItem() != Items.AIR) {
                hasIcon = true;
                var pose = graphics.pose();
                float iconScale = iconSize / 16f;
                pose.pushMatrix();
                pose.translate(iconX, iconDrawY);
                pose.scale(iconScale, iconScale);
                try {
                    graphics.renderItem(new ItemStack(blockObj.asItem()), 0, 0);
                } catch (Exception e) { HackwareClient.LOGGER.trace("Block item render failed", e); }
                pose.popMatrix();
            }

            // Entry name
            int nameX = hasIcon ? px + 2 + iconSize + 2 : px + 4;
            int nameTextY = rowY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            int nameColor = selected ? TEXT_WHITE : (rowHovered ? TEXT_WHITE : TEXT_GRAY);
            int checkWidth = selected ? 14 : 4;
            int maxNameWidth = cw - (nameX - px) - checkWidth;
            int fullNameW = font.width(entry.displayName());
            if (rowHovered && fullNameW > maxNameWidth && maxNameWidth > 0) {
                initLsMarquee(st, i, fullNameW - maxNameWidth);
                int mScrollPx = (int) getLsMarqueeOffset(st);
                int sLeft = Math.max(nameX, px);
                int sTop = Math.max(rowY, listAreaTop);
                int sRight = Math.min(px + cw - checkWidth, px + cw);
                int sBottom = Math.min(rowY + SETTING_HEIGHT, listAreaBottom);
                screen.enablePanelScissor(graphics, sLeft, sTop, sRight, sBottom);
                graphics.drawString(font, entry.displayName(), nameX - mScrollPx, nameTextY, nameColor, false);
                graphics.disableScissor();
            } else {
                if (rowHovered && st.marqueeRowIdx == i) st.marqueeRowIdx = -1;
                graphics.drawString(font, screen.ellipsize(entry.displayName(), maxNameWidth), nameX, nameTextY, nameColor, false);
            }

            // Checkmark if selected
            if (selected) {
                String check = "\u2714";
                int checkW = font.width(check);
                graphics.drawString(font, check, px + cw - checkW - 4, nameTextY, category.getColor(), false);
            }
        }

        // Reset marquee if not hovering any row
        boolean anyRowHovered = mx >= px && mx < px + cw && my >= listAreaTop && my < listAreaBottom;
        if (!anyRowHovered) st.marqueeRowIdx = -1;

        if (filtered.isEmpty()) {
            int noResY = listAreaTop + (listH - font.lineHeight) / 2 + 1;
            String msg = "No results";
            int msgW = font.width(msg);
            graphics.drawString(font, msg, px + (cw - msgW) / 2, noResY, TEXT_DARK_GRAY, false);
        }

        graphics.disableScissor();

        // Mini scrollbar
        if (filtered.size() > LIST_SETTING_VISIBLE_ROWS) {
            int scrollbarX = px + cw - 2;
            int scrollbarH = listAreaBottom - listAreaTop;
            float thumbRatio = (float) LIST_SETTING_VISIBLE_ROWS / filtered.size();
            int thumbH = Math.max(4, (int) (scrollbarH * thumbRatio));
            float scrollRatio = maxScrollPx > 0 ? st.smoothScroll / maxScrollPx : 0;
            int thumbY = listAreaTop + (int) ((scrollbarH - thumbH) * scrollRatio);
            graphics.fill(scrollbarX, thumbY, scrollbarX + 2, thumbY + thumbH, 0x60FFFFFF);
        }

        sy = listAreaBottom + PICKER_PAD;

        if (dimColor != 0) {
            graphics.fill(outerX, startY, outerX + outerW, sy, dimColor);
        }
        return sy;
    }

    @SuppressWarnings("unchecked")
    private <K, V> int renderMapSettingExpanded(GuiGraphics graphics, MapSetting<K, V> ms,
                                                int px, int sy, int mx, int my, int dimColor) {
        var font = screen.getFont();
        MpState st = getMpState(ms);
        int cw = contentWidth;
        int outerX = px;
        int outerW = cw;
        int startY = sy;
        int totalH = getMapSettingExpandedHeight(ms);

        // Background
        graphics.fill(px, sy, px + cw, sy + totalH, SETTING_BG);
        px += PICKER_PAD;
        cw -= PICKER_PAD * 2;
        sy += PICKER_PAD;

        // Search bar
        int searchY = sy;
        graphics.fill(px, searchY, px + cw, searchY + SETTING_HEIGHT, 0xFF1A1A1A);
        graphics.fill(px, searchY + SETTING_HEIGHT - 1, px + cw, searchY + SETTING_HEIGHT, category.getColor());

        int searchTextY = searchY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
        String searchStr = st.searchText.toString();
        st.searchCursor = Math.min(st.searchCursor, searchStr.length());
        int inputX = px + 3;
        int clearBoxSize = SETTING_HEIGHT;
        int clearBoxX = px + cw - clearBoxSize;
        int textClipRight = searchStr.isEmpty() ? px + cw : clearBoxX;
        int visibleSearchW = textClipRight - inputX;

        // Update scroll offset to keep cursor visible
        if (expandedMapSetting == ms && !searchStr.isEmpty()) {
            int cursorPixelX = font.width(searchStr.substring(0, st.searchCursor));
            if (cursorPixelX - st.searchScrollOffset > visibleSearchW)
                st.searchScrollOffset = cursorPixelX - visibleSearchW;
            if (cursorPixelX - st.searchScrollOffset < 0)
                st.searchScrollOffset = cursorPixelX;
            if (st.searchScrollOffset < 0) st.searchScrollOffset = 0;
            int totalSearchW = font.width(searchStr);
            if (totalSearchW <= visibleSearchW) st.searchScrollOffset = 0;
        } else {
            st.searchScrollOffset = 0;
        }

        int scrolledInputX = inputX - st.searchScrollOffset;

        if (searchStr.isEmpty()) {
            graphics.drawString(font, "Search...", inputX, searchTextY, TEXT_DARK_GRAY, false);
        } else {
            graphics.enableScissor(px, searchY, textClipRight, searchY + SETTING_HEIGHT);
            int[] sel = st.searchSelection();
            if (sel != null) {
                int selStartX = scrolledInputX + font.width(searchStr.substring(0, sel[0]));
                int selEndX = scrolledInputX + font.width(searchStr.substring(0, sel[1]));
                graphics.fill(selStartX, searchY + 1, selEndX, searchY + SETTING_HEIGHT - 1,
                        (category.getColor() & 0x00FFFFFF) | 0x60000000);
            }
            graphics.drawString(font, searchStr, scrolledInputX, searchTextY, TEXT_WHITE, false);
            graphics.disableScissor();
        }
        // Cursor blink
        if (expandedMapSetting == ms) {
            long time = System.currentTimeMillis();
            if ((time / 500) % 2 == 0) {
                int cursorX = scrolledInputX + font.width(searchStr.substring(0, st.searchCursor));
                graphics.fill(cursorX, searchY + 2, cursorX + 1, searchY + SETTING_HEIGHT - 2, TEXT_WHITE);
            }
        }
        // Clear button
        if (!searchStr.isEmpty()) {
            int iconW = font.width(RESET_ICON);
            int iconDrawX = clearBoxX + (clearBoxSize - iconW) / 2 + 1;
            int iconDrawY = searchY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            boolean clearHovered = mx >= clearBoxX && mx < clearBoxX + clearBoxSize
                    && my >= searchY && my < searchY + SETTING_HEIGHT;
            graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, clearHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
        }
        sy += SETTING_HEIGHT;

        // Entry list
        List<ListSettingEntry> filtered = getFilteredMapEntries(ms);

        int listH = Math.round(st.smoothListRows * SETTING_HEIGHT);

        // Compute inline picker size
        int fullPickerH = (st.editingEntryId != null) ? getMapColorPickerHeight(ms) : 0;
        int animPickerH = (st.editingEntryId != null && st.colorEditProgress > 0f)
                ? Math.round(fullPickerH * easeInOutCubic(st.colorEditProgress)) : 0;

        // Find editing row index
        int editingIndex = -1;
        if (st.editingEntryId != null) {
            for (int i = 0; i < filtered.size(); i++) {
                if (filtered.get(i).id().equals(st.editingEntryId)) {
                    editingIndex = i;
                    break;
                }
            }
        }

        // Visible list area grows by picker height; content also grows by same amount
        int visibleListH = listH + animPickerH;
        int maxScrollPx = Math.max(0, (filtered.size() - MAP_SETTING_VISIBLE_ROWS) * SETTING_HEIGHT);
        st.scrollOffset = Mth.clamp(st.scrollOffset, 0, maxScrollPx);

        if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
            float diff = st.scrollOffset - st.smoothScroll;
            if (Math.abs(diff) < 0.5f) {
                st.smoothScroll = st.scrollOffset;
            } else {
                st.smoothScroll += diff * Math.min(1f, screen.frameDeltaMs / 40f);
            }
        } else {
            st.smoothScroll = st.scrollOffset;
        }
        int scrollPx = Math.round(st.smoothScroll);

        int listAreaTop = sy;
        int listAreaBottom = sy + visibleListH;

        screen.enablePanelScissor(graphics, px, listAreaTop, px + cw, listAreaBottom);

        int checkboxSize = Math.max(8, SETTING_HEIGHT - 8);

        for (int i = 0; i < filtered.size(); i++) {
            ListSettingEntry entry = filtered.get(i);
            int rowY = listAreaTop + i * SETTING_HEIGHT - scrollPx;
            if (editingIndex >= 0 && i > editingIndex) {
                rowY += animPickerH;
            }

            if (rowY + SETTING_HEIGHT < listAreaTop || rowY > listAreaBottom) {
                // Still need to render picker after editing row even if the row itself is off-screen
                if (i == editingIndex && animPickerH > 0) {
                    int pickerY = rowY + SETTING_HEIGHT;
                    if (pickerY < listAreaBottom && pickerY + animPickerH > listAreaTop) {
                        st.pickerAreaY = pickerY;
                        renderMapColorPicker(graphics, ms, st, px, pickerY, cw, mx, my);
                    }
                }
                continue;
            }

            K key = (K) entry.item();
            boolean inMap = ms.containsKey(key);
            boolean rowHovered = mx >= px && mx < px + cw
                    && my >= Math.max(rowY, listAreaTop) && my < Math.min(rowY + SETTING_HEIGHT, listAreaBottom);
            boolean isEditing = inMap && entry.id().equals(st.editingEntryId);

            // Row background — editing row matches ColorSetting active style
            if (inMap) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | (isEditing ? 0x40000000 : 0x30000000);
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, activeColor);
            }
            if (rowHovered) {
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            if (isEditing) {
                graphics.fill(px, rowY, px + 1, rowY + SETTING_HEIGHT, category.getColor());
            }

            // Checkbox-like selected indicator (left side)
            int checkboxX = px + 4;
            int checkboxY = rowY + (SETTING_HEIGHT - checkboxSize) / 2;
            graphics.fill(checkboxX, checkboxY, checkboxX + checkboxSize, checkboxY + checkboxSize, 0xFF101010);
            graphics.fill(checkboxX - 1, checkboxY - 1, checkboxX + checkboxSize + 1, checkboxY, 0x40FFFFFF);
            graphics.fill(checkboxX - 1, checkboxY + checkboxSize, checkboxX + checkboxSize + 1, checkboxY + checkboxSize + 1, 0x40000000);
            graphics.fill(checkboxX - 1, checkboxY, checkboxX, checkboxY + checkboxSize, 0x40FFFFFF);
            graphics.fill(checkboxX + checkboxSize, checkboxY, checkboxX + checkboxSize + 1, checkboxY + checkboxSize, 0x40000000);
            if (inMap) {
                graphics.fill(checkboxX + 1, checkboxY + 1, checkboxX + checkboxSize - 1, checkboxY + checkboxSize - 1,
                        (category.getColor() & 0x00FFFFFF) | 0x70000000);
                String check = "\u2714";
                int checkW = font.width(check);
                int checkX = checkboxX + (checkboxSize - checkW) / 2;
                int checkY = rowY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
                graphics.drawString(font, check, checkX, checkY, category.getColor(), false);
            }

            // Color swatch (right side) — 8x8 to match standard ColorSetting
            int swatchSize = 8;
            int swatchX = px + cw - swatchSize - 4;
            int cbY = rowY + 3;
            int nameX = checkboxX + checkboxSize + 4;
            int nameTextY = rowY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            int nameColor = inMap ? TEXT_WHITE : (rowHovered ? TEXT_WHITE : TEXT_GRAY);

            if (inMap) {
                int argb = ms.getColorARGB(key);
                if (ms.isAlphaEnabled()) {
                    for (int cy2 = 0; cy2 < swatchSize; cy2 += 2) {
                        for (int cx = 0; cx < swatchSize; cx += 2) {
                            int checker = ((cx + cy2) % 4 == 0) ? 0xFF999999 : 0xFF666666;
                            graphics.fill(swatchX + cx, cbY + cy2, swatchX + cx + 2, cbY + cy2 + 2, checker);
                        }
                    }
                }
                graphics.fill(swatchX, cbY, swatchX + swatchSize, cbY + swatchSize, argb);
            }

            int maxNameWidth = (inMap ? swatchX - 2 : px + cw - 4) - nameX;
            int fullNameW = font.width(entry.displayName());
            if (rowHovered && fullNameW > maxNameWidth && maxNameWidth > 0) {
                initMpMarquee(st, i, fullNameW - maxNameWidth);
                int mScrollPx = (int) getMpMarqueeOffset(st);
                int sLeft = Math.max(nameX, px);
                int sTop = Math.max(rowY, listAreaTop);
                int sRight = inMap ? swatchX - 2 : px + cw;
                int sBottom = Math.min(rowY + SETTING_HEIGHT, listAreaBottom);
                screen.enablePanelScissor(graphics, sLeft, sTop, sRight, sBottom);
                graphics.drawString(font, entry.displayName(), nameX - mScrollPx, nameTextY, nameColor, false);
                graphics.disableScissor();
            } else {
                if (rowHovered && st.marqueeRowIdx == i) st.marqueeRowIdx = -1;
                graphics.drawString(font, screen.ellipsize(entry.displayName(), maxNameWidth), nameX, nameTextY, nameColor, false);
            }

            // Render inline color picker directly after the editing row
            if (i == editingIndex && animPickerH > 0) {
                int pickerY = rowY + SETTING_HEIGHT;
                st.pickerAreaY = pickerY;
                renderMapColorPicker(graphics, ms, st, px, pickerY, cw, mx, my);
            }
        }

        // Reset marquee if not hovering any row
        boolean anyRowHovered = mx >= px && mx < px + cw && my >= listAreaTop && my < listAreaBottom;
        if (!anyRowHovered) st.marqueeRowIdx = -1;

        if (filtered.isEmpty()) {
            int noResY = listAreaTop + (listH - font.lineHeight) / 2 + 1;
            String msg = "No results";
            int msgW = font.width(msg);
            graphics.drawString(font, msg, px + (cw - msgW) / 2, noResY, TEXT_DARK_GRAY, false);
        }

        graphics.disableScissor();

        // Mini scrollbar
        if (filtered.size() > MAP_SETTING_VISIBLE_ROWS) {
            int scrollbarX = px + cw - 2;
            int scrollbarH = listH; // Scrollbar covers the list row area only
            float thumbRatio = (float) MAP_SETTING_VISIBLE_ROWS / filtered.size();
            int thumbH = Math.max(4, (int) (scrollbarH * thumbRatio));
            float scrollRatio = maxScrollPx > 0 ? st.smoothScroll / maxScrollPx : 0;
            int thumbY = listAreaTop + (int) ((scrollbarH - thumbH) * scrollRatio);
            graphics.fill(scrollbarX, thumbY, scrollbarX + 2, thumbY + thumbH, 0x60FFFFFF);
        }

        sy = listAreaBottom + PICKER_PAD;

        if (dimColor != 0) {
            graphics.fill(outerX, startY, outerX + outerW, sy, dimColor);
        }
        return sy;
    }

    /** Render inline color picker for a MapSetting entry (matches standard ColorSetting picker). */
    private <K, V> void renderMapColorPicker(GuiGraphics graphics, MapSetting<K, V> ms, MpState st,
                                              int px, int sy, int cw, int mx, int my) {
        var font = screen.getFont();
        int barX = px + PICKER_PAD;
        int barW = cw - PICKER_PAD * 2;
        int cy = sy + PICKER_PAD;

        // SV square (column-based gradient + black overlay, like standard picker)
        int svX = barX; int svW = barW; int svH = PICKER_SV_HEIGHT;
        int svY = cy;
        int hueColor = hsvToRgb(st.pickerHue, 1, 1);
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

        // SV cursor
        int cursorX = svX + (int) (st.pickerSat * (svW - 1));
        int cursorY = svY + (int) ((1 - st.pickerVal) * (svH - 1));
        graphics.fill(cursorX - 2, cursorY, cursorX + 3, cursorY + 1, 0xFFFFFFFF);
        graphics.fill(cursorX, cursorY - 2, cursorX + 1, cursorY + 3, 0xFFFFFFFF);
        graphics.fill(cursorX - 1, cursorY, cursorX + 2, cursorY + 1, 0xFF000000);
        graphics.fill(cursorX, cursorY - 1, cursorX + 1, cursorY + 2, 0xFF000000);

        cy += svH + PICKER_BAR_GAP;

        // Hue bar
        int hueY = cy;
        for (int col = 0; col < barW; col++) {
            float h = (float) col / (barW - 1) * 360;
            int c = hsvToRgb(h, 1, 1);
            graphics.fill(barX + col, hueY, barX + col + 1, hueY + PICKER_BAR_HEIGHT, 0xFF000000 | c);
        }
        int hueInd = barX + (int) (st.pickerHue / 360 * (barW - 1));
        graphics.fill(hueInd, hueY - 1, hueInd + 1, hueY + PICKER_BAR_HEIGHT + 1, 0xFFFFFFFF);

        cy += PICKER_BAR_HEIGHT + PICKER_BAR_GAP;

        // Mode toggle row (HEX / RGB / HSL)
        int modeY = cy;
        String[] modes = {"HEX", "RGB", "HSL"};
        ColorPickerMode[] modeValues = ColorPickerMode.values();
        int modeButtonW = barW / 3;
        for (int i = 0; i < 3; i++) {
            int bx = barX + i * modeButtonW;
            int bw = (i == 2) ? (barW - 2 * modeButtonW) : modeButtonW;
            boolean active = screen.colorPickerMode == modeValues[i];
            boolean modeHovered = mx >= bx && mx < bx + bw && my >= modeY && my < modeY + SETTING_HEIGHT;

            graphics.fill(bx, modeY, bx + bw, modeY + SETTING_HEIGHT,
                    active ? ((category.getColor() & 0x00FFFFFF) | 0x60000000) : 0xFF1A1A1A);
            if (modeHovered) {
                graphics.fill(bx, modeY, bx + bw, modeY + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            int tw = font.width(modes[i]);
            int textY = modeY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            graphics.drawString(font, modes[i], bx + (bw - tw) / 2, textY, active ? TEXT_WHITE : TEXT_GRAY, false);
        }
        cy += SETTING_HEIGHT;

        // Control rows
        int rgb = hsvToRgb(st.pickerHue, st.pickerSat, st.pickerVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int accent = (category.getColor() & 0x00FFFFFF) | 0x50000000;

        int editingRow = -1;
        if (screen.activeInput != null && screen.activeInput.setting == ms && screen.activeInput.colorPickerRow >= 0) {
            editingRow = screen.activeInput.colorPickerRow;
        }

        switch (screen.colorPickerMode) {
            case HEX -> {
                String hexStr = String.format("#%06X", rgb & 0xFFFFFF);
                if (editingRow == 0) {
                    cy = renderControlTextInput(graphics, null, barX, cy, barW, mx, my);
                } else {
                    graphics.fill(barX, cy, barX + barW, cy + SETTING_HEIGHT, 0xFF1A1A1A);
                    boolean hexHover = mx >= barX && mx < barX + barW && my >= cy && my < cy + SETTING_HEIGHT;
                    if (hexHover) graphics.fill(barX, cy, barX + barW, cy + SETTING_HEIGHT, MODULE_HOVER_BG);
                    int textY = cy + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
                    graphics.drawString(font, hexStr, barX + 2, textY, TEXT_WHITE, false);

                    // Reset icon
                    int resetBoxSize = SETTING_HEIGHT;
                    int resetBoxX = barX + barW - resetBoxSize;
                    int iconW = font.width(RESET_ICON);
                    int iconDrawX = resetBoxX + (resetBoxSize - iconW) / 2;
                    int iconDrawY = cy + (SETTING_HEIGHT - font.lineHeight) / 2;
                    boolean resetHovered = mx >= resetBoxX && mx < resetBoxX + resetBoxSize && my >= cy && my < cy + SETTING_HEIGHT;
                    graphics.drawString(font, RESET_ICON, iconDrawX, iconDrawY, resetHovered ? TEXT_WHITE : TEXT_DARK_GRAY, false);
                    cy += SETTING_HEIGHT;
                }
            }
            case RGB -> {
                cy = renderMapControlSlider(graphics, "Red", r, 0, 255, barX, cy, barW, accent, mx, my, editingRow == 0);
                cy = renderMapControlSlider(graphics, "Green", g, 0, 255, barX, cy, barW, accent, mx, my, editingRow == 1);
                cy = renderMapControlSlider(graphics, "Blue", b, 0, 255, barX, cy, barW, accent, mx, my, editingRow == 2);
            }
            case HSL -> {
                float[] hsl = rgbToHsl(r, g, b);
                cy = renderMapControlSlider(graphics, "Hue", (int) hsl[0], 0, 360, barX, cy, barW, accent, mx, my, editingRow == 0);
                cy = renderMapControlSlider(graphics, "Saturation", (int) (hsl[1] * 100), 0, 100, barX, cy, barW, accent, mx, my, editingRow == 1);
                cy = renderMapControlSlider(graphics, "Lightness", (int) (hsl[2] * 100), 0, 100, barX, cy, barW, accent, mx, my, editingRow == 2);
            }
            case RAINBOW -> {
                // MapSetting color picker does not support rainbow; fall back to HSL display.
                float[] hsl = rgbToHsl(r, g, b);
                cy = renderMapControlSlider(graphics, "Hue", (int) hsl[0], 0, 360, barX, cy, barW, accent, mx, my, editingRow == 0);
                cy = renderMapControlSlider(graphics, "Saturation", (int) (hsl[1] * 100), 0, 100, barX, cy, barW, accent, mx, my, editingRow == 1);
                cy = renderMapControlSlider(graphics, "Lightness", (int) (hsl[2] * 100), 0, 100, barX, cy, barW, accent, mx, my, editingRow == 2);
            }
        }

        // Alpha row (if enabled)
        if (ms.isAlphaEnabled()) {
            int alphaRow = switch (screen.colorPickerMode) { case HEX -> 1; case RGB, HSL, RAINBOW -> 3; };
            cy = renderMapControlSlider(graphics, "Alpha", st.pickerAlpha, 0, 255, barX, cy, barW, accent, mx, my, editingRow == alphaRow);
        }
    }

    /** Render a control slider row for the map color picker. */
    private int renderMapControlSlider(GuiGraphics graphics, String label, int value, int min, int max,
                                        int px, int y, int w, int accent, int mx, int my, boolean isEditing) {
        var font = screen.getFont();
        if (isEditing) {
            return renderControlTextInput(graphics, null, px, y, w, mx, my);
        }
        boolean hovered = mx >= px && mx < px + w && my >= y && my < y + SETTING_HEIGHT;
        graphics.fill(px, y, px + w, y + SETTING_HEIGHT, 0xFF1A1A1A);
        double range = max - min;
        float ratio = range > 0 ? (float) ((value - min) / range) : 0f;
        int fillW = (int) (ratio * w);
        if (fillW > 0) {
            graphics.fill(px, y, px + fillW, y + SETTING_HEIGHT, accent);
        }
        if (hovered) {
            graphics.fill(px, y, px + w, y + SETTING_HEIGHT, MODULE_HOVER_BG);
        }
        int textY = y + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
        graphics.drawString(font, label, px + 2, textY, TEXT_GRAY, false);
        String valStr = String.valueOf(value);
        int valW = font.width(valStr);
        graphics.drawString(font, valStr, px + w - valW - 2, textY, TEXT_WHITE, false);
        return y + SETTING_HEIGHT;
    }

    void syncPickerFromColor(ColorSetting cs) {
        int r = cs.getRed(), g = cs.getGreen(), b = cs.getBlue();
        float[] hsv = rgbToHsv(r, g, b);
        pickerHue = hsv[0];
        pickerSat = hsv[1];
        pickerVal = hsv[2];
    }

    void applyPickerToColor(ColorSetting cs) {
        int rgb = hsvToRgb(pickerHue, pickerSat, pickerVal);
        if (cs.isAlphaEnabled()) {
            int alpha = cs.getAlpha();
            cs.setValue((rgb << 8) | alpha);
        } else {
            cs.setValue(rgb & 0xFFFFFF);
        }
    }

    private void resetColorToDefault(ColorSetting cs) {
        cs.setValue(cs.getDefaultValue());
        syncPickerFromColor(cs);
    }

    // ── Input ──

    void mouseClicked(double mx, double my, int button, int px, int py) {
        if (my < py + MODULE_HEIGHT) {
            if (screen.activeInput != null) screen.confirmInput();
            screen.expandedEnum = null;
            expandedColor = null;
            colorPickerDrag = null;
            if (button == 0) {
                module.toggle();
            } else if (button == 1) {
                settingsExpanded = !settingsExpanded;
                saveExpandedState();
            }
            return;
        }

        if (settingsExpanded) {
            int sy = py + MODULE_HEIGHT;
            handleSettingsClick(mx, my, button, px, sy, module.getSettings());

            sy += getSettingsHeight(module.getSettings());
            if (!module.isAlwaysEnabled()) {
                if (my >= sy && my < sy + SETTING_HEIGHT) {
                    KeybindSetting kb = module.getKeybind();
                    if (button == 0) {
                        if (screen.listeningKeybind == kb) {
                            screen.listeningKeybind = null;
                        } else {
                            screen.listeningKeybind = kb;
                        }
                    } else if (button == 1) {
                        kb.cycleMode();
                        ConfigManager.get().saveStates();
                    }
                    return;
                }
                sy += SETTING_HEIGHT;

                if (my >= sy && my < sy + SETTING_HEIGHT) {
                    if (button == 0) {
                        module.getHideFeedback().toggle();
                        ConfigManager.get().saveStates();
                    }
                    return;
                }
            }
        }
    }

    private boolean handleSettingsClick(double mx, double my, int button, int px, int sy, List<Setting<?>> settings) {
        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) continue;
            if (my >= sy && my < sy + SETTING_HEIGHT) {
                handleSettingInteraction(setting, button, mx, px);
                return true;
            }
            sy += SETTING_HEIGHT;
            if (setting instanceof EnumSetting<?> es && isEnumVisible(es)) {
                int dropdownFullH = es.getValues().size() * SETTING_HEIGHT;
                float ep = enumExpandProgress.getOrDefault(es, 0f);
                int animH = Math.round(dropdownFullH * easeInOutCubic(ep));
                if (es == screen.expandedEnum && ep >= 1f && my >= sy && my < sy + dropdownFullH) {
                    int optionIndex = (int)((my - sy) / SETTING_HEIGHT);
                    if (button == 0 && optionIndex >= 0 && optionIndex < es.getValues().size()) {
                        es.selectByIndex(optionIndex);
                    }
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof ColorSetting cs && isColorVisible(cs)) {
                int pickerH = getColorPickerHeight(cs);
                float cp = colorExpandProgress.getOrDefault(cs, 0f);
                int animH = Math.round(pickerH * easeInOutCubic(cp));
                if (cs == expandedColor && cp >= 1f && my >= sy && my < sy + pickerH) {
                    handleColorPickerClick(cs, mx, my, button, px, sy);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                int expandedH = getMultiSelectExpandedHeight(ms);
                float mp = multiSelectExpandProgress.getOrDefault(ms, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(mp));
                if (ms == expandedMultiSelect && mp >= 1f && my >= sy && my < sy + expandedH) {
                    handleMultiSelectClick(ms, mx, my, button, px, sy);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                int expandedH = getListSettingExpandedHeight(ls);
                float lp = listSettingExpandProgress.getOrDefault(ls, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(lp));
                if (ls == expandedListSetting && lp >= 1f && my >= sy && my < sy + expandedH) {
                    handleListSettingClick(ls, mx, my, button, px, sy);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                int expandedH = getStringListExpandedHeight(sl);
                float sp = stringListExpandProgress.getOrDefault(sl, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(sp));
                if (sl == expandedStringList && sp >= 1f && my >= sy && my < sy + expandedH) {
                    handleStringListClick(sl, mx, my, button, px, sy);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof MapSetting<?, ?> mps && isMapSettingVisible(mps)) {
                int expandedH = getMapSettingExpandedHeight(mps);
                float mp2 = mapSettingExpandProgress.getOrDefault(mps, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(mp2));
                if (mps == expandedMapSetting && mp2 >= 1f && my >= sy && my < sy + expandedH) {
                    handleMapSettingClick(mps, mx, my, button, px, sy);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                float gp = groupExpandProgress.getOrDefault(sg, 0f);
                int childrenH = getSettingsHeight(sg.getChildren());
                int animH = Math.round(childrenH * easeInOutCubic(gp));
                if (gp >= 1f) {
                    if (handleSettingsClick(mx, my, button, px, sy, sg.getChildren())) return true;
                }
                sy += animH;
            }
        }
        return false;
    }

    private void handleColorPickerClick(ColorSetting cs, double mx, double my, int button, int px, int areaTop) {
        int cw = contentWidth;
        int barX = px + PICKER_PAD;
        int barW = cw - PICKER_PAD * 2;
        int cy = areaTop + PICKER_PAD;

        int svX = px + PICKER_PAD;
        int svW = cw - PICKER_PAD * 2;
        if (my >= cy && my < cy + PICKER_SV_HEIGHT) {
            if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
            if (button == 0) {
                pickerSat = Mth.clamp((float)(mx - svX) / (svW - 1), 0, 1);
                pickerVal = 1 - Mth.clamp((float)(my - cy) / (PICKER_SV_HEIGHT - 1), 0, 1);
                colorPickerDrag = ColorPickerDrag.SV;
                applyPickerToColor(cs);
            }
            return;
        }
        cy += PICKER_SV_HEIGHT + PICKER_BAR_GAP;

        if (my >= cy && my < cy + PICKER_BAR_HEIGHT) {
            if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
            if (button == 0) {
                pickerHue = Mth.clamp((float)(mx - barX) / (barW - 1), 0, 1) * 360;
                colorPickerDrag = ColorPickerDrag.HUE;
                applyPickerToColor(cs);
            }
            return;
        }
        cy += PICKER_BAR_HEIGHT + PICKER_BAR_GAP;

        if (my >= cy && my < cy + SETTING_HEIGHT) {
            if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
            if (button == 0) {
                int modeButtonW = (cw - PICKER_PAD * 2) / 4;
                int relX = (int)(mx - px - PICKER_PAD);
                int modeIdx = Math.clamp(relX / modeButtonW, 0, 3);
                ColorPickerMode newMode = ColorPickerMode.values()[modeIdx];
                screen.colorPickerMode = newMode;
                cs.setRainbow(newMode == ColorPickerMode.RAINBOW);
            }
            return;
        }
        cy += SETTING_HEIGHT;

        int rows = getControlRowCount(cs);
        int padX = px + PICKER_PAD;
        int padW = cw - PICKER_PAD * 2;
        for (int i = 0; i < rows; i++) {
            if (my >= cy && my < cy + SETTING_HEIGHT) {
                // Reset button on the right
                int resetBoxX = padX + padW - SETTING_HEIGHT;
                if (button == 0 && mx >= resetBoxX) {
                    if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
                    resetColorToDefault(cs);
                    return;
                }
                if (screen.activeInput != null && screen.activeInput.colorPickerRow == i) {
                    if (button == 0) {
                        int pos = screen.textCursorFromMouse(mx, px, screen.activeInput.text.toString());
                        screen.activeInput.cursor = pos;
                        screen.activeInput.selStart = pos;
                    }
                    return;
                }
                if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
                if (button == 0 || button == 1) {
                    NumberSetting<Integer> control = getColorControlSetting(cs, i);
                    if (button == 0 && control != null) {
                        pickerControlRow = i;
                        colorPickerDrag = ColorPickerDrag.CONTROL;
                        applyControlDrag(cs, mx, px, cw, control);
                    } else {
                        openColorPickerTextInput(cs, i);
                    }
                }
                return;
            }
            cy += SETTING_HEIGHT;
        }
    }

    private void handleMultiSelectClick(MultiSelectSetting ms, double mx, double my, int button, int px, int areaTop) {
        MsState st = getMsState(ms);
        px += PICKER_PAD;
        int cw = contentWidth - PICKER_PAD * 2;
        areaTop += PICKER_PAD;
        // Search bar area — click to position cursor or clear
        if (my >= areaTop && my < areaTop + SETTING_HEIGHT) {
            if (button == 0) {
                String searchStr = st.searchText.toString();
                // Clear button hit area
                if (!searchStr.isEmpty()) {
                    int clearBoxX = px + cw - SETTING_HEIGHT;
                    if (mx >= clearBoxX) {
                        st.searchText.setLength(0);
                        st.searchCursor = 0;
                        st.searchSelStart = -1;
                        st.searchScrollOffset = 0;
                        st.filteredEntries = null;
                        st.marqueeRowIdx = -1;
                        st.scrollOffset = 0;
                        return;
                    }
                }
                // Position cursor at click location
                int pos = lsTextCursorFromMouse(mx, px, searchStr, st.searchScrollOffset);
                st.searchCursor = pos;
                st.searchSelStart = pos;
            }
            return;
        }
        int listTop = areaTop + SETTING_HEIGHT;
        int listBottom = listTop + Math.round(st.smoothListRows * SETTING_HEIGHT);
        if (my >= listTop && my < listBottom && button == 0) {
            List<SelectableEntry> filtered = getFilteredEntries(ms);
            int scrollPx = Math.round(st.smoothScroll);
            int clickedRow = (int) ((my - listTop + scrollPx) / SETTING_HEIGHT);
            if (clickedRow >= 0 && clickedRow < filtered.size()) {
                ms.toggle(filtered.get(clickedRow).id());
            }
        }
    }

    /** Handle character input for multi-select search. */
    public void handleMultiSelectChar(char c) {
        if (expandedMultiSelect == null) return;
        MsState st = getMsState(expandedMultiSelect);
        if (c >= 32) {
            st.deleteSearchSelection();
            st.searchText.insert(st.searchCursor, c);
            st.searchCursor++;
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
        }
    }

    /** Handle key press for multi-select search. Returns true if consumed. */
    public boolean handleMultiSelectKey(KeyEvent event) {
        if (expandedMultiSelect == null) return false;
        MsState st = getMsState(expandedMultiSelect);
        int key = event.key();

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            closeMultiSelect();
            return true;
        }
        if (event.isSelectAll()) {
            st.selectAllSearch();
            return true;
        }
        if (event.isCopy() || event.isCut()) {
            int[] sel = st.searchSelection();
            if (sel != null) {
                String selected = st.searchText.substring(sel[0], sel[1]);
                Minecraft.getInstance().keyboardHandler.setClipboard(selected);
                if (event.isCut()) {
                    st.deleteSearchSelection();
                    st.filteredEntries = null;
                    st.marqueeRowIdx = -1;
                    st.scrollOffset = 0;
                }
            }
            return true;
        }
        if (event.isPaste()) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null) {
                st.deleteSearchSelection();
                st.searchText.insert(st.searchCursor, clip);
                st.searchCursor += clip.length();
                st.filteredEntries = null;
                st.marqueeRowIdx = -1;
                st.scrollOffset = 0;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (st.searchSelection() != null) {
                st.deleteSearchSelection();
            } else if (st.searchCursor > 0) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.searchText.toString(), st.searchCursor, -1);
                    st.searchText.delete(newPos, st.searchCursor);
                    st.searchCursor = newPos;
                } else {
                    st.searchText.deleteCharAt(st.searchCursor - 1);
                    st.searchCursor--;
                }
            }
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE) {
            if (st.searchSelection() != null) {
                st.deleteSearchSelection();
            } else if (st.searchCursor < st.searchText.length()) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.searchText.toString(), st.searchCursor, 1);
                    st.searchText.delete(st.searchCursor, newPos);
                } else {
                    st.searchText.deleteCharAt(st.searchCursor);
                }
            }
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT) {
            if (event.hasShiftDown()) {
                if (st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            } else {
                int[] sel = st.searchSelection();
                if (sel != null) { st.searchCursor = sel[0]; st.searchSelStart = -1; return true; }
                st.searchSelStart = -1;
            }
            if (event.hasControlDownWithQuirk()) {
                st.searchCursor = findWordBoundary(st.searchText.toString(), st.searchCursor, -1);
            } else if (st.searchCursor > 0) {
                st.searchCursor--;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            if (event.hasShiftDown()) {
                if (st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            } else {
                int[] sel = st.searchSelection();
                if (sel != null) { st.searchCursor = sel[1]; st.searchSelStart = -1; return true; }
                st.searchSelStart = -1;
            }
            if (event.hasControlDownWithQuirk()) {
                st.searchCursor = findWordBoundary(st.searchText.toString(), st.searchCursor, 1);
            } else if (st.searchCursor < st.searchText.length()) {
                st.searchCursor++;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME) {
            if (event.hasShiftDown() && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            else if (!event.hasShiftDown()) st.searchSelStart = -1;
            st.searchCursor = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_END) {
            if (event.hasShiftDown() && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            else if (!event.hasShiftDown()) st.searchSelStart = -1;
            st.searchCursor = st.searchText.length();
            return true;
        }
        return true; // consume all key events while multi-select is open
    }

    /** Close the multi-select expansion and reset its state. */
    public void closeMultiSelect() {
        if (expandedMultiSelect != null) {
            MsState st = getMsState(expandedMultiSelect);
            st.searchText.setLength(0);
            st.searchCursor = 0;
            st.searchSelStart = -1;
            st.searchScrollOffset = 0;
            st.filteredEntries = null;
            st.scrollOffset = 0;
            st.smoothScroll = 0f;
            st.marqueeRowIdx = -1;
            st.smoothListRows = MULTI_SELECT_VISIBLE_ROWS;
            st.targetListRows = MULTI_SELECT_VISIBLE_ROWS;
        }
        expandedMultiSelect = null;
        screen.activeMultiSelectEntry = null;
    }

    @SuppressWarnings("unchecked")
    private <T> void handleListSettingClick(ListSetting<T> ls, double mx, double my, int button, int px, int areaTop) {
        LsState st = getLsState(ls);
        px += PICKER_PAD;
        int cw = contentWidth - PICKER_PAD * 2;
        areaTop += PICKER_PAD;
        // Search bar area — click to position cursor or clear
        if (my >= areaTop && my < areaTop + SETTING_HEIGHT) {
            if (button == 0) {
                String searchStr = st.searchText.toString();
                // Clear button hit area
                if (!searchStr.isEmpty()) {
                    int clearBoxX = px + cw - SETTING_HEIGHT;
                    if (mx >= clearBoxX) {
                        st.searchText.setLength(0);
                        st.searchCursor = 0;
                        st.searchSelStart = -1;
                        st.searchScrollOffset = 0;
                        st.filteredEntries = null;
                        st.marqueeRowIdx = -1;
                        st.scrollOffset = 0;
                        return;
                    }
                }
                // Position cursor at click location
                int pos = lsTextCursorFromMouse(mx, px, searchStr, st.searchScrollOffset);
                st.searchCursor = pos;
                st.searchSelStart = pos;
            }
            return;
        }

        // Filter tab bar row
        int tabTop = areaTop + SETTING_HEIGHT;
        if (my >= tabTop && my < tabTop + SETTING_HEIGHT) {
            if (button == 0) {
                int tabW = cw / 3;
                int relX = (int) (mx - px);
                int tabIdx = Math.clamp(relX / Math.max(1, tabW), 0, 2);
                ListSelectionFilter selectedTab = ListSelectionFilter.values()[tabIdx];
                if (st.filterTab != selectedTab) {
                    st.filterTab = selectedTab;
                    st.filteredEntries = null;
                    st.lastFilterText = "";
                    st.lastFilterTab = ListSelectionFilter.ALL;
                    st.scrollOffset = 0;
                    st.smoothScroll = 0f;
                    st.marqueeRowIdx = -1;
                }
            }
            return;
        }

        int listTop = tabTop + SETTING_HEIGHT;
        int listBottom = listTop + Math.round(st.smoothListRows * SETTING_HEIGHT);
        if (my >= listTop && my < listBottom && button == 0) {
            List<ListSettingEntry> filtered = getFilteredListEntries(ls);
            int scrollPx = Math.round(st.smoothScroll);
            int clickedRow = (int) ((my - listTop + scrollPx) / SETTING_HEIGHT);
            if (clickedRow >= 0 && clickedRow < filtered.size()) {
                T item = (T) filtered.get(clickedRow).item();
                ls.toggle(item);
            }
        }
    }

    /** Compute cursor position from mouse X for list-setting search bar. */
    private int lsTextCursorFromMouse(double mx, int px, String text, int scrollOffset) {
        var font = screen.getFont();
        int inputX = px + 3;
        int best = 0;
        double bestDist = Math.abs(mx - (inputX - scrollOffset));
        for (int i = 1; i <= text.length(); i++) {
            double posX = inputX - scrollOffset + font.width(text.substring(0, i));
            double dist = Math.abs(mx - posX);
            if (dist < bestDist) {
                best = i;
                bestDist = dist;
            }
        }
        return best;
    }

    /** Handle character input for list-setting search. */
    public void handleListSettingChar(char c) {
        if (expandedListSetting == null) return;
        LsState st = getLsState(expandedListSetting);
        if (c >= 32) {
            st.deleteSearchSelection();
            st.searchText.insert(st.searchCursor, c);
            st.searchCursor++;
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
        }
    }

    /** Handle key press for list-setting search. Returns true if consumed. */
    public boolean handleListSettingKey(KeyEvent event) {
        if (expandedListSetting == null) return false;
        LsState st = getLsState(expandedListSetting);
        int key = event.key();

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            closeListSetting();
            return true;
        }
        if (event.isSelectAll()) {
            st.selectAllSearch();
            return true;
        }
        if (event.isCopy() || event.isCut()) {
            int[] sel = st.searchSelection();
            if (sel != null) {
                String selected = st.searchText.substring(sel[0], sel[1]);
                Minecraft.getInstance().keyboardHandler.setClipboard(selected);
                if (event.isCut()) {
                    st.deleteSearchSelection();
                    st.filteredEntries = null;
                    st.marqueeRowIdx = -1;
                    st.scrollOffset = 0;
                }
            }
            return true;
        }
        if (event.isPaste()) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null) {
                st.deleteSearchSelection();
                st.searchText.insert(st.searchCursor, clip);
                st.searchCursor += clip.length();
                st.filteredEntries = null;
                st.marqueeRowIdx = -1;
                st.scrollOffset = 0;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (st.searchSelection() != null) {
                st.deleteSearchSelection();
            } else if (st.searchCursor > 0) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.searchText.toString(), st.searchCursor, -1);
                    st.searchText.delete(newPos, st.searchCursor);
                    st.searchCursor = newPos;
                } else {
                    st.searchText.deleteCharAt(st.searchCursor - 1);
                    st.searchCursor--;
                }
            }
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE) {
            if (st.searchSelection() != null) {
                st.deleteSearchSelection();
            } else if (st.searchCursor < st.searchText.length()) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.searchText.toString(), st.searchCursor, 1);
                    st.searchText.delete(st.searchCursor, newPos);
                } else {
                    st.searchText.deleteCharAt(st.searchCursor);
                }
            }
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT) {
            if (event.hasShiftDown()) {
                if (st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            } else {
                int[] sel = st.searchSelection();
                if (sel != null) { st.searchCursor = sel[0]; st.searchSelStart = -1; return true; }
                st.searchSelStart = -1;
            }
            if (event.hasControlDownWithQuirk()) {
                st.searchCursor = findWordBoundary(st.searchText.toString(), st.searchCursor, -1);
            } else if (st.searchCursor > 0) {
                st.searchCursor--;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            if (event.hasShiftDown()) {
                if (st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            } else {
                int[] sel = st.searchSelection();
                if (sel != null) { st.searchCursor = sel[1]; st.searchSelStart = -1; return true; }
                st.searchSelStart = -1;
            }
            if (event.hasControlDownWithQuirk()) {
                st.searchCursor = findWordBoundary(st.searchText.toString(), st.searchCursor, 1);
            } else if (st.searchCursor < st.searchText.length()) {
                st.searchCursor++;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME) {
            if (event.hasShiftDown() && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            else if (!event.hasShiftDown()) st.searchSelStart = -1;
            st.searchCursor = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_END) {
            if (event.hasShiftDown() && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            else if (!event.hasShiftDown()) st.searchSelStart = -1;
            st.searchCursor = st.searchText.length();
            return true;
        }
        return true; // consume all key events while list-setting is open
    }

    /** Close the list-setting expansion and reset its state. */
    public void closeListSetting() {
        if (expandedListSetting != null) {
            LsState st = getLsState(expandedListSetting);
            st.searchText.setLength(0);
            st.searchCursor = 0;
            st.searchSelStart = -1;
            st.searchScrollOffset = 0;
            st.filteredEntries = null;
            st.scrollOffset = 0;
            st.smoothScroll = 0f;
            st.marqueeRowIdx = -1;
            st.smoothListRows = LIST_SETTING_VISIBLE_ROWS;
            st.targetListRows = LIST_SETTING_VISIBLE_ROWS;
            st.filterTab = ListSelectionFilter.ALL;
            st.lastFilterTab = ListSelectionFilter.ALL;
        }
        expandedListSetting = null;
        screen.activeListSettingEntry = null;
    }

    // ─── Editable ListSetting expanded rendering & input ───

    /** Compute the current marquee scroll offset for the active string-list row. */
    private float getSlMarqueeOffset(SlState st) {
        if (st.marqueeOverflow <= 0) return 0;
        long now = System.currentTimeMillis();
        long elapsed = now - st.marqueePhaseStart;
        switch (st.marqueePhase) {
            case 0: if (elapsed > MARQUEE_DELAY_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            case 1: { float offset = elapsed * MARQUEE_SPEED / 1000f; if (offset >= st.marqueeOverflow) { st.marqueePhase = 2; st.marqueePhaseStart = now; return st.marqueeOverflow; } return offset; }
            case 2: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 3; st.marqueePhaseStart = now; } return st.marqueeOverflow;
            case 3: { float offset = st.marqueeOverflow - elapsed * MARQUEE_SPEED / 1000f; if (offset <= 0) { st.marqueePhase = 4; st.marqueePhaseStart = now; return 0; } return offset; }
            case 4: if (elapsed > MARQUEE_PAUSE_MS) { st.marqueePhase = 1; st.marqueePhaseStart = now; } return 0;
            default: return 0;
        }
    }

    private void initSlMarquee(SlState st, int rowIdx, int overflow) {
        if (st.marqueeRowIdx != rowIdx) {
            st.marqueeRowIdx = rowIdx;
            st.marqueeOverflow = overflow;
            st.marqueePhase = 0;
            st.marqueePhaseStart = System.currentTimeMillis();
        }
    }

    /** Compute cursor position from mouse X for string-list input bar. */
    private int slTextCursorFromMouse(double mx, int px, String text, int scrollOffset) {
        var font = screen.getFont();
        int inputX = px + 3;
        int best = 0;
        double bestDist = Math.abs(mx - (inputX - scrollOffset));
        for (int i = 1; i <= text.length(); i++) {
            double posX = inputX - scrollOffset + font.width(text.substring(0, i));
            double dist = Math.abs(mx - posX);
            if (dist < bestDist) {
                best = i;
                bestDist = dist;
            }
        }
        return best;
    }

    @SuppressWarnings("unchecked")
    private int renderStringListExpanded(GuiGraphics graphics, ListSetting<?> rawSl,
                                          int px, int sy, int mx, int my, int dimColor) {
        ListSetting<String> sl = (ListSetting<String>) rawSl;
        var font = screen.getFont();
        SlState st = getSlState(sl);
        int cw = contentWidth;
        int outerX = px;
        int outerW = cw;
        int startY = sy;
        int totalH = getStringListExpandedHeight(sl);

        // Background
        graphics.fill(px, sy, px + cw, sy + totalH, SETTING_BG);
        px += PICKER_PAD;
        cw -= PICKER_PAD * 2;
        sy += PICKER_PAD;

        // Input bar (top row) — add/edit a string entry
        int inputY = sy;
        graphics.fill(px, inputY, px + cw, inputY + SETTING_HEIGHT, 0xFF0A0A0A);
        graphics.fill(px, inputY + SETTING_HEIGHT - 1, px + cw, inputY + SETTING_HEIGHT, category.getColor());

        int inputTextY = inputY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
        String inputStr = st.inputText.toString();
        int inputX = px + 3;
        // Reserve space for add/confirm button "+" or "✓"
        int addBtnSize = SETTING_HEIGHT;
        int addBtnX = px + cw - addBtnSize;
        int textClipRight = addBtnX;
        int visibleInputW = textClipRight - inputX;

        // Update scroll to keep cursor visible
        if (expandedStringList == sl && !inputStr.isEmpty()) {
            int cursorPixelX = font.width(inputStr.substring(0, st.inputCursor));
            if (cursorPixelX - st.inputScrollOffset > visibleInputW)
                st.inputScrollOffset = cursorPixelX - visibleInputW;
            if (cursorPixelX - st.inputScrollOffset < 0)
                st.inputScrollOffset = cursorPixelX;
            if (st.inputScrollOffset < 0) st.inputScrollOffset = 0;
            int totalInputW = font.width(inputStr);
            if (totalInputW <= visibleInputW) st.inputScrollOffset = 0;
        } else {
            st.inputScrollOffset = 0;
        }

        int scrolledInputX = inputX - st.inputScrollOffset;

        if (inputStr.isEmpty()) {
            String placeholder = st.editingIndex >= 0 ? "Edit entry..." : "Add entry...";
            graphics.drawString(font, placeholder, inputX, inputTextY, TEXT_DARK_GRAY, false);
        } else {
            graphics.enableScissor(px, inputY, textClipRight, inputY + SETTING_HEIGHT);
            // Selection highlight
            int[] sel = st.inputSelection();
            if (sel != null) {
                int selStartX = scrolledInputX + font.width(inputStr.substring(0, sel[0]));
                int selEndX = scrolledInputX + font.width(inputStr.substring(0, sel[1]));
                graphics.fill(selStartX, inputY + 1, selEndX, inputY + SETTING_HEIGHT - 1,
                        (category.getColor() & 0x00FFFFFF) | 0x60000000);
            }
            graphics.drawString(font, inputStr, scrolledInputX, inputTextY, TEXT_WHITE, false);
            graphics.disableScissor();
        }
        // Cursor blink
        if (expandedStringList == sl) {
            long time = System.currentTimeMillis();
            if ((time / 500) % 2 == 0) {
                int cursorX = scrolledInputX + font.width(inputStr.substring(0, st.inputCursor));
                graphics.fill(cursorX, inputY + 2, cursorX + 1, inputY + SETTING_HEIGHT - 2, TEXT_WHITE);
            }
        }
        // Add/confirm button
        {
            String btnIcon = st.editingIndex >= 0 ? "\u2714" : "+";
            int iconW = font.width(btnIcon);
            int iconDrawX = addBtnX + (addBtnSize - iconW) / 2;
            int iconDrawY = inputY + (SETTING_HEIGHT - font.lineHeight) / 2;
            boolean btnHovered = mx >= addBtnX && mx < addBtnX + addBtnSize
                    && my >= inputY && my < inputY + SETTING_HEIGHT;
            boolean hasText = !inputStr.isEmpty();
            int btnColor = btnHovered && hasText ? TEXT_WHITE : (hasText ? category.getColor() : TEXT_DARK_GRAY);
            graphics.drawString(font, btnIcon, iconDrawX, iconDrawY, btnColor, false);
        }
        sy += SETTING_HEIGHT;

        // Entry list
        List<String> entries = sl.getEntries();

        int listH = Math.round(st.smoothListRows * SETTING_HEIGHT);

        int maxScrollPx = Math.max(0, (entries.size() - STRING_LIST_VISIBLE_ROWS) * SETTING_HEIGHT);
        st.scrollOffset = Mth.clamp(st.scrollOffset, 0, maxScrollPx);

        // Smooth scroll
        if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
            float diff = st.scrollOffset - st.smoothScroll;
            if (Math.abs(diff) < 0.5f) {
                st.smoothScroll = st.scrollOffset;
            } else {
                st.smoothScroll += diff * Math.min(1f, screen.frameDeltaMs / 40f);
            }
        } else {
            st.smoothScroll = st.scrollOffset;
        }
        int scrollPx = Math.round(st.smoothScroll);

        int listAreaTop = sy;
        int listAreaBottom = sy + listH;

        screen.enablePanelScissor(graphics, px, listAreaTop, px + cw, listAreaBottom);

        int deleteIconW = font.width(RESET_ICON);
        for (int i = 0; i < entries.size(); i++) {
            String entry = entries.get(i);
            int rowY = listAreaTop + i * SETTING_HEIGHT - scrollPx;

            if (rowY + SETTING_HEIGHT < listAreaTop || rowY > listAreaBottom) continue;

            boolean isEditing = (st.editingIndex == i);
            boolean rowHovered = mx >= px && mx < px + cw
                    && my >= Math.max(rowY, listAreaTop) && my < Math.min(rowY + SETTING_HEIGHT, listAreaBottom);

            // Row background
            if (isEditing) {
                int activeColor = (category.getColor() & 0x00FFFFFF) | 0x30000000;
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, activeColor);
            }
            if (rowHovered) {
                graphics.fill(px, rowY, px + cw, rowY + SETTING_HEIGHT, MODULE_HOVER_BG);
            }
            if (isEditing) {
                graphics.fill(px, rowY, px + 1, rowY + SETTING_HEIGHT, category.getColor());
            }

            // Entry text
            int nameX = px + 4;
            int nameTextY = rowY + (SETTING_HEIGHT - font.lineHeight) / 2 + 1;
            int nameColor = isEditing ? category.getColor() : (rowHovered ? TEXT_WHITE : TEXT_GRAY);
            int deleteAreaW = deleteIconW + 8;
            int maxNameWidth = cw - (nameX - px) - deleteAreaW;

            int fullNameW = font.width(entry);
            if (rowHovered && fullNameW > maxNameWidth && maxNameWidth > 0) {
                initSlMarquee(st, i, fullNameW - maxNameWidth);
                int mScrollPx = (int) getSlMarqueeOffset(st);
                int sLeft = Math.max(nameX, px);
                int sTop = Math.max(rowY, listAreaTop);
                int sRight = Math.min(px + cw - deleteAreaW, px + cw);
                int sBottom = Math.min(rowY + SETTING_HEIGHT, listAreaBottom);
                screen.enablePanelScissor(graphics, sLeft, sTop, sRight, sBottom);
                graphics.drawString(font, entry, nameX - mScrollPx, nameTextY, nameColor, false);
                graphics.disableScissor();
            } else {
                if (rowHovered && st.marqueeRowIdx == i) st.marqueeRowIdx = -1;
                graphics.drawString(font, screen.ellipsize(entry, maxNameWidth), nameX, nameTextY, nameColor, false);
            }

            // Delete button
            int delX = px + cw - deleteAreaW + 4;
            int delY = rowY + (SETTING_HEIGHT - font.lineHeight) / 2;
            boolean delHovered = rowHovered && mx >= px + cw - deleteAreaW;
            graphics.drawString(font, RESET_ICON, delX, delY, delHovered ? 0xFFFF4444 : TEXT_DARK_GRAY, false);
        }

        // Reset marquee if not hovering any row
        boolean anyRowHovered = mx >= px && mx < px + cw && my >= listAreaTop && my < listAreaBottom;
        if (!anyRowHovered) st.marqueeRowIdx = -1;

        if (entries.isEmpty()) {
            int noResY = listAreaTop + (listH - font.lineHeight) / 2 + 2;
            String msg = "No entries";
            int msgW = font.width(msg);
            graphics.drawString(font, msg, px + (cw - msgW) / 2, noResY, TEXT_DARK_GRAY, false);
        }

        graphics.disableScissor();

        // Mini scrollbar
        if (entries.size() > STRING_LIST_VISIBLE_ROWS) {
            int scrollbarX = px + cw - 2;
            int scrollbarH = listAreaBottom - listAreaTop;
            float thumbRatio = (float) STRING_LIST_VISIBLE_ROWS / entries.size();
            int thumbH = Math.max(4, (int) (scrollbarH * thumbRatio));
            float scrollRatio = maxScrollPx > 0 ? st.smoothScroll / maxScrollPx : 0;
            int thumbY = listAreaTop + (int) ((scrollbarH - thumbH) * scrollRatio);
            graphics.fill(scrollbarX, thumbY, scrollbarX + 2, thumbY + thumbH, 0x60FFFFFF);
        }

        sy = listAreaBottom + PICKER_PAD;

        if (dimColor != 0) {
            graphics.fill(outerX, startY, outerX + outerW, sy, dimColor);
        }
        return sy;
    }

    @SuppressWarnings("unchecked")
    private void handleStringListClick(ListSetting<?> rawSl, double mx, double my, int button, int px, int areaTop) {
        ListSetting<String> sl = (ListSetting<String>) rawSl;
        SlState st = getSlState(sl);
        // Re-establish keyboard focus when clicking into the expanded area
        screen.activeStringListEntry = this;
        var font = screen.getFont();
        px += PICKER_PAD;
        int cw = contentWidth - PICKER_PAD * 2;
        areaTop += PICKER_PAD;
        // Input bar area
        if (my >= areaTop && my < areaTop + SETTING_HEIGHT) {
            if (button == 0) {
                // Add/confirm button hit area
                int addBtnX = px + cw - SETTING_HEIGHT;
                if (mx >= addBtnX) {
                    String text = st.inputText.toString().trim();
                    if (!text.isEmpty()) {
                        if (st.editingIndex >= 0 && st.editingIndex < sl.entryCount()) {
                            sl.setEntry(st.editingIndex, text);
                        } else {
                            sl.addEntry(text);
                        }
                        st.inputText.setLength(0);
                        st.inputCursor = 0;
                        st.inputSelStart = -1;
                        st.inputScrollOffset = 0;
                        st.editingIndex = -1;
                    }
                    return;
                }
                // Position cursor at click location
                int pos = slTextCursorFromMouse(mx, px, st.inputText.toString(), st.inputScrollOffset);
                st.inputCursor = pos;
                st.inputSelStart = pos;
            }
            return;
        }
        // Entry list area
        int listTop = areaTop + SETTING_HEIGHT;
        int listBottom = listTop + Math.round(st.smoothListRows * SETTING_HEIGHT);
        if (my >= listTop && my < listBottom) {
            List<String> entries = sl.getEntries();
            int scrollPx = Math.round(st.smoothScroll);
            int clickedRow = (int) ((my - listTop + scrollPx) / SETTING_HEIGHT);
            if (clickedRow >= 0 && clickedRow < entries.size()) {
                int deleteIconW = font.width(RESET_ICON);
                int deleteAreaW = deleteIconW + 8;
                if (button == 0 && mx >= px + cw - deleteAreaW) {
                    // Delete entry
                    sl.removeEntry(clickedRow);
                    if (st.editingIndex == clickedRow) {
                        st.editingIndex = -1;
                        st.inputText.setLength(0);
                        st.inputCursor = 0;
                        st.inputSelStart = -1;
                    } else if (st.editingIndex > clickedRow) {
                        st.editingIndex--;
                    }
                } else if (button == 0) {
                    // Edit entry — load into input bar
                    st.editingIndex = clickedRow;
                    st.inputText.setLength(0);
                    st.inputText.append(entries.get(clickedRow));
                    st.inputCursor = st.inputText.length();
                    st.inputSelStart = -1;
                    st.inputScrollOffset = 0;
                }
            }
        }
    }

    /** Handle character input for string-list input bar. */
    public void handleStringListChar(char c) {
        if (expandedStringList == null) return;
        SlState st = getSlState(expandedStringList);
        if (c >= 32) {
            st.deleteInputSelection();
            st.inputText.insert(st.inputCursor, c);
            st.inputCursor++;
        }
    }

    /** Handle key press for string-list input bar. Returns true if consumed. */
    @SuppressWarnings("unchecked")
    public boolean handleStringListKey(KeyEvent event) {
        if (expandedStringList == null) return false;
        ListSetting<String> sl = (ListSetting<String>) expandedStringList;
        SlState st = getSlState(sl);
        int key = event.key();

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (st.editingIndex >= 0) {
                // Cancel editing, go back to add mode
                st.editingIndex = -1;
                st.inputText.setLength(0);
                st.inputCursor = 0;
                st.inputSelStart = -1;
                st.inputScrollOffset = 0;
            } else {
                closeStringList();
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            String text = st.inputText.toString().trim();
            if (!text.isEmpty()) {
                if (st.editingIndex >= 0 && st.editingIndex < sl.entryCount()) {
                    sl.setEntry(st.editingIndex, text);
                } else {
                    sl.addEntry(text);
                }
                st.inputText.setLength(0);
                st.inputCursor = 0;
                st.inputSelStart = -1;
                st.inputScrollOffset = 0;
                st.editingIndex = -1;
            }
            return true;
        }
        if (event.isSelectAll()) {
            st.selectAllInput();
            return true;
        }
        if (event.isCopy() || event.isCut()) {
            int[] sel = st.inputSelection();
            if (sel != null) {
                String selected = st.inputText.substring(sel[0], sel[1]);
                Minecraft.getInstance().keyboardHandler.setClipboard(selected);
                if (event.isCut()) {
                    st.deleteInputSelection();
                }
            }
            return true;
        }
        if (event.isPaste()) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null) {
                st.deleteInputSelection();
                st.inputText.insert(st.inputCursor, clip);
                st.inputCursor += clip.length();
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (st.inputSelection() != null) {
                st.deleteInputSelection();
            } else if (st.inputCursor > 0) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.inputText.toString(), st.inputCursor, -1);
                    st.inputText.delete(newPos, st.inputCursor);
                    st.inputCursor = newPos;
                } else {
                    st.inputText.deleteCharAt(st.inputCursor - 1);
                    st.inputCursor--;
                }
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE) {
            if (st.inputSelection() != null) {
                st.deleteInputSelection();
            } else if (st.inputCursor < st.inputText.length()) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.inputText.toString(), st.inputCursor, 1);
                    st.inputText.delete(st.inputCursor, newPos);
                } else {
                    st.inputText.deleteCharAt(st.inputCursor);
                }
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT) {
            if (event.hasShiftDown()) {
                if (st.inputSelStart < 0) st.inputSelStart = st.inputCursor;
            } else {
                int[] sel = st.inputSelection();
                if (sel != null) { st.inputCursor = sel[0]; st.inputSelStart = -1; return true; }
                st.inputSelStart = -1;
            }
            if (event.hasControlDownWithQuirk()) {
                st.inputCursor = findWordBoundary(st.inputText.toString(), st.inputCursor, -1);
            } else if (st.inputCursor > 0) {
                st.inputCursor--;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT) {
            if (event.hasShiftDown()) {
                if (st.inputSelStart < 0) st.inputSelStart = st.inputCursor;
            } else {
                int[] sel = st.inputSelection();
                if (sel != null) { st.inputCursor = sel[1]; st.inputSelStart = -1; return true; }
                st.inputSelStart = -1;
            }
            if (event.hasControlDownWithQuirk()) {
                st.inputCursor = findWordBoundary(st.inputText.toString(), st.inputCursor, 1);
            } else if (st.inputCursor < st.inputText.length()) {
                st.inputCursor++;
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME) {
            if (event.hasShiftDown() && st.inputSelStart < 0) st.inputSelStart = st.inputCursor;
            else if (!event.hasShiftDown()) st.inputSelStart = -1;
            st.inputCursor = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_END) {
            if (event.hasShiftDown() && st.inputSelStart < 0) st.inputSelStart = st.inputCursor;
            else if (!event.hasShiftDown()) st.inputSelStart = -1;
            st.inputCursor = st.inputText.length();
            return true;
        }
        return true; // consume all key events while string-list is open
    }

    public void closeStringList() {
        if (expandedStringList != null) {
            SlState st = getSlState(expandedStringList);
            st.inputText.setLength(0);
            st.inputCursor = 0;
            st.inputSelStart = -1;
            st.inputScrollOffset = 0;
            st.editingIndex = -1;
            st.scrollOffset = 0;
            st.smoothScroll = 0f;
            st.marqueeRowIdx = -1;
            int closeRows = Math.max(1, Math.min(expandedStringList.entryCount(), STRING_LIST_VISIBLE_ROWS));
            st.smoothListRows = closeRows;
            st.targetListRows = closeRows;
        }
        expandedStringList = null;
        screen.activeStringListEntry = null;
    }

    // ─── MapSetting input handling ───

    @SuppressWarnings("unchecked")
    private <K, V> void handleMapSettingClick(MapSetting<K, V> ms, double mx, double my, int button, int px, int areaTop) {
        MpState st = getMpState(ms);
        px += PICKER_PAD;
        int cw = contentWidth - PICKER_PAD * 2;
        areaTop += PICKER_PAD;
        // Search bar area
        if (my >= areaTop && my < areaTop + SETTING_HEIGHT) {
            if (button == 0) {
                String searchStr = st.searchText.toString();
                if (!searchStr.isEmpty()) {
                    int clearBoxX = px + cw - SETTING_HEIGHT;
                    if (mx >= clearBoxX) {
                        st.searchText.setLength(0);
                        st.searchCursor = 0;
                        st.searchSelStart = -1;
                        st.searchScrollOffset = 0;
                        st.filteredEntries = null;
                        st.marqueeRowIdx = -1;
                        st.scrollOffset = 0;
                        return;
                    }
                }
                int pos = mpTextCursorFromMouse(mx, px, searchStr, st.searchScrollOffset);
                st.searchCursor = pos;
                st.searchSelStart = pos;
            }
            return;
        }
        int listTop = areaTop + SETTING_HEIGHT;
        int listH = Math.round(st.smoothListRows * SETTING_HEIGHT);

        // Compute inline picker size
        int fullPickerH = (st.editingEntryId != null) ? getMapColorPickerHeight(ms) : 0;
        int animPickerH = (st.editingEntryId != null && st.colorEditProgress > 0f)
                ? Math.round(fullPickerH * easeInOutCubic(st.colorEditProgress)) : 0;
        int visibleListH = listH + animPickerH;
        int listBottom = listTop + visibleListH;

        if (my >= listTop && my < listBottom) {
            List<ListSettingEntry> filtered = getFilteredMapEntries(ms);
            int scrollPx = Math.round(st.smoothScroll);

            // Find editing index in filtered list
            int editingIndex = -1;
            if (st.editingEntryId != null) {
                for (int i = 0; i < filtered.size(); i++) {
                    if (filtered.get(i).id().equals(st.editingEntryId)) {
                        editingIndex = i;
                        break;
                    }
                }
            }

            // Convert mouse Y to content-space coordinate
            double contentY = my - listTop + scrollPx;

            // Check if click is on the inline picker area
            if (editingIndex >= 0 && animPickerH > 0) {
                double pickerContentTop = (editingIndex + 1) * (double) SETTING_HEIGHT;
                double pickerContentBottom = pickerContentTop + animPickerH;
                if (contentY >= pickerContentTop && contentY < pickerContentBottom) {
                    if (st.colorEditProgress >= 1f) {
                        int pickerScreenY = listTop + (int) pickerContentTop - scrollPx;
                        handleMapColorPickerClick(ms, st, mx, my, button, px, pickerScreenY, cw);
                    }
                    return;
                }
            }

            // Determine which row was clicked (accounting for picker gap)
            int clickedRow;
            if (editingIndex >= 0 && animPickerH > 0) {
                double pickerContentBottom = (editingIndex + 1) * (double) SETTING_HEIGHT + animPickerH;
                if (contentY >= pickerContentBottom) {
                    clickedRow = editingIndex + 1 + (int) ((contentY - pickerContentBottom) / SETTING_HEIGHT);
                } else {
                    clickedRow = (int) (contentY / SETTING_HEIGHT);
                }
            } else {
                clickedRow = (int) (contentY / SETTING_HEIGHT);
            }

            if (clickedRow >= 0 && clickedRow < filtered.size()) {
                ListSettingEntry entry = filtered.get(clickedRow);
                K key = (K) entry.item();
                int rowY;
                if (editingIndex >= 0 && clickedRow > editingIndex) {
                    rowY = listTop + clickedRow * SETTING_HEIGHT + animPickerH - scrollPx;
                } else {
                    rowY = listTop + clickedRow * SETTING_HEIGHT - scrollPx;
                }
                int swatchSize = 8;
                int swatchX = px + cw - swatchSize - 4;
                int swatchY = rowY + 3;
                boolean swatchClicked = mx >= swatchX && mx < swatchX + swatchSize
                        && my >= swatchY && my < swatchY + swatchSize;
                if (button == 0) {
                    if (ms.containsKey(key) && swatchClicked) {
                        if (entry.id().equals(st.editingEntryId) && !st.mapPickerClosing) {
                            st.mapPickerClosing = true;
                        } else {
                            st.mapPickerClosing = false;
                            st.editingEntryId = entry.id();
                            syncMapPickerFromEntry(ms, st, key);
                        }
                        return;
                    }
                    // Left-click: toggle entry in/out of map
                    ms.toggle(key);
                    // If entry was just removed and was being edited, stop editing
                    if (!ms.containsKey(key) && entry.id().equals(st.editingEntryId)) {
                        st.mapPickerClosing = true;
                    }
                } else if (button == 1 && ms.containsKey(key)) {
                    // Right-click on active entry: toggle color picker for this entry
                    if (entry.id().equals(st.editingEntryId) && !st.mapPickerClosing) {
                        st.mapPickerClosing = true;
                    } else {
                        st.mapPickerClosing = false;
                        st.editingEntryId = entry.id();
                        syncMapPickerFromEntry(ms, st, key);
                    }
                }
            }
            return;
        }
    }

    private <K, V> void syncMapPickerFromEntry(MapSetting<K, V> ms, MpState st, K key) {
        int r = ms.getRed(key), g = ms.getGreen(key), b = ms.getBlue(key);
        float[] hsv = rgbToHsv(r, g, b);
        st.pickerHue = hsv[0];
        st.pickerSat = hsv[1];
        st.pickerVal = hsv[2];
        st.pickerAlpha = ms.getAlpha(key);
    }

    @SuppressWarnings("unchecked")
    private <K, V> void applyMapPickerToEntry(MapSetting<K, V> ms, MpState st) {
        if (st.editingEntryId == null) return;
        K key = ms.fromId(st.editingEntryId);
        if (key == null || !ms.containsKey(key)) return;
        int rgb = hsvToRgb(st.pickerHue, st.pickerSat, st.pickerVal);
        if (ms.isAlphaEnabled()) {
            int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
            ms.put(key, (V) Integer.valueOf((r << 24) | (g << 16) | (b << 8) | st.pickerAlpha));
        } else {
            ms.put(key, (V) Integer.valueOf(rgb & 0xFFFFFF));
        }
    }

    private <K, V> void handleMapColorPickerClick(MapSetting<K, V> ms, MpState st,
                                                    double mx, double my, int button, int px, int areaTop, int cw) {
        int barX = px + PICKER_PAD;
        int barW = cw - PICKER_PAD * 2;
        int cy = areaTop + PICKER_PAD;

        // SV area
        int svH = PICKER_SV_HEIGHT;
        if (my >= cy && my < cy + svH) {
            if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
            if (button == 0) {
                st.pickerSat = Mth.clamp((float)(mx - barX) / (barW - 1), 0, 1);
                st.pickerVal = 1 - Mth.clamp((float)(my - cy) / (svH - 1), 0, 1);
                st.mapColorDrag = ColorPickerDrag.SV;
                applyMapPickerToEntry(ms, st);
            }
            return;
        }
        cy += svH + PICKER_BAR_GAP;

        // Hue bar
        if (my >= cy && my < cy + PICKER_BAR_HEIGHT) {
            if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
            if (button == 0) {
                st.pickerHue = Mth.clamp((float)(mx - barX) / (barW - 1), 0, 1) * 360;
                st.mapColorDrag = ColorPickerDrag.HUE;
                applyMapPickerToEntry(ms, st);
            }
            return;
        }
        cy += PICKER_BAR_HEIGHT + PICKER_BAR_GAP;

        // Mode toggle row
        if (my >= cy && my < cy + SETTING_HEIGHT) {
            if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
            if (button == 0) {
                int modeButtonW = barW / 3;
                int relX = (int)(mx - barX);
                int modeIdx = Math.clamp(relX / modeButtonW, 0, 2);
                screen.colorPickerMode = ColorPickerMode.values()[modeIdx];
            }
            return;
        }
        cy += SETTING_HEIGHT;

        // Control rows
        int rows = getMapControlRowCount(ms);
        for (int i = 0; i < rows; i++) {
            if (my >= cy && my < cy + SETTING_HEIGHT) {
                if (screen.activeInput != null && screen.activeInput.colorPickerRow == i
                        && screen.activeInput.setting == ms) {
                    if (button == 0) {
                        int pos = screen.textCursorFromMouse(mx, px, screen.activeInput.text.toString());
                        screen.activeInput.cursor = pos;
                        screen.activeInput.selStart = pos;
                    }
                    return;
                }
                if (screen.activeInput != null && screen.activeInput.colorPickerRow >= 0) screen.confirmInput();
                if (button == 0) {
                    st.mapPickerControlRow = i;
                    st.mapColorDrag = ColorPickerDrag.CONTROL;
                    applyMapControlDrag(ms, st, mx, px, cw);
                } else if (button == 1) {
                    openMapColorPickerTextInput(ms, st, i);
                }
                return;
            }
            cy += SETTING_HEIGHT;
        }
    }

    private void openMapColorPickerTextInput(MapSetting<?, ?> ms, MpState st, int row) {
        int rgb = hsvToRgb(st.pickerHue, st.pickerSat, st.pickerVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        String text;
        boolean hex = false;

        switch (screen.colorPickerMode) {
            case HEX -> {
                if (row == 0) {
                    text = String.format("#%06X", rgb & 0xFFFFFF);
                    hex = true;
                } else {
                    text = String.valueOf(st.pickerAlpha);
                }
            }
            case RGB -> {
                text = switch (row) {
                    case 0 -> String.valueOf(r);
                    case 1 -> String.valueOf(g);
                    case 2 -> String.valueOf(b);
                    default -> String.valueOf(st.pickerAlpha);
                };
            }
            case HSL -> {
                float[] hsl = rgbToHsl(r, g, b);
                text = switch (row) {
                    case 0 -> String.valueOf((int) hsl[0]);
                    case 1 -> String.valueOf((int) (hsl[1] * 100));
                    case 2 -> String.valueOf((int) (hsl[2] * 100));
                    default -> String.valueOf(st.pickerAlpha);
                };
            }
            default -> text = "0";
        }
        screen.activeInput = new TextInputState(ms, row, text, hex);
    }

    public <K, V> void confirmMapColorPickerInput(MapSetting<K, V> ms, int row, String text) {
        MpState st = getMpState(ms);
        int rgb = hsvToRgb(st.pickerHue, st.pickerSat, st.pickerVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;

        try {
            switch (screen.colorPickerMode) {
                case HEX -> {
                    if (row == 0) {
                        String raw = text.startsWith("#") ? text.substring(1) : text;
                        int parsed = Integer.parseUnsignedInt(raw, 16) & 0xFFFFFF;
                        float[] hsv = rgbToHsv((parsed >> 16) & 0xFF, (parsed >> 8) & 0xFF, parsed & 0xFF);
                        st.pickerHue = hsv[0]; st.pickerSat = hsv[1]; st.pickerVal = hsv[2];
                        applyMapPickerToEntry(ms, st);
                    } else if (ms.isAlphaEnabled()) {
                        st.pickerAlpha = Math.clamp(Integer.parseInt(text), 0, 255);
                        applyMapPickerToEntry(ms, st);
                    }
                }
                case RGB -> {
                    int val = Integer.parseInt(text);
                    switch (row) {
                        case 0 -> r = Math.clamp(val, 0, 255);
                        case 1 -> g = Math.clamp(val, 0, 255);
                        case 2 -> b = Math.clamp(val, 0, 255);
                        case 3 -> {
                            if (ms.isAlphaEnabled()) {
                                st.pickerAlpha = Math.clamp(val, 0, 255);
                                applyMapPickerToEntry(ms, st);
                                return;
                            }
                        }
                    }
                    if (row < 3) {
                        float[] hsv = rgbToHsv(r, g, b);
                        st.pickerHue = hsv[0]; st.pickerSat = hsv[1]; st.pickerVal = hsv[2];
                        applyMapPickerToEntry(ms, st);
                    }
                }
                case HSL -> {
                    float[] hsl = rgbToHsl(r, g, b);
                    int val = Integer.parseInt(text);
                    switch (row) {
                        case 0 -> hsl[0] = Math.clamp(val, 0, 360);
                        case 1 -> hsl[1] = Math.clamp(val, 0, 100) / 100f;
                        case 2 -> hsl[2] = Math.clamp(val, 0, 100) / 100f;
                        case 3 -> {
                            if (ms.isAlphaEnabled()) {
                                st.pickerAlpha = Math.clamp(val, 0, 255);
                                applyMapPickerToEntry(ms, st);
                                return;
                            }
                        }
                    }
                    if (row < 3) {
                        int newRgb = hslToRgb(hsl[0], hsl[1], hsl[2]);
                        float[] hsv = rgbToHsv((newRgb >> 16) & 0xFF, (newRgb >> 8) & 0xFF, newRgb & 0xFF);
                        st.pickerHue = hsv[0]; st.pickerSat = hsv[1]; st.pickerVal = hsv[2];
                        applyMapPickerToEntry(ms, st);
                    }
                }
            }
        } catch (NumberFormatException ignored) {}
    }

    private <K, V> void applyMapControlDrag(MapSetting<K, V> ms, MpState st, double mx, int px, int cw) {
        int barX = px + PICKER_PAD;
        int barW = cw - PICKER_PAD * 2;
        float ratio = Mth.clamp((float)(mx - barX) / barW, 0, 1);

        int rgb = hsvToRgb(st.pickerHue, st.pickerSat, st.pickerVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;

        switch (screen.colorPickerMode) {
            case HEX -> {
                if (st.mapPickerControlRow == 0 && ms.isAlphaEnabled()) {
                    // HEX mode only has alpha as row 0 when alphaEnabled... actually row 0 is hex display
                    // In HEX mode, row 0 is the hex display (not draggable). Alpha would be row 1.
                }
                // HEX row 0 is read-only. If alpha enabled, it's handled as the extra row.
                int alphaRowIdx = 1;
                if (ms.isAlphaEnabled() && st.mapPickerControlRow >= alphaRowIdx) {
                    st.pickerAlpha = Mth.clamp(Math.round(ratio * 255), 0, 255);
                    applyMapPickerToEntry(ms, st);
                }
            }
            case RGB -> {
                int val = Mth.clamp(Math.round(ratio * 255), 0, 255);
                switch (st.mapPickerControlRow) {
                    case 0 -> r = val;
                    case 1 -> g = val;
                    case 2 -> b = val;
                    case 3 -> {
                        if (ms.isAlphaEnabled()) {
                            st.pickerAlpha = val;
                            applyMapPickerToEntry(ms, st);
                            return;
                        }
                    }
                }
                if (st.mapPickerControlRow < 3) {
                    float[] hsv = rgbToHsv(r, g, b);
                    st.pickerHue = hsv[0]; st.pickerSat = hsv[1]; st.pickerVal = hsv[2];
                    applyMapPickerToEntry(ms, st);
                }
            }
            case HSL -> {
                float[] hsl = rgbToHsl(r, g, b);
                switch (st.mapPickerControlRow) {
                    case 0 -> hsl[0] = Mth.clamp(Math.round(ratio * 360), 0, 360);
                    case 1 -> hsl[1] = ratio;
                    case 2 -> hsl[2] = ratio;
                    case 3 -> {
                        if (ms.isAlphaEnabled()) {
                            st.pickerAlpha = Mth.clamp(Math.round(ratio * 255), 0, 255);
                            applyMapPickerToEntry(ms, st);
                            return;
                        }
                    }
                }
                if (st.mapPickerControlRow < 3) {
                    int newRgb = hslToRgb(hsl[0], hsl[1], hsl[2]);
                    int nr = (newRgb >> 16) & 0xFF, ng = (newRgb >> 8) & 0xFF, nb = newRgb & 0xFF;
                    float[] hsv = rgbToHsv(nr, ng, nb);
                    st.pickerHue = hsv[0]; st.pickerSat = hsv[1]; st.pickerVal = hsv[2];
                    applyMapPickerToEntry(ms, st);
                }
            }
        }
    }

    /** Compute cursor position from mouse X for map-setting search bar. */
    private int mpTextCursorFromMouse(double mx, int px, String text, int scrollOffset) {
        var font = screen.getFont();
        int inputX = px + 3;
        int best = 0;
        double bestDist = Math.abs(mx - (inputX - scrollOffset));
        for (int i = 1; i <= text.length(); i++) {
            double posX = inputX - scrollOffset + font.width(text.substring(0, i));
            double dist = Math.abs(mx - posX);
            if (dist < bestDist) {
                best = i;
                bestDist = dist;
            }
        }
        return best;
    }

    /** Handle character input for map-setting search. */
    public void handleMapSettingChar(char c) {
        if (expandedMapSetting == null) return;
        MpState st = getMpState(expandedMapSetting);
        if (c >= 32) {
            st.deleteSearchSelection();
            st.searchText.insert(st.searchCursor, c);
            st.searchCursor++;
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
        }
    }

    /** Handle key press for map-setting search. Returns true if consumed. */
    public boolean handleMapSettingKey(KeyEvent event) {
        if (expandedMapSetting == null) return false;
        MpState st = getMpState(expandedMapSetting);
        int key = event.key();

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            closeMapSetting();
            return true;
        }
        if (event.isSelectAll()) {
            st.selectAllSearch();
            return true;
        }
        if (event.isCopy() || event.isCut()) {
            int[] sel = st.searchSelection();
            if (sel != null) {
                String selected = st.searchText.substring(sel[0], sel[1]);
                Minecraft.getInstance().keyboardHandler.setClipboard(selected);
                if (event.isCut()) {
                    st.deleteSearchSelection();
                    st.filteredEntries = null;
                    st.marqueeRowIdx = -1;
                    st.scrollOffset = 0;
                }
            }
            return true;
        }
        if (event.isPaste()) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            if (clip != null && !clip.isEmpty()) {
                st.deleteSearchSelection();
                st.searchText.insert(st.searchCursor, clip);
                st.searchCursor += clip.length();
                st.filteredEntries = null;
                st.marqueeRowIdx = -1;
                st.scrollOffset = 0;
            }
            return true;
        }
        boolean shift = event.hasShiftDown();
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            int[] sel = st.searchSelection();
            if (sel != null) {
                st.deleteSearchSelection();
            } else if (st.searchCursor > 0) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.searchText.toString(), st.searchCursor, -1);
                    st.searchText.delete(newPos, st.searchCursor);
                    st.searchCursor = newPos;
                } else {
                    st.searchText.deleteCharAt(st.searchCursor - 1);
                    st.searchCursor--;
                }
            }
            st.searchSelStart = shift ? st.searchSelStart : -1;
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE) {
            int[] sel = st.searchSelection();
            if (sel != null) {
                st.deleteSearchSelection();
            } else if (st.searchCursor < st.searchText.length()) {
                if (event.hasControlDownWithQuirk()) {
                    int newPos = findWordBoundary(st.searchText.toString(), st.searchCursor, 1);
                    st.searchText.delete(st.searchCursor, newPos);
                } else {
                    st.searchText.deleteCharAt(st.searchCursor);
                }
            }
            st.searchSelStart = shift ? st.searchSelStart : -1;
            st.filteredEntries = null;
            st.marqueeRowIdx = -1;
            st.scrollOffset = 0;
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT && st.searchCursor > 0) {
            if (shift && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            if (event.hasControlDownWithQuirk()) {
                st.searchCursor = findWordBoundary(st.searchText.toString(), st.searchCursor, -1);
            } else {
                st.searchCursor--;
            }
            if (!shift) st.searchSelStart = -1;
            return true;
        }
        if (key == GLFW.GLFW_KEY_RIGHT && st.searchCursor < st.searchText.length()) {
            if (shift && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            if (event.hasControlDownWithQuirk()) {
                st.searchCursor = findWordBoundary(st.searchText.toString(), st.searchCursor, 1);
            } else {
                st.searchCursor++;
            }
            if (!shift) st.searchSelStart = -1;
            return true;
        }
        if (key == GLFW.GLFW_KEY_HOME) {
            if (shift && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            st.searchCursor = 0;
            if (!shift) st.searchSelStart = -1;
            return true;
        }
        if (key == GLFW.GLFW_KEY_END) {
            if (shift && st.searchSelStart < 0) st.searchSelStart = st.searchCursor;
            st.searchCursor = st.searchText.length();
            if (!shift) st.searchSelStart = -1;
            return true;
        }
        return true; // consume all key events while map-setting is open
    }

    /** Close the map-setting expansion and reset its state. */
    public void closeMapSetting() {
        if (expandedMapSetting != null) {
            MpState st = getMpState(expandedMapSetting);
            st.searchText.setLength(0);
            st.searchCursor = 0;
            st.searchSelStart = -1;
            st.searchScrollOffset = 0;
            st.filteredEntries = null;
            st.scrollOffset = 0;
            st.smoothScroll = 0f;
            st.marqueeRowIdx = -1;
            st.smoothListRows = MAP_SETTING_VISIBLE_ROWS;
            st.targetListRows = MAP_SETTING_VISIBLE_ROWS;
            st.editingEntryId = null;
            st.colorEditProgress = 0f;
            st.mapPickerClosing = false;
            st.mapColorDrag = null;
        }
        expandedMapSetting = null;
        screen.activeMapSettingEntry = null;
    }

    private void openColorPickerTextInput(ColorSetting cs, int row) {
        int rgb = hsvToRgb(pickerHue, pickerSat, pickerVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        String text;
        boolean hex = false;

        switch (screen.colorPickerMode) {
            case HEX -> {
                if (row == 0) {
                    text = String.format("#%06X", rgb & 0xFFFFFF);
                    hex = true;
                } else {
                    text = String.valueOf(cs.getAlpha());
                }
            }
            case RGB -> {
                text = switch (row) {
                    case 0 -> String.valueOf(r);
                    case 1 -> String.valueOf(g);
                    case 2 -> String.valueOf(b);
                    default -> String.valueOf(cs.getAlpha());
                };
            }
            case HSL -> {
                float[] hsl = rgbToHsl(r, g, b);
                text = switch (row) {
                    case 0 -> String.valueOf((int) hsl[0]);
                    case 1 -> String.valueOf((int) (hsl[1] * 100));
                    case 2 -> String.valueOf((int) (hsl[2] * 100));
                    default -> String.valueOf(cs.getAlpha());
                };
            }
            default -> text = "0";
        }
        screen.activeInput = new TextInputState(cs, row, text, hex);
    }

    public void confirmColorPickerInput(int row, String text) {
        ColorSetting cs = expandedColor;
        if (cs == null) return;
        int rgb = hsvToRgb(pickerHue, pickerSat, pickerVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;

        try {
            switch (screen.colorPickerMode) {
                case HEX -> {
                    if (row == 0) {
                        String raw = text.startsWith("#") ? text.substring(1) : text;
                        int parsed = Integer.parseUnsignedInt(raw, 16) & 0xFFFFFF;
                        float[] hsv = rgbToHsv((parsed >> 16) & 0xFF, (parsed >> 8) & 0xFF, parsed & 0xFF);
                        pickerHue = hsv[0]; pickerSat = hsv[1]; pickerVal = hsv[2];
                        applyPickerToColor(cs);
                    } else if (cs.isAlphaEnabled()) {
                        int a = Math.clamp(Integer.parseInt(text), 0, 255);
                        cs.setValue((rgb << 8) | a);
                    }
                }
                case RGB -> {
                    int val = Integer.parseInt(text);
                    switch (row) {
                        case 0 -> r = Math.clamp(val, 0, 255);
                        case 1 -> g = Math.clamp(val, 0, 255);
                        case 2 -> b = Math.clamp(val, 0, 255);
                        case 3 -> {
                            if (cs.isAlphaEnabled()) {
                                cs.setValue((rgb << 8) | Math.clamp(val, 0, 255));
                                return;
                            }
                        }
                    }
                    float[] hsv = rgbToHsv(r, g, b);
                    pickerHue = hsv[0]; pickerSat = hsv[1]; pickerVal = hsv[2];
                    applyPickerToColor(cs);
                }
                case HSL -> {
                    float[] hsl = rgbToHsl(r, g, b);
                    int val = Integer.parseInt(text);
                    switch (row) {
                        case 0 -> hsl[0] = Math.clamp(val, 0, 360);
                        case 1 -> hsl[1] = Math.clamp(val, 0, 100) / 100f;
                        case 2 -> hsl[2] = Math.clamp(val, 0, 100) / 100f;
                        case 3 -> {
                            if (cs.isAlphaEnabled()) {
                                cs.setValue((rgb << 8) | Math.clamp(val, 0, 255));
                                return;
                            }
                        }
                    }
                    int newRgb = hslToRgb(hsl[0], hsl[1], hsl[2]);
                    float[] hsv = rgbToHsv((newRgb >> 16) & 0xFF, (newRgb >> 8) & 0xFF, newRgb & 0xFF);
                    pickerHue = hsv[0]; pickerSat = hsv[1]; pickerVal = hsv[2];
                    applyPickerToColor(cs);
                }
            }
        } catch (NumberFormatException ignored) {}
    }

    private void applyControlDrag(ColorSetting cs, double mx, int px, int cw, NumberSetting<Integer> control) {
        if (control == null) return;
        int padX = px + PICKER_PAD;
        int padW = cw - PICKER_PAD * 2;
        float ratio = Mth.clamp((float)(mx - padX) / padW, 0, 1);
        double value = control.minDouble() + ratio * (control.maxDouble() - control.minDouble());
        control.setFromDouble(value);
        int controlValue = control.get();

        int rgb = hsvToRgb(pickerHue, pickerSat, pickerVal);
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;

        switch (screen.colorPickerMode) {
            case HEX -> {
                if (pickerControlRow == 1 && cs.isAlphaEnabled()) {
                    cs.setValue((rgb << 8) | Mth.clamp(controlValue, 0, 255));
                }
            }
            case RGB -> {
                int val = Mth.clamp(controlValue, 0, 255);
                switch (pickerControlRow) {
                    case 0 -> r = val;
                    case 1 -> g = val;
                    case 2 -> b = val;
                    case 3 -> {
                        if (cs.isAlphaEnabled()) {
                            int cur = hsvToRgb(pickerHue, pickerSat, pickerVal);
                            cs.setValue((cur << 8) | val);
                            return;
                        }
                    }
                }
                float[] hsv = rgbToHsv(r, g, b);
                pickerHue = hsv[0]; pickerSat = hsv[1]; pickerVal = hsv[2];
                applyPickerToColor(cs);
            }
            case HSL -> {
                float[] hsl = rgbToHsl(r, g, b);
                switch (pickerControlRow) {
                    case 0 -> hsl[0] = Mth.clamp(controlValue, 0, 360);
                    case 1 -> hsl[1] = Mth.clamp(controlValue, 0, 100) / 100f;
                    case 2 -> hsl[2] = Mth.clamp(controlValue, 0, 100) / 100f;
                    case 3 -> {
                        if (cs.isAlphaEnabled()) {
                            int cur = hsvToRgb(pickerHue, pickerSat, pickerVal);
                            cs.setValue((cur << 8) | Mth.clamp(controlValue, 0, 255));
                            return;
                        }
                    }
                }
                int newRgb = hslToRgb(hsl[0], hsl[1], hsl[2]);
                int nr = (newRgb >> 16) & 0xFF, ng = (newRgb >> 8) & 0xFF, nb = newRgb & 0xFF;
                float[] hsv = rgbToHsv(nr, ng, nb);
                pickerHue = hsv[0]; pickerSat = hsv[1]; pickerVal = hsv[2];
                applyPickerToColor(cs);
            }
            case RAINBOW -> {
                switch (pickerControlRow) {
                    case 0 -> cs.setRainbowSpeed(Mth.clamp(controlValue, 1, 200));
                    case 1 -> cs.setRainbowSaturation(Mth.clamp(controlValue, 0, 100));
                    case 2 -> cs.setRainbowLightness(Mth.clamp(controlValue, 0, 100));
                    case 3 -> {
                        if (cs.isAlphaEnabled()) {
                            int cur = hsvToRgb(pickerHue, pickerSat, pickerVal);
                            cs.setValue((cur << 8) | Mth.clamp(controlValue, 0, 255));
                            return;
                        }
                    }
                }
            }
        }
    }

    private void collapseGroupRecursively(SettingGroup sg) {
        expandedGroups.remove(sg);
        for (Setting<?> child : sg.getChildren()) {
            if (child instanceof SettingGroup childGroup) {
                collapseGroupRecursively(childGroup);
            }
        }
    }

    void findFocusGroupForHover(int mx, int my, int px, int sy,
                                List<Setting<?>> settings, int visibleTop, int visibleBottom,
                                SettingGroup parentGroup,
                                SettingGroup[] result, boolean[] found) {
        for (Setting<?> setting : settings) {
            if (found[0]) return;
            if (!setting.isVisible()) continue;

            int clampedTop = Math.max(sy, visibleTop);
            int clampedBot = Math.min(sy + SETTING_HEIGHT, visibleBottom);
            if (mx >= px && mx <= px + contentWidth && my >= clampedTop && my < clampedBot) {
                found[0] = true;
                if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                    float gp = groupExpandProgress.getOrDefault(sg, 0f);
                    result[0] = gp >= 1f ? sg : parentGroup;
                } else {
                    result[0] = parentGroup;
                }
                return;
            }

            sy += SETTING_HEIGHT;
            if (setting instanceof EnumSetting<?> es && isEnumVisible(es)) {
                int dropdownFullH = es.getValues().size() * SETTING_HEIGHT;
                float ep = enumExpandProgress.getOrDefault(es, 0f);
                int animH = Math.round(dropdownFullH * easeInOutCubic(ep));
                if (ep >= 1f) {
                    int clampedTop2 = Math.max(sy, visibleTop);
                    int clampedBot2 = Math.min(sy + dropdownFullH, visibleBottom);
                    if (mx >= px && mx <= px + contentWidth && my >= clampedTop2 && my < clampedBot2) {
                        found[0] = true;
                        result[0] = parentGroup;
                        return;
                    }
                }
                sy += animH;
            }
            if (setting instanceof ColorSetting cs && isColorVisible(cs)) {
                int pickerH = getColorPickerHeight(cs);
                float cp = colorExpandProgress.getOrDefault(cs, 0f);
                int animH = Math.round(pickerH * easeInOutCubic(cp));
                if (cp >= 1f) {
                    int ct2 = Math.max(sy, visibleTop);
                    int cb2 = Math.min(sy + pickerH, visibleBottom);
                    if (mx >= px && mx <= px + contentWidth && my >= ct2 && my < cb2) {
                        found[0] = true;
                        result[0] = parentGroup;
                        return;
                    }
                }
                sy += animH;
            }
            if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                int expandedH = getMultiSelectExpandedHeight(ms);
                float mp = multiSelectExpandProgress.getOrDefault(ms, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(mp));
                if (mp >= 1f) {
                    int ct2 = Math.max(sy, visibleTop);
                    int cb2 = Math.min(sy + expandedH, visibleBottom);
                    if (mx >= px && mx <= px + contentWidth && my >= ct2 && my < cb2) {
                        found[0] = true;
                        result[0] = parentGroup;
                        return;
                    }
                }
                sy += animH;
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                int expandedH = getListSettingExpandedHeight(ls);
                float lp = listSettingExpandProgress.getOrDefault(ls, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(lp));
                if (lp >= 1f) {
                    int ct2 = Math.max(sy, visibleTop);
                    int cb2 = Math.min(sy + expandedH, visibleBottom);
                    if (mx >= px && mx <= px + contentWidth && my >= ct2 && my < cb2) {
                        found[0] = true;
                        result[0] = parentGroup;
                        return;
                    }
                }
                sy += animH;
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                int expandedH = getStringListExpandedHeight(sl);
                float sp = stringListExpandProgress.getOrDefault(sl, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(sp));
                if (sp >= 1f) {
                    int ct2 = Math.max(sy, visibleTop);
                    int cb2 = Math.min(sy + expandedH, visibleBottom);
                    if (mx >= px && mx <= px + contentWidth && my >= ct2 && my < cb2) {
                        found[0] = true;
                        result[0] = parentGroup;
                        return;
                    }
                }
                sy += animH;
            }
            if (setting instanceof MapSetting<?, ?> mps && isMapSettingVisible(mps)) {
                int expandedH = getMapSettingExpandedHeight(mps);
                float mp2 = mapSettingExpandProgress.getOrDefault(mps, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(mp2));
                if (mp2 >= 1f) {
                    int ct2 = Math.max(sy, visibleTop);
                    int cb2 = Math.min(sy + expandedH, visibleBottom);
                    if (mx >= px && mx <= px + contentWidth && my >= ct2 && my < cb2) {
                        found[0] = true;
                        result[0] = parentGroup;
                        return;
                    }
                }
                sy += animH;
            }

            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                float gp = groupExpandProgress.getOrDefault(sg, 0f);
                int childrenH = getSettingsHeight(sg.getChildren());
                int animH = Math.round(childrenH * easeInOutCubic(gp));
                if (gp >= 1f) {
                    findFocusGroupForHover(mx, my, px, sy, sg.getChildren(),
                            visibleTop, visibleBottom, sg, result, found);
                    if (found[0]) return;
                }
                sy += animH;
            }
        }
    }

    private void handleSettingInteraction(Setting<?> setting, int button, double mx, int px) {
        if (screen.activeInput != null && screen.activeInput.setting != setting) {
            screen.confirmInput();
        }
        if (screen.expandedEnum != null && screen.expandedEnum != setting) {
            screen.expandedEnum = null;
        }
        if (expandedColor != null && expandedColor != setting) {
            expandedColor = null;
            colorPickerDrag = null;
        }

        if (setting instanceof SettingGroup sg) {
            if (button == 0) {
                if (sg.isToggleable()) {
                    sg.toggle();
                } else {
                    if (expandedGroups.contains(sg)) collapseGroupRecursively(sg);
                    else { expandedGroups.add(sg); groupExpandProgress.put(sg, 0f); }
                    saveExpandedState();
                }
            } else if (button == 1) {
                if (expandedGroups.contains(sg)) collapseGroupRecursively(sg);
                else { expandedGroups.add(sg); groupExpandProgress.put(sg, 0f); }
                saveExpandedState();
            }
        } else if (setting instanceof BooleanSetting bool) {
            if (button == 0) bool.toggle();
        } else if (setting instanceof NumberSetting<?> num) {
            if (screen.activeInput != null && screen.activeInput.setting == num) {
                if (button == 0) {
                    int resetBoxX = px + contentWidth - SETTING_HEIGHT;
                    if (mx >= resetBoxX) {
                        num.setFromDouble(((Number) num.getDefaultValue()).doubleValue());
                        String val = formatNumber(num.doubleValue(), num.stepDouble());
                        screen.activeInput.text = new StringBuilder(val);
                        screen.activeInput.cursor = val.length();
                        screen.activeInput.selStart = -1;
                        return;
                    }
                    int pos = screen.textCursorFromMouse(mx, px, screen.activeInput.text.toString());
                    screen.activeInput.cursor = pos;
                    screen.activeInput.selStart = pos;
                }
                return;
            }
            if (button == 0) {
                activeSlider = num;
                updateSlider(mx, px, num);
            } else if (button == 1) {
                screen.activeInput = new TextInputState(num);
            }
        } else if (setting instanceof StringSetting str) {
            if (screen.activeInput != null && screen.activeInput.setting == str) {
                if (button == 0) {
                    int resetBoxX = px + contentWidth - SETTING_HEIGHT;
                    if (mx >= resetBoxX) {
                        String def = str.getDefaultValue() != null ? str.getDefaultValue() : "";
                        str.setValue(def);
                        screen.activeInput.text = new StringBuilder(def);
                        screen.activeInput.cursor = def.length();
                        screen.activeInput.selStart = -1;
                        return;
                    }
                    int pos = screen.textCursorFromMouse(mx, px, screen.activeInput.text.toString());
                    screen.activeInput.cursor = pos;
                    screen.activeInput.selStart = pos;
                }
                return;
            }
            screen.activeInput = new TextInputState(str);
            int pos = screen.textCursorFromMouse(mx, px, screen.activeInput.text.toString());
            screen.activeInput.cursor = pos;
            screen.activeInput.selStart = pos;
        } else if (setting instanceof EnumSetting<?> enumSetting) {
            if (button == 0) {
                enumSetting.cycle();
            } else if (button == 1) {
                if (screen.expandedEnum == enumSetting) {
                    screen.expandedEnum = null;
                } else {
                    screen.expandedEnum = enumSetting;
                    enumExpandProgress.put(enumSetting, 0f);
                }
            }
        } else if (setting instanceof ActionSetting action) {
            if (button == 0) action.run();
        } else if (setting instanceof ColorSetting cs) {
            if (button == 0) {
                if (cs.isToggleable()) {
                    // Left-click only toggles for toggleable colors
                    cs.toggle();
                } else {
                    // Left-click expands/collapses picker for non-toggleable colors
                    if (expandedColor == cs) {
                        expandedColor = null;
                        colorPickerDrag = null;
                    } else {
                        expandedColor = cs;
                        colorExpandProgress.put(cs, 0f);
                        syncPickerFromColor(cs);
                    }
                }
            } else if (button == 1) {
                // Right-click always expands/collapses the color picker
                if (expandedColor == cs) {
                    expandedColor = null;
                    colorPickerDrag = null;
                } else {
                    expandedColor = cs;
                    colorExpandProgress.put(cs, 0f);
                    syncPickerFromColor(cs);
                }
            }
        } else if (setting instanceof MultiSelectSetting ms) {
            if (button == 0 || button == 1) {
                if (expandedMultiSelect == ms) {
                    closeMultiSelect();
                } else {
                    expandedMultiSelect = ms;
                    multiSelectExpandProgress.put(ms, 0f);
                    MsState st = getMsState(ms);
                    st.searchText.setLength(0);
                    st.searchCursor = 0;
                    st.searchSelStart = -1;
                    st.searchScrollOffset = 0;
                    st.filteredEntries = null;
                    st.scrollOffset = 0;
                    st.smoothScroll = 0f;
                    st.smoothListRows = MULTI_SELECT_VISIBLE_ROWS;
                    st.targetListRows = MULTI_SELECT_VISIBLE_ROWS;
                    st.marqueeRowIdx = -1;
                    screen.activeMultiSelectEntry = this;
                }
            }
        } else if (setting instanceof ListSetting<?> ls && !ls.isEditable()) {
            if (button == 0 || button == 1) {
                if (expandedListSetting == ls) {
                    closeListSetting();
                } else {
                    expandedListSetting = ls;
                    listSettingExpandProgress.put(ls, 0f);
                    LsState st = getLsState(ls);
                    st.searchText.setLength(0);
                    st.searchCursor = 0;
                    st.searchSelStart = -1;
                    st.searchScrollOffset = 0;
                    st.filteredEntries = null;
                    st.scrollOffset = 0;
                    st.smoothScroll = 0f;
                    st.smoothListRows = LIST_SETTING_VISIBLE_ROWS;
                    st.targetListRows = LIST_SETTING_VISIBLE_ROWS;
                    st.marqueeRowIdx = -1;
                    st.filterTab = ListSelectionFilter.ALL;
                    st.lastFilterTab = ListSelectionFilter.ALL;
                    screen.activeListSettingEntry = this;
                }
            }
        } else if (setting instanceof ListSetting<?> sl && sl.isEditable()) {
            if (button == 0 || button == 1) {
                if (expandedStringList == sl) {
                    closeStringList();
                } else {
                    expandedStringList = sl;
                    stringListExpandProgress.put(sl, 0f);
                    SlState st = getSlState(sl);
                    st.inputText.setLength(0);
                    st.inputCursor = 0;
                    st.inputSelStart = -1;
                    st.inputScrollOffset = 0;
                    st.editingIndex = -1;
                    st.scrollOffset = 0;
                    st.smoothScroll = 0f;
                    int initRows = Math.max(1, Math.min(sl.entryCount(), STRING_LIST_VISIBLE_ROWS));
                    st.smoothListRows = initRows;
                    st.targetListRows = initRows;
                    st.marqueeRowIdx = -1;
                    screen.activeStringListEntry = this;
                }
            }
        } else if (setting instanceof MapSetting<?, ?> mps) {
            if (button == 0 || button == 1) {
                if (expandedMapSetting == mps) {
                    closeMapSetting();
                } else {
                    expandedMapSetting = mps;
                    mapSettingExpandProgress.put(mps, 0f);
                    MpState st = getMpState(mps);
                    st.searchText.setLength(0);
                    st.searchCursor = 0;
                    st.searchSelStart = -1;
                    st.searchScrollOffset = 0;
                    st.filteredEntries = null;
                    st.scrollOffset = 0;
                    st.smoothScroll = 0f;
                    st.smoothListRows = MAP_SETTING_VISIBLE_ROWS;
                    st.targetListRows = MAP_SETTING_VISIBLE_ROWS;
                    st.marqueeRowIdx = -1;
                    st.editingEntryId = null;
                    st.colorEditProgress = 0f;
                    st.mapPickerClosing = false;
                    st.mapColorDrag = null;
                    screen.activeMapSettingEntry = this;
                }
            }
        } else if (setting instanceof KeybindSetting kbSetting) {
            if (button == 0) {
                if (screen.listeningKeybind == kbSetting) {
                    screen.listeningKeybind = null;
                } else {
                    screen.listeningKeybind = kbSetting;
                }
            }
        }
    }

    boolean mouseDragged(double mx, double my, int px, int py) {
        if (screen.activeInput != null && screen.activeInput.setting.getOwner() == module) {
            screen.activeInput.cursor = screen.textCursorFromMouse(mx, px, screen.activeInput.text.toString());
            return true;
        }
        // Drag selection in ListSetting search bar
        if (expandedListSetting != null) {
            LsState st = getLsState(expandedListSetting);
            if (st.searchSelStart >= 0) {
                st.searchCursor = lsTextCursorFromMouse(mx, px + PICKER_PAD, st.searchText.toString(), st.searchScrollOffset);
                return true;
            }
        }
        // Drag selection in editable ListSetting input bar
        if (expandedStringList != null) {
            SlState st = getSlState(expandedStringList);
            if (st.inputSelStart >= 0) {
                st.inputCursor = slTextCursorFromMouse(mx, px + PICKER_PAD, st.inputText.toString(), st.inputScrollOffset);
                return true;
            }
        }
        // Drag selection in MapSetting search bar
        if (expandedMapSetting != null) {
            MpState st = getMpState(expandedMapSetting);
            if (st.searchSelStart >= 0) {
                st.searchCursor = mpTextCursorFromMouse(mx, px + PICKER_PAD, st.searchText.toString(), st.searchScrollOffset);
                return true;
            }
            // Drag in map color picker
            if (st.mapColorDrag != null && st.editingEntryId != null) {
                int cw = contentWidth - PICKER_PAD * 2;
                int barX = px + PICKER_PAD + PICKER_PAD;
                int barW = cw - PICKER_PAD * 2;
                switch (st.mapColorDrag) {
                    case SV -> {
                        st.pickerSat = Mth.clamp((float)(mx - barX) / (barW - 1), 0, 1);
                        st.pickerVal = 1 - Mth.clamp((float)(my - (st.pickerAreaY + PICKER_PAD)) / (PICKER_SV_HEIGHT - 1), 0, 1);
                        applyMapPickerToEntry(expandedMapSetting, st);
                    }
                    case HUE -> {
                        st.pickerHue = Mth.clamp((float)(mx - barX) / (barW - 1), 0, 1) * 360;
                        applyMapPickerToEntry(expandedMapSetting, st);
                    }
                    case CONTROL -> {
                        applyMapControlDrag(expandedMapSetting, st, mx, px + PICKER_PAD, cw);
                    }
                }
                return true;
            }
        }
        if (activeSlider != null) {
            updateSlider(mx, px, activeSlider);
            return true;
        }
        if (colorPickerDrag != null && expandedColor != null) {
            int cw = contentWidth;
            int barX = px + PICKER_PAD;
            int barW = cw - PICKER_PAD * 2;
            int svX = px + PICKER_PAD;
            int svW = cw - PICKER_PAD * 2;
            switch (colorPickerDrag) {
                case SV -> {
                    int svY = findPickerAreaTop(py) + PICKER_PAD;
                    pickerSat = Mth.clamp((float)(mx - svX) / (svW - 1), 0, 1);
                    pickerVal = 1 - Mth.clamp((float)(my - svY) / (PICKER_SV_HEIGHT - 1), 0, 1);
                    applyPickerToColor(expandedColor);
                }
                case HUE -> {
                    pickerHue = Mth.clamp((float)(mx - barX) / (barW - 1), 0, 1) * 360;
                    applyPickerToColor(expandedColor);
                }
                case CONTROL -> {
                    NumberSetting<Integer> control = getColorControlSetting(expandedColor, pickerControlRow);
                    if (control != null) {
                        applyControlDrag(expandedColor, mx, px, cw, control);
                    } else {
                        colorPickerDrag = null;
                    }
                }
            }
            return true;
        }
        return false;
    }

    private int findPickerAreaTop(int py) {
        return findPickerAreaTopIn(module.getSettings(), py + MODULE_HEIGHT);
    }

    private int findPickerAreaTopIn(List<Setting<?>> settings, int sy) {
        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) continue;
            sy += SETTING_HEIGHT;
            if (setting instanceof EnumSetting<?> es && isEnumVisible(es)) {
                int dropdownFullH = es.getValues().size() * SETTING_HEIGHT;
                float ep = enumExpandProgress.getOrDefault(es, 0f);
                sy += Math.round(dropdownFullH * easeInOutCubic(ep));
            }
            if (setting instanceof ColorSetting cs && cs == expandedColor) {
                return sy;
            }
            if (setting instanceof ColorSetting cs && cs != expandedColor && isColorVisible(cs)) {
                int pickerH = getColorPickerHeight(cs);
                float cp = colorExpandProgress.getOrDefault(cs, 0f);
                sy += Math.round(pickerH * easeInOutCubic(cp));
            }
            if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                int expandedH = getMultiSelectExpandedHeight(ms);
                float mp = multiSelectExpandProgress.getOrDefault(ms, 0f);
                sy += Math.round(expandedH * easeInOutCubic(mp));
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                int expandedH = getListSettingExpandedHeight(ls);
                float lp = listSettingExpandProgress.getOrDefault(ls, 0f);
                sy += Math.round(expandedH * easeInOutCubic(lp));
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                int expandedH = getStringListExpandedHeight(sl);
                float sp = stringListExpandProgress.getOrDefault(sl, 0f);
                sy += Math.round(expandedH * easeInOutCubic(sp));
            }
            if (setting instanceof MapSetting<?, ?> mps && isMapSettingVisible(mps)) {
                int expandedH = getMapSettingExpandedHeight(mps);
                float mp2 = mapSettingExpandProgress.getOrDefault(mps, 0f);
                sy += Math.round(expandedH * easeInOutCubic(mp2));
            }
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                float gp = groupExpandProgress.getOrDefault(sg, 0f);
                if (gp >= 1f) {
                    int found = findPickerAreaTopIn(sg.getChildren(), sy);
                    if (found >= 0) return found;
                }
                int childrenH = getSettingsHeight(sg.getChildren());
                sy += Math.round(childrenH * easeInOutCubic(gp));
            }
        }
        return -1;
    }

    boolean mouseScrolled(double mx, double my, double amount, int px, int py) {
        if (!settingsExpanded) return false;
        int sy = py + MODULE_HEIGHT;
        return handleSettingsScroll(mx, my, amount, px, sy, module.getSettings());
    }

    private boolean handleSettingsScroll(double mx, double my, double amount, int px, int sy, List<Setting<?>> settings) {
        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) continue;
            if (setting instanceof NumberSetting<?> num
                    && my >= sy && my < sy + SETTING_HEIGHT
                    && mx >= px && mx <= px + contentWidth
                    && (GLFW.glfwGetKey(screen.getMinecraft().getWindow().handle(), GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS)) {
                double newValue = num.doubleValue() + (amount > 0 ? num.stepDouble() : -num.stepDouble());
                num.setFromDouble(newValue);
                return true;
            }
            sy += SETTING_HEIGHT;
            if (setting instanceof EnumSetting<?> es && isEnumVisible(es)) {
                int dropdownFullH = es.getValues().size() * SETTING_HEIGHT;
                float ep = enumExpandProgress.getOrDefault(es, 0f);
                sy += Math.round(dropdownFullH * easeInOutCubic(ep));
            }
            if (setting instanceof ColorSetting cs && isColorVisible(cs)) {
                int pickerH = getColorPickerHeight(cs);
                float cp = colorExpandProgress.getOrDefault(cs, 0f);
                sy += Math.round(pickerH * easeInOutCubic(cp));
            }
            if (setting instanceof MultiSelectSetting ms && isMultiSelectVisible(ms)) {
                int expandedH = getMultiSelectExpandedHeight(ms);
                float mp = multiSelectExpandProgress.getOrDefault(ms, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(mp));
                if (mp >= 1f && mx >= px && mx <= px + contentWidth && my >= sy && my < sy + expandedH) {
                    MsState scrollSt = getMsState(ms);
                    int maxScrollPx = Math.max(0, (getFilteredEntries(ms).size() - MULTI_SELECT_VISIBLE_ROWS) * SETTING_HEIGHT);
                    scrollSt.scrollOffset = Mth.clamp(
                            scrollSt.scrollOffset + (int)(-amount * SETTING_HEIGHT), 0, maxScrollPx);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof ListSetting<?> ls && !ls.isEditable() && isListSettingVisible(ls)) {
                int expandedH = getListSettingExpandedHeight(ls);
                float lp = listSettingExpandProgress.getOrDefault(ls, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(lp));
                if (lp >= 1f && mx >= px && mx <= px + contentWidth && my >= sy && my < sy + expandedH) {
                    LsState scrollSt = getLsState(ls);
                    int maxScrollPx = Math.max(0, (getFilteredListEntries(ls).size() - LIST_SETTING_VISIBLE_ROWS) * SETTING_HEIGHT);
                    scrollSt.scrollOffset = Mth.clamp(
                            scrollSt.scrollOffset + (int)(-amount * SETTING_HEIGHT), 0, maxScrollPx);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof ListSetting<?> sl && sl.isEditable() && isStringListVisible(sl)) {
                int expandedH = getStringListExpandedHeight(sl);
                float sp = stringListExpandProgress.getOrDefault(sl, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(sp));
                if (sp >= 1f && mx >= px && mx <= px + contentWidth && my >= sy && my < sy + expandedH) {
                    SlState scrollSt = getSlState(sl);
                    int maxScrollPx = Math.max(0, (sl.entryCount() - STRING_LIST_VISIBLE_ROWS) * SETTING_HEIGHT);
                    scrollSt.scrollOffset = Mth.clamp(
                            scrollSt.scrollOffset + (int)(-amount * SETTING_HEIGHT), 0, maxScrollPx);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof MapSetting<?, ?> mps && isMapSettingVisible(mps)) {
                int expandedH = getMapSettingExpandedHeight(mps);
                float mp2 = mapSettingExpandProgress.getOrDefault(mps, 0f);
                int animH = Math.round(expandedH * easeInOutCubic(mp2));
                if (mp2 >= 1f && mx >= px && mx <= px + contentWidth && my >= sy && my < sy + expandedH) {
                    MpState scrollSt = getMpState(mps);
                    int maxScrollPx = Math.max(0, (getFilteredMapEntries(mps).size() - MAP_SETTING_VISIBLE_ROWS) * SETTING_HEIGHT);
                    scrollSt.scrollOffset = Mth.clamp(
                            scrollSt.scrollOffset + (int)(-amount * SETTING_HEIGHT), 0, maxScrollPx);
                    return true;
                }
                sy += animH;
            }
            if (setting instanceof SettingGroup sg && isGroupVisible(sg)) {
                float gp = groupExpandProgress.getOrDefault(sg, 0f);
                int childrenH = getSettingsHeight(sg.getChildren());
                int animH = Math.round(childrenH * easeInOutCubic(gp));
                if (gp >= 1f) {
                    if (handleSettingsScroll(mx, my, amount, px, sy, sg.getChildren())) return true;
                }
                sy += animH;
            }
        }
        return false;
    }

    void mouseReleased() {
        activeSlider = null;
        colorPickerDrag = null;
        if (expandedMapSetting != null) {
            getMpState(expandedMapSetting).mapColorDrag = null;
        }
    }

    private void updateSlider(double mx, int px, NumberSetting<?> setting) {
        double ratio = Mth.clamp((mx - px) / contentWidth, 0.0, 1.0);
        double value = setting.minDouble() + ratio * (setting.maxDouble() - setting.minDouble());
        setting.setFromDouble(value);
    }
}
