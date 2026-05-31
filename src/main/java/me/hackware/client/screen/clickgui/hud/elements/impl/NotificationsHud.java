package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.hud.elements.HudElement;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Toast-style notification HUD element that monitors inventory for low supplies
 * and damaged armor, displaying smooth slide-in / fade-out notifications.
 *
 * <p>Each toast carries the actual {@link ItemStack} that triggered it, so the
 * icon and title always reflect the real item (e.g. an elytra shows the elytra
 * icon and reads "Elytra", not a generic chestplate).</p>
 */
public class NotificationsHud extends HudElement {

    // ─── Notification data ───

    /** Stable identity used for de-dup / cooldown grouping. */
    private enum NotifKind { ARMOR_HEAD, ARMOR_CHEST, ARMOR_LEGS, ARMOR_FEET,
                             OBSIDIAN, PEARL, XP, CRYSTAL, TOTEM, GAPPLE, CUSTOM }

    private static final class Toast {
        final String title;       // bold primary line (item name)
        final String subtitle;    // dim secondary line (e.g. "12% durability" or "x4 left")
        final ItemStack stack;    // real item for icon rendering
        final NotifKind kind;
        final int color;
        final long spawnTimeMs;
        float slideProgress;   // 0→1  (slide in)
        float fadeProgress;    // 1→0  (fade out after hold)
        boolean fading;

        Toast(String title, String subtitle, ItemStack stack, NotifKind kind, int color) {
            this.title = title;
            this.subtitle = subtitle;
            this.stack = stack;
            this.kind = kind;
            this.color = color;
            this.spawnTimeMs = System.currentTimeMillis();
            this.slideProgress = 0f;
            this.fadeProgress = 1f;
            this.fading = false;
        }
    }

    // ─── Settings (persisted) ───

    private int armorThreshold = 30;          // percent
    private int obsidianThreshold = 16;
    private int pearlThreshold = 4;
    private int xpThreshold = 8;
    private int crystalThreshold = 8;
    private int totemThreshold = 1;
    private int gappleThreshold = 4;
    private int holdTimeMs = 3000;
    private int maxToasts = 5;

    // ─── Layout constants ───

    private static final int TOAST_WIDTH = 150;
    private static final int TOAST_HEIGHT = 26;
    private static final int TOAST_GAP = 4;
    private static final int TOAST_PAD = 6;
    private static final int ICON_SIZE = 16;
    private static final int ICON_GAP = 7;
    private static final int CORNER = 2;               // faux-rounded corner inset
    private static final int ACCENT_W = 3;
    private static final int BG_RGB = 0x12141B;        // dark glassy base (alpha applied per-toast)
    private static final int SHADOW_RGB = 0x000000;
    private static final float SLIDE_SPEED = 0.18f;    // ease factor per frame
    private static final float FADE_SPEED = 0.10f;     // ease factor per frame

    // ─── State ───

    private final List<Toast> activeToasts = new ArrayList<>();
    private long lastCheckMs = 0;
    private static final long CHECK_INTERVAL_MS = 1000;
    /** Per-kind cooldowns so we don't spam the same toast. */
    private final long[] kindCooldowns = new long[NotifKind.values().length];
    private static final long TYPE_COOLDOWN_MS = 8000;

    /** True while the HUD editor is rendering this element (keeps it grabbable). */
    private boolean inEditor = false;

    // ─── Constructors ───

    public NotificationsHud() {
        super("notifications", 4, 60, Anchor.BOTTOM_RIGHT);
        loadSettings();
    }

    public NotificationsHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY, Anchor.BOTTOM_RIGHT);
        loadSettings();
    }

    // ─── Settings persistence ───

    private String key(String name) { return "hud." + id + "." + name; }

    private void loadSettings() {
        ConfigManager cfg = ConfigManager.get();
        Object v;
        v = cfg.getHudSetting(key("armorThreshold"), null);
        if (v instanceof Number n) armorThreshold = n.intValue();
        v = cfg.getHudSetting(key("obsidianThreshold"), null);
        if (v instanceof Number n) obsidianThreshold = n.intValue();
        v = cfg.getHudSetting(key("pearlThreshold"), null);
        if (v instanceof Number n) pearlThreshold = n.intValue();
        v = cfg.getHudSetting(key("xpThreshold"), null);
        if (v instanceof Number n) xpThreshold = n.intValue();
        v = cfg.getHudSetting(key("crystalThreshold"), null);
        if (v instanceof Number n) crystalThreshold = n.intValue();
        v = cfg.getHudSetting(key("totemThreshold"), null);
        if (v instanceof Number n) totemThreshold = n.intValue();
        v = cfg.getHudSetting(key("gappleThreshold"), null);
        if (v instanceof Number n) gappleThreshold = n.intValue();
        v = cfg.getHudSetting(key("holdTimeMs"), null);
        if (v instanceof Number n) holdTimeMs = n.intValue();
        v = cfg.getHudSetting(key("maxToasts"), null);
        if (v instanceof Number n) maxToasts = n.intValue();
    }

    // ─── Public accessors (for properties panel) ───

    public int getArmorThreshold() { return armorThreshold; }
    public void setArmorThreshold(int v) { armorThreshold = v; save("armorThreshold", v); }
    public int getObsidianThreshold() { return obsidianThreshold; }
    public void setObsidianThreshold(int v) { obsidianThreshold = v; save("obsidianThreshold", v); }
    public int getPearlThreshold() { return pearlThreshold; }
    public void setPearlThreshold(int v) { pearlThreshold = v; save("pearlThreshold", v); }
    public int getXpThreshold() { return xpThreshold; }
    public void setXpThreshold(int v) { xpThreshold = v; save("xpThreshold", v); }
    public int getCrystalThreshold() { return crystalThreshold; }
    public void setCrystalThreshold(int v) { crystalThreshold = v; save("crystalThreshold", v); }
    public int getTotemThreshold() { return totemThreshold; }
    public void setTotemThreshold(int v) { totemThreshold = v; save("totemThreshold", v); }
    public int getGappleThreshold() { return gappleThreshold; }
    public void setGappleThreshold(int v) { gappleThreshold = v; save("gappleThreshold", v); }
    public int getHoldTimeMs() { return holdTimeMs; }
    public void setHoldTimeMs(int v) { holdTimeMs = v; save("holdTimeMs", v); }
    public int getMaxToasts() { return maxToasts; }
    public void setMaxToasts(int v) { maxToasts = v; save("maxToasts", v); }

    private void save(String name, int value) {
        ConfigManager.get().setHudSetting(key(name), value);
        ConfigManager.get().saveHudSettings();
    }

    // ─── Editor lifecycle (keeps the element grabbable even with no toasts) ───

    public void setInEditor(boolean v) { this.inEditor = v; }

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

    /** Always reserve a stable footprint so the element never collapses out of reach. */
    @Override
    public int getReservedWidth() { return TOAST_WIDTH; }
    @Override
    public int getReservedHeight() { return TOAST_HEIGHT; }

    @Override
    public boolean canResetToDefault() { return true; }

    // ─── Core logic ───

    @Override
    protected void updateSize(Font font) {
        width = TOAST_WIDTH;
        if (inEditor) {
            height = 3 * TOAST_HEIGHT + 2 * TOAST_GAP;   // preview stack of 3
            return;
        }
        int count = Math.min(activeToasts.size(), maxToasts);
        if (count <= 0) {
            // Keep a 1-toast footprint so the bounding box stays consistent and
            // the element remains selectable; rendering is still skipped below.
            height = TOAST_HEIGHT;
        } else {
            height = count * TOAST_HEIGHT + (count - 1) * TOAST_GAP;
        }
    }

    @Override
    protected void renderContent(GuiGraphics graphics, Font font) {
        Minecraft mc = Minecraft.getInstance();

        // Editor preview: show representative toasts so the element is visible & grabbable.
        if (inEditor || mc.player == null || mc.level == null) {
            renderEditorPreview(graphics, font);
            return;
        }

        long now = System.currentTimeMillis();

        // Periodic inventory check
        if (now - lastCheckMs >= CHECK_INTERVAL_MS) {
            lastCheckMs = now;
            checkInventory(mc, now);
        }

        // Animate, then render toasts (bottom-up stack, newest at bottom)
        animateToasts(now);
        if (activeToasts.isEmpty()) return;

        int drawY = y + height;   // grow upward from the bottom edge of our box
        int drawn = 0;
        for (int i = activeToasts.size() - 1; i >= 0 && drawn < maxToasts; i--, drawn++) {
            Toast t = activeToasts.get(i);
            float alpha = t.fadeProgress * t.slideProgress;
            if (alpha <= 0.01f) continue;

            drawY -= TOAST_HEIGHT;
            // Ease-out slide: offset by remaining distance, easing in the last stretch.
            float eased = easeOutCubic(t.slideProgress);
            int toastX = x + Math.round((1f - eased) * (TOAST_WIDTH + 6));
            renderToast(graphics, font, t, toastX, drawY, alpha);
            drawY -= TOAST_GAP;
        }
    }

    private static float easeOutCubic(float t) {
        float inv = 1f - t;
        return 1f - inv * inv * inv;
    }

    private void renderEditorPreview(GuiGraphics graphics, Font font) {
        Toast[] samples = {
            new Toast("Elytra", "34% durability", new ItemStack(Items.ELYTRA), NotifKind.ARMOR_CHEST, 0xFFFF5555),
            new Toast("Obsidian", "8 left", new ItemStack(Items.OBSIDIAN), NotifKind.OBSIDIAN, 0xFFB388FF),
            new Toast("Ender Pearl", "2 left", new ItemStack(Items.ENDER_PEARL), NotifKind.PEARL, 0xFF55CCFF),
        };
        for (Toast s : samples) { s.slideProgress = 1f; s.fadeProgress = 1f; }
        for (int i = 0; i < samples.length; i++) {
            int ty = y + i * (TOAST_HEIGHT + TOAST_GAP);
            renderToast(graphics, font, samples[i], x, ty, 0.95f);
        }
    }

    private void renderToast(GuiGraphics graphics, Font font, Toast t, int tx, int ty, float alpha) {
        int a = (int) (alpha * 255) & 0xFF;
        if (a < 4) return;

        int left = tx, right = tx + TOAST_WIDTH;
        int top = ty, bottom = ty + TOAST_HEIGHT;
        int accent = t.color & 0x00FFFFFF;

        // Soft drop shadow (offset down-right, low alpha)
        int shadowA = a * 0x33 / 0xFF;
        if (shadowA > 0) {
            int sc = (shadowA << 24) | SHADOW_RGB;
            graphics.fill(left + 2, top + 2, right + 2, bottom + 2, sc);
        }

        // Faux-rounded glassy background: main body + clipped corners
        int bgA = a * 0xE6 / 0xFF;
        int bg = (bgA << 24) | BG_RGB;
        graphics.fill(left + CORNER, top, right - CORNER, bottom, bg);          // center
        graphics.fill(left, top + CORNER, left + CORNER, bottom - CORNER, bg);  // left edge
        graphics.fill(right - CORNER, top + CORNER, right, bottom - CORNER, bg);// right edge

        // Subtle top highlight + bottom shade for depth
        int hi = (a * 0x18 / 0xFF) << 24 | 0xFFFFFF;
        graphics.fill(left + CORNER, top, right - CORNER, top + 1, hi);
        int lo = (a * 0x40 / 0xFF) << 24 | 0x000000;
        graphics.fill(left + CORNER, bottom - 1, right - CORNER, bottom, lo);

        // Left accent bar (rounded inset to match corners)
        int accentCol = (bgA << 24) | accent;
        graphics.fill(left, top + CORNER, left + ACCENT_W, bottom - CORNER, accentCol);
        graphics.fill(left + CORNER, top, left + ACCENT_W, top + CORNER, accentCol);
        graphics.fill(left + CORNER, bottom - CORNER, left + ACCENT_W, bottom, accentCol);

        // Icon chip background
        int iconX = left + ACCENT_W + TOAST_PAD;
        int iconY = top + (TOAST_HEIGHT - ICON_SIZE) / 2;
        int chip = (a * 0x30 / 0xFF) << 24 | 0x000000;
        graphics.fill(iconX - 1, iconY - 1, iconX + ICON_SIZE + 1, iconY + ICON_SIZE + 1, chip);

        // Real item icon
        if (t.stack != null && !t.stack.isEmpty()) {
            graphics.renderItem(t.stack, iconX, iconY);
        }

        // Title (bold-ish via shadow) + subtitle
        int textX = iconX + ICON_SIZE + ICON_GAP;
        int titleColor = (a << 24) | 0xFFFFFF;
        int subColor = (a << 24) | (accent == 0 ? 0xAAAAAA : accent);

        int titleY = top + 5;
        int subY = top + 5 + font.lineHeight + 1;
        // If subtitle empty, vertically center the title instead.
        if (t.subtitle == null || t.subtitle.isEmpty()) {
            titleY = top + (TOAST_HEIGHT - font.lineHeight) / 2;
            graphics.drawString(font, ellipsize(font, t.title, right - textX - TOAST_PAD), textX, titleY, titleColor, true);
        } else {
            graphics.drawString(font, ellipsize(font, t.title, right - textX - TOAST_PAD), textX, titleY, titleColor, true);
            graphics.drawString(font, ellipsize(font, t.subtitle, right - textX - TOAST_PAD), textX, subY, subColor, false);
        }

        // Bottom timer bar (drains over the hold time)
        long elapsed = System.currentTimeMillis() - t.spawnTimeMs;
        float progress = Math.clamp(1f - (float) elapsed / Math.max(1, holdTimeMs), 0f, 1f);
        if (progress > 0f && !t.fading) {
            int barW = (int) ((TOAST_WIDTH - ACCENT_W - CORNER) * progress);
            int barColor = (a * 0x80 / 0xFF) << 24 | accent;
            graphics.fill(left + ACCENT_W, bottom - 1, left + ACCENT_W + barW, bottom, barColor);
        }
    }

    private static String ellipsize(Font font, String text, int maxWidth) {
        if (text == null) return "";
        if (maxWidth <= 0 || font.width(text) <= maxWidth) return text;
        String ell = "…";
        int ellW = font.width(ell);
        StringBuilder sb = new StringBuilder();
        int w = 0;
        for (int i = 0; i < text.length(); i++) {
            int cw = font.width(String.valueOf(text.charAt(i)));
            if (w + cw + ellW > maxWidth) break;
            sb.append(text.charAt(i));
            w += cw;
        }
        return sb.append(ell).toString();
    }

    // ─── Animation ───

    private void animateToasts(long now) {
        Iterator<Toast> it = activeToasts.iterator();
        while (it.hasNext()) {
            Toast t = it.next();
            long elapsed = now - t.spawnTimeMs;

            // Smooth slide-in: exponential approach toward 1 (frame-rate tolerant).
            if (t.slideProgress < 1f) {
                t.slideProgress += (1f - t.slideProgress) * SLIDE_SPEED;
                if (t.slideProgress > 0.999f) t.slideProgress = 1f;
            }

            // Start fading after hold time
            if (elapsed > holdTimeMs && !t.fading) t.fading = true;

            // Smooth fade-out toward 0
            if (t.fading) {
                t.fadeProgress -= t.fadeProgress * FADE_SPEED + 0.01f;
                if (t.fadeProgress < 0f) t.fadeProgress = 0f;
            }

            if (t.fadeProgress <= 0f) it.remove();
        }
    }

    // ─── Inventory checks ───

    private void checkInventory(Minecraft mc, long now) {
        if (mc.player == null) return;

        // Armor durability — uses the actual worn item (elytra, turtle helmet, etc.)
        EquipmentSlot[] slots = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
        NotifKind[] slotKinds = { NotifKind.ARMOR_HEAD, NotifKind.ARMOR_CHEST, NotifKind.ARMOR_LEGS, NotifKind.ARMOR_FEET };
        for (int s = 0; s < slots.length; s++) {
            ItemStack worn = mc.player.getItemBySlot(slots[s]);
            if (worn.isEmpty() || worn.getMaxDamage() <= 0) continue;
            int durPercent = (int) (100.0 * (worn.getMaxDamage() - worn.getDamageValue()) / worn.getMaxDamage());
            if (durPercent <= armorThreshold && armorThreshold > 0) {
                String name = itemName(worn);
                pushToast(name, durPercent + "% durability", worn.copy(), slotKinds[s], 0xFFFF5555, now);
            }
        }

        // Supply counts — title is the real item name, subtitle shows the count.
        checkSupply(mc, Items.OBSIDIAN, obsidianThreshold, NotifKind.OBSIDIAN, 0xFFB388FF, now);
        checkSupply(mc, Items.ENDER_PEARL, pearlThreshold, NotifKind.PEARL, 0xFF55CCFF, now);
        checkSupply(mc, Items.EXPERIENCE_BOTTLE, xpThreshold, NotifKind.XP, 0xFF7CFF6B, now);
        checkSupply(mc, Items.END_CRYSTAL, crystalThreshold, NotifKind.CRYSTAL, 0xFFFF6BD6, now);
        checkSupply(mc, Items.TOTEM_OF_UNDYING, totemThreshold, NotifKind.TOTEM, 0xFFFFD93B, now);
        checkSupply(mc, Items.ENCHANTED_GOLDEN_APPLE, gappleThreshold, NotifKind.GAPPLE, 0xFFFFB347, now);
    }

    private void checkSupply(Minecraft mc, net.minecraft.world.item.Item item, int threshold,
                             NotifKind kind, int color, long now) {
        if (threshold <= 0) return;
        int count = countItem(mc, item);
        if (count > threshold) return;
        ItemStack stack = new ItemStack(item);
        String sub = count == 0 ? "Out!" : "x" + count + " left";
        pushToast(itemName(stack), sub, stack, kind, color, now);
    }

    private static String itemName(ItemStack stack) {
        try {
            return stack.getHoverName().getString();
        } catch (Exception e) {
            return stack.getItem().toString();
        }
    }

    private void pushToast(String title, String subtitle, ItemStack stack, NotifKind kind, int color, long now) {
        // Per-kind cooldown
        int idx = kind.ordinal();
        if (now - kindCooldowns[idx] < TYPE_COOLDOWN_MS) return;

        // Don't duplicate an active (non-fading) toast of the same kind
        for (Toast t : activeToasts) {
            if (t.kind == kind && !t.fading) return;
        }

        kindCooldowns[idx] = now;
        activeToasts.add(new Toast(title, subtitle, stack, kind, color));

        // Cap active count
        while (activeToasts.size() > maxToasts * 2) {
            activeToasts.remove(0);
        }
    }

    private int countItem(Minecraft mc, net.minecraft.world.item.Item item) {
        int count = 0;
        for (int i = 0; i < mc.player.getInventory().getContainerSize(); i++) {
            ItemStack stack = mc.player.getInventory().getItem(i);
            if (stack.is(item)) count += stack.getCount();
        }
        // Include offhand
        if (mc.player.getOffhandItem().is(item)) count += mc.player.getOffhandItem().getCount();
        return count;
    }

    /** Push an external notification from other modules. */
    public static void notify(String title, String subtitle, ItemStack stack, int color) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        var mgr = me.hackware.client.screen.clickgui.hud.HudManager.get();
        for (var el : mgr.getElements()) {
            if (el instanceof NotificationsHud nh) {
                nh.activeToasts.add(new Toast(title, subtitle,
                        stack == null ? ItemStack.EMPTY : stack, NotifKind.CUSTOM, color));
                break;
            }
        }
    }
}
