package me.hackware.client.screen.clickgui.client;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.config.ConfigManager;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

import static me.hackware.client.screen.clickgui.GuiConstants.*;

/**
 * Client settings tab rendering and interaction.
 */
public class ClientTab {

    private static final int PAGE_PAD = 16;
    private static final int GAP = 10;
    private static final int HERO_H = 50;
    private static final int CARD_PAD = 11;
    private static final int CARD_HEADER_H = 32;
    private static final int ROW_H = 26;
    private static final int SPOTLIGHT_CARD_H = 98;
    private static final int ANIMATION_CARD_H = 124;
    private static final int CLICKGUI_CARD_H = 98;
    private static final int MIN_COLUMN_W = 250;
    private static final int VALUE_W = 48;
    private static final int SLIDER_LABEL_W = 106;

    private static final int PAGE_BG = 0x26000000;
    private static final int CARD_BG = 0xE00E0E14;
    private static final int CARD_BG_SOFT = 0xB814141C;
    private static final int CARD_SHADOW = 0x65000000;
    private static final int BORDER = 0xFF332632;
    private static final int BORDER_SOFT = 0x553C3440;
    private static final int ACCENT_DIM = 0x66FF0080;
    private static final int ACCENT_SOFT = 0x25FF0080;
    private static final int ROW_HOVER = 0x20FFFFFF;
    private static final int TRACK_BG = 0xFF2A2630;
    private static final int KNOB_BG = 0xFFEFE8F0;
    private static final int TOGGLE_OFF = 0xFF2A2A32;
    private static final int TOGGLE_ON = 0xFFFF0080;
    private static final int TEXT_DIM = 0xFF77717A;
    private static final int TEXT_SOFT = 0xFFBBB4BE;
    private static final int GREEN = 0xFF44FF88;

    public final ClickGUIScreen screen;
    public int clientDraggingSliderRow = -1;

    private record Rect(int x, int y, int w, int h) {
        boolean contains(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    private record Layout(int left, int top, int right, int width, boolean twoColumns,
                          int colW, int spotlightX, int spotlightY,
                          int animationX, int animationY, int clickguiX, int clickguiY,
                          int clickguiW) {}

    public ClientTab(ClickGUIScreen screen) {
        this.screen = screen;
    }

    public void render(GuiGraphics graphics, int mouseX, int mouseY) {
        Font font = screen.getFont();
        Layout l = layout();
        graphics.fill(0, screen.getTabBarHeight(), screen.getScreenWidth(), screen.getScreenHeight(), PAGE_BG);

        renderHero(graphics, font, l);
        renderSpotlightCard(graphics, font, l, mouseX, mouseY);
        renderAnimationCard(graphics, font, l, mouseX, mouseY);
        renderClickGuiCard(graphics, font, l, mouseX, mouseY);
    }

    private void renderHero(GuiGraphics graphics, Font font, Layout l) {
        drawCard(graphics, l.left(), l.top(), l.width(), HERO_H, false);
        graphics.fill(l.left(), l.top(), l.left() + 3, l.top() + HERO_H, TAB_ACCENT);
        graphics.drawString(font, "Client Settings", l.left() + CARD_PAD, l.top() + 9, TEXT_WHITE, false);
        graphics.drawString(font, "placeholder for something interesting",
                l.left() + CARD_PAD, l.top() + 24, TEXT_SOFT, false);

        int x = l.right() - CARD_PAD;
        x = renderMetricPill(graphics, font, x, l.top() + 14, "Scale", String.format("%.1fx", screen.clickguiScale));
        x = renderMetricPill(graphics, font, x - 6, l.top() + 14, "Motion", screen.animationsEnabled ? "ON" : "OFF");
        renderMetricPill(graphics, font, x - 6, l.top() + 14, "Spotlight", screen.spotlightEnabled ? "ON" : "OFF");
    }

    private void renderSpotlightCard(GuiGraphics graphics, Font font, Layout l, int mouseX, int mouseY) {
        drawSettingsCard(graphics, font, l.spotlightX(), l.spotlightY(), l.colW(), SPOTLIGHT_CARD_H,
                "Spotlight", "Dims the world around the active panel focus.");
        drawToggleRow(graphics, font, 0, "Enabled", "Focus dimming overlay", screen.spotlightEnabled, mouseX, mouseY);
        drawSliderRow(graphics, font, 1, "Duration", "Fade time", screen.spotlightDurationMs / 500.0,
                screen.spotlightDurationMs + "ms", mouseX, mouseY);
    }

    private void renderAnimationCard(GuiGraphics graphics, Font font, Layout l, int mouseX, int mouseY) {
        drawSettingsCard(graphics, font, l.animationX(), l.animationY(), l.colW(), ANIMATION_CARD_H,
                "Animations", "Controls GUI easing and scroll smoothing.");
        drawToggleRow(graphics, font, 2, "Enabled", "Panel and setting transitions", screen.animationsEnabled, mouseX, mouseY);
        drawSliderRow(graphics, font, 3, "Duration", "Animation response", screen.animationDurationMs / 500.0,
                screen.animationDurationMs + "ms", mouseX, mouseY);
        drawToggleRow(graphics, font, 4, "Smooth Scroll", "Interpolates mouse-wheel movement", screen.smoothScrollEnabled, mouseX, mouseY);
    }

    private void renderClickGuiCard(GuiGraphics graphics, Font font, Layout l, int mouseX, int mouseY) {
        drawSettingsCard(graphics, font, l.clickguiX(), l.clickguiY(), l.clickguiW(), CLICKGUI_CARD_H,
                "ClickGUI", "Scale the module panel workspace independent of Minecraft GUI scale.");
        drawSliderRow(graphics, font, 5, "Scale", "Panel zoom", (screen.clickguiScale - 1.0) / 3.0,
                String.format("%.1fx", screen.clickguiScale), mouseX, mouseY);

        Rect row = rowBounds(5);
        int hintY = row.y() + ROW_H + 8;
        graphics.drawString(font, "Tip: use Right Shift to return to Modules.", row.x(), hintY, TEXT_DIM, false);
    }

    private void drawSettingsCard(GuiGraphics graphics, Font font, int x, int y, int w, int h,
                                  String title, String subtitle) {
        drawCard(graphics, x, y, w, h, false);
        graphics.drawString(font, title, x + CARD_PAD, y + 8, TEXT_WHITE, false);
        graphics.drawString(font, subtitle, x + CARD_PAD, y + 21, TEXT_DIM, false);
        graphics.fill(x + CARD_PAD, y + CARD_HEADER_H, x + w - CARD_PAD, y + CARD_HEADER_H + 1, BORDER_SOFT);
    }

    private void drawToggleRow(GuiGraphics graphics, Font font, int row, String label, String hint,
                               boolean enabled, int mouseX, int mouseY) {
        Rect r = rowBounds(row);
        boolean hovered = r.contains(mouseX, mouseY);
        if (hovered) graphics.fill(r.x(), r.y(), r.x() + r.w(), r.y() + r.h(), ROW_HOVER);

        int labelY = r.y() + 3;
        graphics.drawString(font, label, r.x(), labelY, hovered ? TEXT_WHITE : TEXT_SOFT, false);
        graphics.drawString(font, screen.ellipsize(hint, r.w() - 38), r.x(), labelY + 11, TEXT_DIM, false);

        int toggleW = 28;
        int toggleH = 12;
        int tx = r.x() + r.w() - toggleW;
        int ty = r.y() + (r.h() - toggleH) / 2;
        graphics.fill(tx, ty, tx + toggleW, ty + toggleH, enabled ? TOGGLE_ON : TOGGLE_OFF);
        border(graphics, tx, ty, toggleW, toggleH, enabled ? TAB_ACCENT : BORDER_SOFT);
        int knobX = enabled ? tx + toggleW - 10 : tx + 2;
        graphics.fill(knobX, ty + 2, knobX + 8, ty + toggleH - 2, enabled ? TEXT_WHITE : TEXT_DIM);
    }

    private void drawSliderRow(GuiGraphics graphics, Font font, int row, String label, String hint,
                               double ratio, String value, int mouseX, int mouseY) {
        Rect r = rowBounds(row);
        Rect slider = sliderBounds(row);
        boolean hovered = r.contains(mouseX, mouseY);
        if (hovered) graphics.fill(r.x(), r.y(), r.x() + r.w(), r.y() + r.h(), ROW_HOVER);

        int labelY = r.y() + 3;
        graphics.drawString(font, label, r.x(), labelY, hovered ? TEXT_WHITE : TEXT_SOFT, false);
        graphics.drawString(font, screen.ellipsize(hint, slider.x() - r.x() - 6), r.x(), labelY + 11, TEXT_DIM, false);

        int sy = slider.y() + slider.h() / 2 - 1;
        graphics.fill(slider.x(), sy, slider.x() + slider.w(), sy + 2, TRACK_BG);
        int fillW = (int) (Mth.clamp(ratio, 0.0, 1.0) * slider.w());
        graphics.fill(slider.x(), sy, slider.x() + fillW, sy + 2, TAB_ACCENT);
        int knobX = slider.x() + fillW - 3;
        graphics.fill(knobX, sy - 3, knobX + 6, sy + 5, KNOB_BG);

        int valW = font.width(value);
        graphics.drawString(font, value, r.x() + r.w() - valW, labelY, TEXT_DIM, false);
    }

    public int rowAt(double mouseX, double mouseY) {
        for (int row = 0; row <= 5; row++) {
            Rect bounds = rowBounds(row);
            if (bounds.contains(mouseX, mouseY)) return row;
        }
        return -1;
    }

    public void handleClick(double mouseX, double mouseY, int button) {
        int row = rowAt(mouseX, mouseY);
        if (button != 0) return;
        if (row == 0) {
            screen.spotlightEnabled = !screen.spotlightEnabled;
            ConfigManager.get().setClientSetting("spotlight", screen.spotlightEnabled);
            ConfigManager.get().saveClientSettings();
        } else if (row == 1) {
            updateSpotlightSlider(mouseX);
        } else if (row == 2) {
            screen.animationsEnabled = !screen.animationsEnabled;
            ConfigManager.get().setClientSetting("animations", screen.animationsEnabled);
            ConfigManager.get().saveClientSettings();
        } else if (row == 3) {
            updateAnimationSlider(mouseX);
        } else if (row == 4) {
            screen.smoothScrollEnabled = !screen.smoothScrollEnabled;
            ConfigManager.get().setClientSetting("smooth-scroll", screen.smoothScrollEnabled);
            ConfigManager.get().saveClientSettings();
        } else if (row == 5) {
            updateClickguiScaleSlider(mouseX);
        }
    }

    public void updateSpotlightSlider(double mouseX) {
        double ratio = sliderRatio(1, mouseX);
        screen.spotlightDurationMs = (int) Math.round(ratio * 500);
        ConfigManager.get().setClientSetting("spotlight-duration", screen.spotlightDurationMs);
        ConfigManager.get().saveClientSettings();
    }

    public void updateAnimationSlider(double mouseX) {
        double ratio = sliderRatio(3, mouseX);
        screen.animationDurationMs = (int) Math.round(ratio * 500);
        ConfigManager.get().setClientSetting("animation-duration", screen.animationDurationMs);
        ConfigManager.get().saveClientSettings();
    }

    public void updateClickguiScaleSlider(double mouseX) {
        double ratio = sliderRatio(5, mouseX);
        float raw = (float) (ratio * 3.0 + 1.0);
        screen.clickguiScale = Math.round(raw * 2) / 2.0f;
        ConfigManager.get().setClientSetting("clickgui-scale", screen.clickguiScale);
        ConfigManager.get().saveClientSettings();
    }

    private double sliderRatio(int row, double mouseX) {
        Rect slider = sliderBounds(row);
        return Mth.clamp((mouseX - slider.x()) / Math.max(1.0, slider.w()), 0.0, 1.0);
    }

    private Layout layout() {
        int left = PAGE_PAD;
        int top = screen.getTabBarHeight() + PAGE_PAD;
        int right = screen.getScreenWidth() - PAGE_PAD;
        int width = Math.max(300, right - left);
        boolean twoColumns = width >= MIN_COLUMN_W * 2 + GAP;
        int colW = twoColumns ? (width - GAP) / 2 : width;
        int cardsTop = top + HERO_H + GAP;

        int spotlightX = left;
        int spotlightY = cardsTop;
        int animationX = twoColumns ? left + colW + GAP : left;
        int animationY = twoColumns ? cardsTop : spotlightY + SPOTLIGHT_CARD_H + GAP;
        int clickguiX = left;
        int clickguiY = twoColumns
                ? cardsTop + Math.max(SPOTLIGHT_CARD_H, ANIMATION_CARD_H) + GAP
                : animationY + ANIMATION_CARD_H + GAP;
        int clickguiW = twoColumns ? width : colW;

        return new Layout(left, top, right, width, twoColumns, colW,
                spotlightX, spotlightY, animationX, animationY, clickguiX, clickguiY, clickguiW);
    }

    private Rect rowBounds(int row) {
        Layout l = layout();
        return switch (row) {
            case 0 -> rowRect(l.spotlightX(), l.spotlightY(), l.colW(), 0);
            case 1 -> rowRect(l.spotlightX(), l.spotlightY(), l.colW(), 1);
            case 2 -> rowRect(l.animationX(), l.animationY(), l.colW(), 0);
            case 3 -> rowRect(l.animationX(), l.animationY(), l.colW(), 1);
            case 4 -> rowRect(l.animationX(), l.animationY(), l.colW(), 2);
            case 5 -> rowRect(l.clickguiX(), l.clickguiY(), l.clickguiW(), 0);
            default -> new Rect(0, 0, 0, 0);
        };
    }

    private Rect rowRect(int cardX, int cardY, int cardW, int rowIndex) {
        return new Rect(cardX + CARD_PAD, cardY + CARD_HEADER_H + 8 + rowIndex * ROW_H,
                cardW - CARD_PAD * 2, ROW_H);
    }

    private Rect sliderBounds(int row) {
        Rect r = rowBounds(row);
        int x = r.x() + SLIDER_LABEL_W;
        int w = Math.max(40, r.w() - SLIDER_LABEL_W - VALUE_W - 8);
        return new Rect(x, r.y(), w, r.h());
    }

    private int renderMetricPill(GuiGraphics graphics, Font font, int right, int y, String label, String value) {
        String text = label + " " + value;
        int w = font.width(text) + 14;
        int x = right - w;
        graphics.fill(x, y, x + w, y + 18, 0xE018141C);
        border(graphics, x, y, w, 18, BORDER_SOFT);
        graphics.drawString(font, label, x + 7, y + 5, TEXT_DIM, false);
        graphics.drawString(font, value, x + 7 + font.width(label + " "), y + 5,
                value.equals("ON") ? GREEN : TEXT_SOFT, false);
        return x;
    }

    private void drawCard(GuiGraphics graphics, int x, int y, int w, int h, boolean subtle) {
        graphics.fill(x + 3, y + 4, x + w + 3, y + h + 4, CARD_SHADOW);
        graphics.fill(x, y, x + w, y + h, subtle ? CARD_BG_SOFT : CARD_BG);
        border(graphics, x, y, w, h, BORDER);
        graphics.fill(x + 1, y + 1, x + w - 1, y + 2, subtle ? BORDER_SOFT : ACCENT_SOFT);
    }

    private void border(GuiGraphics graphics, int x, int y, int w, int h, int color) {
        graphics.fill(x, y, x + w, y + 1, color);
        graphics.fill(x, y + h - 1, x + w, y + h, color);
        graphics.fill(x, y, x + 1, y + h, color);
        graphics.fill(x + w - 1, y, x + w, y + h, color);
    }
}