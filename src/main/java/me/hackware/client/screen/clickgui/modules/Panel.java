package me.hackware.client.screen.clickgui.modules;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.Setting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static me.hackware.client.screen.clickgui.GuiConstants.*;
import static me.hackware.client.screen.clickgui.GuiUtils.*;

/**
 * Panel — one per category, draggable, collapsible.
 */
public class Panel {

    public final ClickGUIScreen screen;
    public final Category category;
    public final List<ModuleEntry> entries;
    public int x, y;
    /** The user's intended (unclamped) position — updated only when the user drags. */
    public int intendedX, intendedY;
    public boolean expanded = true;
    float panelExpandProgress = 1f;
    int scrollOffset = 0;
    float smoothScrollOffset = 0f;

    public Panel(ClickGUIScreen screen, Category category, List<Module> modules, int x, int y) {
        this.screen = screen;
        this.category = category;
        this.x = x;
        this.y = y;
        this.intendedX = x;
        this.intendedY = y;
        this.entries = new ArrayList<>();
        for (Module m : modules) {
            entries.add(new ModuleEntry(screen, m, category));
        }
    }

    /** Full body content height (all entries, unadjusted by animation). */
    private int getFullBodyHeight() {
        int h = 0;
        for (ModuleEntry entry : entries) {
            h += entry.getTotalHeight();
        }
        return h;
    }

    int getTotalHeight() {
        int bodyH = getFullBodyHeight();
        float eased = easeInOutCubic(panelExpandProgress);
        return HEADER_HEIGHT + Math.round(bodyH * eased);
    }

    /** Max Y the body content is allowed to reach (screen bottom, in virtual coords relative to tab bar). */
    private int getMaxVisibleBottom() {
        return (int)((screen.height - screen.getTabBarHeight()) / screen.getPanelScale());
    }

    /** Maximum scroll offset (0 = no scrolling needed). */
    private int getMaxScroll() {
        if (panelExpandProgress < 1f) return 0;
        int bodyTop = y + HEADER_HEIGHT;
        int visibleBody = getMaxVisibleBottom() - bodyTop;
        if (visibleBody <= 0) return 0;
        int bodyContent = getTotalHeight() - HEADER_HEIGHT;
        return Math.max(0, bodyContent - visibleBody);
    }

    /** Height the panel actually occupies on screen (clamped by bottom margin). */
    private int getVisibleHeight() {
        if (panelExpandProgress <= 0f) return HEADER_HEIGHT;
        int maxBottom = getMaxVisibleBottom();
        int totalBottom = y + getTotalHeight();
        return Math.max(HEADER_HEIGHT, Math.min(totalBottom, maxBottom) - y);
    }

    public int getVisibleHeightForEffects() {
        return getVisibleHeight();
    }

    public void scrollToEntry(ModuleEntry target) {
        scrollToEntry(target, 0);
    }

    public void scrollToEntry(ModuleEntry target, int entryOffset) {
        expanded = true;
        panelExpandProgress = 1f;
        int targetY = 0;
        for (ModuleEntry entry : entries) {
            if (entry == target) break;
            targetY += entry.getTotalHeight();
        }
        targetY += Math.max(0, entryOffset);
        int maxScroll = getMaxScroll();
        int bodyVisible = Math.max(0, getMaxVisibleBottom() - (y + HEADER_HEIGHT));
        int centered = targetY - Math.max(0, (bodyVisible - SETTING_HEIGHT) / 2);
        scrollOffset = Mth.clamp(centered, 0, maxScroll);
        smoothScrollOffset = scrollOffset;
    }

    boolean isInBounds(double mx, double my) {
        return mx >= x && mx <= x + PANEL_WIDTH
                && my >= y && my <= y + getVisibleHeight();
    }

    /** Quick check: does this panel have any focused (hovered) entry for spotlight purposes? */
    public boolean hasFocusedEntry(int mouseX, int mouseY) {
        if (panelExpandProgress < 1f) return false;
        int bodyTop = y + HEADER_HEIGHT;
        int bodyBottom = Math.min(y + getTotalHeight(), getMaxVisibleBottom());
        if (bodyBottom <= bodyTop) return false;
        int maxScroll = getMaxScroll();
        boolean hasScrollbar = maxScroll > 0;
        int scrollbarWidth = 2;
        int contentRight = hasScrollbar ? x + PANEL_WIDTH - scrollbarWidth : x + PANEL_WIDTH;
        int cw = contentRight - x;
        int dScroll = Math.round(smoothScrollOffset);

        // Check sticky header first
        if (mouseX >= x && mouseX <= x + cw) {
            int scy = bodyTop - dScroll;
            for (ModuleEntry entry : entries) {
                int entryH = entry.getTotalHeight();
                if (entry.expandProgress >= 1f && scy < bodyTop && scy + entryH > bodyTop) {
                    int stickyY = Math.min(bodyTop, scy + entryH - MODULE_HEIGHT);
                    int visibleTop = Math.max(bodyTop, stickyY);
                    if (mouseY >= visibleTop && mouseY < stickyY + MODULE_HEIGHT) return true;
                    break;
                }
                scy += entryH;
            }
        }

        int scanY = bodyTop - dScroll;
        for (ModuleEntry entry : entries) {
            int entryH = entry.getTotalHeight();
            if (mouseX >= x && mouseX <= x + cw && entry.settingsExpanded) {
                int hdrTop = Math.max(scanY, bodyTop);
                int hdrBot = Math.min(scanY + MODULE_HEIGHT, bodyBottom);
                if (mouseY >= hdrTop && mouseY < hdrBot) return true;
                if (!entry.module.getSettings().isEmpty()) {
                    SettingGroup[] fgResult = {null};
                    boolean[] fgFound = {false};
                    entry.findFocusGroupForHover(
                            mouseX, mouseY, x, scanY + MODULE_HEIGHT,
                            entry.module.getSettings(), bodyTop, bodyBottom,
                            null, fgResult, fgFound);
                    if (fgFound[0]) return true;
                }
                int settingsEndY = scanY + MODULE_HEIGHT + entry.getSettingsHeight(entry.module.getSettings());
                int kbTop = Math.max(settingsEndY, bodyTop);
                int kbBot = Math.min(settingsEndY + SETTING_HEIGHT, bodyBottom);
                if (mouseY >= kbTop && mouseY < kbBot) return true;
                int hfY = settingsEndY + SETTING_HEIGHT;
                int hfTop = Math.max(hfY, bodyTop);
                int hfBot = Math.min(hfY + SETTING_HEIGHT, bodyBottom);
                if (mouseY >= hfTop && mouseY < hfBot) return true;
            }
            scanY += entryH;
        }
        return false;
    }

    // ── Render ──

    private void drawPanelOutlineGlow(GuiGraphics graphics, int left, int top, int right, int bottom) {
        if (!PANEL_OUTLINE_GLOW) return;
        int radius = Math.max(0, PANEL_OUTLINE_GLOW_RADIUS);
        int maxAlpha = Math.max(0, Math.min(0xFF, PANEL_OUTLINE_GLOW_ALPHA));
        if (radius <= 0 || maxAlpha <= 0 || right <= left || bottom <= top) return;

        int rgb = category.getColor() & 0x00FFFFFF;
        for (int i = radius; i >= 1; i--) {
            float t = (radius - i + 1) / (float) radius;
            int alpha = Math.round(maxAlpha * t * t);
            if (alpha <= 0) continue;
            int color = (alpha << 24) | rgb;

            graphics.fill(left - i, top - i, right + i, top, color);       // top glow
            graphics.fill(left - i, bottom, right + i, bottom + i, color); // bottom glow
            graphics.fill(left - i, top, left, bottom, color);             // left glow
            graphics.fill(right, top, right + i, bottom, color);           // right glow
        }
    }

    public void render(GuiGraphics graphics, int mouseX, int mouseY) {
        var font = screen.getFont();

        // Animate panel expand/collapse progress before calculating glow/visible bounds.
        {
            float pTarget = expanded ? 1f : 0f;
            float pAnimMs = screen.animationsEnabled ? (float) screen.animationDurationMs : -1f;
            float pAnimSpeed = (pAnimMs > 0 && screen.frameDeltaMs > 0) ? screen.frameDeltaMs / pAnimMs : -1f;
            panelExpandProgress = animateToward(panelExpandProgress, pTarget, pAnimSpeed);
        }

        // ── Pre-animate all height-affecting entry properties ──
        // This must happen BEFORE visible bounds and scroll clamping are
        // calculated so glow, panel scissor, scroll math, and the render
        // loop all use the same heights. Otherwise the scroll clamp below
        // uses last frame's entry heights (one frame stale) and can leave
        // smoothScrollOffset above the freshly-shrunk maxScroll, which
        // shifts entries up by a few pixels and exposes PANEL_BG at the
        // bottom of the panel.
        float expandAnimMs = screen.animationsEnabled ? (float) screen.animationDurationMs : -1f;
        float expandAnimSpeed = (expandAnimMs > 0 && screen.frameDeltaMs > 0) ? screen.frameDeltaMs / expandAnimMs : -1f;
        for (ModuleEntry entry : entries) {
            float expandTarget = entry.settingsExpanded ? 1f : 0f;
            entry.expandProgress = animateToward(entry.expandProgress, expandTarget, expandAnimSpeed);
            float enabledTarget = entry.module.isEnabled() ? 1f : 0f;
            entry.enabledProgress = animateToward(entry.enabledProgress, enabledTarget, expandAnimSpeed);
            entry.animateGroupProgress(expandAnimSpeed);
            entry.animateEnumColorProgress(expandAnimSpeed);
            entry.animateListRowHeights();
        }

        // Clamp scroll target and animate smooth scrolling. Both
        // scrollOffset and smoothScrollOffset must be clamped to the
        // current maxScroll: if a collapse just shrunk the panel, the
        // smoothed value can be above the new max, and rendering with an
        // out-of-range displayScroll shifts the last module up and
        // exposes a trailing strip of PANEL_BG.
        int currentMaxScroll = Math.max(0, getMaxScroll());
        scrollOffset = Mth.clamp(scrollOffset, 0, currentMaxScroll);
        if (smoothScrollOffset > currentMaxScroll) smoothScrollOffset = currentMaxScroll;
        if (smoothScrollOffset < 0f) smoothScrollOffset = 0f;
        if (screen.smoothScrollEnabled && screen.frameDeltaMs > 0) {
            float diff = scrollOffset - smoothScrollOffset;
            if (Math.abs(diff) < 0.5f) {
                smoothScrollOffset = scrollOffset;
            } else {
                smoothScrollOffset += diff * Math.min(1f, screen.frameDeltaMs / 40f);
            }
        } else {
            smoothScrollOffset = scrollOffset;
        }
        int displayScroll = Math.round(smoothScrollOffset);

        drawPanelOutlineGlow(graphics, x, y, x + PANEL_WIDTH, y + getVisibleHeight());

        // Header bar (always visible, never clipped)
        graphics.fill(x, y, x + PANEL_WIDTH, y + HEADER_HEIGHT, category.getColor());

        // Header text (centered)
        String name = category.getDisplayName();
        int nameWidth = font.width(name);
        int textY = y + (HEADER_HEIGHT - font.lineHeight) / 2 + 1;
        graphics.drawString(font, name, x + (PANEL_WIDTH - nameWidth) / 2, textY, TEXT_WHITE, true);

        // Expand/collapse indicator
        String indicator = expanded ? "-" : "+";
        graphics.drawString(font, indicator, x + PANEL_WIDTH - font.width(">") - 6, textY, 0xC0FFFFFF, true);

        if (panelExpandProgress <= 0f) {
            screen.drawPanelBorder(graphics, x, y, x + PANEL_WIDTH, y + HEADER_HEIGHT, category.getColor());
            return;
        }

        // Calculate visible body region
        int bodyTop = y + HEADER_HEIGHT;
        int bodyBottom = Math.min(y + getTotalHeight(), getMaxVisibleBottom());
        if (bodyBottom <= bodyTop) return;

        // Body background
        graphics.fill(x, bodyTop, x + PANEL_WIDTH, bodyBottom, PANEL_BG);

        // Scrollbar
        int maxScroll = getMaxScroll();
        boolean hasScrollbar = maxScroll > 0;
        int scrollbarWidth = 2;
        int contentRight = hasScrollbar ? x + PANEL_WIDTH - scrollbarWidth : x + PANEL_WIDTH;

        screen.enablePanelScissor(graphics, x, bodyTop, contentRight, bodyBottom);

        // ── Pre-scan for hover focus ──
        int cw = contentRight - x;
        ModuleEntry focusedEntry = null;
        SettingGroup focusedGroup = null;

        // Check sticky header hover first
        if (mouseX >= x && mouseX <= x + cw) {
            int stickyCheckY = bodyTop - displayScroll;
            for (ModuleEntry entry : entries) {
                int entryH = entry.getTotalHeight();
                if (entry.expandProgress >= 1f && stickyCheckY < bodyTop && stickyCheckY + entryH > bodyTop) {
                    int stickyY = Math.min(bodyTop, stickyCheckY + entryH - MODULE_HEIGHT);
                    int visibleTop = Math.max(bodyTop, stickyY);
                    if (mouseY >= visibleTop && mouseY < stickyY + MODULE_HEIGHT) {
                        focusedEntry = entry;
                        focusedGroup = null;
                    }
                    break;
                }
                stickyCheckY += entryH;
            }
        }

        {
            int scanY = bodyTop - displayScroll;
            for (ModuleEntry entry : entries) {
                entry.contentWidth = cw;
                int entryH = entry.getTotalHeight();
                if (focusedEntry == null && mouseX >= x && mouseX <= x + cw && entry.settingsExpanded) {
                    int hdrTop = Math.max(scanY, bodyTop);
                    int hdrBot = Math.min(scanY + MODULE_HEIGHT, bodyBottom);
                    if (mouseY >= hdrTop && mouseY < hdrBot) {
                        focusedEntry = entry;
                        focusedGroup = null;
                    }
                    if (!entry.module.getSettings().isEmpty()) {
                        SettingGroup[] fgResult = {null};
                        boolean[] fgFound = {false};
                        entry.findFocusGroupForHover(
                                mouseX, mouseY, x, scanY + MODULE_HEIGHT,
                                entry.module.getSettings(), bodyTop, bodyBottom,
                                null, fgResult, fgFound);
                        if (fgFound[0]) {
                            focusedEntry = entry;
                            focusedGroup = fgResult[0];
                        }
                    }
                    int settingsEndY = scanY + MODULE_HEIGHT + entry.getSettingsHeight(entry.module.getSettings());
                    int kbTop = Math.max(settingsEndY, bodyTop);
                    int kbBot = Math.min(settingsEndY + SETTING_HEIGHT, bodyBottom);
                    if (mouseY >= kbTop && mouseY < kbBot) {
                        focusedEntry = entry;
                        focusedGroup = null;
                    }
                    int hfY = settingsEndY + SETTING_HEIGHT;
                    int hfTop = Math.max(hfY, bodyTop);
                    int hfBot = Math.min(hfY + SETTING_HEIGHT, bodyBottom);
                    if (mouseY >= hfTop && mouseY < hfBot) {
                        focusedEntry = entry;
                        focusedGroup = null;
                    }
                }
                scanY += entryH;
            }
        }

        boolean searchSpotlightAny = screen.hasSearchSpotlight();
        ModuleEntry searchSpotlightEntry = screen.isSearchSpotlightPanel(this)
                ? screen.getSearchSpotlightEntry()
                : null;
        if (searchSpotlightEntry != null) {
            focusedEntry = searchSpotlightEntry;
            focusedGroup = null;
        }

        // Build set of undimmed settings when a group is focused
        Set<Setting<?>> undimmedSettings = null;
        if (focusedGroup != null) {
            undimmedSettings = new HashSet<>();
            undimmedSettings.add(focusedGroup);
            addAllDescendants(focusedGroup, undimmedSettings);
        }
        float activeSpotlightAlpha = screen.getActiveSpotlightAlpha();
        boolean hasFocus = searchSpotlightAny || (focusedEntry != null && screen.spotlightEnabled && activeSpotlightAlpha > 0f);

        // Module entries (shifted up by scroll offset)
        int currentY = bodyTop - displayScroll;
        float animSpeed = (screen.spotlightDurationMs > 0 && screen.frameDeltaMs > 0)
                ? screen.frameDeltaMs / (float) screen.spotlightDurationMs : -1f;
        for (ModuleEntry entry : entries) {
            boolean isSearchTargetEntry = searchSpotlightEntry == entry;
            float dimTarget = searchSpotlightAny
                    ? (isSearchTargetEntry ? 0f : 1f)
                    : ((hasFocus && entry != focusedEntry) ? 1f : 0f);
            entry.dimAlpha = animateToward(entry.dimAlpha, dimTarget, animSpeed);
            int entryDimColor = entry.dimAlpha > 0.001f
                    ? (Math.round(0x70 * activeSpotlightAlpha * entry.dimAlpha) << 24) : 0;

            SettingGroup entryFocusedGroup = (entry == focusedEntry) ? focusedGroup : null;
            Set<Setting<?>> entryUndimmed = (entry == focusedEntry) ? undimmedSettings : null;
            if (isSearchTargetEntry) {
                entry.animateSearchSpotlightDims(screen.getSearchSpotlightSetting(entry), animSpeed);
            } else {
                entry.animateSettingDims(entryFocusedGroup, entryUndimmed, animSpeed);
            }

            boolean isLast = (entry == entries.get(entries.size() - 1));
            int entryH = entry.getTotalHeight();
            entry.render(graphics, x, currentY, mouseX, mouseY, entryDimColor,
                    entryFocusedGroup, entryUndimmed, isLast);
            currentY += entryH;
        }

        graphics.disableScissor();

        // Sticky expanded module header
        {
            int cy = bodyTop - displayScroll;
            for (ModuleEntry entry : entries) {
                int entryH = entry.getTotalHeight();
                if (entry.expandProgress >= 1f && cy < bodyTop && cy + entryH > bodyTop) {
                    int stickyY = Math.min(bodyTop, cy + entryH - MODULE_HEIGHT);
                    screen.enablePanelScissor(graphics, x, bodyTop, contentRight, bodyBottom);
                    graphics.fill(x, stickyY, contentRight, stickyY + MODULE_HEIGHT, MODULE_BG);
                    float combinedAlpha = Math.max(entry.dimAlpha, entry.headerDimAlpha);
                    int stickyDimColor = combinedAlpha > 0.001f
                            ? (Math.round(0x70 * activeSpotlightAlpha * combinedAlpha) << 24) : 0;
                    entry.renderModuleHeader(graphics, x, stickyY, mouseX, mouseY, stickyDimColor);
                    graphics.disableScissor();
                    break;
                }
                cy += entryH;
            }
        }

        // Scrollbar rendering
        if (hasScrollbar) {
            int visibleBody = bodyBottom - bodyTop;
            int totalBody = getTotalHeight() - HEADER_HEIGHT;
            int scrollbarX = x + PANEL_WIDTH - scrollbarWidth;
            graphics.fill(scrollbarX, bodyTop, scrollbarX + scrollbarWidth, bodyBottom, 0x40FFFFFF);
            int thumbHeight = Math.max(8, (int) ((float) visibleBody / totalBody * visibleBody));
            int scrollRange = visibleBody - thumbHeight;
            int thumbY = bodyTop + (maxScroll > 0 ? (int) ((float) displayScroll / maxScroll * scrollRange) : 0);
            graphics.fill(scrollbarX, thumbY, scrollbarX + scrollbarWidth, thumbY + thumbHeight, 0xA0FFFFFF);
        }

        // 1px border around the entire panel
        screen.drawPanelBorder(graphics, x, y, x + PANEL_WIDTH, bodyBottom, category.getColor());
    }

    // ── Input ──

    public void collapseAllEntries() {
        for (ModuleEntry entry : entries) {
            if (entry.settingsExpanded || !entry.expandedGroups.isEmpty()) {
                entry.settingsExpanded = false;
                entry.expandedGroups.clear();
                entry.saveExpandedState();
            }
        }
    }

    public boolean mouseClicked(double mx, double my, int button) {
        if (!isInBounds(mx, my)) return false;

        // Header area
        if (my >= y && my < y + HEADER_HEIGHT) {
            if (screen.activeInput != null) screen.confirmInput();
            screen.expandedEnum = null;
            screen.closeAllColorPickers();
            if (button == 1) {
                expanded = !expanded;
                if (!expanded) collapseAllEntries();
            } else if (button == 0) {
                screen.draggingPanel = this;
                screen.dragged = false;
            }
            return true;
        }

        if (panelExpandProgress < 1f) return false;

        // Check for click on sticky module header
        int bodyTop = y + HEADER_HEIGHT;
        {
            int cy = bodyTop - scrollOffset;
            for (ModuleEntry entry : entries) {
                int entryH = entry.getTotalHeight();
                if (entry.expandProgress >= 1f && cy < bodyTop && cy + entryH > bodyTop) {
                    int stickyY = Math.min(bodyTop, cy + entryH - MODULE_HEIGHT);
                    int visibleTop = Math.max(bodyTop, stickyY);
                    if (my >= visibleTop && my < stickyY + MODULE_HEIGHT) {
                        if (screen.activeInput != null) screen.confirmInput();
                        screen.expandedEnum = null;
                        screen.closeAllColorPickers();
                        if (button == 0) {
                            entry.module.toggle();
                        } else if (button == 1 && !entry.module.getSettings().isEmpty()) {
                            entry.settingsExpanded = !entry.settingsExpanded;
                            entry.saveExpandedState();
                        }
                        return true;
                    }
                    break;
                }
                cy += entryH;
            }
        }

        // Transform mouse Y to content-space for scrolled entries
        double contentMy = my + scrollOffset;
        int currentY = y + HEADER_HEIGHT;
        for (ModuleEntry entry : entries) {
            int entryH = entry.getTotalHeight();
            if (contentMy >= currentY && contentMy < currentY + entryH) {
                entry.mouseClicked(mx, contentMy, button, x, currentY);
                return true;
            }
            currentY += entryH;
        }
        return false;
    }

    public boolean mouseDragged(double mx, double my) {
        if (panelExpandProgress < 1f) return false;
        double contentMy = my + scrollOffset;
        int currentY = y + HEADER_HEIGHT;
        for (ModuleEntry entry : entries) {
            if (entry.mouseDragged(mx, contentMy, x, currentY)) return true;
            currentY += entry.getTotalHeight();
        }
        return false;
    }

    public boolean mouseScrolled(double mx, double my, double amount) {
        if (panelExpandProgress < 1f || !isInBounds(mx, my)) return false;

        double contentMy = my + scrollOffset;
        int currentY = y + HEADER_HEIGHT;
        for (ModuleEntry entry : entries) {
            if (entry.mouseScrolled(mx, contentMy, amount, x, currentY)) return true;
            currentY += entry.getTotalHeight();
        }

        int maxScroll = getMaxScroll();
        if (maxScroll > 0) {
            scrollOffset = Mth.clamp(scrollOffset - (int)(amount * MODULE_HEIGHT), 0, maxScroll);
            return true;
        }
        return false;
    }

    public void mouseReleased() {
        for (ModuleEntry entry : entries) {
            entry.mouseReleased();
        }
    }
}
