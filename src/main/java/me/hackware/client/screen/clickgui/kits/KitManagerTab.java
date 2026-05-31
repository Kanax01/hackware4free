package me.hackware.client.screen.clickgui.kits;

import static me.hackware.client.screen.clickgui.GuiConstants.TAB_ACCENT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.lwjgl.glfw.GLFW;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.rekit.RekitSystem;
import me.hackware.client.systems.rekit.RekitSystem.Kit;
import me.hackware.client.systems.rekit.RekitSystem.SavedStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Kit Manager tab — graphical inventory kit editor with a responsive list,
 * inventory grid, contextual details, item picker, and kit actions.
 */
public class KitManagerTab {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Layout ───
    private static final int PAD = 14;
    private static final int GAP = 10;
    private static final int HEADER_H = 42;
    private static final int INPUT_H = 24;
    private static final int CARD_PAD = 10;
    private static final int LIST_MIN_W = 132;
    private static final int LIST_MAX_W = 172;
    private static final int GRID_MIN_W = 210;
    private static final int GRID_PREF_W = 236;
    private static final int DETAIL_MIN_W = 158;
    private static final int ROW_H = 24;
    private static final int SLOT_SIZE = 20;
    private static final int GRID_COLS = 9;
    private static final int BTN_H = 18;
    private static final int BTN_GAP = 5;

    // ─── Colors ───
    private static final int PAGE_BG = 0x26000000;
    private static final int CARD_BG = 0xE00E0E14;
    private static final int CARD_BG_SOFT = 0xB814141C;
    private static final int CARD_SHADOW = 0x65000000;
    private static final int BORDER = 0xFF332632;
    private static final int BORDER_SOFT = 0x553C3440;
    private static final int ACCENT_DIM = 0x66FF0080;
    private static final int ACCENT_SOFT = 0x25FF0080;
    private static final int LIST_SEL = 0x3DFF0080;
    private static final int LIST_HOV = 0x22FFFFFF;
    private static final int SLOT_BG = 0xFF16161C;
    private static final int SLOT_EMPTY = 0x80202028;
    private static final int SLOT_HOV = 0x40FFFFFF;
    private static final int SLOT_HOTBAR_ACCENT = 0x26FF0080;
    private static final int BTN_BG = 0xFF1B1B24;
    private static final int BTN_HOV = 0xFF2A2430;
    private static final int BTN_DANGER = 0xFF5A151D;
    private static final int BTN_DANGER_HOV = 0xFF7B202B;
    private static final int TEXT_W = 0xFFFFFFFF;
    private static final int TEXT_G = 0xFFB8B0BA;
    private static final int TEXT_DG = 0xFF68616B;
    private static final int STATUS_OK = 0xFF44FF88;
    private static final int STATUS_ERR = 0xFFFF5A6A;

    // ─── Context menu ───
    private static final int CTX_BG = 0xF0141018;
    private static final int CTX_HOV = 0x40FF0080;
    private static final int CTX_TEXT = 0xFFE6DDE8;
    private static final int CTX_TEXT_DIM = 0xFF938B96;
    private static final int CTX_ITEM_H = 17;
    private static final int CTX_PAD_H = 8;
    private static final int CTX_PAD_V = 4;

    // ─── Item picker ───
    private static final int PICKER_COLS = 9;
    private static final int PICKER_ROWS = 6;
    private static final int PICKER_SLOT = 20;
    private static final int PICKER_SEARCH_H = 16;
    private static final int PICKER_BG = 0xF0101016;

    private final ClickGUIScreen screen;

    // ─── Kit list state ───
    private int selectedKitId = -1;
    private int listScroll = 0;

    // ─── Naming input ───
    private boolean showingNewInput = false;
    private StringBuilder newIdText = new StringBuilder();
    private int newIdCursor = 0;

    // ─── Context menu state ───
    private boolean ctxOpen = false;
    private int ctxX, ctxY;
    private int ctxSlot = -1;
    private int ctxKitId = -1;
    private List<CtxEntry> ctxEntries = new ArrayList<>();

    // ─── Item picker state ───
    private boolean pickerOpen = false;
    private int pickerSlot = -1;
    private String pickerSearch = "";
    private int pickerScroll = 0;
    private List<Item> pickerItems = new ArrayList<>();
    private List<Item> pickerFiltered = new ArrayList<>();

    // ─── Drag state (Ctrl+Click to duplicate) ───
    private boolean dragging = false;
    private int dragSourceSlot = -1;
    private SavedStack draggedStack = null;
    private int dragX, dragY;

    // ─── Status ───
    private String statusMsg = null;
    private int statusColor = STATUS_OK;
    private long statusExpire = 0;

    private record CtxEntry(String label, String hint, boolean danger, boolean separator) {
        static CtxEntry action(String label, String hint) { return new CtxEntry(label, hint, false, false); }
        static CtxEntry danger(String label, String hint) { return new CtxEntry(label, hint, true, false); }
        static CtxEntry sep() { return new CtxEntry(null, null, false, true); }
    }

    private record Rect(int x, int y, int w, int h) {
        boolean contains(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private record Layout(int left, int right, int headerTop, int inputTop, int bodyTop, int bottom,
                          int listX, int listW, int gridX, int gridW,
                          int detailX, int detailW, boolean showDetails) {}

    private record SlotLayout(int slotsX, int hotbarY, int mainY) {}

    private record ActionButton(String id, String label, Rect bounds, boolean danger) {}

    public KitManagerTab(ClickGUIScreen screen) {
        this.screen = screen;
    }

    // ═══ Rendering ═══

    public void render(GuiGraphics graphics, int mouseX, int mouseY) {
        Font font = screen.getFont();
        Layout layout = computeLayout();
        Map<Integer, Kit> kits = RekitSystem.get().getKits();
        List<Integer> kitIds = sortedKitIds(kits);
        ensureValidSelection(kitIds, kits);

        graphics.fill(0, screen.getTabBarHeight(), screen.getScreenWidth(), screen.getScreenHeight(), PAGE_BG);

        renderHeader(graphics, font, layout, kitIds, mouseX, mouseY);
        if (showingNewInput) renderNewKitInput(graphics, font, layout, mouseX, mouseY);
        renderKitList(graphics, font, layout, kits, kitIds, mouseX, mouseY);
        renderInventoryEditor(graphics, font, layout, kits, mouseX, mouseY);
        if (layout.showDetails()) renderDetailPanel(graphics, font, layout, kits, mouseX, mouseY);

        if (ctxOpen && !ctxEntries.isEmpty()) renderContextMenu(graphics, font, mouseX, mouseY);
        if (pickerOpen) renderItemPicker(graphics, font, mouseX, mouseY);
        renderDraggedStack(graphics, font);
        renderStatus(graphics, font, layout);
    }

    private void renderHeader(GuiGraphics graphics, Font font, Layout l, List<Integer> kitIds, int mouseX, int mouseY) {
        drawCard(graphics, l.left(), l.headerTop(), l.right() - l.left(), HEADER_H, false);
        graphics.fill(l.left(), l.headerTop(), l.left() + 3, l.headerTop() + HEADER_H, TAB_ACCENT);
        graphics.drawString(font, "Kit Manager", l.left() + CARD_PAD, l.headerTop() + 8, TEXT_W, false);
        graphics.drawString(font, "placeholder for something interesting",
                l.left() + CARD_PAD, l.headerTop() + 22, TEXT_G, false);

        String countText = kitIds.size() + (kitIds.size() == 1 ? " kit" : " kits");
        int pillW = font.width(countText) + 14;
        int pillX = Math.max(l.left() + 230, newButtonBounds(l, font).x() - pillW - GAP);
        drawPill(graphics, font, countText, pillX, l.headerTop() + 12, pillW, 18, ACCENT_SOFT, TEXT_G);

        renderButton(graphics, font, newButtonBounds(l, font), showingNewInput ? "Close New" : "+ New",
                showingNewInput, false, mouseX, mouseY, TEXT_W);
        renderButton(graphics, font, saveCurrentButtonBounds(l, font), "Save Current",
                false, false, mouseX, mouseY, mc.player != null ? TEXT_G : TEXT_DG);
    }

    private void renderNewKitInput(GuiGraphics graphics, Font font, Layout l, int mouseX, int mouseY) {
        drawCard(graphics, l.left(), l.inputTop(), l.right() - l.left(), INPUT_H, true);
        int y = l.inputTop() + 5;
        int x = l.left() + CARD_PAD;
        graphics.drawString(font, "New kit #", x, y + 1, TEXT_G, false);

        Rect field = newInputFieldBounds(l, font);
        graphics.fill(field.x(), field.y(), field.x() + field.w(), field.y() + field.h(), 0xFF0B0B10);
        border(graphics, field.x(), field.y(), field.w(), field.h(), BORDER_SOFT);
        String text = newIdText.toString();
        graphics.drawString(font, text, field.x() + 4, field.y() + 4, TEXT_W, false);
        if ((System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = field.x() + 4 + font.width(text.substring(0, Math.min(newIdCursor, text.length())));
            graphics.fill(cx, field.y() + 4, cx + 1, field.y() + 4 + font.lineHeight, TEXT_W);
        }

        renderButton(graphics, font, newInputOkBounds(l, font), "OK", false, false, mouseX, mouseY, STATUS_OK);
        renderButton(graphics, font, newInputCancelBounds(l, font), "Cancel", false, true, mouseX, mouseY, TEXT_W);
        Rect cancel = newInputCancelBounds(l, font);
        graphics.drawString(font, "IDs 1-32", cancel.x() + cancel.w() + 8, y + 1, TEXT_DG, false);
    }

    private void renderKitList(GuiGraphics graphics, Font font, Layout l, Map<Integer, Kit> kits,
                               List<Integer> kitIds, int mouseX, int mouseY) {
        drawCard(graphics, l.listX(), l.bodyTop(), l.listW(), l.bottom() - l.bodyTop(), false);
        graphics.drawString(font, "Kits", l.listX() + CARD_PAD, l.bodyTop() + 8, TEXT_W, false);
        graphics.drawString(font, "Right-click for menu", l.listX() + CARD_PAD, l.bodyTop() + 21, TEXT_DG, false);

        int rowsTop = kitRowsTop(l);
        int rowsBottom = kitRowsBottom(l);
        int visibleRows = Math.max(1, (rowsBottom - rowsTop) / ROW_H);
        int maxScr = Math.max(0, kitIds.size() - visibleRows);
        listScroll = clamp(listScroll, 0, maxScr);

        if (kitIds.isEmpty()) {
            int emptyY = rowsTop + 12;
            graphics.drawString(font, "No kits saved.", l.listX() + CARD_PAD, emptyY, TEXT_DG, false);
            graphics.drawString(font, "Use '+ New' or", l.listX() + CARD_PAD, emptyY + 12, TEXT_DG, false);
            graphics.drawString(font, "'Save Current'.", l.listX() + CARD_PAD, emptyY + 24, TEXT_DG, false);
            return;
        }

        for (int i = 0; i < visibleRows && (i + listScroll) < kitIds.size(); i++) {
            int kid = kitIds.get(i + listScroll);
            int ry = rowsTop + i * ROW_H;
            boolean sel = kid == selectedKitId;
            boolean hov = inside(mouseX, mouseY, l.listX() + 5, ry, l.listW() - 10, ROW_H - 2);
            int rowBg = sel ? LIST_SEL : (hov ? LIST_HOV : 0x00000000);
            if (rowBg != 0) graphics.fill(l.listX() + 5, ry, l.listX() + l.listW() - 5, ry + ROW_H - 2, rowBg);
            if (sel) graphics.fill(l.listX() + 6, ry + 4, l.listX() + 8, ry + ROW_H - 6, TAB_ACCENT);

            Kit kit = kits.get(kid);
            int slotCount = kit != null ? kit.slots.size() : 0;
            int textY = ry + (ROW_H - font.lineHeight) / 2;
            graphics.drawString(font, "Kit " + kid, l.listX() + 14, textY, sel ? TEXT_W : TEXT_G, false);

            String badge = String.valueOf(slotCount);
            int badgeW = font.width(badge) + 10;
            drawPill(graphics, font, badge, l.listX() + l.listW() - badgeW - 10,
                    ry + (ROW_H - 14) / 2, badgeW, 14, sel ? ACCENT_SOFT : 0x301D1D26, TEXT_DG);
        }

        if (kitIds.size() > visibleRows) {
            int listH = rowsBottom - rowsTop;
            int thumbH = Math.max(12, (int) ((float) visibleRows / kitIds.size() * listH));
            int thumbY = rowsTop + (int) ((float) listScroll / Math.max(1, maxScr) * (listH - thumbH));
            graphics.fill(l.listX() + l.listW() - 4, rowsTop, l.listX() + l.listW() - 2, rowsBottom, 0x20101010);
            graphics.fill(l.listX() + l.listW() - 4, thumbY, l.listX() + l.listW() - 2, thumbY + thumbH, ACCENT_DIM);
        }
    }

    private void renderInventoryEditor(GuiGraphics graphics, Font font, Layout l, Map<Integer, Kit> kits,
                                       int mouseX, int mouseY) {
        drawCard(graphics, l.gridX(), l.bodyTop(), l.gridW(), l.bottom() - l.bodyTop(), false);

        Kit kit = selectedKitId >= 0 ? kits.get(selectedKitId) : null;
        String title = kit != null ? "Kit " + selectedKitId : "Inventory Layout";
        String subtitle = kit != null ? kit.slots.size() + " saved slots" : "Select a kit to edit";
        graphics.drawString(font, title, l.gridX() + CARD_PAD, l.bodyTop() + 8, TEXT_W, false);
        graphics.drawString(font, subtitle, l.gridX() + CARD_PAD, l.bodyTop() + 21, TEXT_DG, false);

        if (kit == null) {
            renderEmptyEditor(graphics, font, l);
            return;
        }

        SlotLayout slots = slotLayout(l);
        renderSlotGroupLabel(graphics, font, "Hotbar", slots.slotsX(), slots.hotbarY() - 12);
        renderSlotRow(graphics, font, kit, slots.slotsX(), slots.hotbarY(), 0, mouseX, mouseY);

        renderSlotGroupLabel(graphics, font, "Main inventory", slots.slotsX(), slots.mainY() - 12);
        for (int row = 0; row < 3; row++) {
            renderSlotRow(graphics, font, kit, slots.slotsX(), slots.mainY() + row * SLOT_SIZE, 9 + row * 9, mouseX, mouseY);
        }

        int hoverSlot = getHoveredSlot(mouseX, mouseY, slots);
        if (!ctxOpen && !pickerOpen && hoverSlot >= 0) {
            SavedStack ss = kit.slots.get(hoverSlot);
            if (ss != null) renderSlotTooltip(graphics, font, ss, hoverSlot, mouseX, mouseY);
        }

        for (ActionButton action : actionButtons(l, font)) {
            renderButton(graphics, font, action.bounds(), action.label(), false, action.danger(), mouseX, mouseY,
                    action.danger() ? TEXT_W : TEXT_G);
        }

        if (!l.showDetails()) {
            int helpY = actionButtonsTop(l) + BTN_H + 10;
            graphics.drawString(font, "Left-click a slot to pick an item.", l.gridX() + CARD_PAD, helpY, TEXT_DG, false);
            graphics.drawString(font, "Right-click for slot actions • Ctrl-drag to copy.", l.gridX() + CARD_PAD,
                    helpY + 12, TEXT_DG, false);
        }
    }

    private void renderEmptyEditor(GuiGraphics graphics, Font font, Layout l) {
        int cx = l.gridX() + l.gridW() / 2;
        int cy = l.bodyTop() + (l.bottom() - l.bodyTop()) / 2 - 20;
        String line1 = "No kit selected";
        String line2 = "Create or pick a kit from the list.";
        graphics.drawString(font, line1, cx - font.width(line1) / 2, cy, TEXT_G, false);
        graphics.drawString(font, line2, cx - font.width(line2) / 2, cy + 13, TEXT_DG, false);
    }

    private void renderSlotGroupLabel(GuiGraphics graphics, Font font, String label, int x, int y) {
        graphics.drawString(font, label, x, y, TEXT_G, false);
        graphics.fill(x + font.width(label) + 6, y + font.lineHeight / 2, x + GRID_COLS * SLOT_SIZE,
                y + font.lineHeight / 2 + 1, BORDER_SOFT);
    }

    private void renderSlotRow(GuiGraphics graphics, Font font, Kit kit, int x, int y, int startSlot,
                               int mouseX, int mouseY) {
        boolean hotbar = startSlot == 0;
        for (int col = 0; col < GRID_COLS; col++) {
            int slotIdx = startSlot + col;
            int sx = x + col * SLOT_SIZE;
            int sy = y;
            boolean slotHov = !ctxOpen && !pickerOpen && inside(mouseX, mouseY, sx, sy, SLOT_SIZE, SLOT_SIZE);
            SavedStack saved = kit.slots.get(slotIdx);

            graphics.fill(sx, sy, sx + SLOT_SIZE, sy + SLOT_SIZE, saved == null ? SLOT_EMPTY : SLOT_BG);
            if (hotbar) graphics.fill(sx, sy, sx + SLOT_SIZE, sy + SLOT_SIZE, SLOT_HOTBAR_ACCENT);
            border(graphics, sx, sy, SLOT_SIZE, SLOT_SIZE, slotHov ? TAB_ACCENT : BORDER_SOFT);
            if (slotHov) graphics.fill(sx, sy, sx + SLOT_SIZE, sy + SLOT_SIZE, SLOT_HOV);

            if (saved != null) {
                Item item = RekitSystem.getItemById(saved.itemId);
                if (item != null && item != Items.AIR) {
                    ItemStack stack = new ItemStack(item, saved.count);
                    graphics.renderItem(stack, sx + 2, sy + 2);
                    graphics.renderItemDecorations(font, stack, sx + 2, sy + 2);
                }
            }
        }
    }

    private void renderSlotTooltip(GuiGraphics graphics, Font font, SavedStack ss, int slot, int mouseX, int mouseY) {
        String name = ss.customName != null && !ss.customName.isEmpty() ? ss.customName : getItemName(ss.itemId);
        String tip = name + " x" + ss.count + "  • slot " + slot;
        int tipW = font.width(tip) + 10;
        int tipX = mouseX + 8;
        int tipY = mouseY - 14;
        if (tipX + tipW > screen.getScreenWidth()) tipX = mouseX - tipW - 4;
        graphics.fill(tipX + 2, tipY + 2, tipX + tipW + 2, tipY + 16, CARD_SHADOW);
        graphics.fill(tipX, tipY, tipX + tipW, tipY + 14, CTX_BG);
        border(graphics, tipX, tipY, tipW, 14, BORDER);
        graphics.drawString(font, tip, tipX + 5, tipY + 3, TEXT_G, false);
    }

    private void renderDetailPanel(GuiGraphics graphics, Font font, Layout l, Map<Integer, Kit> kits,
                                   int mouseX, int mouseY) {
        drawCard(graphics, l.detailX(), l.bodyTop(), l.detailW(), l.bottom() - l.bodyTop(), false);
        graphics.drawString(font, "Inspector", l.detailX() + CARD_PAD, l.bodyTop() + 8, TEXT_W, false);

        Kit kit = selectedKitId >= 0 ? kits.get(selectedKitId) : null;
        int y = l.bodyTop() + 28;
        if (kit == null) {
            graphics.drawString(font, "Select a kit to view details.", l.detailX() + CARD_PAD, y, TEXT_DG, false);
            return;
        }

        drawStatLine(graphics, font, l.detailX() + CARD_PAD, y, "Selected", "Kit " + selectedKitId); y += 16;
        drawStatLine(graphics, font, l.detailX() + CARD_PAD, y, "Filled", kit.slots.size() + "/36 slots"); y += 22;

        SlotLayout slots = slotLayout(l);
        int hoverSlot = getHoveredSlot(mouseX, mouseY, slots);
        if (hoverSlot >= 0) {
            SavedStack ss = kit.slots.get(hoverSlot);
            graphics.drawString(font, "Hovered slot", l.detailX() + CARD_PAD, y, TEXT_G, false);
            y += 13;
            drawStatLine(graphics, font, l.detailX() + CARD_PAD, y, "Slot", String.valueOf(hoverSlot)); y += 14;
            if (ss != null) {
                drawStatLine(graphics, font, l.detailX() + CARD_PAD, y, "Item", screen.ellipsize(getItemName(ss.itemId), l.detailW() - 74)); y += 14;
                drawStatLine(graphics, font, l.detailX() + CARD_PAD, y, "Count", String.valueOf(ss.count)); y += 14;
            } else {
                graphics.drawString(font, "Empty", l.detailX() + CARD_PAD + 38, y, TEXT_DG, false);
                y += 14;
            }
        } else {
            graphics.drawString(font, "Hover a slot for item details.", l.detailX() + CARD_PAD, y, TEXT_DG, false);
            y += 14;
        }

        y += 12;
        graphics.fill(l.detailX() + CARD_PAD, y, l.detailX() + l.detailW() - CARD_PAD, y + 1, BORDER_SOFT);
        y += 10;
        graphics.drawString(font, "Controls", l.detailX() + CARD_PAD, y, TEXT_G, false); y += 13;
        graphics.drawString(font, "Left-click: set item", l.detailX() + CARD_PAD, y, TEXT_DG, false); y += 12;
        graphics.drawString(font, "Right-click: context menu", l.detailX() + CARD_PAD, y, TEXT_DG, false); y += 12;
        graphics.drawString(font, "Ctrl + drag: duplicate slot", l.detailX() + CARD_PAD, y, TEXT_DG, false);
    }

    private void drawStatLine(GuiGraphics graphics, Font font, int x, int y, String label, String value) {
        graphics.drawString(font, label, x, y, TEXT_DG, false);
        graphics.drawString(font, value, x + 48, y, TEXT_G, false);
    }

    private void renderDraggedStack(GuiGraphics graphics, Font font) {
        if (!dragging || draggedStack == null) return;
        Item item = RekitSystem.getItemById(draggedStack.itemId);
        if (item == null || item == Items.AIR) return;
        ItemStack stack = new ItemStack(item, draggedStack.count);
        graphics.fill(dragX - 10, dragY - 10, dragX + 12, dragY + 12, 0x80202028);
        graphics.renderItem(stack, dragX - 8, dragY - 8);
        graphics.renderItemDecorations(font, stack, dragX - 8, dragY - 8);
    }

    private void renderStatus(GuiGraphics graphics, Font font, Layout l) {
        if (statusMsg == null) return;
        if (System.nanoTime() > statusExpire) {
            statusMsg = null;
            return;
        }
        int statusW = font.width(statusMsg) + 14;
        int x = l.right() - statusW;
        int y = screen.getScreenHeight() - PAD - 17;
        drawPill(graphics, font, statusMsg, x, y, statusW, 17, 0xE018141C, statusColor);
    }

    // ─── Context menu rendering ───

    private void renderContextMenu(GuiGraphics graphics, Font font, int mx, int my) {
        int w = 0;
        for (CtxEntry e : ctxEntries) {
            if (e.separator()) continue;
            int ew = font.width(e.label()) + CTX_PAD_H * 2;
            if (e.hint() != null) ew += font.width(e.hint()) + 12;
            w = Math.max(w, ew);
        }
        int h = CTX_PAD_V * 2;
        for (CtxEntry e : ctxEntries) h += e.separator() ? 5 : CTX_ITEM_H;

        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();
        int cx = Math.min(ctxX, sw - w - 2);
        int cy = Math.min(ctxY, sh - h - 2);

        graphics.fill(cx + 3, cy + 3, cx + w + 3, cy + h + 3, CARD_SHADOW);
        graphics.fill(cx, cy, cx + w, cy + h, CTX_BG);
        border(graphics, cx, cy, w, h, BORDER);

        int iy = cy + CTX_PAD_V;
        for (CtxEntry e : ctxEntries) {
            if (e.separator()) {
                int sepY = iy + 2;
                graphics.fill(cx + 5, sepY, cx + w - 5, sepY + 1, BORDER_SOFT);
                iy += 5;
                continue;
            }
            boolean hov = mx >= cx && mx < cx + w && my >= iy && my < iy + CTX_ITEM_H;
            if (hov) graphics.fill(cx + 2, iy, cx + w - 2, iy + CTX_ITEM_H, CTX_HOV);
            int textColor = e.danger() ? STATUS_ERR : (hov ? TEXT_W : CTX_TEXT);
            graphics.drawString(font, e.label(), cx + CTX_PAD_H, iy + (CTX_ITEM_H - font.lineHeight) / 2, textColor, false);
            if (e.hint() != null) {
                int hw = font.width(e.hint());
                graphics.drawString(font, e.hint(), cx + w - hw - CTX_PAD_H, iy + (CTX_ITEM_H - font.lineHeight) / 2,
                        CTX_TEXT_DIM, false);
            }
            iy += CTX_ITEM_H;
        }
    }

    // ─── Item picker rendering ───

    private void renderItemPicker(GuiGraphics graphics, Font font, int mx, int my) {
        int pw = PICKER_COLS * PICKER_SLOT + 18;
        int ph = 28 + PICKER_SEARCH_H + 6 + PICKER_ROWS * PICKER_SLOT + 24;
        int px = (screen.getScreenWidth() - pw) / 2;
        int py = (screen.getScreenHeight() - ph) / 2;

        graphics.fill(0, 0, screen.getScreenWidth(), screen.getScreenHeight(), 0x92000000);
        graphics.fill(px + 4, py + 5, px + pw + 4, py + ph + 5, CARD_SHADOW);
        graphics.fill(px, py, px + pw, py + ph, PICKER_BG);
        border(graphics, px, py, pw, ph, BORDER);
        graphics.fill(px, py, px + pw, py + 2, TAB_ACCENT);

        String title = "Pick item for slot " + pickerSlot;
        graphics.drawString(font, title, px + 9, py + 10, TEXT_W, false);

        int searchX = px + 9;
        int searchY = py + 27;
        int searchW = pw - 18;
        graphics.fill(searchX, searchY, searchX + searchW, searchY + PICKER_SEARCH_H, 0xFF0A0A0F);
        border(graphics, searchX, searchY, searchW, PICKER_SEARCH_H, BORDER_SOFT);
        String searchDisplay = pickerSearch.isEmpty() ? "Search items..." : pickerSearch;
        graphics.drawString(font, searchDisplay, searchX + 4, searchY + 4, pickerSearch.isEmpty() ? TEXT_DG : TEXT_W, false);
        if (!pickerSearch.isEmpty() && (System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = searchX + 4 + font.width(pickerSearch);
            graphics.fill(cx, searchY + 4, cx + 1, searchY + 4 + font.lineHeight, TEXT_W);
        }

        int gridX = px + 9;
        int gridY = searchY + PICKER_SEARCH_H + 6;
        int totalFilteredRows = (pickerFiltered.size() + PICKER_COLS - 1) / PICKER_COLS;
        int maxScroll = Math.max(0, totalFilteredRows - PICKER_ROWS);
        pickerScroll = clamp(pickerScroll, 0, maxScroll);
        String hoveredItemName = null;

        for (int row = 0; row < PICKER_ROWS; row++) {
            for (int col = 0; col < PICKER_COLS; col++) {
                int idx = (row + pickerScroll) * PICKER_COLS + col;
                int slotX = gridX + col * PICKER_SLOT;
                int slotY = gridY + row * PICKER_SLOT;
                boolean slotHov = inside(mx, my, slotX, slotY, PICKER_SLOT, PICKER_SLOT);

                graphics.fill(slotX, slotY, slotX + PICKER_SLOT, slotY + PICKER_SLOT, SLOT_BG);
                border(graphics, slotX, slotY, PICKER_SLOT, PICKER_SLOT, slotHov ? TAB_ACCENT : BORDER_SOFT);
                if (slotHov) graphics.fill(slotX, slotY, slotX + PICKER_SLOT, slotY + PICKER_SLOT, SLOT_HOV);

                if (idx < pickerFiltered.size()) {
                    Item item = pickerFiltered.get(idx);
                    ItemStack stack = new ItemStack(item, 1);
                    graphics.renderItem(stack, slotX + 2, slotY + 2);
                    if (slotHov) hoveredItemName = item.getName().getString();
                }
            }
        }

        if (totalFilteredRows > PICKER_ROWS) {
            int barH = PICKER_ROWS * PICKER_SLOT;
            int thumbH = Math.max(10, (int) ((float) PICKER_ROWS / totalFilteredRows * barH));
            int thumbY = gridY + (int) ((float) pickerScroll / Math.max(1, maxScroll) * (barH - thumbH));
            int barX = gridX + PICKER_COLS * PICKER_SLOT + 3;
            graphics.fill(barX, gridY, barX + 2, gridY + barH, 0x20101010);
            graphics.fill(barX, thumbY, barX + 2, thumbY + thumbH, ACCENT_DIM);
        }

        graphics.drawString(font, "ESC to close  •  Right-click clears slot", px + 9,
                py + ph - font.lineHeight - 7, TEXT_DG, false);

        if (hoveredItemName != null) {
            int tw = font.width(hoveredItemName) + 10;
            int tx = mx + 8;
            int ty = my - 14;
            if (tx + tw > screen.getScreenWidth()) tx = mx - tw - 4;
            if (ty < 2) ty = my + 12;
            graphics.fill(tx + 2, ty + 2, tx + tw + 2, ty + 16, CARD_SHADOW);
            graphics.fill(tx, ty, tx + tw, ty + 14, CTX_BG);
            border(graphics, tx, ty, tw, 14, BORDER);
            graphics.drawString(font, hoveredItemName, tx + 5, ty + 3, TEXT_G, false);
        }
    }

    // ═══ Input handling ═══

    public boolean handleClick(double mouseX, double mouseY, int button) {
        Font font = screen.getFont();
        Layout layout = computeLayout();
        Map<Integer, Kit> kits = RekitSystem.get().getKits();
        List<Integer> kitIds = sortedKitIds(kits);
        ensureValidSelection(kitIds, kits);

        if (ctxOpen) {
            int r = getCtxEntryAt(font, mouseX, mouseY);
            if (r >= 0) handleCtxAction(r);
            ctxOpen = false;
            return true;
        }

        if (pickerOpen) return handlePickerClick(mouseX, mouseY, button);

        if (newButtonBounds(layout, font).contains(mouseX, mouseY)) {
            if (button == 0) {
                showingNewInput = !showingNewInput;
                newIdText = new StringBuilder();
                newIdCursor = 0;
            }
            return true;
        }

        if (saveCurrentButtonBounds(layout, font).contains(mouseX, mouseY)) {
            if (button == 0) doSaveCurrent();
            return true;
        }

        if (showingNewInput) {
            if (newInputOkBounds(layout, font).contains(mouseX, mouseY)) {
                confirmNewKit();
                return true;
            }
            if (newInputCancelBounds(layout, font).contains(mouseX, mouseY)) {
                showingNewInput = false;
                return true;
            }
        }

        int rowsTop = kitRowsTop(layout);
        int rowsBottom = kitRowsBottom(layout);
        if (inside(mouseX, mouseY, layout.listX(), rowsTop, layout.listW(), rowsBottom - rowsTop)) {
            int clickedRow = (int) ((mouseY - rowsTop) / ROW_H);
            int clickedIdx = clickedRow + listScroll;
            if (clickedIdx >= 0 && clickedIdx < kitIds.size()) {
                int kid = kitIds.get(clickedIdx);
                if (button == 0) selectedKitId = kid;
                else if (button == 1) {
                    selectedKitId = kid;
                    openKitContextMenu((int) mouseX, (int) mouseY, kid);
                }
            }
            return true;
        }

        if (selectedKitId >= 0 && kits.containsKey(selectedKitId)) {
            Kit kit = kits.get(selectedKitId);
            SlotLayout slots = slotLayout(layout);
            int hoverSlot = getHoveredSlot(mouseX, mouseY, slots);
            if (hoverSlot >= 0) {
                if (button == 1) {
                    openSlotContextMenu((int) mouseX, (int) mouseY, hoverSlot, selectedKitId);
                    return true;
                }
                if (button == 0) {
                    if (isCtrlDown()) {
                        SavedStack ss = kit.slots.get(hoverSlot);
                        if (ss != null) {
                            dragging = true;
                            dragSourceSlot = hoverSlot;
                            draggedStack = copyStack(ss);
                            dragX = (int) mouseX;
                            dragY = (int) mouseY;
                            return true;
                        }
                    }
                    openItemPicker(hoverSlot);
                    return true;
                }
            }

            for (ActionButton action : actionButtons(layout, font)) {
                if (!action.bounds().contains(mouseX, mouseY) || button != 0) continue;
                switch (action.id()) {
                    case "load" -> doLoadKit();
                    case "overwrite" -> doOverwrite();
                    case "duplicate" -> doDuplicate();
                    case "clear" -> doClearAll();
                    case "delete" -> doDeleteKit();
                    default -> {}
                }
                return true;
            }
        }

        return false;
    }

    private boolean handlePickerClick(double mouseX, double mouseY, int button) {
        int pw = PICKER_COLS * PICKER_SLOT + 18;
        int ph = 28 + PICKER_SEARCH_H + 6 + PICKER_ROWS * PICKER_SLOT + 24;
        int px = (screen.getScreenWidth() - pw) / 2;
        int py = (screen.getScreenHeight() - ph) / 2;

        if (!inside(mouseX, mouseY, px, py, pw, ph)) {
            pickerOpen = false;
            return true;
        }

        if (button == 1) {
            setSlotItem(pickerSlot, null);
            pickerOpen = false;
            return true;
        }

        int searchY = py + 27;
        int gridX = px + 9;
        int gridY = searchY + PICKER_SEARCH_H + 6;

        for (int row = 0; row < PICKER_ROWS; row++) {
            for (int col = 0; col < PICKER_COLS; col++) {
                int slotX = gridX + col * PICKER_SLOT;
                int slotY = gridY + row * PICKER_SLOT;
                if (inside(mouseX, mouseY, slotX, slotY, PICKER_SLOT, PICKER_SLOT)) {
                    int idx = (row + pickerScroll) * PICKER_COLS + col;
                    if (idx < pickerFiltered.size()) {
                        Item item = pickerFiltered.get(idx);
                        setSlotItem(pickerSlot, item);
                        pickerOpen = false;
                    }
                    return true;
                }
            }
        }

        return true;
    }

    public boolean handleScroll(double mouseX, double mouseY, double amount) {
        if (amount == 0) return false;
        int delta = amount > 0 ? 1 : -1;

        if (pickerOpen) {
            int totalRows = (pickerFiltered.size() + PICKER_COLS - 1) / PICKER_COLS;
            int maxScr = Math.max(0, totalRows - PICKER_ROWS);
            pickerScroll -= delta;
            pickerScroll = clamp(pickerScroll, 0, maxScr);
            return true;
        }

        Layout layout = computeLayout();
        int rowsTop = kitRowsTop(layout);
        int rowsBottom = kitRowsBottom(layout);
        if (inside(mouseX, mouseY, layout.listX(), rowsTop, layout.listW(), rowsBottom - rowsTop)) {
            int visibleRows = Math.max(1, (rowsBottom - rowsTop) / ROW_H);
            int maxScr = Math.max(0, RekitSystem.get().getKits().size() - visibleRows);
            listScroll -= delta;
            listScroll = clamp(listScroll, 0, maxScr);
            return true;
        }
        return false;
    }

    public boolean handleDrag(double mouseX, double mouseY) {
        if (dragging) {
            dragX = (int) mouseX;
            dragY = (int) mouseY;
            return true;
        }
        return false;
    }

    public boolean handleRelease(double mouseX, double mouseY, int button) {
        if (dragging && button == 0) {
            dragging = false;

            if (selectedKitId < 0 || draggedStack == null) return true;
            Kit kit = RekitSystem.get().getKit(selectedKitId);
            if (kit == null) return true;

            int targetSlot = getHoveredSlot(mouseX, mouseY, slotLayout(computeLayout()));
            if (targetSlot >= 0 && targetSlot != dragSourceSlot) {
                kit.slots.put(targetSlot, copyStack(draggedStack));
                RekitSystem.get().save();
                status("Duplicated to slot " + targetSlot, STATUS_OK);
            }

            draggedStack = null;
            dragSourceSlot = -1;
            return true;
        }
        return false;
    }

    public boolean keyPressed(KeyEvent event) {
        int key = event.key();

        if (pickerOpen) {
            if (key == GLFW.GLFW_KEY_ESCAPE) { pickerOpen = false; return true; }
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (!pickerSearch.isEmpty()) {
                    pickerSearch = pickerSearch.substring(0, pickerSearch.length() - 1);
                    updatePickerFilter();
                }
                return true;
            }
            return true;
        }

        if (showingNewInput) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                confirmNewKit();
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE) { showingNewInput = false; return true; }
            if (key == GLFW.GLFW_KEY_BACKSPACE && newIdCursor > 0) {
                newIdText.deleteCharAt(newIdCursor - 1);
                newIdCursor--;
                return true;
            }
            if (key == GLFW.GLFW_KEY_LEFT && newIdCursor > 0) { newIdCursor--; return true; }
            if (key == GLFW.GLFW_KEY_RIGHT && newIdCursor < newIdText.length()) { newIdCursor++; return true; }
            return true;
        }

        if (key == GLFW.GLFW_KEY_DELETE && selectedKitId >= 0) {
            doDeleteKit();
            return true;
        }

        return false;
    }

    public boolean charTyped(int codepoint) {
        char c = (char) codepoint;

        if (pickerOpen) {
            if (c >= 32) {
                pickerSearch += c;
                updatePickerFilter();
            }
            return true;
        }

        if (showingNewInput) {
            if (Character.isDigit(c) && newIdText.length() < 2) {
                newIdText.insert(newIdCursor, c);
                newIdCursor++;
            }
            return true;
        }

        return false;
    }

    // ═══ Context menu logic ═══

    private void openKitContextMenu(int x, int y, int kitId) {
        ctxOpen = true;
        ctxX = x; ctxY = y;
        ctxSlot = -1;
        ctxKitId = kitId;
        ctxEntries = new ArrayList<>();
        ctxEntries.add(CtxEntry.action("Select Kit " + kitId, null));
        ctxEntries.add(CtxEntry.sep());
        ctxEntries.add(CtxEntry.action("Overwrite from inventory", null));
        ctxEntries.add(CtxEntry.action("Duplicate", null));
        ctxEntries.add(CtxEntry.sep());
        ctxEntries.add(CtxEntry.action("Clear all slots", null));
        ctxEntries.add(CtxEntry.danger("Delete", "DEL"));
    }

    private void openSlotContextMenu(int x, int y, int slot, int kitId) {
        ctxOpen = true;
        ctxX = x; ctxY = y;
        ctxSlot = slot;
        ctxKitId = kitId;
        Kit kit = RekitSystem.get().getKit(kitId);
        boolean hasItem = kit != null && kit.slots.containsKey(slot);

        ctxEntries = new ArrayList<>();
        ctxEntries.add(CtxEntry.action("Set item...", "Click"));
        if (hasItem) {
            ctxEntries.add(CtxEntry.sep());
            ctxEntries.add(CtxEntry.action("Cycle count", "1/16/64"));
            ctxEntries.add(CtxEntry.sep());
            ctxEntries.add(CtxEntry.danger("Clear slot", null));
        }
    }

    private int getCtxEntryAt(Font font, double mx, double my) {
        int w = 0;
        for (CtxEntry e : ctxEntries) {
            if (e.separator()) continue;
            int ew = font.width(e.label()) + CTX_PAD_H * 2;
            if (e.hint() != null) ew += font.width(e.hint()) + 12;
            w = Math.max(w, ew);
        }
        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();
        int h = CTX_PAD_V * 2;
        for (CtxEntry e : ctxEntries) h += e.separator() ? 5 : CTX_ITEM_H;
        int cx = Math.min(ctxX, sw - w - 2);
        int cy = Math.min(ctxY, sh - h - 2);

        if (mx < cx || mx >= cx + w) return -1;

        int iy = cy + CTX_PAD_V;
        for (int i = 0; i < ctxEntries.size(); i++) {
            CtxEntry e = ctxEntries.get(i);
            if (e.separator()) { iy += 5; continue; }
            if (my >= iy && my < iy + CTX_ITEM_H) return i;
            iy += CTX_ITEM_H;
        }
        return -1;
    }

    private void handleCtxAction(int entryIdx) {
        if (entryIdx < 0 || entryIdx >= ctxEntries.size()) return;
        CtxEntry entry = ctxEntries.get(entryIdx);
        if (entry.separator()) return;

        if (ctxSlot >= 0) {
            String label = entry.label();
            if (label.equals("Set item...")) {
                openItemPicker(ctxSlot);
            } else if (label.equals("Cycle count")) {
                Kit kit = RekitSystem.get().getKit(ctxKitId);
                if (kit != null) {
                    SavedStack ss = kit.slots.get(ctxSlot);
                    if (ss != null) {
                        if (ss.count >= 64) ss.count = 1;
                        else if (ss.count >= 16) ss.count = 64;
                        else ss.count = 16;
                        RekitSystem.get().save();
                        status("Slot " + ctxSlot + " count → " + ss.count, STATUS_OK);
                    }
                }
            } else if (label.equals("Clear slot")) {
                Kit kit = RekitSystem.get().getKit(ctxKitId);
                if (kit != null) {
                    kit.slots.remove(ctxSlot);
                    RekitSystem.get().save();
                    status("Cleared slot " + ctxSlot, STATUS_OK);
                }
            }
        } else {
            String label = entry.label();
            if (label.startsWith("Select")) {
                selectedKitId = ctxKitId;
                status("Selected kit " + ctxKitId, STATUS_OK);
            } else if (label.equals("Overwrite from inventory")) {
                selectedKitId = ctxKitId;
                doOverwrite();
            } else if (label.equals("Duplicate")) {
                selectedKitId = ctxKitId;
                doDuplicate();
            } else if (label.equals("Clear all slots")) {
                Kit kit = RekitSystem.get().getKit(ctxKitId);
                if (kit != null) {
                    kit.slots.clear();
                    RekitSystem.get().save();
                    status("Cleared all slots in kit " + ctxKitId, STATUS_OK);
                }
            } else if (label.equals("Delete")) {
                selectedKitId = ctxKitId;
                doDeleteKit();
            }
        }
    }

    // ═══ Item picker ═══

    private void openItemPicker(int slot) {
        pickerSlot = slot;
        pickerSearch = "";
        pickerScroll = 0;
        pickerOpen = true;

        if (pickerItems.isEmpty()) {
            pickerItems = BuiltInRegistries.ITEM.stream()
                    .filter(item -> item != Items.AIR)
                    .collect(Collectors.toList());
        }
        pickerFiltered = new ArrayList<>(pickerItems);
    }

    private void updatePickerFilter() {
        pickerScroll = 0;
        if (pickerSearch.isEmpty()) {
            pickerFiltered = new ArrayList<>(pickerItems);
        } else {
            String lower = pickerSearch.toLowerCase(Locale.ROOT);
            pickerFiltered = pickerItems.stream()
                    .filter(item -> {
                        String name = item.getName().getString().toLowerCase(Locale.ROOT);
                        String id = BuiltInRegistries.ITEM.getKey(item).toString().toLowerCase(Locale.ROOT);
                        return name.contains(lower) || id.contains(lower);
                    })
                    .collect(Collectors.toList());
        }
    }

    private void setSlotItem(int slot, Item item) {
        if (selectedKitId < 0) return;
        Kit kit = RekitSystem.get().getKit(selectedKitId);
        if (kit == null) return;

        if (item == null || item == Items.AIR) {
            kit.slots.remove(slot);
            status("Cleared slot " + slot, STATUS_OK);
        } else {
            SavedStack ss = new SavedStack();
            ss.itemId = BuiltInRegistries.ITEM.getKey(item).toString();
            ss.customName = "";
            ss.count = item.getDefaultMaxStackSize();
            kit.slots.put(slot, ss);
            status("Set slot " + slot + " → " + item.getName().getString(), STATUS_OK);
        }
        RekitSystem.get().save();
    }

    // ═══ Actions ═══

    private void confirmNewKit() {
        String text = newIdText.toString().trim();
        if (text.isEmpty()) { status("Enter a kit number", STATUS_ERR); return; }
        int id;
        try { id = Integer.parseInt(text); } catch (NumberFormatException e) { status("Invalid number", STATUS_ERR); return; }
        if (id < 1 || id > 32) { status("Kit # must be 1-32", STATUS_ERR); return; }
        if (RekitSystem.get().getKits().containsKey(id)) { status("Kit " + id + " already exists", STATUS_ERR); return; }

        Kit kit = new Kit();
        RekitSystem.get().getKits().put(id, kit);
        RekitSystem.get().save();
        selectedKitId = id;
        showingNewInput = false;
        status("Created empty kit " + id, STATUS_OK);
    }

    private void doSaveCurrent() {
        if (mc.player == null) { status("Not in world", STATUS_ERR); return; }
        Map<Integer, Kit> kits = RekitSystem.get().getKits();
        int id = 1;
        while (kits.containsKey(id) && id <= 32) id++;
        if (id > 32) { status("All 32 kit slots full", STATUS_ERR); return; }
        RekitSystem.get().saveKit(id);
        selectedKitId = id;
        status("Saved inventory as kit " + id, STATUS_OK);
    }

    private void doOverwrite() {
        if (mc.player == null) { status("Not in world", STATUS_ERR); return; }
        if (selectedKitId < 0) return;
        RekitSystem.get().saveKit(selectedKitId);
        status("Overwrote kit " + selectedKitId + " from inventory", STATUS_OK);
    }

    private void doLoadKit() {
        if (selectedKitId < 0) { status("No kit selected", STATUS_ERR); return; }
        if (RekitSystem.get().getKit(selectedKitId) == null) { status("Kit " + selectedKitId + " is empty", STATUS_ERR); return; }
        me.hackware.client.systems.modules.ModuleManager mm = me.hackware.client.systems.modules.ModuleManager.get();
        me.hackware.client.systems.modules.categories.player.AutoRekit ar =
                mm.getModule(me.hackware.client.systems.modules.categories.player.AutoRekit.class);
        me.hackware.client.systems.modules.categories.utility.InventorySorter is =
                mm.getModule(me.hackware.client.systems.modules.categories.utility.InventorySorter.class);
        int loaded = 0;
        if (ar != null) { ar.setKitId(selectedKitId); loaded++; }
        if (is != null) { is.setKitId(selectedKitId); loaded++; }
        if (loaded == 0) { status("Target modules unavailable", STATUS_ERR); return; }
        status("Loaded kit " + selectedKitId + " into AutoRekit + InventorySorter", STATUS_OK);
    }

    private void doDuplicate() {
        if (selectedKitId < 0) return;
        Kit src = RekitSystem.get().getKit(selectedKitId);
        if (src == null) return;
        Map<Integer, Kit> kits = RekitSystem.get().getKits();
        int id = 1;
        while (kits.containsKey(id) && id <= 32) id++;
        if (id > 32) { status("All 32 kit slots full", STATUS_ERR); return; }
        Kit dup = new Kit();
        for (Map.Entry<Integer, SavedStack> e : src.slots.entrySet()) {
            dup.slots.put(e.getKey(), copyStack(e.getValue()));
        }
        kits.put(id, dup);
        RekitSystem.get().save();
        selectedKitId = id;
        status("Duplicated as kit " + id, STATUS_OK);
    }

    private void doClearAll() {
        if (selectedKitId < 0) return;
        Kit kit = RekitSystem.get().getKit(selectedKitId);
        if (kit == null) return;
        kit.slots.clear();
        RekitSystem.get().save();
        status("Cleared all slots in kit " + selectedKitId, STATUS_OK);
    }

    private void doDeleteKit() {
        if (selectedKitId < 0) return;
        int id = selectedKitId;
        RekitSystem.get().deleteKit(id);
        selectedKitId = -1;
        status("Deleted kit " + id, STATUS_OK);
    }

    // ═══ Layout helpers ═══

    private Layout computeLayout() {
        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();
        int left = PAD;
        int right = Math.max(left + 320, sw - PAD);
        int headerTop = screen.getTabBarHeight() + PAD;
        int inputTop = headerTop + HEADER_H + 6;
        int bodyTop = headerTop + HEADER_H + GAP + (showingNewInput ? INPUT_H + 6 : 0);
        int bottom = Math.max(bodyTop + 140, sh - PAD);
        int available = Math.max(280, right - left);

        int listW = clamp(available / 4, LIST_MIN_W, LIST_MAX_W);
        int gridW = Math.min(GRID_PREF_W, Math.max(GRID_MIN_W, available - listW - GAP));
        boolean showDetails = available >= listW + GAP + gridW + GAP + DETAIL_MIN_W;
        if (!showDetails) gridW = Math.max(GRID_MIN_W, available - listW - GAP);

        int gridX = left + listW + GAP;
        int detailX = gridX + gridW + GAP;
        int detailW = showDetails ? Math.max(DETAIL_MIN_W, right - detailX) : 0;
        if (showDetails && detailX + detailW > right) detailW = Math.max(DETAIL_MIN_W, right - detailX);

        return new Layout(left, right, headerTop, inputTop, bodyTop, bottom,
                left, listW, gridX, gridW, detailX, detailW, showDetails);
    }

    private Rect newButtonBounds(Layout l, Font font) {
        int w = font.width(showingNewInput ? "Close New" : "+ New") + 18;
        int saveW = font.width("Save Current") + 18;
        return new Rect(l.right() - saveW - GAP - w, l.headerTop() + 12, w, BTN_H);
    }

    private Rect saveCurrentButtonBounds(Layout l, Font font) {
        int w = font.width("Save Current") + 18;
        return new Rect(l.right() - w - CARD_PAD, l.headerTop() + 12, w, BTN_H);
    }

    private Rect newInputFieldBounds(Layout l, Font font) {
        int x = l.left() + CARD_PAD + font.width("New kit #") + 10;
        return new Rect(x, l.inputTop() + 4, 46, 16);
    }

    private Rect newInputOkBounds(Layout l, Font font) {
        Rect field = newInputFieldBounds(l, font);
        int w = font.width("OK") + 14;
        return new Rect(field.x() + field.w() + 7, field.y(), w, 16);
    }

    private Rect newInputCancelBounds(Layout l, Font font) {
        Rect ok = newInputOkBounds(l, font);
        int w = font.width("Cancel") + 14;
        return new Rect(ok.x() + ok.w() + 5, ok.y(), w, 16);
    }

    private int kitRowsTop(Layout l) {
        return l.bodyTop() + 40;
    }

    private int kitRowsBottom(Layout l) {
        return l.bottom() - CARD_PAD;
    }

    private SlotLayout slotLayout(Layout l) {
        int gridPixels = GRID_COLS * SLOT_SIZE;
        int slotsX = l.gridX() + Math.max(CARD_PAD, (l.gridW() - gridPixels) / 2);
        int hotbarY = l.bodyTop() + 54;
        int mainY = hotbarY + SLOT_SIZE + 26;
        return new SlotLayout(slotsX, hotbarY, mainY);
    }

    private int actionButtonsTop(Layout l) {
        SlotLayout slots = slotLayout(l);
        return slots.mainY() + 3 * SLOT_SIZE + 14;
    }

    private List<ActionButton> actionButtons(Layout l, Font font) {
        int y = actionButtonsTop(l);
        int x = l.gridX() + CARD_PAD;
        int right = l.gridX() + l.gridW() - CARD_PAD;
        List<ActionButton> buttons = new ArrayList<>();

        int loadW = font.width("Load") + 14;
        buttons.add(new ActionButton("load", "Load", new Rect(x, y, loadW, BTN_H), false));
        x += loadW + BTN_GAP;

        int owW = font.width("Overwrite") + 14;
        if (x + owW > right) { x = l.gridX() + CARD_PAD; y += BTN_H + BTN_GAP; }
        buttons.add(new ActionButton("overwrite", "Overwrite", new Rect(x, y, owW, BTN_H), false));
        x += owW + BTN_GAP;

        int dupW = font.width("Duplicate") + 14;
        if (x + dupW > right) { x = l.gridX() + CARD_PAD; y += BTN_H + BTN_GAP; }
        buttons.add(new ActionButton("duplicate", "Duplicate", new Rect(x, y, dupW, BTN_H), false));
        x += dupW + BTN_GAP;

        int clearW = font.width("Clear") + 14;
        if (x + clearW > right) { x = l.gridX() + CARD_PAD; y += BTN_H + BTN_GAP; }
        buttons.add(new ActionButton("clear", "Clear", new Rect(x, y, clearW, BTN_H), true));
        x += clearW + BTN_GAP;

        int deleteW = font.width("Delete") + 14;
        if (x + deleteW > right) { x = l.gridX() + CARD_PAD; y += BTN_H + BTN_GAP; }
        buttons.add(new ActionButton("delete", "Delete", new Rect(x, y, deleteW, BTN_H), true));
        return buttons;
    }

    // ═══ Helpers ═══

    private List<Integer> sortedKitIds(Map<Integer, Kit> kits) {
        List<Integer> ids = new ArrayList<>(kits.keySet());
        Collections.sort(ids);
        return ids;
    }

    private void ensureValidSelection(List<Integer> kitIds, Map<Integer, Kit> kits) {
        if (kitIds.isEmpty()) {
            selectedKitId = -1;
        } else if (selectedKitId < 0 || !kits.containsKey(selectedKitId)) {
            selectedKitId = kitIds.get(0);
        }
    }

    private int getHoveredSlot(double mx, double my, SlotLayout slots) {
        for (int col = 0; col < GRID_COLS; col++) {
            int sx = slots.slotsX() + col * SLOT_SIZE;
            if (inside(mx, my, sx, slots.hotbarY(), SLOT_SIZE, SLOT_SIZE)) return col;
        }

        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < GRID_COLS; col++) {
                int sx = slots.slotsX() + col * SLOT_SIZE;
                int sy = slots.mainY() + row * SLOT_SIZE;
                if (inside(mx, my, sx, sy, SLOT_SIZE, SLOT_SIZE)) return 9 + row * 9 + col;
            }
        }
        return -1;
    }

    private String getItemName(String itemId) {
        Item item = RekitSystem.getItemById(itemId);
        return item != null ? item.getName().getString() : itemId;
    }

    private SavedStack copyStack(SavedStack source) {
        SavedStack copy = new SavedStack();
        copy.itemId = source.itemId;
        copy.customName = source.customName;
        copy.count = source.count;
        return copy;
    }

    private boolean isCtrlDown() {
        return GLFW.glfwGetKey(mc.getWindow().handle(), GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(mc.getWindow().handle(), GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
    }

    private void status(String msg, int color) {
        statusMsg = msg;
        statusColor = color;
        statusExpire = System.nanoTime() + 3_000_000_000L;
    }

    private static boolean inside(double x, double y, int rx, int ry, int rw, int rh) {
        return x >= rx && x < rx + rw && y >= ry && y < ry + rh;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private void drawCard(GuiGraphics graphics, int x, int y, int w, int h, boolean subtle) {
        graphics.fill(x + 3, y + 4, x + w + 3, y + h + 4, CARD_SHADOW);
        graphics.fill(x, y, x + w, y + h, subtle ? CARD_BG_SOFT : CARD_BG);
        border(graphics, x, y, w, h, BORDER);
        graphics.fill(x + 1, y + 1, x + w - 1, y + 2, subtle ? BORDER_SOFT : ACCENT_SOFT);
    }

    private void drawPill(GuiGraphics graphics, Font font, String text, int x, int y, int w, int h, int bg, int color) {
        graphics.fill(x, y, x + w, y + h, bg);
        border(graphics, x, y, w, h, BORDER_SOFT);
        graphics.drawString(font, text, x + (w - font.width(text)) / 2, y + (h - font.lineHeight) / 2 + 1, color, false);
    }

    private void renderButton(GuiGraphics graphics, Font font, Rect r, String label, boolean active,
                              boolean danger, int mouseX, int mouseY, int textColor) {
        boolean hovered = r.contains(mouseX, mouseY);
        int bg = active ? TAB_ACCENT : danger ? (hovered ? BTN_DANGER_HOV : BTN_DANGER) : (hovered ? BTN_HOV : BTN_BG);
        graphics.fill(r.x(), r.y(), r.x() + r.w(), r.y() + r.h(), bg);
        border(graphics, r.x(), r.y(), r.w(), r.h(), active ? TAB_ACCENT : BORDER_SOFT);
        graphics.drawString(font, label, r.x() + (r.w() - font.width(label)) / 2,
                r.y() + (r.h() - font.lineHeight) / 2 + 1, hovered || active ? TEXT_W : textColor, false);
    }

    private void border(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    public void onActivate() {
        ctxOpen = false;
        pickerOpen = false;
    }
}