package me.hackware.client.screen.clickgui.tabs;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static me.hackware.client.screen.clickgui.GuiConstants.*;
import static me.hackware.client.screen.clickgui.GuiUtils.animateToward;
import static me.hackware.client.screen.clickgui.GuiUtils.animateTowardTimed;
import static me.hackware.client.screen.clickgui.GuiUtils.applyAlpha;
import static me.hackware.client.screen.clickgui.GuiUtils.easeInOutCubic;

/**
 * Tab bar rendering, animation and input handling for ClickGUI.
 */
public final class TabBarSystem {
    private static Integer pendingIndicatorFromTabId;
    private static Integer pendingIndicatorToTabId;

    @FunctionalInterface
    public interface TabClickHandler {
        boolean onClick(ClickGUIScreen screen);
    }

    public record RegisteredTab(int id, String label, boolean hideBarWhenActive, TabClickHandler onClick) {}

    private static final List<RegisteredTab> REGISTERED_TABS = new ArrayList<>();

    private TabBarSystem() {}

    public static void registerTab(int id, String label, boolean hideBarWhenActive, TabClickHandler onClick) {
        if (label == null || label.isEmpty()) return;
        if (hasTab(id)) return;
        REGISTERED_TABS.add(new RegisteredTab(id, label, hideBarWhenActive, onClick));
    }

    public static void clearTabs() {
        REGISTERED_TABS.clear();
    }

    public static void clearIndicatorTransition() {
        pendingIndicatorFromTabId = null;
        pendingIndicatorToTabId = null;
    }

    public static List<RegisteredTab> getTabs() {
        return Collections.unmodifiableList(REGISTERED_TABS);
    }

    public static boolean hasTab(int id) {
        return findTabById(id) != null;
    }

    public static int getFirstTabIdOr(int fallbackId) {
        return REGISTERED_TABS.isEmpty() ? fallbackId : REGISTERED_TABS.get(0).id();
    }

    public static boolean activateTab(ClickGUIScreen screen, int tabId) {
        RegisteredTab tab = findTabById(tabId);
        if (tab == null) {
            screen.activeTab = getFirstTabIdOr(TAB_MODULES);
            return false;
        }

        // Flush HUD state when leaving the HUD editor tab
        if (screen.activeTab == TAB_HUD_EDITOR && tabId != TAB_HUD_EDITOR && screen.hudEditorTab != null) {
            screen.hudEditorTab.flushState();
        }

        if (screen.activeTab != tabId && (pendingIndicatorToTabId == null || pendingIndicatorToTabId != tabId)) {
            prepareIndicatorTransition(screen.activeTab, tabId);
        }

        if (tab.onClick() != null && tab.onClick().onClick(screen)) {
            return true;
        }

        screen.activeTab = tab.id();
        return false;
    }

    private static RegisteredTab findTabById(int id) {
        for (RegisteredTab tab : REGISTERED_TABS) {
            if (tab.id() == id) return tab;
        }
        return null;
    }

    public static void prepareIndicatorTransition(int fromTabId, int toTabId) {
        if (fromTabId == toTabId) return;
        pendingIndicatorFromTabId = fromTabId;
        pendingIndicatorToTabId = toTabId;
    }

    public static Integer consumeIndicatorSeedTabId(int activeTabId) {
        if (pendingIndicatorToTabId == null || pendingIndicatorFromTabId == null) return null;
        if (pendingIndicatorToTabId != activeTabId) return null;

        Integer seed = pendingIndicatorFromTabId;
        pendingIndicatorFromTabId = null;
        pendingIndicatorToTabId = null;
        return seed;
    }

    public static void updateProgress(ClickGUIScreen screen, int mouseY, float deltaMs) {
        RegisteredTab active = findTabById(screen.activeTab);
        boolean shouldHide = active != null && active.hideBarWhenActive();
        int tabBarHeight = getTabBarHeight(screen.getMinecraft());
        boolean mouseInBar = mouseY >= 0 && mouseY < Math.round(tabBarHeight * easeInOutCubic(screen.tabBarProgress));
        float tabTarget = shouldHide && mouseY > TAB_BAR_REVEAL_ZONE && !mouseInBar ? 0f : 1f;
        float tabSpeed = (screen.animationsEnabled && screen.animationDurationMs > 0 && deltaMs > 0)
                ? deltaMs / (float) screen.animationDurationMs : -1f;
        screen.tabBarProgress = animateToward(screen.tabBarProgress, tabTarget, tabSpeed);
    }

    public static void render(ClickGUIScreen screen, GuiGraphics graphics, int hoverX, int hoverY) {
        if (screen.tabBarProgress <= 0.001f) return;
        var font = screen.getFont();
        float tabScale = getFixedUiScale(screen.getMinecraft());
        int logicalScreenWidth = Math.max(1, Mth.ceil(screen.getScreenWidth() / tabScale));
        int logicalHoverX = Mth.floor(hoverX / tabScale);
        int logicalHoverY = Mth.floor(hoverY / tabScale);
        boolean showSettingsIcon = false;
        TabBarLayout layout = getLayout(font, logicalScreenWidth, showSettingsIcon);

        float tabEased = easeInOutCubic(screen.tabBarProgress);
        int tabSlideOffset = -Math.round(TAB_HEIGHT * (1f - tabEased));
        float tabOpacity = tabEased;

        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(tabScale, tabScale);

        graphics.fill(layout.left(), tabSlideOffset, layout.right(), tabSlideOffset + TAB_HEIGHT, applyAlpha(TAB_BAR_BG, tabOpacity));

        int activeLeft = -1;
        int activeRight = -1;
        int tabX = layout.tabsStartX();
        for (RegisteredTab tab : REGISTERED_TABS) {
            int tabWidth = font.width(tab.label()) + TAB_PADDING_H * 2;
            boolean isActive = tab.id() == screen.activeTab;
            boolean isHovered = screen.tabBarProgress >= 0.99f
                    && logicalHoverX >= tabX && logicalHoverX < tabX + tabWidth
                    && logicalHoverY >= 0 && logicalHoverY < TAB_HEIGHT;

            if (isHovered) {
                graphics.fill(tabX, tabSlideOffset, tabX + tabWidth, tabSlideOffset + TAB_HEIGHT, applyAlpha(TAB_HOVER_BG, tabOpacity));
            }
            if (isActive) {
                activeLeft = tabX;
                activeRight = tabX + tabWidth;
            }

            int textColor = isActive ? TEXT_WHITE : TEXT_GRAY;
            int textY = tabSlideOffset + (TAB_HEIGHT - font.lineHeight) / 2 + 1;
            graphics.drawString(font, tab.label(), tabX + TAB_PADDING_H, textY, applyAlpha(textColor, tabOpacity), true);

            tabX += tabWidth;
        }

        if (activeLeft >= 0 && activeRight > activeLeft) {
            if (screen.snapTabIndicatorOnNextRender) {
                screen.tabIndicatorLeft = activeLeft;
                screen.tabIndicatorRight = activeRight;
                screen.snapTabIndicatorOnNextRender = false;
                clearIndicatorTransition();
            }
            Integer seedTabId = screen.tabIndicatorLeft < 0f || screen.tabIndicatorRight < 0f
                    ? consumeIndicatorSeedTabId(screen.activeTab)
                    : null;
            if (screen.tabIndicatorLeft < 0f || screen.tabIndicatorRight < 0f) {
                int[] seedBounds = seedTabId != null ? getTabBounds(font, logicalScreenWidth, seedTabId, showSettingsIcon) : null;
                screen.tabIndicatorLeft = seedBounds != null ? seedBounds[0] : activeLeft;
                screen.tabIndicatorRight = seedBounds != null ? seedBounds[1] : activeRight;
            } else {
                float durationMs = screen.animationsEnabled ? Math.max(1, screen.animationDurationMs) : 0f;
                screen.tabIndicatorLeft = animateTowardTimed(screen.tabIndicatorLeft, activeLeft, screen.frameDeltaMs, durationMs);
                screen.tabIndicatorRight = animateTowardTimed(screen.tabIndicatorRight, activeRight, screen.frameDeltaMs, durationMs);
            }

            int indicatorLeft = Math.round(screen.tabIndicatorLeft);
            int indicatorRight = Math.round(screen.tabIndicatorRight);
            if (indicatorRight > indicatorLeft) {
                graphics.fill(indicatorLeft, tabSlideOffset + TAB_HEIGHT - 1, indicatorRight, tabSlideOffset + TAB_HEIGHT,
                        applyAlpha(TAB_ACCENT, tabOpacity));
            }
        }

        pose.popMatrix();
    }

    public static boolean handleClick(ClickGUIScreen screen, double mouseX, double mouseY, int button) {
        float tabScale = getFixedUiScale(screen.getMinecraft());
        double logicalMouseX = mouseX / tabScale;
        double logicalMouseY = mouseY / tabScale;
        if (button != 0 || screen.tabBarProgress < 0.99f || logicalMouseY < 0 || logicalMouseY >= TAB_HEIGHT) return false;
        var font = screen.getFont();
        int logicalScreenWidth = Math.max(1, Mth.ceil(screen.getScreenWidth() / tabScale));
        boolean showSettingsIcon = false;
        TabBarLayout layout = getLayout(font, logicalScreenWidth, showSettingsIcon);

        int tabX = layout.tabsStartX();
        for (RegisteredTab tab : REGISTERED_TABS) {
            int tabWidth = font.width(tab.label()) + TAB_PADDING_H * 2;
            if (logicalMouseX >= tabX && logicalMouseX < tabX + tabWidth) {
                activateTab(screen, tab.id());
                return true;
            }
            tabX += tabWidth;
        }
        return false;
    }

    public static int getTotalTabsWidth(net.minecraft.client.gui.Font font) {
        int totalWidth = 0;
        for (RegisteredTab tab : REGISTERED_TABS) {
            totalWidth += font.width(tab.label()) + TAB_PADDING_H * 2;
        }
        return totalWidth;
    }

    public static int getCenteredTabStartX(net.minecraft.client.gui.Font font, int logicalScreenWidth) {
        return Math.max(0, (logicalScreenWidth - getTotalTabsWidth(font)) / 2);
    }

    public static int[] getTabBounds(net.minecraft.client.gui.Font font, int logicalScreenWidth, int tabId, boolean includeSettingsIcon) {
        TabBarLayout layout = getLayout(font, logicalScreenWidth, includeSettingsIcon);
        int tabX = layout.tabsStartX();
        for (RegisteredTab tab : REGISTERED_TABS) {
            int tabWidth = font.width(tab.label()) + TAB_PADDING_H * 2;
            if (tab.id() == tabId) {
                return new int[]{tabX, tabX + tabWidth};
            }
            tabX += tabWidth;
        }
        return null;
    }

    private static TabBarLayout getLayout(net.minecraft.client.gui.Font font, int logicalScreenWidth, boolean includeSettingsIcon) {
        int tabsWidth = getTotalTabsWidth(font);
        int totalWidth = tabsWidth;

        int left = Math.max(0, (logicalScreenWidth - totalWidth) / 2);
        int tabsStartX = left;
        int iconX = -1;
        return new TabBarLayout(left, left + totalWidth, tabsStartX, iconX);
    }

    private record TabBarLayout(int left, int right, int tabsStartX, int iconX) {}
}
