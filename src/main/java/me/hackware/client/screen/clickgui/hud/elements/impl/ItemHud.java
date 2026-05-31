package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.api.util.EnumNames;
import me.hackware.api.util.RenderUtils;
import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.rekit.RekitSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * HUD element that displays a single item from the player's inventory with count.
 */
public class ItemHud extends HudElement {

    private static final int ITEM_SIZE = 16;

    // ─── Enums ───

    public enum Mode {
        REMAINING("REMAINING"), GOAL("GOAL"), DECORATION("DECORATION");
        private final String displayName;
        Mode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }
    public enum NoneMode {
        HIDE_ITEM("HIDE_ITEM"), HIDE_COUNT("HIDE_COUNT"), SHOW_COUNT("SHOW_COUNT");
        private final String displayName;
        NoneMode(String displayName) { this.displayName = displayName; }
        @Override public String toString() { return displayName; }
    }

    // ─── Settings ───

    private String itemId = "minecraft:totem_of_undying";
    private Mode mode = Mode.REMAINING;
    private NoneMode noneMode = NoneMode.HIDE_COUNT;
    private float scale = 2.0f;
    private int goal = 64;
    private boolean useKit = false;
    private int kitId = 1;
    private int goalColor = 0xFFFF5555;
    private int completeColor = 0xFF55FF55;

    // ─── State ───

    private boolean inEditor = false;

    public ItemHud() {
        super("itemstack", 4, 200);
        loadSettings();
    }

    public ItemHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        loadSettings();
    }

    // ─── Settings persistence ───

    private String key(String name) { return "hud." + id + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        itemId = loadString(cfg, "itemId", "minecraft:totem_of_undying");
        mode = loadEnum(cfg, "mode", Mode.class, Mode.REMAINING);
        noneMode = loadEnum(cfg, "noneMode", NoneMode.class, NoneMode.HIDE_COUNT);
        scale = loadFloat(cfg, "scale", 2.0f);
        goal = loadInt(cfg, "goal", 64);
        useKit = loadBool(cfg, "useKit", false);
        kitId = loadInt(cfg, "kitId", 1);
        goalColor = loadInt(cfg, "goalColor", 0xFFFF5555);
        completeColor = loadInt(cfg, "completeColor", 0xFF55FF55);
    }

    private <E extends Enum<E>> E loadEnum(ConfigManager cfg, String name, Class<E> cls, E def) {
        Object val = cfg.getHudSetting(key(name), null);
        if (val instanceof String s) {
            E result = EnumNames.fromName(cls, s);
            if (result != null) return result;
        }
        return def;
    }

    private float loadFloat(ConfigManager cfg, String name, float def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.floatValue() : def;
    }

    private String loadString(ConfigManager cfg, String name, String def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof String s ? s : def;
    }

    private int loadInt(ConfigManager cfg, String name, int def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Number n ? n.intValue() : def;
    }

    private boolean loadBool(ConfigManager cfg, String name, boolean def) {
        Object val = cfg.getHudSetting(key(name), null);
        return val instanceof Boolean b ? b : def;
    }

    private void save(String name, Object value) {
        ConfigManager cfg = ConfigManager.get();
        cfg.setHudSetting(key(name), value instanceof Enum<?> e ? EnumNames.of(e) : value);
        cfg.saveHudSettings();
    }

    // ─── Public getters/setters ───

    public String getItemId() { return itemId; }
    public void setItemId(String v) {
        itemId = v != null ? v.trim() : "minecraft:totem_of_undying";
        save("itemId", itemId);
    }

    public Mode getMode() { return mode; }
    public void setMode(Mode v) { mode = v; save("mode", v); }

    public NoneMode getNoneMode() { return noneMode; }
    public void setNoneMode(NoneMode v) { noneMode = v; save("noneMode", v); }

    public float getScale() { return scale; }
    public void setScale(float v) { scale = Math.max(0.5f, Math.min(v, 4.0f)); save("scale", scale); }

    public int getGoal() { return goal; }
    public void setGoal(int v) { goal = Math.max(1, v); save("goal", goal); }

    public boolean isUseKit() { return useKit; }
    public void setUseKit(boolean v) { useKit = v; save("useKit", v); }

    public int getKitId() { return kitId; }
    public void setKitId(int v) { kitId = Math.max(1, Math.min(v, 32)); save("kitId", kitId); }

    public int getGoalColor() { return goalColor; }
    public void setGoalColor(int v) { goalColor = v; save("goalColor", v); }

    public int getCompleteColor() { return completeColor; }
    public void setCompleteColor(int v) { completeColor = v; save("completeColor", v); }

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
        int itemPx = Math.round(ITEM_SIZE * scale);
        width = itemPx;
        height = itemPx;
    }

    // ─── Rendering ───

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        Item item = resolveItem();
        int totalCount = countInInventory(item);
        ItemStack renderStack;

        if (mode == Mode.DECORATION) {
            renderStack = new ItemStack(item, 1);
        } else {
            if (totalCount == 0) {
                if (noneMode == NoneMode.HIDE_ITEM) {
                    if (inEditor) {
                        renderStack = new ItemStack(item, 1);
                    } else {
                        return;
                    }
                } else {
                    renderStack = new ItemStack(item, 1);
                }
            } else {
                renderStack = new ItemStack(item, totalCount);
            }
        }

        RenderUtils.forceNearestItems = true;

        int itemPx = Math.round(ITEM_SIZE * scale);
        int itemX = x + (width - itemPx) / 2;

        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(itemX, y);
        pose.scale(scale, scale);
        pose.translate(-itemX, -y);

        graphics.renderItem(renderStack, itemX, y);

        if (mode == Mode.GOAL) {
            int effectiveGoal = getEffectiveGoal();
            String countText = String.valueOf(totalCount);
            float progress = Math.min((float) totalCount / effectiveGoal, 1.0f);
            int color = lerpColor(goalColor, completeColor, progress);
            int tw = font.width(countText);
            int tx = itemX + (ITEM_SIZE - tw) / 2;
            int ty = y + ITEM_SIZE - font.lineHeight + 1;
            graphics.drawString(font, countText, tx, ty, color, true);
        } else if (mode != Mode.DECORATION) {
            String countText = null;
            if (totalCount == 0 && noneMode == NoneMode.SHOW_COUNT) {
                countText = "0";
            } else if (totalCount == 0 && noneMode == NoneMode.HIDE_COUNT) {
                countText = null;
            } else if (totalCount > 1) {
                countText = String.valueOf(totalCount);
            }

            if (countText != null) {
                int tw = font.width(countText);
                int tx = itemX + ITEM_SIZE - tw;
                int ty = y + ITEM_SIZE - font.lineHeight + 1;
                graphics.drawString(font, countText, tx, ty, 0xFFFFFFFF, true);
            }
        }

        pose.popMatrix();
        RenderUtils.forceNearestItems = false;
    }

    // ─── Helpers ───

    private Item resolveItem() {
        if (itemId == null || itemId.isEmpty()) return Items.TOTEM_OF_UNDYING;
        try {
            Identifier ident = itemId.contains(":")
                    ? Identifier.parse(itemId)
                    : Identifier.fromNamespaceAndPath("minecraft", itemId);
            Item resolved = BuiltInRegistries.ITEM.getValue(ident);
            return resolved != null ? resolved : Items.TOTEM_OF_UNDYING;
        } catch (Exception e) {
            return Items.TOTEM_OF_UNDYING;
        }
    }

    private static int lerpColor(int from, int to, float t) {
        int fa = (from >>> 24) & 0xFF, ta = (to >>> 24) & 0xFF;
        int a = (int) (fa + (ta - fa) * t);

        float[] fHsb = java.awt.Color.RGBtoHSB((from >> 16) & 0xFF, (from >> 8) & 0xFF, from & 0xFF, null);
        float[] tHsb = java.awt.Color.RGBtoHSB((to >> 16) & 0xFF, (to >> 8) & 0xFF, to & 0xFF, null);

        float dh = tHsb[0] - fHsb[0];
        if (dh > 0.5f) dh -= 1f;
        if (dh < -0.5f) dh += 1f;
        float h = fHsb[0] + dh * t;
        if (h < 0f) h += 1f; else if (h > 1f) h -= 1f;
        float s = fHsb[1] + (tHsb[1] - fHsb[1]) * t;
        float b = fHsb[2] + (tHsb[2] - fHsb[2]) * t;

        int rgb = java.awt.Color.HSBtoRGB(h, s, b);
        return (a << 24) | (rgb & 0x00FFFFFF);
    }

    private int getEffectiveGoal() {
        if (!useKit) return goal;
        RekitSystem.Kit kit = RekitSystem.get().getKit(kitId);
        if (kit == null) return goal;
        String resolvedId = resolveItemId();
        int total = 0;
        for (RekitSystem.SavedStack stack : kit.slots.values()) {
            if (stack.itemId.equals(resolvedId)) total += stack.count;
        }
        return total > 0 ? total : goal;
    }

    private String resolveItemId() {
        if (itemId == null || itemId.isEmpty()) return "minecraft:totem_of_undying";
        return itemId.contains(":") ? itemId : "minecraft:" + itemId;
    }

    private int countInInventory(Item item) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0;
        var inv = mc.player.getInventory();
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        ItemStack offhand = mc.player.getOffhandItem();
        if (offhand.is(item)) total += offhand.getCount();
        return total;
    }
}
