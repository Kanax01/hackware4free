package me.hackware.client.screen.clickgui.profiles;

import static me.hackware.client.screen.clickgui.GuiConstants.TAB_ACCENT;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_DARK_GRAY;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_GRAY;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_WHITE;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.lwjgl.glfw.GLFW;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.config.ProfileConfig;
import me.hackware.client.systems.config.ProfileConfig.ImportResult;
import me.hackware.client.systems.config.ProfileConfig.Profile;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.KeyEvent;

/**
 * Profiles tab — full-profile + per-category + per-module export/import. The right panel
 * adapts to fill the available height with an export workbench when a profile is selected.
 */
public class ProfilesTab {

    // ─── Layout constants ───
    private static final int PAD = 12;
    private static final int ROW_HEIGHT = 20;
    private static final int LIST_WIDTH = 180;
    private static final int BTN_HEIGHT = 16;
    private static final int BTN_GAP = 4;
    private static final int SECTION_GAP = 8;
    private static final int TEXT_BLACK = 0xFF050505;
    private static final int BTN_BG = 0xFF1A1A1A;
    private static final int BTN_HOVER = 0xFF2A2A2A;
    private static final int BTN_DANGER = 0xFF661111;
    private static final int BTN_DANGER_HOVER = 0xFF882222;
    private static final int LIST_BG = 0xE0111111;
    private static final int LIST_SELECTED = 0x30FF0080;
    private static final int LIST_HOVER = 0x18FFFFFF;
    private static final int ACTIVE_DOT = 0xFF44FF44;
    private static final int BORDER = 0xFF222222;
    private static final int PANEL_BG = 0xC00C0C0C;
    private static final int DETAIL_LABEL = 0xFF888888;
    private static final int STATUS_SUCCESS = 0xFF44FF44;
    private static final int STATUS_ERROR = 0xFFFF4444;
    private static final int STATUS_INFO = 0xFFAACCFF;

    private static final SimpleDateFormat DATE_FMT = new SimpleDateFormat("MMM dd, yyyy  HH:mm");

    private final ClickGUIScreen screen;

    // ─── State ───
    private int selectedIndex = -1;
    private int scrollOffset = 0;
    private boolean needsRefresh = true;

    private enum InputMode { NONE, NEW, RENAME }
    private InputMode inputMode = InputMode.NONE;
    private StringBuilder inputText = new StringBuilder();
    private int inputCursor = 0;

    private boolean confirmDelete = false;

    // ─── Export workbench ───
    private enum ExportScope { FULL, CATEGORY, MODULE }
    private ExportScope exportScope = ExportScope.FULL;
    /** Category selector — non-null = filter active (or, in CATEGORY scope, the export target). */
    private Category selectedCategory = null;
    private Module exportModule = null;
    private int moduleListScroll = 0;

    // ─── Status message ───
    private String statusMessage = null;
    private int statusColor = STATUS_SUCCESS;
    private long statusExpireNanos = 0;

    // ─── Per-frame layout cache (so click handlers share the same geometry as render) ───
    private Rect rNew, rImport, rImportFull, rImportPartial;
    private Rect rInputOk, rInputCancel;
    private int inputFieldX = 0, inputFieldY = 0, inputFieldW = 0, inputFieldH = 14;
    private int listLeft = 0, listTop = 0, listBottom = 0;
    private Rect rLoad, rSave, rRename, rDeleteOpen, rDeleteYes, rDeleteCancel;
    private Rect rScopeFull, rScopeCategory, rScopeModule;
    private final List<Rect> rCategoryChips = new ArrayList<>();
    private final List<Category> categoryChipOrder = new ArrayList<>();
    private final List<Rect> rModuleRows = new ArrayList<>();
    private final List<Module> moduleRowOrder = new ArrayList<>();
    private int modulePanelTop = 0, modulePanelBottom = 0, modulePanelLeft = 0, modulePanelRight = 0;
    private Rect rCopyExport;

    public ProfilesTab(ClickGUIScreen screen) {
        this.screen = screen;
    }

    // ─── Rendering ───

    public void render(GuiGraphics graphics, int mouseX, int mouseY) {
        if (needsRefresh) {
            ProfileConfig.get().refresh();
            needsRefresh = false;
        }

        Font font = screen.getFont();
        List<Profile> profiles = ProfileConfig.get().getProfiles();
        String active = ProfileConfig.get().getActiveProfileName();
        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();

        int contentTop = screen.getTabBarHeight() + PAD;
        int contentLeft = PAD;

        // ─── Section header ───
        graphics.drawString(font, "Profiles", contentLeft, contentTop, TEXT_WHITE, false);
        int headerRight = contentLeft + font.width("Profiles") + 10;
        String countText = profiles.size() + (profiles.size() == 1 ? " profile" : " profiles");
        graphics.drawString(font, countText, headerRight, contentTop, TEXT_DARK_GRAY, false);
        contentTop += 14;

        // ─── Top action buttons: [+ New] [Import Full] [Import Partial] ───
        int btnX = contentLeft;
        int btnY = contentTop;
        rNew = drawTextButton(graphics, font, "+ New", btnX, btnY,
                inputMode == InputMode.NEW, mouseX, mouseY, false);
        btnX = rNew.right() + BTN_GAP;
        rImport = null; // legacy single import — kept invisible
        rImportFull = drawTextButton(graphics, font, "Paste Profile", btnX, btnY, false, mouseX, mouseY, false);
        contentTop += BTN_HEIGHT + SECTION_GAP;

        // ─── Text input field (for New / Rename) ───
        if (inputMode != InputMode.NONE) {
            inputFieldH = 14;
            String label = inputMode == InputMode.NEW ? "Name:" : "Rename:";
            graphics.drawString(font, label, contentLeft,
                    contentTop + (inputFieldH - font.lineHeight) / 2, DETAIL_LABEL, false);
            inputFieldX = contentLeft + font.width(label) + 4;
            inputFieldY = contentTop;
            inputFieldW = LIST_WIDTH - font.width(label) - 4;

            graphics.fill(inputFieldX, inputFieldY, inputFieldX + inputFieldW,
                    inputFieldY + inputFieldH, 0xFF0A0A0A);
            drawBtnBorder(graphics, inputFieldX, inputFieldY, inputFieldW, inputFieldH);

            String text = inputText.toString();
            int textY = inputFieldY + (inputFieldH - font.lineHeight) / 2;
            graphics.drawString(font, text, inputFieldX + 2, textY, TEXT_WHITE, false);
            if ((System.currentTimeMillis() / 500) % 2 == 0) {
                int cx = inputFieldX + 2 + font.width(text.substring(0, Math.min(inputCursor, text.length())));
                graphics.fill(cx, textY, cx + 1, textY + font.lineHeight, TEXT_WHITE);
            }

            int okX = inputFieldX + inputFieldW + 4;
            rInputOk = drawSmallButton(graphics, font, "OK", okX, inputFieldY, inputFieldH, mouseX, mouseY, STATUS_SUCCESS);
            rInputCancel = drawSmallButton(graphics, font, "Cancel", rInputOk.right() + 2, inputFieldY, inputFieldH, mouseX, mouseY, STATUS_ERROR);

            contentTop += inputFieldH + SECTION_GAP;
        } else {
            rInputOk = rInputCancel = null;
        }

        // ─── Profile list ───
        listLeft = contentLeft;
        listTop = contentTop;
        listBottom = sh - PAD;
        int visibleRows = Math.max(1, (listBottom - listTop) / ROW_HEIGHT);
        int maxScroll = Math.max(0, profiles.size() - visibleRows);
        scrollOffset = Math.clamp(scrollOffset, 0, maxScroll);

        graphics.fill(listLeft, listTop, listLeft + LIST_WIDTH, listBottom, LIST_BG);
        drawBtnBorder(graphics, listLeft, listTop, LIST_WIDTH, listBottom - listTop);

        for (int i = 0; i < visibleRows && (i + scrollOffset) < profiles.size(); i++) {
            int idx = i + scrollOffset;
            Profile p = profiles.get(idx);
            int ry = listTop + i * ROW_HEIGHT;
            boolean isSelected = idx == selectedIndex;
            boolean isActive = p.getName().equals(active);
            boolean rowHov = isInside(mouseX, mouseY, listLeft, ry, LIST_WIDTH, ROW_HEIGHT);

            if (isSelected) graphics.fill(listLeft, ry, listLeft + LIST_WIDTH, ry + ROW_HEIGHT, LIST_SELECTED);
            else if (rowHov) graphics.fill(listLeft, ry, listLeft + LIST_WIDTH, ry + ROW_HEIGHT, LIST_HOVER);

            int textY = ry + (ROW_HEIGHT - font.lineHeight) / 2;
            int nameX = listLeft + 4;
            if (isActive) {
                graphics.fill(nameX, ry + ROW_HEIGHT / 2 - 2, nameX + 4, ry + ROW_HEIGHT / 2 + 2, ACTIVE_DOT);
                nameX += 7;
            }
            String name = p.getName();
            int maxNameW = LIST_WIDTH - (nameX - listLeft) - 50;
            if (font.width(name) > maxNameW) name = screen.ellipsize(name, maxNameW);
            graphics.drawString(font, name, nameX, textY, isSelected ? TEXT_WHITE : TEXT_GRAY, false);

            String badge = p.getEnabledCount() + "/" + p.getTotalCount();
            int badgeW = font.width(badge);
            graphics.drawString(font, badge, listLeft + LIST_WIDTH - badgeW - 4, textY, TEXT_DARK_GRAY, false);

            if (i < visibleRows - 1 && (idx + 1) < profiles.size()) {
                graphics.fill(listLeft + 4, ry + ROW_HEIGHT - 1,
                        listLeft + LIST_WIDTH - 4, ry + ROW_HEIGHT, 0x15FFFFFF);
            }
        }

        if (profiles.size() > visibleRows && maxScroll > 0) {
            int listH = listBottom - listTop;
            int thumbH = Math.max(8, (int)((float) visibleRows / profiles.size() * listH));
            int thumbY = listTop + (int)((float) scrollOffset / maxScroll * (listH - thumbH));
            graphics.fill(listLeft + LIST_WIDTH - 2, thumbY, listLeft + LIST_WIDTH, thumbY + thumbH, 0x40FFFFFF);
        }

        if (profiles.isEmpty() && inputMode == InputMode.NONE) {
            int emptyY = listTop + 20;
            graphics.drawString(font, "No profiles yet.", listLeft + 8, emptyY, TEXT_DARK_GRAY, false);
            graphics.drawString(font, "Click '+ New' to create one.", listLeft + 8, emptyY + 12, TEXT_DARK_GRAY, false);
        }

        // ─── Right panel ───
        int detailX = contentLeft + LIST_WIDTH + PAD;
        int detailRight = sw - PAD;
        int detailWidth = detailRight - detailX;
        int detailTop = listTop;

        // Clear cached rects in case selection becomes invalid
        rLoad = rSave = rRename = rDeleteOpen = rDeleteYes = rDeleteCancel = null;
        rScopeFull = rScopeCategory = rScopeModule = rCopyExport = null;
        rCategoryChips.clear();
        categoryChipOrder.clear();
        rModuleRows.clear();
        moduleRowOrder.clear();

        if (selectedIndex >= 0 && selectedIndex < profiles.size()) {
            Profile sel = profiles.get(selectedIndex);
            boolean isActive = sel.getName().equals(active);

            // Profile header
            graphics.drawString(font, sel.getName(), detailX, detailTop, TEXT_WHITE, false);
            if (isActive) {
                int labelX = detailX + font.width(sel.getName()) + 6;
                graphics.drawString(font, "(active)", labelX, detailTop, ACTIVE_DOT, false);
            }
            detailTop += 14;

            // Meta row — date · modules · file
            StringBuilder meta = new StringBuilder();
            if (sel.getCreated() > 0) meta.append(DATE_FMT.format(new Date(sel.getCreated())));
            if (meta.length() > 0) meta.append("    \u2022    ");
            meta.append(sel.getEnabledCount()).append(" / ").append(sel.getTotalCount()).append(" modules enabled");
            graphics.drawString(font, meta.toString(), detailX, detailTop, DETAIL_LABEL, false);
            detailTop += 16;

            // Primary action row: Load · Save · Rename · Delete
            int abtnX = detailX;
            int abtnY = detailTop;
            rLoad   = drawTextButton(graphics, font, "Load",   abtnX, abtnY, false, mouseX, mouseY, false);
            abtnX = rLoad.right() + BTN_GAP;
            rSave   = drawTextButton(graphics, font, "Save",   abtnX, abtnY, false, mouseX, mouseY, false);
            abtnX = rSave.right() + BTN_GAP;
            rRename = drawTextButton(graphics, font, "Rename", abtnX, abtnY, inputMode == InputMode.RENAME, mouseX, mouseY, false);
            abtnX = rRename.right() + BTN_GAP;

            if (confirmDelete) {
                rDeleteYes    = drawTextButton(graphics, font, "Confirm Delete", abtnX, abtnY, false, mouseX, mouseY, true);
                abtnX = rDeleteYes.right() + BTN_GAP;
                rDeleteCancel = drawTextButton(graphics, font, "Cancel", abtnX, abtnY, false, mouseX, mouseY, false);
            } else {
                rDeleteOpen   = drawTextButton(graphics, font, "Delete", abtnX, abtnY, false, mouseX, mouseY, true);
            }
            detailTop += BTN_HEIGHT + SECTION_GAP;

            // ─── Export workbench panel ───
            int panelTop = detailTop;
            int panelBottom = sh - PAD;
            int panelLeft = detailX;
            int panelRight = detailRight;

            graphics.fill(panelLeft, panelTop, panelRight, panelBottom, PANEL_BG);
            drawBtnBorder(graphics, panelLeft, panelTop, panelRight - panelLeft, panelBottom - panelTop);

            int innerLeft = panelLeft + 10;
            int innerRight = panelRight - 10;
            int innerTop = panelTop + 8;

            // Section title
            graphics.drawString(font, "Export", innerLeft, innerTop, TEXT_WHITE, false);
            int titleRight = innerLeft + font.width("Export") + 8;
            String hint = switch (exportScope) {
                case FULL -> "copies the entire profile";
                case CATEGORY -> "pick a category below to slice out";
                case MODULE -> "pick a module below to slice out";
            };
            graphics.drawString(font, hint, titleRight, innerTop, TEXT_DARK_GRAY, false);
            innerTop += 14;

            // Scope chips
            int chipX = innerLeft;
            rScopeFull     = drawScopeChip(graphics, font, "Full Profile",  chipX, innerTop, exportScope == ExportScope.FULL,     mouseX, mouseY);
            chipX = rScopeFull.right() + BTN_GAP;
            rScopeCategory = drawScopeChip(graphics, font, "Category",      chipX, innerTop, exportScope == ExportScope.CATEGORY, mouseX, mouseY);
            chipX = rScopeCategory.right() + BTN_GAP;
            rScopeModule   = drawScopeChip(graphics, font, "Single Module", chipX, innerTop, exportScope == ExportScope.MODULE,   mouseX, mouseY);
            innerTop += BTN_HEIGHT + 6;

            // Category filter / selector chips — always visible
            innerTop = renderCategoryChips(graphics, font, innerLeft, innerTop, innerRight - innerLeft, mouseX, mouseY);
            innerTop += 6;

            // Module list — always visible, fills remaining vertical space
            int copyBtnH = BTN_HEIGHT;
            int copyY = panelBottom - 10 - copyBtnH;
            int listTopL = innerTop;
            int listBottomL = copyY - 6;
            renderModuleList(graphics, font, innerLeft, listTopL, listBottomL, innerRight - innerLeft, mouseX, mouseY);

            // Copy button
            String copyLabel = switch (exportScope) {
                case FULL -> "Copy Profile to Clipboard";
                case CATEGORY -> selectedCategory == null
                        ? "Pick a category above"
                        : "Copy " + selectedCategory.getDisplayName() + " to Clipboard";
                case MODULE -> exportModule == null
                        ? "Pick a module from the list"
                        : "Copy " + exportModule.getName() + " to Clipboard";
            };
            boolean copyEnabled = switch (exportScope) {
                case FULL -> true;
                case CATEGORY -> selectedCategory != null;
                case MODULE -> exportModule != null;
            };
            rCopyExport = drawTextButton(graphics, font, copyLabel, innerLeft, copyY,
                    false, mouseX, mouseY, false, !copyEnabled);
        } else {
            // Empty hint
            graphics.drawString(font, "Select a profile", detailX, detailTop, TEXT_DARK_GRAY, false);
            graphics.drawString(font, "to view details and exports.", detailX, detailTop + 12, TEXT_DARK_GRAY, false);
        }

        // ─── Status message ───
        if (statusMessage != null) {
            if (System.nanoTime() > statusExpireNanos) statusMessage = null;
            else {
                int statusY = sh - PAD - font.lineHeight;
                graphics.drawString(font, statusMessage, PAD, statusY, statusColor, false);
            }
        }
    }

    /**
     * Renders the category chip row. In CATEGORY scope chips act as the export selector
     * (no "All"). In FULL/MODULE scopes they're list filters (with "All" prepended).
     * Returns the Y position immediately below the chips.
     */
    private int renderCategoryChips(GuiGraphics graphics, Font font, int x, int y, int w,
                                     int mouseX, int mouseY) {
        int chipX = x;
        int chipY = y;
        int lineH = BTN_HEIGHT + 4;

        // "All" chip — only meaningful as filter (FULL/MODULE)
        if (exportScope != ExportScope.CATEGORY) {
            String label = "All";
            int chipW = font.width(label) + 16;
            boolean isSelected = selectedCategory == null;
            boolean hov = isInside(mouseX, mouseY, chipX, chipY, chipW, BTN_HEIGHT);
                int fill = isSelected ? accent() : (hov ? BTN_HOVER : BTN_BG);
            graphics.fill(chipX, chipY, chipX + chipW, chipY + BTN_HEIGHT, fill);
            drawBtnBorder(graphics, chipX, chipY, chipW, BTN_HEIGHT);
            graphics.drawString(font, label, chipX + 8, chipY + (BTN_HEIGHT - font.lineHeight) / 2 + 1,
                    isSelected ? contrastTextFor(fill) : TEXT_GRAY, false);
            rCategoryChips.add(new Rect(chipX, chipY, chipW, BTN_HEIGHT));
            categoryChipOrder.add(null);
            chipX += chipW + BTN_GAP;
        }

        for (Category cat : Category.values()) {
            if (!cat.isUnlocked()) continue;
            String label = cat.getDisplayName();
            int chipW = font.width(label) + 16;
            if (chipX + chipW > x + w) { chipX = x; chipY += lineH; }
            boolean isSelected = cat == selectedCategory;
            boolean hov = isInside(mouseX, mouseY, chipX, chipY, chipW, BTN_HEIGHT);
            int fill = isSelected ? cat.getColor() : (hov ? BTN_HOVER : BTN_BG);
            graphics.fill(chipX, chipY, chipX + chipW, chipY + BTN_HEIGHT, fill);
            drawBtnBorder(graphics, chipX, chipY, chipW, BTN_HEIGHT);
            graphics.drawString(font, label, chipX + 8, chipY + (BTN_HEIGHT - font.lineHeight) / 2 + 1,
                    isSelected ? contrastTextFor(fill) : (hov ? TEXT_WHITE : TEXT_GRAY), false);
            rCategoryChips.add(new Rect(chipX, chipY, chipW, BTN_HEIGHT));
            categoryChipOrder.add(cat);
            chipX += chipW + BTN_GAP;
        }
        return chipY + BTN_HEIGHT;
    }

    private Rect drawScopeChip(GuiGraphics graphics, Font font, String label, int x, int y,
                                boolean active, int mouseX, int mouseY) {
        int w = font.width(label) + 14;
        boolean hov = isInside(mouseX, mouseY, x, y, w, BTN_HEIGHT);
        int fill = active ? accent() : (hov ? BTN_HOVER : BTN_BG);
        graphics.fill(x, y, x + w, y + BTN_HEIGHT, fill);
        drawBtnBorder(graphics, x, y, w, BTN_HEIGHT);
        graphics.drawString(font, label, x + 7, y + (BTN_HEIGHT - font.lineHeight) / 2 + 1,
            active ? contrastTextFor(fill) : (hov ? TEXT_WHITE : TEXT_GRAY), false);
        return new Rect(x, y, w, BTN_HEIGHT);
    }

    /**
     * Renders the scrollable module list. Always visible when a profile is selected.
     * Click behavior depends on {@link #exportScope}:
     *   FULL — informational only
     *   CATEGORY — informational (selection happens via category chips)
     *   MODULE — clicking a row sets {@link #exportModule}
     * The list is filtered by {@link #selectedCategory} unless null.
     */
    private void renderModuleList(GuiGraphics graphics, Font font, int x, int yTop, int yBot,
                                   int w, int mouseX, int mouseY) {
        modulePanelLeft = x;
        modulePanelRight = x + w;
        modulePanelTop = yTop;
        modulePanelBottom = yBot;

        graphics.fill(modulePanelLeft, modulePanelTop, modulePanelRight, modulePanelBottom, 0xE0050505);
        drawBtnBorder(graphics, modulePanelLeft, modulePanelTop, modulePanelRight - modulePanelLeft,
                modulePanelBottom - modulePanelTop);

        // In CATEGORY scope, force the list to the selected category.
        Category filter = (exportScope == ExportScope.CATEGORY) ? selectedCategory : selectedCategory;

        // Build the displayed module list (grouped by category, alphabetical within).
        List<Module> all = new ArrayList<>();
        for (Category cat : Category.values()) {
            if (!cat.isUnlocked()) continue;
            if (filter != null && cat != filter) continue;
            ModuleManager.get().getModules().stream()
                    .filter(m -> m.getCategory() == cat)
                    .sorted((a, b) -> a.getName().compareToIgnoreCase(b.getName()))
                    .forEach(all::add);
        }

        // Helpful empty-state messaging.
        if (all.isEmpty()) {
            String msg = (exportScope == ExportScope.CATEGORY && selectedCategory == null)
                    ? "Pick a category from the chips above."
                    : "No modules match the current filter.";
            graphics.drawString(font, msg, modulePanelLeft + 8, modulePanelTop + 8, TEXT_DARK_GRAY, false);
            return;
        }

        int rowH = 14;
        int visibleRows = Math.max(1, (modulePanelBottom - modulePanelTop - 4) / rowH);
        int maxScroll = Math.max(0, all.size() - visibleRows);
        moduleListScroll = Math.clamp(moduleListScroll, 0, maxScroll);

        boolean clickable = (exportScope == ExportScope.MODULE);

        for (int i = 0; i < visibleRows && (i + moduleListScroll) < all.size(); i++) {
            int idx = i + moduleListScroll;
            Module m = all.get(idx);
            int ry = modulePanelTop + 2 + i * rowH;
            boolean isSel = clickable && m == exportModule;
            boolean hov = clickable && isInside(mouseX, mouseY, modulePanelLeft, ry,
                    modulePanelRight - modulePanelLeft, rowH);
            if (isSel)      graphics.fill(modulePanelLeft, ry, modulePanelRight, ry + rowH, LIST_SELECTED);
            else if (hov)   graphics.fill(modulePanelLeft, ry, modulePanelRight, ry + rowH, LIST_HOVER);

            // Category color dot
            int dotX = modulePanelLeft + 5;
            int dotY = ry + rowH / 2 - 2;
            graphics.fill(dotX, dotY, dotX + 4, dotY + 4, m.getCategory().getColor());

            // Module name
            String name = m.getName();
            int textY = ry + (rowH - font.lineHeight) / 2;
            int maxW = modulePanelRight - modulePanelLeft - 14 - 30;
            if (font.width(name) > maxW) name = screen.ellipsize(name, maxW);
            int nameColor = m.isEnabled() ? TEXT_WHITE : TEXT_GRAY;
            graphics.drawString(font, name, dotX + 8, textY, nameColor, false);

            // Enabled state tag
            String state = m.isEnabled() ? "ON" : "off";
            int stateW = font.width(state);
            graphics.drawString(font, state, modulePanelRight - stateW - 6, textY,
                    m.isEnabled() ? ACTIVE_DOT : TEXT_DARK_GRAY, false);

            rModuleRows.add(new Rect(modulePanelLeft, ry, modulePanelRight - modulePanelLeft, rowH));
            moduleRowOrder.add(m);
        }

        // Scrollbar
        if (all.size() > visibleRows && maxScroll > 0) {
            int listH = modulePanelBottom - modulePanelTop;
            int thumbH = Math.max(8, (int)((float) visibleRows / all.size() * listH));
            int thumbY = modulePanelTop + (int)((float) moduleListScroll / maxScroll * (listH - thumbH));
            graphics.fill(modulePanelRight - 2, thumbY, modulePanelRight, thumbY + thumbH, 0x40FFFFFF);
        }
    }

    // ─── Input handling ───

    public boolean handleClick(double mouseX, double mouseY, int button) {
        if (button != 0) return false;

        // Top buttons
        if (hit(rNew, mouseX, mouseY)) {
            if (inputMode == InputMode.NEW) inputMode = InputMode.NONE;
            else {
                inputMode = InputMode.NEW;
                inputText = new StringBuilder();
                inputCursor = 0;
                confirmDelete = false;
            }
            return true;
        }
        if (hit(rImportFull, mouseX, mouseY)) { doImport(); return true; }

        // Input field buttons
        if (hit(rInputOk, mouseX, mouseY)) { confirmInput(); return true; }
        if (hit(rInputCancel, mouseX, mouseY)) { inputMode = InputMode.NONE; return true; }

        // Profile list
        List<Profile> profiles = ProfileConfig.get().getProfiles();
        if (isInside(mouseX, mouseY, listLeft, listTop, LIST_WIDTH, listBottom - listTop)) {
            int clickedRow = (int)((mouseY - listTop) / ROW_HEIGHT);
            int clickedIdx = clickedRow + scrollOffset;
            if (clickedIdx >= 0 && clickedIdx < profiles.size()) {
                if (selectedIndex == clickedIdx) doLoad(profiles.get(clickedIdx));
                else {
                    selectedIndex = clickedIdx;
                    confirmDelete = false;
                    if (inputMode == InputMode.RENAME) inputMode = InputMode.NONE;
                }
            }
            return true;
        }

        // Right panel actions
        if (selectedIndex >= 0 && selectedIndex < profiles.size()) {
            Profile sel = profiles.get(selectedIndex);
            if (hit(rLoad, mouseX, mouseY))   { doLoad(sel);   return true; }
            if (hit(rSave, mouseX, mouseY))   { doSave(sel);   return true; }
            if (hit(rRename, mouseX, mouseY)) {
                if (inputMode == InputMode.RENAME) inputMode = InputMode.NONE;
                else {
                    inputMode = InputMode.RENAME;
                    inputText = new StringBuilder(sel.getName());
                    inputCursor = inputText.length();
                    confirmDelete = false;
                }
                return true;
            }
            if (hit(rDeleteOpen,   mouseX, mouseY)) { confirmDelete = true;  return true; }
            if (hit(rDeleteYes,    mouseX, mouseY)) { doDelete(sel);         return true; }
            if (hit(rDeleteCancel, mouseX, mouseY)) { confirmDelete = false; return true; }

            // Export workbench
            if (hit(rScopeFull,     mouseX, mouseY)) {
                exportScope = ExportScope.FULL;
                return true;
            }
            if (hit(rScopeCategory, mouseX, mouseY)) {
                exportScope = ExportScope.CATEGORY;
                // CATEGORY scope requires a category — pick the first unlocked one if none chosen.
                if (selectedCategory == null) {
                    for (Category c : Category.values()) {
                        if (c.isUnlocked()) { selectedCategory = c; break; }
                    }
                }
                return true;
            }
            if (hit(rScopeModule,   mouseX, mouseY)) { exportScope = ExportScope.MODULE; return true; }

            for (int i = 0; i < rCategoryChips.size(); i++) {
                if (hit(rCategoryChips.get(i), mouseX, mouseY)) {
                    Category c = categoryChipOrder.get(i);
                    // "All" chip (c == null) isn't offered in CATEGORY scope, so this is safe.
                    selectedCategory = c;
                    moduleListScroll = 0;
                    return true;
                }
            }
            // Module rows are only selectable in MODULE scope.
            if (exportScope == ExportScope.MODULE) {
                for (int i = 0; i < rModuleRows.size(); i++) {
                    if (hit(rModuleRows.get(i), mouseX, mouseY)) {
                        exportModule = moduleRowOrder.get(i);
                        return true;
                    }
                }
            }
            if (hit(rCopyExport, mouseX, mouseY)) { doExport(sel); return true; }
        }

        return false;
    }

    public boolean handleScroll(double mouseX, double mouseY, double amount) {
        // Module list scroll — always available now (list visible in all scopes).
        if (isInside(mouseX, mouseY, modulePanelLeft, modulePanelTop,
                     modulePanelRight - modulePanelLeft, modulePanelBottom - modulePanelTop)) {
            moduleListScroll -= (int) amount;
            if (moduleListScroll < 0) moduleListScroll = 0;
            return true;
        }
        // Profile list scroll
        if (isInside(mouseX, mouseY, listLeft, listTop, LIST_WIDTH, listBottom - listTop)) {
            scrollOffset -= (int) amount;
            if (scrollOffset < 0) scrollOffset = 0;
            return true;
        }
        return false;
    }

    public boolean keyPressed(KeyEvent event) {
        if (inputMode == InputMode.NONE) return false;
        int key = event.key();

        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { confirmInput(); return true; }
        if (key == GLFW.GLFW_KEY_ESCAPE)    { inputMode = InputMode.NONE; return true; }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (inputCursor > 0) { inputText.deleteCharAt(inputCursor - 1); inputCursor--; }
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE) {
            if (inputCursor < inputText.length()) inputText.deleteCharAt(inputCursor);
            return true;
        }
        if (key == GLFW.GLFW_KEY_LEFT  && inputCursor > 0)                { inputCursor--; return true; }
        if (key == GLFW.GLFW_KEY_RIGHT && inputCursor < inputText.length()) { inputCursor++; return true; }
        if (key == GLFW.GLFW_KEY_HOME) { inputCursor = 0; return true; }
        if (key == GLFW.GLFW_KEY_END)  { inputCursor = inputText.length(); return true; }
        if (event.isPaste()) {
            String clip = screen.getMinecraft().keyboardHandler.getClipboard();
            if (clip != null) {
                int room = 32 - inputText.length();
                if (room > 0) {
                    String toInsert = clip.substring(0, Math.min(clip.length(), room));
                    inputText.insert(inputCursor, toInsert);
                    inputCursor += toInsert.length();
                }
            }
            return true;
        }
        return true;
    }

    public boolean charTyped(int codepoint) {
        if (inputMode == InputMode.NONE) return false;
        char c = (char) codepoint;
        if (c >= 32 && inputText.length() < 32) {
            inputText.insert(inputCursor, c);
            inputCursor++;
        }
        return true;
    }

    // ─── Actions ───

    private void confirmInput() {
        String text = inputText.toString().trim();
        if (text.isEmpty()) { setStatus("Name cannot be empty", STATUS_ERROR); return; }

        if (inputMode == InputMode.NEW) {
            if (ProfileConfig.get().createProfile(text)) {
                setStatus("Created profile '" + text + "'", STATUS_SUCCESS);
                selectByName(text);
            } else setStatus("Failed to create (name taken or invalid)", STATUS_ERROR);
        } else if (inputMode == InputMode.RENAME && selectedIndex >= 0) {
            List<Profile> profiles = ProfileConfig.get().getProfiles();
            if (selectedIndex < profiles.size()) {
                Profile sel = profiles.get(selectedIndex);
                if (ProfileConfig.get().renameProfile(sel, text)) {
                    setStatus("Renamed to '" + text + "'", STATUS_SUCCESS);
                    selectByName(text);
                } else setStatus("Rename failed (name taken or invalid)", STATUS_ERROR);
            }
        }
        inputMode = InputMode.NONE;
    }

    private void selectByName(String name) {
        List<Profile> profiles = ProfileConfig.get().getProfiles();
        for (int i = 0; i < profiles.size(); i++) {
            if (profiles.get(i).getName().equals(name)) { selectedIndex = i; break; }
        }
    }

    private void doLoad(Profile profile) {
        if (ProfileConfig.get().loadProfile(profile))
            setStatus("Loaded profile '" + profile.getName() + "'", STATUS_SUCCESS);
        else setStatus("Failed to load profile", STATUS_ERROR);
    }

    private void doSave(Profile profile) {
        if (ProfileConfig.get().saveProfile(profile))
            setStatus("Saved current config to '" + profile.getName() + "'", STATUS_SUCCESS);
        else setStatus("Failed to save profile", STATUS_ERROR);
    }

    private void doDelete(Profile profile) {
        String name = profile.getName();
        if (ProfileConfig.get().deleteProfile(profile)) {
            setStatus("Deleted profile '" + name + "'", STATUS_SUCCESS);
            selectedIndex = -1;
        } else setStatus("Failed to delete profile", STATUS_ERROR);
        confirmDelete = false;
    }

    private void doExport(Profile profile) {
        String data = switch (exportScope) {
            case FULL -> ProfileConfig.get().exportProfile(profile);
            case CATEGORY -> selectedCategory == null ? null : ProfileConfig.get().exportCategory(selectedCategory);
            case MODULE -> exportModule == null ? null : ProfileConfig.get().exportModule(exportModule);
        };
        if (data == null) { setStatus("Export failed (nothing selected?)", STATUS_ERROR); return; }
        screen.getMinecraft().keyboardHandler.setClipboard(data);
        String what = switch (exportScope) {
            case FULL -> "profile '" + profile.getName() + "'";
            case CATEGORY -> "category '" + selectedCategory.getDisplayName() + "'";
            case MODULE -> "module '" + exportModule.getName() + "'";
        };
        setStatus("Copied " + what + " to clipboard", STATUS_SUCCESS);
    }

    private void doImport() {
        String clip = screen.getMinecraft().keyboardHandler.getClipboard();
        ImportResult result = ProfileConfig.get().importSmart(clip);
        if (result == null) {
            setStatus("Import failed (invalid clipboard data)", STATUS_ERROR);
            return;
        }
        switch (result.scope) {
            case "profile" -> {
                setStatus("Imported profile '" + result.name + "'", STATUS_SUCCESS);
                selectByName(result.name);
            }
            case "category" -> setStatus("Merged category '" + result.name + "' (" + result.touched + " modules)", STATUS_INFO);
            case "module"   -> setStatus("Merged module '" + result.name + "'", STATUS_INFO);
            default -> setStatus("Imported", STATUS_INFO);
        }
    }

    // ─── Helpers ───

    private void setStatus(String msg, int color) {
        statusMessage = msg;
        statusColor = color;
        statusExpireNanos = System.nanoTime() + 3_000_000_000L;
    }

    private static boolean isInside(double x, double y, int rx, int ry, int rw, int rh) {
        return x >= rx && x < rx + rw && y >= ry && y < ry + rh;
    }

    private static boolean hit(Rect r, double x, double y) {
        return r != null && isInside(x, y, r.x, r.y, r.w, r.h);
    }

    private void drawBtnBorder(GuiGraphics graphics, int x, int y, int w, int h) {
        graphics.fill(x, y, x + w, y + 1, BORDER);
        graphics.fill(x, y + h - 1, x + w, y + h, BORDER);
        graphics.fill(x, y, x + 1, y + h, BORDER);
        graphics.fill(x + w - 1, y, x + w, y + h, BORDER);
    }

    private Rect drawTextButton(GuiGraphics graphics, Font font, String text, int x, int y,
                                 boolean active, int mouseX, int mouseY, boolean danger) {
        return drawTextButton(graphics, font, text, x, y, active, mouseX, mouseY, danger, false);
    }

    private Rect drawTextButton(GuiGraphics graphics, Font font, String text, int x, int y,
                                 boolean active, int mouseX, int mouseY, boolean danger,
                                 boolean disabled) {
        int w = font.width(text) + 12;
        boolean hov = !disabled && isInside(mouseX, mouseY, x, y, w, BTN_HEIGHT);
        int fill;
        if (disabled) fill = 0xFF181818;
        else if (active) fill = accent();
        else if (danger) fill = hov ? BTN_DANGER_HOVER : BTN_DANGER;
        else fill = hov ? BTN_HOVER : BTN_BG;
        graphics.fill(x, y, x + w, y + BTN_HEIGHT, fill);
        drawBtnBorder(graphics, x, y, w, BTN_HEIGHT);
        int color = disabled ? TEXT_DARK_GRAY : (active ? contrastTextFor(fill) : (hov ? TEXT_WHITE : TEXT_GRAY));
        graphics.drawString(font, text, x + 6, y + (BTN_HEIGHT - font.lineHeight) / 2 + 1, color, false);
        return new Rect(x, y, w, BTN_HEIGHT);
    }

    private static int accent() {
        return TAB_ACCENT;
    }

    private static int contrastTextFor(int fill) {
        int blended = blendOver(fill, BTN_BG);
        int r = (blended >> 16) & 0xFF;
        int g = (blended >> 8) & 0xFF;
        int b = blended & 0xFF;
        // Perceptual luma; use dark text only on genuinely light selected fills.
        int luma = (r * 299 + g * 587 + b * 114) / 1000;
        return luma >= 150 ? TEXT_BLACK : TEXT_WHITE;
    }

    private static int blendOver(int fg, int bg) {
        int a = (fg >>> 24) & 0xFF;
        if (a >= 0xFF) return fg;
        if (a <= 0) return bg;
        int inv = 0xFF - a;
        int r = (((fg >> 16) & 0xFF) * a + ((bg >> 16) & 0xFF) * inv) / 0xFF;
        int g = (((fg >> 8) & 0xFF) * a + ((bg >> 8) & 0xFF) * inv) / 0xFF;
        int b = ((fg & 0xFF) * a + (bg & 0xFF) * inv) / 0xFF;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private Rect drawSmallButton(GuiGraphics graphics, Font font, String label, int x, int y, int h,
                                  int mouseX, int mouseY, int textColor) {
        int w = font.width(label) + 8;
        boolean hov = isInside(mouseX, mouseY, x, y, w, h);
        graphics.fill(x, y, x + w, y + h, hov ? BTN_HOVER : BTN_BG);
        drawBtnBorder(graphics, x, y, w, h);
        graphics.drawString(font, label, x + 4, y + (h - font.lineHeight) / 2, textColor, false);
        return new Rect(x, y, w, h);
    }

    /** Call when switching to this tab to refresh data. */
    public void onActivate() {
        needsRefresh = true;
    }

    private static final class Rect {
        final int x, y, w, h;
        Rect(int x, int y, int w, int h) { this.x = x; this.y = y; this.w = w; this.h = h; }
        int right() { return x + w; }
    }
}

