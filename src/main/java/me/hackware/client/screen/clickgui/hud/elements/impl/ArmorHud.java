package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.api.util.EnumNames;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * HUD element that displays the player's equipped armor and held items with durability.
 */
public class ArmorHud extends HudElement {

    private static final int ITEM_SIZE = 16;

    // ─── Enums ───

    public enum Orientation {
        VERTICAL("VERTICAL"), HORIZONTAL("HORIZONTAL");
        private final String displayName;
        Orientation(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }
    public enum DurabilityMode {
        NONE("NONE"), BAR("BAR"), PERCENTAGE("PERCENTAGE");
        private final String displayName;
        DurabilityMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }
    public enum OrderMode {
        TOP_DOWN("TOP_DOWN"), BOTTOM_UP("BOTTOM_UP");
        private final String displayName;
        OrderMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }
    public enum TextPosition {
        TOP("TOP"), BOTTOM("BOTTOM");
        private final String displayName;
        TextPosition(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private Orientation orientation = Orientation.VERTICAL;
    private DurabilityMode durabilityMode = DurabilityMode.BAR;
    private OrderMode orderMode = OrderMode.BOTTOM_UP;
    private int itemGap = 0;
    private float scale = 1.5f;
    private float durabilityTextScale = 1.0f;
    private TextPosition textPosition = TextPosition.BOTTOM;

    // ─── State ───

    private boolean inEditor = false;
    private final List<ItemStack> displayItems = new ArrayList<>();
    private final List<Identifier> slotIcons = new ArrayList<>();
    private int cachedTextTopOffset = 0;

    public ArmorHud() {
        super("armor", 4, 80);
        loadSettings();
    }

    public ArmorHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private String key(String name) { return "hud." + id + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        orientation = loadEnum(cfg, "orientation", Orientation.class, Orientation.VERTICAL);
        durabilityMode = loadEnum(cfg, "durabilityMode", DurabilityMode.class, DurabilityMode.BAR);
        orderMode = loadEnum(cfg, "orderMode", OrderMode.class, OrderMode.BOTTOM_UP);
        itemGap = loadInt(cfg, "itemGap", 0);
        scale = loadFloat(cfg, "scale", 1.5f);
        durabilityTextScale = loadFloat(cfg, "durabilityTextScale", 1.0f);
        textPosition = loadEnum(cfg, "textPosition", TextPosition.class, TextPosition.BOTTOM);
    }

    private <E extends Enum<E>> E loadEnum(ConfigManager cfg, String name, Class<E> cls, E def) {
        Object val = cfg.getHudSetting(key(name), null);
        if (val instanceof String s) {
            E result = EnumNames.fromName(cls, s);
            if (result != null) return result;
        }
        return def;
    }

    private int loadInt(ConfigManager cfg, String name, int def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.intValue() : def;
    }

    private float loadFloat(ConfigManager cfg, String name, float def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.floatValue() : def;
    }

    private void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value instanceof Enum<?> e ? EnumNames.of(e) : value);
        cfg.saveHudSettings();
    }

    // ─── Public getters/setters ───

    public Orientation getOrientation() { return orientation; }
    public void setOrientation(Orientation v) { orientation = v; save("orientation", v); }

    public DurabilityMode getDurabilityMode() { return durabilityMode; }
    public void setDurabilityMode(DurabilityMode v) { durabilityMode = v; save("durabilityMode", v); }

    public OrderMode getOrderMode() { return orderMode; }
    public void setOrderMode(OrderMode v) { orderMode = v; save("orderMode", v); }

    public int getItemGap() { return itemGap; }
    public void setItemGap(int v) { itemGap = Math.max(0, Math.min(v, 16)); save("itemGap", itemGap); }

    public float getScale() { return scale; }
    public void setScale(float v) { scale = Math.max(0.5f, Math.min(v, 4.0f)); save("scale", scale); }

    public float getDurabilityTextScale() { return durabilityTextScale; }
    public void setDurabilityTextScale(float v) { durabilityTextScale = Math.max(0.25f, Math.min(v, 2.0f)); save("durabilityTextScale", durabilityTextScale); }

    public TextPosition getTextPosition() { return textPosition; }
    public void setTextPosition(TextPosition v) { textPosition = v; save("textPosition", v); }

    public void setInEditor(boolean inEditor) { this.inEditor = inEditor; }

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

    // ─── Size ───

    @Override
    protected void updateSize(Font font) {
        Minecraft mc = Minecraft.getInstance();
        displayItems.clear();
        slotIcons.clear();
        collectItems(mc);

        // Always size based on 4 slots so the element doesn't shift
        // position when armor is equipped/unequipped.
        int count = 4;
        int cellSize = ITEM_SIZE;
        cachedTextTopOffset = 0;
        if (durabilityMode == DurabilityMode.PERCENTAGE) {
            // Only reserve text space if at least one item actually needs a percentage label
            boolean anyTextVisible = false;
            int maxPctW = 0;
            for (ItemStack stack : displayItems) {
                if (stack.isDamageableItem()) {
                    int pct = durabilityPercent(stack);
                    if (pct < 100) {
                        anyTextVisible = true;
                        maxPctW = Math.max(maxPctW, font.width(pct + "%"));
                    }
                }
            }
            float ts = durabilityTextScale / scale; // text scale relative to item scale
            if (orientation == Orientation.VERTICAL) {
                int textW = anyTextVisible ? 2 + Math.round(maxPctW * ts) : 0;
                // Scale base and text independently so expand-anchor delta matches render offset
                width = Math.round(ITEM_SIZE * scale) + Math.round(textW * scale);
                height = Math.round((count * ITEM_SIZE + (count - 1) * itemGap) * scale);
            } else {
                int textH = anyTextVisible ? Math.round(font.lineHeight * ts) : 0;
                cachedTextTopOffset = textH;
                width = Math.round((count * ITEM_SIZE + (count - 1) * itemGap) * scale);
                // Scale base and text independently so expand-anchor delta matches render offset
                height = Math.round(ITEM_SIZE * scale) + Math.round(textH * scale);
            }
        } else {
            if (orientation == Orientation.VERTICAL) {
                width = cellSize;
                height = count * cellSize + (count - 1) * itemGap;
            } else {
                width = count * cellSize + (count - 1) * itemGap;
                height = cellSize;
            }
            width = Math.round(width * scale);
            height = Math.round(height * scale);
        }
    }

    // ─── Rendering ───

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        float alpha = getEditorAlpha();

        if (displayItems.isEmpty()) {
            return;
        }

        RenderUtils.forceNearestItems = true;

        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(scale, scale);
        pose.translate(-x, -y);

        int cx = x;
        int cy = y;

        // When text is on top in horizontal mode, offset items down to make room.
        int textTopOffset = cachedTextTopOffset;
        if (textTopOffset > 0 && orientation == Orientation.HORIZONTAL && textPosition == TextPosition.TOP) {
            cy += textTopOffset;
            // textTopOffset * scale may not be an integer, but the height reserves
            // Math.round(textTopOffset * scale). Apply a sub-pixel correction so the
            // visual item offset exactly matches the height allocation, preventing a
            // 1px shift when the anchor resolves y from the rounded height.
            float roundingError = (Math.round(textTopOffset * scale) - textTopOffset * scale) / scale;
            if (roundingError != 0) pose.translate(0, roundingError);
        }

        for (int idx = 0; idx < displayItems.size(); idx++) {
            ItemStack stack = displayItems.get(idx);
            if (!stack.isEmpty()) {
                graphics.renderItem(stack, cx, cy);
                if (durabilityMode == DurabilityMode.BAR) {
                    graphics.renderItemDecorations(font, stack, cx, cy);
                } else if (durabilityMode == DurabilityMode.PERCENTAGE && stack.isDamageableItem()) {
                    int pct = durabilityPercent(stack);
                    if (pct < 100) {
                        int col = applyAlpha(durabilityColor(stack), alpha);
                        float ts = durabilityTextScale / scale; // text scale relative to item scale
                        if (orientation == Orientation.VERTICAL) {
                            int tx = cx + ITEM_SIZE + 2;
                            int scaledLineH = Math.round(font.lineHeight * ts);
                            int ty = cy + (ITEM_SIZE - scaledLineH) / 2;
                            pose.pushMatrix();
                            pose.translate(tx, ty);
                            pose.scale(ts, ts);
                            pose.translate(-tx, -ty);
                            graphics.drawString(font, pct + "%", tx, ty, col, true);
                            pose.popMatrix();
                        } else {
                            int tw = font.width(pct + "%");
                            int scaledTw = Math.round(tw * ts);
                            int tx = cx + (ITEM_SIZE - scaledTw) / 2;
                            int ty = textPosition == TextPosition.TOP
                                    ? cy - textTopOffset
                                    : cy + ITEM_SIZE;
                            pose.pushMatrix();
                            pose.translate(tx, ty);
                            pose.scale(ts, ts);
                            pose.translate(-tx, -ty);
                            graphics.drawString(font, pct + "%", tx, ty, col, true);
                            pose.popMatrix();
                        }
                    }
                }
            } else if (idx < slotIcons.size() && slotIcons.get(idx) != null) {
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, slotIcons.get(idx), cx, cy, ITEM_SIZE, ITEM_SIZE);
            }

            if (orientation == Orientation.VERTICAL) {
                cy += ITEM_SIZE + itemGap;
            } else {
                cx += ITEM_SIZE + itemGap;
            }
        }
        pose.popMatrix();
        RenderUtils.forceNearestItems = false;
    }

    // ─── Helpers ───

    private static final EquipmentSlot[] SLOTS_BOTTOM_UP = {
        EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };
    private static final EquipmentSlot[] SLOTS_TOP_DOWN = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final Map<EquipmentSlot, Identifier> SLOT_ICONS = Map.of(
        EquipmentSlot.HEAD, InventoryMenu.EMPTY_ARMOR_SLOT_HELMET,
        EquipmentSlot.CHEST, InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE,
        EquipmentSlot.LEGS, InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS,
        EquipmentSlot.FEET, InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS
    );

    private void collectItems(Minecraft mc) {
        EquipmentSlot[] armorSlots = orderMode == OrderMode.BOTTOM_UP ? SLOTS_BOTTOM_UP : SLOTS_TOP_DOWN;

        if (mc.player != null) {
            for (EquipmentSlot slot : armorSlots) {
                displayItems.add(mc.player.getItemBySlot(slot));
                slotIcons.add(SLOT_ICONS.get(slot));
            }
            // Hide entirely if no armor is worn (unless in editor)
            if (!inEditor && displayItems.stream().allMatch(ItemStack::isEmpty)) {
                displayItems.clear();
                slotIcons.clear();
            }
        } else if (inEditor) {
            // No player — show all slot icons as placeholders only in editor
            for (EquipmentSlot slot : armorSlots) {
                displayItems.add(ItemStack.EMPTY);
                slotIcons.add(SLOT_ICONS.get(slot));
            }
        }
    }

    private static int durabilityPercent(ItemStack stack) {
        int max = stack.getMaxDamage();
        if (max <= 0) return 100;
        return (int) ((float) (max - stack.getDamageValue()) / max * 100);
    }

    private static int durabilityColor(ItemStack stack) {
        int max = stack.getMaxDamage();
        if (max <= 0) return 0xFF55FF55;
        float ratio = (float) (max - stack.getDamageValue()) / max;
        // Piecewise through yellow: red(0) → yellow(0.5) → green(1)
        int r, g;
        if (ratio <= 0.5f) {
            r = 255;
            g = (int) (255 * ratio * 2f);
        } else {
            r = (int) (255 * (1f - ratio) * 2f);
            g = 255;
        }
        return 0xFF000000 | (r << 16) | (g << 8);
    }

    private static int applyAlpha(int color, float alpha) {
        if (alpha >= 1.0f) return color;
        int a = (int) (((color >>> 24) & 0xFF) * alpha);
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
