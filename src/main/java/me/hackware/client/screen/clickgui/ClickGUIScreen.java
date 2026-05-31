package me.hackware.client.screen.clickgui;

import me.hackware.client.screen.MacrosScreen;
import me.hackware.client.screen.RelationsScreen;
import me.hackware.client.screen.clickgui.client.ClientTab;
import me.hackware.dev.DebugTab;
import me.hackware.client.screen.clickgui.hud.HudEditorTab;
import me.hackware.client.screen.clickgui.modules.ModuleEntry;
import me.hackware.client.screen.clickgui.modules.ModulesTab;
import me.hackware.client.screen.clickgui.modules.Panel;
import me.hackware.client.screen.clickgui.profiles.ProfilesTab;
import me.hackware.client.screen.clickgui.kits.KitManagerTab;
import me.hackware.client.screen.clickgui.tabs.TabBarSystem;
import me.hackware.client.BuildConstants;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.settings.ColorSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import me.hackware.client.systems.modules.settings.MapSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.Setting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import me.hackware.client.systems.modules.settings.StringSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static me.hackware.client.screen.clickgui.GuiConstants.*;
import static me.hackware.client.screen.clickgui.GuiUtils.*;

/**
 * RusherHacks-style click GUI with draggable category panels.
 * <p>
 * Each category is a panel with a colored header. Modules are listed below.
 * Left-click a module to toggle it. Right-click to expand its settings.
 * Settings support boolean toggles, number sliders, and mode cycling.
 * Panels can be dragged by their header and collapsed with right-click.
 * Number settings also respond to scroll wheel.
 */
public class ClickGUIScreen extends Screen {

    private static ClickGUIScreen INSTANCE;

    // ─── Tab state ───
    public int activeTab = TAB_MODULES;
    public float tabBarProgress = 1f;
    public float tabIndicatorLeft = -1f;
    public float tabIndicatorRight = -1f;
    public boolean snapTabIndicatorOnNextRender = false;

    // ─── Shared rendering state ───
    public int dimOverlay;
    public float spotlightAlpha = 0f;
    public long lastRenderNanos = 0;
    public long focusLostNanos = 0;
    public float frameDeltaMs = 0f;

    // ─── Client settings (CLIENT tab) ───
    public boolean spotlightEnabled = true;
    public int spotlightDurationMs = 150;
    public boolean animationsEnabled = true;
    public int animationDurationMs = 180;
    public boolean smoothScrollEnabled = true;
    public float clickguiScale = 2.0f;

    // ─── Text input state ───
    public TextInputState activeInput = null;
    public EnumSetting<?> expandedEnum = null;
    public ColorPickerMode colorPickerMode = ColorPickerMode.HEX;
    public KeybindSetting listeningKeybind = null;
    public ModuleEntry activeMultiSelectEntry = null;
    public ModuleEntry activeListSettingEntry = null;
    public ModuleEntry activeMapSettingEntry = null;
    public ModuleEntry activeStringListEntry = null;

    // ─── Drag state ───
    public Panel draggingPanel = null;
    public boolean dragged;
    public int activePressX = -1, activePressY = -1;

    // ─── Parent screen tracking ───
    public Screen parentScreen = null;

    // ─── Search state (Ctrl+F overlay on Modules tab) ───
    private boolean searchFocused = false;
    private final StringBuilder searchQuery = new StringBuilder();
    private static final int SEARCH_RESULT_LIMIT = 6;
    private static final int SEARCH_RESULT_GAP = 3;
    private static final int SEARCH_SPOTLIGHT_DURATION_MS = 1200;
    private int selectedSearchIndex = 0;
    private float searchOverlayProgress = 0f;
    private float searchSelectedY = 0f;
    private float searchSelectedHeight = 0f;
    private boolean searchSelectionInitialized = false;
    private Panel searchSpotlightPanel = null;
    private ModuleEntry searchSpotlightEntry = null;
    private Setting<?> searchSpotlightSetting = null;
    private long searchSpotlightStartNanos = 0L;

    private record SearchResult(Panel panel, ModuleEntry entry, Setting<?> setting, List<String> path) {}

    // ─── Tooltip state ───
    Object tooltipTarget = null;
    String tooltipText = null;
    private Object lastTooltipTarget = null;
    private long tooltipHoverStartNanos = 0;
    private float tooltipFadeAlpha = 0f;
    private static final long TOOLTIP_DELAY_NS = 500_000_000L; // 500ms

    // ─── Sub-components ───
    public ModulesTab modulesTab;
    public ClientTab clientTab;
    public HudEditorTab hudEditorTab;
    public ProfilesTab profilesTab;
    public KitManagerTab kitManagerTab;
    public Object debugTab;

    // ═══ Public API ═══

    public static ClickGUIScreen getInstance() {
        if (INSTANCE == null) INSTANCE = new ClickGUIScreen();
        return INSTANCE;
    }

    public static void ensureTabsRegistered() {
        if (!TabBarSystem.getTabs().isEmpty()) return;
        TabBarSystem.registerTab(TAB_MODULES, "Modules", false, null);
        TabBarSystem.registerTab(TAB_HUD_EDITOR, "HUD Editor", true, null);
        TabBarSystem.registerTab(TAB_RELATIONS, "Relations", false,
                screen -> {
                    screen.getMinecraft().setScreen(new RelationsScreen(resolveClickGuiParent(screen)));
                    return true;
                });
        TabBarSystem.registerTab(TAB_MACROS, "Macros", false,
                screen -> {
                    screen.getMinecraft().setScreen(new MacrosScreen(resolveClickGuiParent(screen)));
                    return true;
                });
        TabBarSystem.registerTab(TAB_CLIENT, "Client", false, null);
        TabBarSystem.registerTab(TAB_PROFILES, "Profiles", false, screen -> {
            if (screen.profilesTab != null) screen.profilesTab.onActivate();
            return false;
        });
        TabBarSystem.registerTab(TAB_KITS, "Kits", false, screen -> {
            if (screen.kitManagerTab != null) screen.kitManagerTab.onActivate();
            return false;
        });
        if (BuildConstants.DEV_BUILD) {
            TabBarSystem.registerTab(TAB_DEBUG, "Debug", false, null);
        }
    }

    public static void open(Screen parentScreen) {
        ensureTabsRegistered();
        ClickGUIScreen gui = getInstance();
        gui.parentScreen = parentScreen;
        gui.resetTransientUiState();
        gui.activeTab = TAB_MODULES;
        gui.tabIndicatorLeft = -1f;
        gui.tabIndicatorRight = -1f;
        gui.snapTabIndicatorOnNextRender = true;
        TabBarSystem.clearIndicatorTransition();
        gui.minecraft.setScreen(gui);
    }

    public static Screen resolveClickGuiParent(Screen screen) {
        if (screen instanceof MacrosScreen macrosScreen) {
            return resolveClickGuiParent(macrosScreen.getParentScreen());
        }
        if (screen instanceof RelationsScreen relationsScreen) {
            return resolveClickGuiParent(relationsScreen.getParentScreen());
        }
        if (screen instanceof ClickGUIScreen clickGuiScreen) {
            return resolveClickGuiParent(clickGuiScreen.parentScreen);
        }
        return screen;
    }

    public static void openFromScreenShift(Screen currentScreen) {
        if (currentScreen instanceof MacrosScreen) {
            TabBarSystem.prepareIndicatorTransition(TAB_MACROS, TAB_MODULES);
            openTab(resolveClickGuiParent(currentScreen), TAB_MODULES);
            return;
        }
        if (currentScreen instanceof RelationsScreen) {
            TabBarSystem.prepareIndicatorTransition(TAB_RELATIONS, TAB_MODULES);
            openTab(resolveClickGuiParent(currentScreen), TAB_MODULES);
            return;
        }
        open(resolveClickGuiParent(currentScreen));
    }

    public static void openTab(Screen parentScreen, int tabIndex) {
        ensureTabsRegistered();
        ClickGUIScreen gui = getInstance();
        gui.parentScreen = parentScreen;
        gui.resetTransientUiState();
        if (!(parentScreen instanceof ClickGUIScreen)) {
            gui.tabIndicatorLeft = -1f;
            gui.tabIndicatorRight = -1f;
        }
        gui.snapTabIndicatorOnNextRender = false;
        int targetTab = TabBarSystem.hasTab(tabIndex)
                ? tabIndex
                : TabBarSystem.getFirstTabIdOr(TAB_MODULES);
        if (TabBarSystem.activateTab(gui, targetTab)) {
            return;
        }
        gui.minecraft.setScreen(gui);
    }

    private ClickGUIScreen() {
        super(Component.literal("ClickGUI"));
        ensureTabsRegistered();
    }

    // ═══ Package-private accessors for extracted classes ═══

    public Minecraft getMinecraft() { return this.minecraft; }
    public Font getFont() { return this.font; }
    public int getScreenWidth() { return this.width; }
    public int getScreenHeight() { return this.height; }
    public int getTabBarHeight() { return GuiConstants.getTabBarHeight(this.minecraft); }

    // ═══ Lifecycle ═══

    @Override
    protected void init() {
        // Load client settings from config
        spotlightEnabled = (boolean) ConfigManager.get().getClientSetting("spotlight", true);
        Object durObj = ConfigManager.get().getClientSetting("spotlight-duration", 150);
        spotlightDurationMs = durObj instanceof Number n ? n.intValue() : 150;
        animationsEnabled = (boolean) ConfigManager.get().getClientSetting("animations", true);
        Object animDurObj = ConfigManager.get().getClientSetting("animation-duration", 180);
        animationDurationMs = animDurObj instanceof Number n ? n.intValue() : 180;
        smoothScrollEnabled = (boolean) ConfigManager.get().getClientSetting("smooth-scroll", true);
        Object scaleObj = ConfigManager.get().getClientSetting("clickgui-scale", 2.0);
        clickguiScale = scaleObj instanceof Number n ? n.floatValue() : 2.0f;

        if (modulesTab == null) modulesTab = new ModulesTab(this);
        if (clientTab == null) clientTab = new ClientTab(this);
        if (hudEditorTab == null) hudEditorTab = new HudEditorTab(this);
        if (profilesTab == null) profilesTab = new ProfilesTab(this);
        if (kitManagerTab == null) kitManagerTab = new KitManagerTab(this);
        if (BuildConstants.DEV_BUILD && debugTab == null) debugTab = new DebugTab(this);

        if (modulesTab.panels.isEmpty()) {
            Map<String, int[]> positions = ConfigManager.get().getPanelPositions();
            int x = 10;
            int panelTop = 10;
            for (Category category : Category.values()) {
                if (!category.isUnlocked()) continue;
                List<Module> modules = ModuleManager.get().getModulesByCategory(category);
                Panel panel = new Panel(this, category, modules, x, panelTop);
                int[] pos = positions.get(ConfigManager.slug(category.getDisplayName()));
                if (pos != null) {
                    panel.x = pos[0];
                    panel.y = pos[1];
                    panel.intendedX = pos[0];
                    panel.intendedY = pos[1];
                }
                modulesTab.panels.add(panel);
                x += PANEL_WIDTH + PANEL_GAP;
            }
        } else {
            // Screen was resized — restore intended (unclamped) positions before re-clamping
            for (Panel panel : modulesTab.panels) {
                panel.x = panel.intendedX;
                panel.y = panel.intendedY;
            }
        }
        for (Panel panel : modulesTab.panels) {
            clampPanel(panel);
        }
    }

    @Override
    public void onClose() {
        expandedEnum = null;
        activeInput = null;
        listeningKeybind = null;
        closeAllColorPickers();
        for (Panel panel : modulesTab.panels) {
            for (ModuleEntry entry : panel.entries) {
                entry.clearExpandAnimations();
                entry.syncExpandedState();
            }
        }
        syncPanelPositions();
        if (hudEditorTab != null) {
            hudEditorTab.flushState();
        }
        ConfigManager.get().saveStates();
        this.minecraft.setScreen(parentScreen);
    }

    public void handleShiftHotkey() {
        if (activeTab == TAB_MODULES) {
            this.onClose();
            return;
        }

        if (activeTab == TAB_HUD_EDITOR && hudEditorTab != null) {
            hudEditorTab.flushState();
        }
        resetTransientUiState();
        TabBarSystem.prepareIndicatorTransition(activeTab, TAB_MODULES);
        activeTab = TAB_MODULES;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ═══ Tooltip helpers ═══

    public void resetTooltipForFrame() {
        tooltipTarget = null;
        tooltipText = null;
    }

    public void reportHoveredElement(Object target, String description) {
        if (description != null && !description.isEmpty()) {
            tooltipTarget = target;
            tooltipText = description;
        }
    }

    private List<String> wrapTooltipText(String text, int maxWidth) {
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
        if (lines.isEmpty()) lines.add(text);
        return lines;
    }

    private void renderTooltip(GuiGraphics graphics, int mouseX, int mouseY, float alpha) {
        if (tooltipText == null || tooltipText.isEmpty() || alpha <= 0f) return;

        float ps = getPanelScale();
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(ps, ps);

        // Convert screen-space mouse coords to tooltip-space (scaled)
        int mx = (int)(mouseX / ps);
        int my = (int)(mouseY / ps);
        int vw = (int)(this.width / ps);
        int vh = (int)(this.height / ps);

        int maxTextWidth = 150;
        List<String> lines = wrapTooltipText(tooltipText, maxTextWidth);

        int tooltipWidth = 0;
        for (String line : lines) {
            tooltipWidth = Math.max(tooltipWidth, font.width(line));
        }
        if (tooltipWidth > 0) tooltipWidth--; // trim trailing glyph advance
        int padX = 4, padY = 3;
        tooltipWidth += padX * 2;
        int lineSpacing = font.lineHeight + 1;
        int tooltipHeight = lines.size() * lineSpacing - 1 + padY * 2;

        int tx = mx + 4;
        int ty = my + 4;
        if (tx + tooltipWidth > vw) tx = mx - tooltipWidth - 2;
        if (ty + tooltipHeight > vh) ty = my - tooltipHeight - 2;
        if (tx < 0) tx = 0;
        if (ty < 0) ty = 0;

        // Background (95% opacity)
        graphics.fill(tx, ty, tx + tooltipWidth, ty + tooltipHeight, applyAlpha(0xF2111111, alpha));
        // 0.5px border (drawn after background so it's not overwritten)
        {
            double guiScale = this.minecraft.getWindow().getGuiScale();
            double effectiveScale = guiScale * ps;
            float d = (float)(0.5 / effectiveScale);
            int borderColor = applyAlpha(0xFF333333, alpha);

            pose.pushMatrix();
            pose.scale(d, d);
            float inv = (float)(1.0 / d);
            int pl = Math.round(tx * inv);
            int pt = Math.round(ty * inv);
            int pr = Math.round((tx + tooltipWidth) * inv);
            int pb = Math.round((ty + tooltipHeight) * inv);
            // Expand outward by 1 screen pixel (= 2 scaled units) so the
            // border is guaranteed to cover at least one pixel center.
            pl -= 2; pt -= 2; pr += 2; pb += 2;
            graphics.fill(pl, pt, pr, pt + 2, borderColor); // top
            graphics.fill(pl, pb - 2, pr, pb, borderColor); // bottom
            graphics.fill(pl, pt, pl + 2, pb, borderColor); // left
            graphics.fill(pr - 2, pt, pr, pb, borderColor); // right
            pose.popMatrix();
        }

        int textY = ty + padY;
        for (String line : lines) {
            graphics.drawString(font, line, tx + padX, textY, applyAlpha(TEXT_GRAY, alpha), false);
            textY += lineSpacing;
        }

        pose.popMatrix();
    }

    // ═══ Rendering ═══

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (this.minecraft.level == null) {
            this.renderPanorama(graphics, partialTick);
            this.renderBlurredBackground(graphics);
        }
        graphics.fill(0, 0, this.width, this.height, BG_OVERLAY);
    }

    private void renderPanelBlur(GuiGraphics graphics) {
        if (!PANEL_BLUR || this.minecraft.level == null || modulesTab == null || isSearchOverlayVisible()) return;
        float ps = getPanelScale();
        int tabBarHeight = getTabBarHeight();
        int margin = Math.max(0, PANEL_BLUR_MARGIN);
        int unionLeft = this.width;
        int unionTop = this.height;
        int unionRight = 0;
        int unionBottom = 0;
        for (Panel panel : modulesTab.panels) {
            int visibleHeight = panel.getVisibleHeightForEffects();
            if (visibleHeight <= 0) continue;

            int left = Mth.clamp(Mth.floor((panel.x - margin) * ps), 0, this.width);
            int top = Mth.clamp(tabBarHeight + Mth.floor((panel.y - margin) * ps), 0, this.height);
            int right = Mth.clamp(Mth.ceil((panel.x + PANEL_WIDTH + margin) * ps), 0, this.width);
            int bottom = Mth.clamp(tabBarHeight + Mth.ceil((panel.y + visibleHeight + margin) * ps), 0, this.height);
            if (right <= left || bottom <= top) continue;

            unionLeft = Math.min(unionLeft, left);
            unionTop = Math.min(unionTop, top);
            unionRight = Math.max(unionRight, right);
            unionBottom = Math.max(unionBottom, bottom);
        }
        if (unionRight <= unionLeft || unionBottom <= unionTop) return;

        // Minecraft's blur pass can only be invoked once per frame. Blur the
        // union of all visible category panels instead of calling once per panel.
        graphics.enableScissor(unionLeft, unionTop, unionRight, unionBottom);
        this.renderBlurredBackground(graphics);
        graphics.disableScissor();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {

        // Refresh GuiConstants every frame so rainbow ColorSettings on the
        // ClickGui module cycle smoothly instead of only updating at tick rate.
        me.hackware.client.systems.modules.categories.client.ClickGui clickGuiModuleForRainbow =
            me.hackware.client.systems.modules.categories.client.ClickGui.get();
        if (clickGuiModuleForRainbow != null) clickGuiModuleForRainbow.applyToConstants();

        // ─── Active (CSS :active) state ───
        long windowHandle = this.minecraft.getWindow().handle();
        boolean mouseHeld = GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetMouseButton(windowHandle, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        int hoverX = (mouseHeld && activePressX >= 0) ? activePressX : mouseX;
        int hoverY = (mouseHeld && activePressY >= 0) ? activePressY : mouseY;

        // ─── Spotlight animation ───
        long nowNs = System.nanoTime();
        if (lastRenderNanos == 0) lastRenderNanos = nowNs;
        float dtMs = (nowNs - lastRenderNanos) / 1_000_000f;
        lastRenderNanos = nowNs;
        expireSearchSpotlight(nowNs);

        if (!spotlightEnabled) {
            spotlightAlpha = 0f;
        } else {
            boolean anyFocus = false;
            if (!anyFocus && activeTab == TAB_MODULES) {
                float ps = getPanelScale();
                int tabBarHeight = getTabBarHeight();
                int tabBarVirtual = Math.round(tabBarHeight / ps);
                double pco = pixelCenterOffset();
                int pmx = (int)((hoverX + pco) / ps);
                int pmy = (int)((hoverY + pco) / ps) - tabBarVirtual;
                for (Panel panel : modulesTab.panels) {
                    if (panel.hasFocusedEntry(pmx, pmy)) {
                        anyFocus = true;
                        break;
                    }
                }
            }

            if (anyFocus) {
                focusLostNanos = 0;
            } else if (focusLostNanos == 0 && spotlightAlpha > 0f) {
                focusLostNanos = nowNs;
            }
            boolean withinGrace = !anyFocus && focusLostNanos != 0
                    && (nowNs - focusLostNanos) < SPOTLIGHT_GRACE_NS;

            float target = (anyFocus || withinGrace) ? 1f : 0f;
            boolean freezeFadeOut = mouseHeld && !anyFocus && spotlightAlpha > 0f;
            if (!freezeFadeOut) {
                if (spotlightDurationMs <= 0) {
                    spotlightAlpha = target;
                } else {
                    float speed = dtMs / (float) spotlightDurationMs;
                    if (target > spotlightAlpha) {
                        spotlightAlpha = Math.min(spotlightAlpha + speed, target);
                    } else if (target < spotlightAlpha) {
                        spotlightAlpha = Math.max(spotlightAlpha - speed, target);
                    }
                }
            }
        }
        dimOverlay = (Math.round(0x70 * spotlightAlpha)) << 24;
        frameDeltaMs = dtMs;

        // ─── Reset tooltip for this frame ───
        resetTooltipForFrame();

        TabBarSystem.updateProgress(this, mouseY, dtMs);
        TabBarSystem.render(this, graphics, hoverX, hoverY);

        // ─── Tab content ───
        if (activeTab == TAB_MODULES) {
            float ps = getPanelScale();
            int tabBarHeight = getTabBarHeight();
            int tabBarVirtual = Math.round(tabBarHeight / ps);
            var pose = graphics.pose();
            renderPanelBlur(graphics);
            pose.pushMatrix();
            pose.scale(ps, ps);
            pose.translate(0, tabBarVirtual);
            double pco = pixelCenterOffset();
            int pmx = (int)((hoverX + pco) / ps);
            int pmy = (int)((hoverY + pco) / ps) - tabBarVirtual;
            for (int i = modulesTab.panels.size() - 1; i >= 0; i--) {
                modulesTab.panels.get(i).render(graphics, pmx, pmy);
            }
            pose.popMatrix();
            renderSearchOverlay(graphics, hoverX, hoverY);
        }

        if (activeTab == TAB_HUD_EDITOR) {
            hudEditorTab.render(graphics);
        } else if (activeTab == TAB_CLIENT) {
            clientTab.render(graphics, hoverX, hoverY);
        } else if (activeTab == TAB_PROFILES) {
            profilesTab.render(graphics, hoverX, hoverY);
        } else if (activeTab == TAB_KITS) {
            kitManagerTab.render(graphics, hoverX, hoverY);
        } else if (BuildConstants.DEV_BUILD && activeTab == TAB_DEBUG && debugTab != null) {
            ((DebugTab) debugTab).render(graphics, hoverX, hoverY);
        }

        // ─── Tooltip rendering (on top of everything) ───
        if (tooltipTarget != lastTooltipTarget) {
            lastTooltipTarget = tooltipTarget;
            tooltipHoverStartNanos = System.nanoTime();
            tooltipFadeAlpha = 0f;
        }
        if (tooltipTarget != null && tooltipText != null) {
            long elapsed = System.nanoTime() - tooltipHoverStartNanos;
            if (elapsed >= TOOLTIP_DELAY_NS) {
                float fadeSpeed = (animationsEnabled && animationDurationMs > 0 && frameDeltaMs > 0)
                        ? frameDeltaMs / (float) animationDurationMs : -1f;
                tooltipFadeAlpha = animateToward(tooltipFadeAlpha, 1f, fadeSpeed);
                renderTooltip(graphics, hoverX, hoverY, tooltipFadeAlpha);
            }
        } else {
            tooltipFadeAlpha = 0f;
        }
    }

    // ═══ Mouse input ═══

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean consumed) {
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.buttonInfo().button();

        // Capture mouse buttons for keybind listening (skip left-click so GUI interaction still works)
        if (listeningKeybind != null && button != 0) {
            listeningKeybind.setValue(KeybindSetting.fromMouseButton(button));
            ConfigManager.get().saveStates();
            listeningKeybind = null;
            return true;
        }

        activePressX = (int) mouseX;
        activePressY = (int) mouseY;

        // Tab bar click
        int tabBarHeight = getTabBarHeight();
        if (button == 0 && tabBarProgress >= 0.99f && mouseY >= 0 && mouseY < tabBarHeight) {
            if (activeInput != null) confirmInput();
            expandedEnum = null;
            closeAllColorPickers();
            if (TabBarSystem.handleClick(this, mouseX, mouseY, button)) return true;
        }

        if (handleSearchClick(mouseX, mouseY, button)) return true;

        if (activeTab == TAB_MODULES) {
            float ps = getPanelScale();
            int tabBarVirtual = Math.round(tabBarHeight / ps);
            double pco = pixelCenterOffset();
            double pmx = (mouseX + pco) / ps;
            double pmy = (mouseY + pco) / ps - tabBarVirtual;
            for (int i = 0; i < modulesTab.panels.size(); i++) {
                Panel panel = modulesTab.panels.get(i);
                if (panel.mouseClicked(pmx, pmy, button)) {
                    if (i != 0) {
                        modulesTab.panels.remove(i);
                        modulesTab.panels.add(0, panel);
                    }
                    return true;
                }
            }
        } else if (activeTab == TAB_HUD_EDITOR) {
            if (hudEditorTab.mouseClicked(mouseX, mouseY, button)) return true;
        } else if (activeTab == TAB_CLIENT) {
            clientTab.handleClick(mouseX, mouseY, button);
            int clientRow = clientTab.rowAt(mouseX, mouseY);
            if ((clientRow == 1 || clientRow == 3 || clientRow == 5) && button == 0) {
                clientTab.clientDraggingSliderRow = clientRow;
            }
            return true;
        } else if (activeTab == TAB_PROFILES) {
            if (profilesTab.handleClick(mouseX, mouseY, button)) return true;
        } else if (activeTab == TAB_KITS) {
            if (kitManagerTab.handleClick(mouseX, mouseY, button)) return true;
        } else if (BuildConstants.DEV_BUILD && activeTab == TAB_DEBUG && debugTab != null) {
            if (((DebugTab) debugTab).handleClick((int) mouseX, (int) mouseY, button)) return true;
        }

        if (activeInput != null) confirmInput();
        expandedEnum = null;
        closeAllColorPickers();

        return super.mouseClicked(event, consumed);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        activePressX = -1;
        activePressY = -1;

        if (activeTab == TAB_KITS) {
            if (kitManagerTab.handleRelease(event.x(), event.y(), event.buttonInfo().button())) {
                // still fall through to do panel cleanup below
            }
        }

        if (draggingPanel != null) {
            if (!dragged) {
                draggingPanel.expanded = !draggingPanel.expanded;
                if (!draggingPanel.expanded) draggingPanel.collapseAllEntries();
            }
            draggingPanel = null;
            syncPanelPositions();
            ConfigManager.get().saveStates();
        }
        for (Panel panel : modulesTab.panels) {
            panel.mouseReleased();
        }
        hudEditorTab.mouseReleased();
        clientTab.clientDraggingSliderRow = -1;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        double mouseX = event.x();
        double mouseY = event.y();

        if (draggingPanel != null) {
            float ps = getPanelScale();
            draggingPanel.x += (int)(deltaX / ps);
            draggingPanel.y += (int)(deltaY / ps);
            // Update intended position to match the unclamped drag target
            draggingPanel.intendedX = draggingPanel.x;
            draggingPanel.intendedY = draggingPanel.y;
            clampPanel(draggingPanel);
            dragged = true;
            return true;
        }
        if (activeTab == TAB_MODULES) {
            float ps = getPanelScale();
            int tabBarHeight = getTabBarHeight();
            int tabBarVirtual = Math.round(tabBarHeight / ps);
            double pco = pixelCenterOffset();
            for (Panel panel : modulesTab.panels) {
                if (panel.mouseDragged((mouseX + pco) / ps, (mouseY + pco) / ps - tabBarVirtual)) return true;
            }
        } else if (activeTab == TAB_HUD_EDITOR) {
            if (hudEditorTab.mouseDragged(mouseX, mouseY)) return true;
        } else if (activeTab == TAB_CLIENT && clientTab.clientDraggingSliderRow >= 0) {
            if (clientTab.clientDraggingSliderRow == 1) clientTab.updateSpotlightSlider(mouseX);
            else if (clientTab.clientDraggingSliderRow == 3) clientTab.updateAnimationSlider(mouseX);
            else if (clientTab.clientDraggingSliderRow == 5) clientTab.updateClickguiScaleSlider(mouseX);
            return true;
        } else if (activeTab == TAB_KITS) {
            if (kitManagerTab.handleDrag(mouseX, mouseY)) return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (activeTab == TAB_MODULES) {
            float ps = getPanelScale();
            int tabBarHeight = getTabBarHeight();
            int tabBarVirtual = Math.round(tabBarHeight / ps);
            double pco = pixelCenterOffset();
            for (Panel panel : modulesTab.panels) {
                if (panel.mouseScrolled((mouseX + pco) / ps, (mouseY + pco) / ps - tabBarVirtual, verticalAmount)) return true;
            }
        } else if (activeTab == TAB_PROFILES) {
            if (profilesTab.handleScroll(mouseX, mouseY, verticalAmount)) return true;
        } else if (activeTab == TAB_KITS) {
            if (kitManagerTab.handleScroll(mouseX, mouseY, verticalAmount)) return true;
        } else if (activeTab == TAB_HUD_EDITOR) {
            if (hudEditorTab.mouseScrolled(mouseX, mouseY, verticalAmount)) return true;
        } else if (BuildConstants.DEV_BUILD && activeTab == TAB_DEBUG && debugTab != null) {
            if (((DebugTab) debugTab).handleScroll(mouseX, mouseY, verticalAmount)) return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    // ═══ Key input ═══

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (listeningKeybind != null) {
            int key = event.key();
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                listeningKeybind.unbind();
            } else {
                listeningKeybind.setValue(key);
            }
            ConfigManager.get().saveStates();
            listeningKeybind = null;
            return true;
        }

        if (activeInput != null
                && activeTab == TAB_MODULES
                && SEARCH_ENABLED
                && event.key() == GLFW.GLFW_KEY_F
                && event.hasControlDownWithQuirk()) {
            confirmInput();
            if (!isSearchOverlayVisible()) searchOverlayProgress = 0f;
            selectedSearchIndex = 0;
            searchSelectionInitialized = false;
            clearSearchSpotlight();
            searchFocused = true;
            return true;
        }

        if (activeInput != null) {
            TextInputState s = activeInput;
            int key = event.key();

            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                confirmInput();
                return true;
            }
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                activeInput = null;
                return true;
            }
            if (event.isSelectAll()) {
                s.selectAll();
                return true;
            }
            if (event.isCopy() || event.isCut()) {
                int[] sel = s.selection();
                if (sel != null) {
                    String selected = s.text.substring(sel[0], sel[1]);
                    this.minecraft.keyboardHandler.setClipboard(selected);
                    if (event.isCut()) s.deleteSelection();
                }
                return true;
            }
            if (event.isPaste()) {
                String clip = this.minecraft.keyboardHandler.getClipboard();
                if (clip != null) {
                    s.deleteSelection();
                    s.text.insert(s.cursor, clip);
                    s.cursor += clip.length();
                    s.selStart = -1;
                }
                return true;
            }
            if (key == GLFW.GLFW_KEY_BACKSPACE) {
                if (s.selection() != null) {
                    s.deleteSelection();
                } else if (s.cursor > 0) {
                    if (event.hasControlDownWithQuirk()) {
                        int newPos = findWordBoundary(s.text.toString(), s.cursor, -1);
                        s.text.delete(newPos, s.cursor);
                        s.cursor = newPos;
                    } else {
                        s.text.deleteCharAt(s.cursor - 1);
                        s.cursor--;
                    }
                }
                s.selStart = -1;
                return true;
            }
            if (key == GLFW.GLFW_KEY_DELETE) {
                if (s.selection() != null) {
                    s.deleteSelection();
                } else if (s.cursor < s.text.length()) {
                    if (event.hasControlDownWithQuirk()) {
                        int newPos = findWordBoundary(s.text.toString(), s.cursor, 1);
                        s.text.delete(s.cursor, newPos);
                    } else {
                        s.text.deleteCharAt(s.cursor);
                    }
                }
                s.selStart = -1;
                return true;
            }
            if (key == GLFW.GLFW_KEY_LEFT) {
                if (event.hasShiftDown()) {
                    if (s.selStart < 0) s.selStart = s.cursor;
                } else {
                    int[] sel = s.selection();
                    if (sel != null) { s.cursor = sel[0]; s.selStart = -1; return true; }
                    s.selStart = -1;
                }
                if (event.hasControlDownWithQuirk()) {
                    s.cursor = findWordBoundary(s.text.toString(), s.cursor, -1);
                } else if (s.cursor > 0) {
                    s.cursor--;
                }
                return true;
            }
            if (key == GLFW.GLFW_KEY_RIGHT) {
                if (event.hasShiftDown()) {
                    if (s.selStart < 0) s.selStart = s.cursor;
                } else {
                    int[] sel = s.selection();
                    if (sel != null) { s.cursor = sel[1]; s.selStart = -1; return true; }
                    s.selStart = -1;
                }
                if (event.hasControlDownWithQuirk()) {
                    s.cursor = findWordBoundary(s.text.toString(), s.cursor, 1);
                } else if (s.cursor < s.text.length()) {
                    s.cursor++;
                }
                return true;
            }
            if (key == GLFW.GLFW_KEY_HOME) {
                if (event.hasShiftDown() && s.selStart < 0) s.selStart = s.cursor;
                else if (!event.hasShiftDown()) s.selStart = -1;
                s.cursor = 0;
                return true;
            }
            if (key == GLFW.GLFW_KEY_END) {
                if (event.hasShiftDown() && s.selStart < 0) s.selStart = s.cursor;
                else if (!event.hasShiftDown()) s.selStart = -1;
                s.cursor = s.text.length();
                return true;
            }
            return true;
        }

        // Multi-select search input handling
        if (activeMultiSelectEntry != null && activeMultiSelectEntry.expandedMultiSelect != null) {
            if (activeMultiSelectEntry.handleMultiSelectKey(event)) {
                return true;
            }
            return true; // consume all key events while multi-select is open
        }

        // List-setting search input handling
        if (activeListSettingEntry != null && activeListSettingEntry.expandedListSetting != null) {
            if (activeListSettingEntry.handleListSettingKey(event)) {
                return true;
            }
            return true; // consume all key events while list-setting is open
        }

        // String-list input handling
        if (activeStringListEntry != null && activeStringListEntry.expandedStringList != null) {
            if (activeStringListEntry.handleStringListKey(event)) {
                return true;
            }
            return true; // consume all key events while string-list is open
        }

        // Map-setting search input handling
        if (activeMapSettingEntry != null && activeMapSettingEntry.expandedMapSetting != null) {
            if (activeMapSettingEntry.handleMapSettingKey(event)) {
                return true;
            }
            return true; // consume all key events while map-setting is open
        }

        if (handleSearchKey(event)) return true;

        // HUD editor keyboard shortcuts
        if (activeTab == TAB_HUD_EDITOR) {
            if (hudEditorTab.keyPressed(event)) return true;
        }

        // Profiles tab keyboard input
        if (activeTab == TAB_PROFILES) {
            if (profilesTab.keyPressed(event)) return true;
        }

        // Kits tab keyboard input
        if (activeTab == TAB_KITS) {
            if (kitManagerTab.keyPressed(event)) return true;
        }

        // Debug tab keyboard input
        if (BuildConstants.DEV_BUILD && activeTab == TAB_DEBUG && debugTab != null) {
            if (((DebugTab) debugTab).handleKeyPress(event.key(), event.scancode(), event.modifiers())) return true;
        }

        me.hackware.client.systems.modules.categories.client.ClickGui clickGuiModule =
            me.hackware.client.systems.modules.categories.client.ClickGui.get();
        int openCode = (clickGuiModule != null && clickGuiModule.openKey.isBound())
            ? clickGuiModule.openKey.get()
            : GLFW.GLFW_KEY_RIGHT_SHIFT;

        if (event.key() == openCode) {
            handleShiftHotkey();
            return true;
        }
        return super.keyPressed(event);
    }

    // ─── Search API (used by ModuleEntry + overlay) ───

    public boolean hasSearchFilter() {
        return SEARCH_ENABLED && activeTab == TAB_MODULES && searchQuery.length() > 0;
    }

    private boolean isSearchOverlayVisible() {
        return SEARCH_ENABLED && activeTab == TAB_MODULES && (searchFocused || searchQuery.length() > 0);
    }

    public String getSearchQuery() {
        return searchQuery.toString();
    }

    public boolean isSearchFocused() {
        return searchFocused;
    }

    public float getSearchSpotlightAlpha() {
        if (searchSpotlightStartNanos == 0L || searchSpotlightEntry == null) return 0f;
        float elapsedMs = (System.nanoTime() - searchSpotlightStartNanos) / 1_000_000f;
        float t = Mth.clamp(elapsedMs / SEARCH_SPOTLIGHT_DURATION_MS, 0f, 1f);
        return 1f - easeInOutCubic(t);
    }

    public float getActiveSpotlightAlpha() {
        return Math.max(spotlightAlpha, getSearchSpotlightAlpha());
    }

    public boolean hasSearchSpotlight() {
        return getSearchSpotlightAlpha() > 0.001f && searchSpotlightEntry != null;
    }

    public boolean isSearchSpotlightPanel(Panel panel) {
        return hasSearchSpotlight() && searchSpotlightPanel == panel;
    }

    public ModuleEntry getSearchSpotlightEntry() {
        return hasSearchSpotlight() ? searchSpotlightEntry : null;
    }

    public Setting<?> getSearchSpotlightSetting(ModuleEntry entry) {
        return hasSearchSpotlight() && searchSpotlightEntry == entry ? searchSpotlightSetting : null;
    }

    public boolean isSearchSpotlightTarget(ModuleEntry entry, Setting<?> setting) {
        return hasSearchSpotlight() && searchSpotlightEntry == entry && searchSpotlightSetting == setting;
    }

    private void startSearchSpotlight(SearchResult result) {
        searchSpotlightPanel = result.panel;
        searchSpotlightEntry = result.entry;
        searchSpotlightSetting = result.setting;
        searchSpotlightStartNanos = System.nanoTime();
    }

    private void clearSearchSpotlight() {
        searchSpotlightPanel = null;
        searchSpotlightEntry = null;
        searchSpotlightSetting = null;
        searchSpotlightStartNanos = 0L;
    }

    private void expireSearchSpotlight(long nowNs) {
        if (searchSpotlightStartNanos == 0L) return;
        long durationNs = SEARCH_SPOTLIGHT_DURATION_MS * 1_000_000L;
        if (nowNs - searchSpotlightStartNanos >= durationNs) {
            clearSearchSpotlight();
        }
    }

    public boolean moduleMatchesSearch(Module module) {
        if (!hasSearchFilter()) return true;
        String q = normalizedSearchQuery();
        if (containsSearch(module.getName(), q) || containsSearch(module.getDescription(), q)) return true;
        for (Setting<?> setting : module.getSettings()) {
            if (settingMatchesSearch(setting, q)) return true;
        }
        return false;
    }

    private String normalizedSearchQuery() {
        return searchQuery.toString().trim().toLowerCase(Locale.ROOT);
    }

    private boolean containsSearch(String value, String q) {
        return value != null && !q.isEmpty() && value.toLowerCase(Locale.ROOT).contains(q);
    }

    private boolean settingMatchesSearch(Setting<?> setting, String q) {
        if (containsSearch(setting.getName(), q)
                || containsSearch(setting.getDisplayName(), q)
                || containsSearch(setting.getDescription(), q)) {
            return true;
        }
        if (setting instanceof SettingGroup group) {
            for (Setting<?> child : group.getChildren()) {
                if (settingMatchesSearch(child, q)) return true;
            }
        }
        return false;
    }

    private List<SearchResult> buildSearchResults() {
        List<SearchResult> results = new ArrayList<>();
        String q = normalizedSearchQuery();
        if (q.isEmpty() || modulesTab == null) return results;

        for (Panel panel : modulesTab.panels) {
            for (ModuleEntry entry : panel.entries) {
                Module module = entry.getModule();
                if (containsSearch(module.getName(), q) || containsSearch(module.getDescription(), q)) {
                    results.add(new SearchResult(panel, entry, null, List.of()));
                }
                collectSettingSearchResults(results, panel, entry, module.getSettings(), List.of(), q);
            }
        }
        return results;
    }

    private void collectSettingSearchResults(List<SearchResult> results, Panel panel, ModuleEntry entry,
                                             List<Setting<?>> settings, List<String> parentPath, String q) {
        for (Setting<?> setting : settings) {
            if (!setting.isVisible()) continue;
            String displayName = setting.getDisplayName();
            List<String> path = new ArrayList<>(parentPath);
            path.add(displayName);
            if (containsSearch(setting.getName(), q)
                    || containsSearch(displayName, q)
                    || containsSearch(setting.getDescription(), q)) {
                results.add(new SearchResult(panel, entry, setting, path));
            }
            if (setting instanceof SettingGroup group) {
                collectSettingSearchResults(results, panel, entry, group.getChildren(), path, q);
            }
        }
    }

    private int searchLineHeight() {
        return Math.max(13, font.lineHeight + 3);
    }

    private int searchInputHeight() {
        return Math.max(18, SEARCH_BAR_HEIGHT);
    }

    private int searchModalWidth() {
        return Math.min(420, Math.max(285, getScreenWidth() / 2));
    }

    private int searchResultHeight(SearchResult result) {
        int lines = 1 + Math.max(0, result.path().size());
        return 10 + lines * searchLineHeight();
    }

    private int searchResultsHeight(List<SearchResult> results) {
        if (searchQuery.length() == 0) return 0;
        if (results.isEmpty()) return searchLineHeight() + 8;
        int h = 0;
        int rows = Math.min(SEARCH_RESULT_LIMIT, results.size());
        for (int i = 0; i < rows; i++) {
            h += searchResultHeight(results.get(i));
            if (i < rows - 1) h += SEARCH_RESULT_GAP;
        }
        return h;
    }

    private int searchModalHeight(List<SearchResult> results) {
        int resultsHeight = searchResultsHeight(results);
        return 20 + searchInputHeight() + (resultsHeight > 0 ? 8 + resultsHeight : 0) + 12;
    }

    private int searchModalX() {
        return (getScreenWidth() - searchModalWidth()) / 2;
    }

    private int searchModalY(List<SearchResult> results) {
        int h = searchModalHeight(results);
        return Math.max(getTabBarHeight() + 8, (getScreenHeight() - h) / 2);
    }

    private boolean handleSearchClick(double mouseX, double mouseY, int button) {
        if (button != 0 || !isSearchOverlayVisible()) return false;
        List<SearchResult> results = buildSearchResults();
        int modalX = searchModalX();
        int modalY = searchModalY(results);
        int modalW = searchModalWidth();
        int inputX = modalX + 9;
        int inputY = modalY + 10;
        int inputW = modalW - 18;
        int inputH = searchInputHeight();
        if (mouseX >= inputX && mouseX < inputX + inputW && mouseY >= inputY && mouseY < inputY + inputH) {
            searchFocused = true;
            return true;
        }

        int listY = inputY + inputH + 8;
        int rows = Math.min(SEARCH_RESULT_LIMIT, results.size());
        int rowY = listY;
        for (int i = 0; i < rows; i++) {
            SearchResult result = results.get(i);
            int rowH = searchResultHeight(result);
            if (mouseX >= inputX && mouseX < inputX + inputW && mouseY >= rowY && mouseY < rowY + rowH) {
                selectedSearchIndex = i;
                focusSearchResult(result);
                return true;
            }
            rowY += rowH + SEARCH_RESULT_GAP;
        }

        if (searchFocused) searchFocused = false;
        return true;
    }

    private void focusSearchResult(SearchResult result) {
        searchFocused = false;
        result.panel.expanded = true;
        result.entry.expandForSearch(result.setting);
        result.panel.scrollToEntry(result.entry, result.entry.getSettingOffsetForSearch(result.setting));
        startSearchSpotlight(result);
        searchQuery.setLength(0);
        selectedSearchIndex = 0;
        searchOverlayProgress = 0f;
        searchSelectionInitialized = false;
    }

    private boolean handleSearchKey(KeyEvent event) {
        if (activeTab != TAB_MODULES || !SEARCH_ENABLED) return false;
        int key = event.key();
        if (key == GLFW.GLFW_KEY_F && event.hasControlDownWithQuirk()) {
            activeInput = null;
            expandedEnum = null;
            closeAllColorPickers();
            if (!isSearchOverlayVisible()) searchOverlayProgress = 0f;
            clearSearchSpotlight();
            searchFocused = true;
            return true;
        }
        if (!searchFocused) {
            if (key == GLFW.GLFW_KEY_ESCAPE && searchQuery.length() > 0) {
                searchQuery.setLength(0);
                return true;
            }
            return false;
        }

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            searchFocused = false;
            searchQuery.setLength(0);
            selectedSearchIndex = 0;
            searchOverlayProgress = 0f;
            searchSelectionInitialized = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_DOWN) {
            List<SearchResult> results = buildSearchResults();
            int rows = Math.min(SEARCH_RESULT_LIMIT, results.size());
            if (rows > 0) selectedSearchIndex = Math.min(rows - 1, selectedSearchIndex + 1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_UP) {
            List<SearchResult> results = buildSearchResults();
            int rows = Math.min(SEARCH_RESULT_LIMIT, results.size());
            if (rows > 0) selectedSearchIndex = Math.max(0, selectedSearchIndex - 1);
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            List<SearchResult> results = buildSearchResults();
            if (!results.isEmpty()) {
                int rows = Math.min(SEARCH_RESULT_LIMIT, results.size());
                int index = Math.max(0, Math.min(selectedSearchIndex, rows - 1));
                focusSearchResult(results.get(index));
            }
            else searchFocused = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_BACKSPACE) {
            if (event.hasControlDownWithQuirk()) {
                int end = searchQuery.length();
                while (end > 0 && Character.isWhitespace(searchQuery.charAt(end - 1))) end--;
                int start = end;
                while (start > 0 && !Character.isWhitespace(searchQuery.charAt(start - 1))) start--;
                searchQuery.delete(start, searchQuery.length());
            } else if (searchQuery.length() > 0) {
                searchQuery.deleteCharAt(searchQuery.length() - 1);
            }
            selectedSearchIndex = 0;
            searchSelectionInitialized = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_DELETE) {
            searchQuery.setLength(0);
            selectedSearchIndex = 0;
            searchSelectionInitialized = false;
            return true;
        }
        if (event.isPaste()) {
            String clip = this.minecraft.keyboardHandler.getClipboard();
            if (clip != null && !clip.isEmpty()) {
                searchQuery.append(clip.replace('\n', ' ').replace('\r', ' '));
                if (searchQuery.length() > 80) searchQuery.setLength(80);
            }
            selectedSearchIndex = 0;
            searchSelectionInitialized = false;
            return true;
        }
        return true;
    }

    private void renderSearchOverlay(GuiGraphics graphics, int mouseX, int mouseY) {
        if (!isSearchOverlayVisible()) return;
        var font = getFont();
        List<SearchResult> results = buildSearchResults();
        int modalX = searchModalX();
        int modalY = searchModalY(results);
        int modalW = searchModalWidth();
        int modalH = searchModalHeight(results);
        int inputX = modalX + 9;
        int inputY = modalY + 10;
        int inputW = modalW - 18;
        int inputH = searchInputHeight();
        int textY = inputY + (inputH - font.lineHeight) / 2 + 1;
        float animSpeed = (animationsEnabled && animationDurationMs > 0 && frameDeltaMs > 0)
            ? frameDeltaMs / Math.max(90f, animationDurationMs * 0.65f) : -1f;
        searchOverlayProgress = animateToward(searchOverlayProgress, 1f, animSpeed);
        float overlayAlpha = easeInOutCubic(searchOverlayProgress);

        // Minecraft allows only one built-in blur pass per frame. While the
        // search modal is visible, panel blur is skipped, so this remains the
        // only in-world blur call for the frame. In menu/panorama contexts the
        // background is already blurred by renderBackground().
        if (this.minecraft.level != null) {
            this.renderBlurredBackground(graphics);
        }
        graphics.fill(0, 0, this.width, this.height, applyAlpha(0xAA000000, overlayAlpha));

        var pose = graphics.pose();
        pose.pushMatrix();
        float modalScale = 0.965f + 0.035f * overlayAlpha;
        float modalCx = modalX + modalW / 2f;
        float modalCy = modalY + modalH / 2f;
        pose.translate(modalCx, modalCy);
        pose.scale(modalScale, modalScale);
        pose.translate(-modalCx, -modalCy);

        graphics.fill(modalX - 1, modalY - 1, modalX + modalW + 1, modalY + modalH + 1, applyAlpha(0xC0000000, overlayAlpha));
        graphics.fill(modalX, modalY, modalX + modalW, modalY + modalH, applyAlpha(0xF2111111, overlayAlpha));
        drawPanelBorder(graphics, modalX, modalY, modalX + modalW, modalY + modalH,
                applyAlpha(searchFocused ? TAB_ACCENT : 0x80333333, overlayAlpha));

        graphics.fill(inputX - 1, inputY - 1, inputX + inputW + 1, inputY + inputH + 1,
                applyAlpha(searchFocused ? TAB_ACCENT : 0x80333333, overlayAlpha));
        graphics.fill(inputX, inputY, inputX + inputW, inputY + inputH, applyAlpha(0xFF0A0A0A, overlayAlpha));

        String q = searchQuery.toString();
        String prefix = "Search: ";
        String display = prefix + q;
        graphics.drawString(font, ellipsize(display, inputW - 10), inputX + 5, textY,
                applyAlpha(TEXT_WHITE, overlayAlpha), false);
        if (searchFocused && ((System.currentTimeMillis() / 500L) % 2L == 0L)) {
            int cursorX = Math.min(inputX + inputW - 5, inputX + 5 + font.width(prefix + q));
            graphics.fill(cursorX, inputY + 3, cursorX + 1, inputY + inputH - 3, applyAlpha(TEXT_WHITE, overlayAlpha));
        }

        int listY = inputY + inputH + 8;
        if (q.isEmpty()) {
            pose.popMatrix();
            return;
        }
        if (results.isEmpty()) {
            int emptyH = searchLineHeight() + 8;
            graphics.fill(inputX, listY, inputX + inputW, listY + emptyH, applyAlpha(0xEC101010, overlayAlpha));
            graphics.drawString(font, "No matches", inputX + 5, listY + (emptyH - font.lineHeight) / 2 + 1,
                    applyAlpha(TEXT_WHITE, overlayAlpha), false);
            pose.popMatrix();
            return;
        }

        int rows = Math.min(SEARCH_RESULT_LIMIT, results.size());
        selectedSearchIndex = Math.max(0, Math.min(selectedSearchIndex, rows - 1));
        int rowY = listY;
        int selectedTargetY = listY;
        int selectedTargetH = searchResultHeight(results.get(selectedSearchIndex));
        for (int i = 0; i < rows; i++) {
            SearchResult result = results.get(i);
            int rowH = searchResultHeight(result);
            if (mouseX >= inputX && mouseX < inputX + inputW && mouseY >= rowY && mouseY < rowY + rowH) {
                selectedSearchIndex = i;
                selectedTargetY = rowY;
                selectedTargetH = rowH;
            }
            if (i == selectedSearchIndex) {
                selectedTargetY = rowY;
                selectedTargetH = rowH;
            }
            rowY += rowH + SEARCH_RESULT_GAP;
        }
        if (!searchSelectionInitialized) {
            searchSelectedY = selectedTargetY;
            searchSelectedHeight = selectedTargetH;
            searchSelectionInitialized = true;
        } else {
            float selectionSpeed = (animationsEnabled && frameDeltaMs > 0) ? Math.min(1f, frameDeltaMs / 80f) : -1f;
            searchSelectedY = animateToward(searchSelectedY, selectedTargetY, Math.max(1f, Math.abs(selectedTargetY - searchSelectedY)) * selectionSpeed);
            searchSelectedHeight = animateToward(searchSelectedHeight, selectedTargetH, Math.max(1f, Math.abs(selectedTargetH - searchSelectedHeight)) * selectionSpeed);
        }
        int selectedY = Math.round(searchSelectedY);
        int selectedH = Math.round(searchSelectedHeight);
        int selectedColor = applyAlpha((TAB_ACCENT & 0x00FFFFFF) | 0x32000000, overlayAlpha);
        graphics.fill(inputX, selectedY, inputX + inputW, selectedY + selectedH, selectedColor);
        graphics.fill(inputX, selectedY, inputX + 2, selectedY + selectedH, applyAlpha(TAB_ACCENT, overlayAlpha));

        rowY = listY;
        for (int i = 0; i < rows; i++) {
            SearchResult result = results.get(i);
            int rowH = searchResultHeight(result);
            renderSearchTreeResult(graphics, result, inputX, rowY, inputW, rowH, i == selectedSearchIndex, overlayAlpha);
            rowY += rowH + SEARCH_RESULT_GAP;
        }
        int selectedBorder = applyAlpha(TAB_ACCENT, overlayAlpha);
        graphics.fill(inputX, selectedY, inputX + inputW, selectedY + 1, selectedBorder);
        graphics.fill(inputX, selectedY + selectedH - 1, inputX + inputW, selectedY + selectedH, selectedBorder);
        graphics.fill(inputX, selectedY, inputX + 2, selectedY + selectedH, selectedBorder);
        graphics.fill(inputX + inputW - 1, selectedY, inputX + inputW, selectedY + selectedH, selectedBorder);
        pose.popMatrix();
    }

    private void renderSearchTreeResult(GuiGraphics graphics, SearchResult result,
                                        int x, int y, int w, int h, boolean selected, float alpha) {
        int bg = selected ? 0xB8171717 : 0xE9111111;
        graphics.fill(x, y, x + w, y + h, applyAlpha(bg, alpha));
        graphics.fill(x, y, x + 2, y + h, applyAlpha(result.panel.category.getColor(), alpha));

        int lineH = searchLineHeight();
        int moduleY = y + 5;
        int treeBaseX = x + 8;
        int moduleTextX = treeBaseX;
        String moduleName = result.entry.getModule().getName();
        graphics.drawString(font, ellipsize(moduleName, w - 18), moduleTextX, moduleY,
                applyAlpha(TEXT_WHITE, alpha), false);

        if (result.path().isEmpty()) {
            return;
        }

        for (int i = 0; i < result.path().size(); i++) {
            boolean isLast = i == result.path().size() - 1;
            int rowY = moduleY + lineH * (i + 1);
            int guideX = treeBaseX + i * INDENT_WIDTH;
            int jointY = rowY + font.lineHeight / 2;
            int lineColor = applyAlpha(isLast ? TAB_ACCENT : result.panel.category.getColor(), isLast ? alpha : alpha * 0.7f);

            graphics.fill(guideX, rowY - lineH + 4, guideX + 1, isLast ? jointY + 1 : rowY + lineH, lineColor);
            graphics.fill(guideX, jointY, guideX + INDENT_WIDTH / 2 + 1, jointY + 1, lineColor);

            for (int parent = 0; parent < i; parent++) {
                int parentX = treeBaseX + parent * INDENT_WIDTH;
                graphics.fill(parentX, rowY - 1, parentX + 1, rowY + lineH,
                        applyAlpha(result.panel.category.getColor(), alpha * 0.55f));
            }

            int textX = guideX + INDENT_WIDTH / 2 + 4;
            int available = x + w - 5 - textX;
            int textColor = applyAlpha(TEXT_WHITE, isLast ? alpha : alpha * 0.82f);
            graphics.drawString(font, ellipsize(result.path().get(i), available), textX, rowY, textColor, false);
        }
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        // Search overlay swallows printable characters when focused.
        if (searchFocused) {
            int cp = event.codepoint();
            if (cp >= 32 && cp < 0x10000 && searchQuery.length() < 80) {
                searchQuery.append((char) cp);
                selectedSearchIndex = 0;
                searchSelectionInitialized = false;
            }
            return true;
        }
        if (activeInput != null) {
            char c = (char) event.codepoint();
            if (activeInput.isHex) {
                if (c == '#' || Character.isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
                    activeInput.deleteSelection();
                    activeInput.text.insert(activeInput.cursor, c);
                    activeInput.cursor++;
                    activeInput.selStart = -1;
                }
            } else if (activeInput.isNumeric()) {
                if (Character.isDigit(c) || c == '-' || c == '.') {
                    activeInput.deleteSelection();
                    activeInput.text.insert(activeInput.cursor, c);
                    activeInput.cursor++;
                    activeInput.selStart = -1;
                }
            } else {
                if (c >= 32) {
                    activeInput.deleteSelection();
                    activeInput.text.insert(activeInput.cursor, c);
                    activeInput.cursor++;
                    activeInput.selStart = -1;
                }
            }
            return true;
        }
        if (activeMultiSelectEntry != null && activeMultiSelectEntry.expandedMultiSelect != null) {
            char c = (char) event.codepoint();
            activeMultiSelectEntry.handleMultiSelectChar(c);
            return true;
        }
        if (activeListSettingEntry != null && activeListSettingEntry.expandedListSetting != null) {
            char c = (char) event.codepoint();
            activeListSettingEntry.handleListSettingChar(c);
            return true;
        }
        if (activeStringListEntry != null && activeStringListEntry.expandedStringList != null) {
            char c = (char) event.codepoint();
            activeStringListEntry.handleStringListChar(c);
            return true;
        }
        if (activeMapSettingEntry != null && activeMapSettingEntry.expandedMapSetting != null) {
            char c = (char) event.codepoint();
            activeMapSettingEntry.handleMapSettingChar(c);
            return true;
        }
        if (activeTab == TAB_PROFILES) {
            if (profilesTab.charTyped(event.codepoint())) return true;
        }
        if (activeTab == TAB_KITS) {
            if (kitManagerTab.charTyped(event.codepoint())) return true;
        }
        if (activeTab == TAB_HUD_EDITOR) {
            if (hudEditorTab.charTyped(event.codepoint())) return true;
        }
        if (BuildConstants.DEV_BUILD && activeTab == TAB_DEBUG && debugTab != null) {
            if (((DebugTab) debugTab).handleCharTyped((char) event.codepoint(), 0)) return true;
        }
        return super.charTyped(event);
    }

    // ═══ Package-private helpers for extracted classes ═══

    public float getPanelScale() {
        if (this.minecraft == null) return 1.0f;
        double guiScale = this.minecraft.getWindow().getGuiScale();
        return (float) (clickguiScale / guiScale);
    }

    /**
     * Half a screen pixel expressed in vanilla virtual units. Adding this to a
     * vanilla virtual mouse coord before dividing by {@link #getPanelScale()}
     * aligns the result with the centers of the rasterized pixels (which is
     * what Minecraft's {@code GuiGraphics.fill} actually covers). Without this
     * shift, fractional {@link #clickguiScale} settings or panel-y positions
     * produce a one-pixel mismatch between rendered module rows and their
     * hover/click hitboxes.
     */
    private double pixelCenterOffset() {
        if (this.minecraft == null) return 0.0;
        double guiScale = this.minecraft.getWindow().getGuiScale();
        return 0.5 / guiScale;
    }

    public void clampPanel(Panel panel) {
        float ps = getPanelScale();
        int vw = (int)(this.width / ps);
        int vh = (int)((this.height - getTabBarHeight()) / ps);
        panel.x = Math.max(0, Math.min(panel.x, vw - PANEL_WIDTH));
        panel.y = Math.max(0, Math.min(panel.y, vh - HEADER_HEIGHT));
    }

    public void syncPanelPositions() {
        Map<String, int[]> positions = new LinkedHashMap<>();
        for (Panel panel : modulesTab.panels) {
            // Save intended (unclamped) positions so they restore correctly on larger screens
            positions.put(ConfigManager.slug(panel.category.getDisplayName()),
                    new int[]{panel.intendedX, panel.intendedY});
        }
        ConfigManager.get().setPanelPositions(positions);
    }

    public void enablePanelScissor(GuiGraphics graphics, int vLeft, int vTop, int vRight, int vBottom) {
        float ps = getPanelScale();
        if (ps >= 1.0f) {
            graphics.enableScissor(vLeft, vTop, vRight, vBottom);
            return;
        }
        int sLeft = Mth.floor(vLeft * ps);
        int sTop = Mth.floor(vTop * ps);
        int sRight = Mth.ceil(vRight * ps);
        int sBottom = Mth.ceil(vBottom * ps);
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(1.0f / ps, 1.0f / ps);
        graphics.enableScissor(sLeft, sTop, sRight, sBottom);
        pose.popMatrix();
    }

    public void drawPanelBorder(GuiGraphics graphics, int left, int top, int right, int bottom, int color) {
        double guiScale = this.minecraft.getWindow().getGuiScale();
        double effectiveScale = guiScale * getPanelScale();
        float d = (float) (1.0 / effectiveScale);

        float l = left - d;
        float t = top - d;
        float r = right + d;
        float b = bottom + d;

        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(d, d);
        float sf = (float) effectiveScale;
        int pl = Math.round(l * sf);
        int pt = Math.round(t * sf);
        int pr = Math.round(r * sf);
        int pb = Math.round(b * sf);

        graphics.fill(pl, pt, pr, pt + 1, color);   // top
        graphics.fill(pl, pb - 1, pr, pb, color);    // bottom
        graphics.fill(pl, pt, pl + 1, pb, color);    // left
        graphics.fill(pr - 1, pt, pr, pb, color);    // right
        pose.popMatrix();
    }

    public void drawHorizontalSeparator(GuiGraphics graphics, int left, int y, int right, int color) {
        double guiScale = this.minecraft.getWindow().getGuiScale();
        double effectiveScale = guiScale * getPanelScale();
        float d = (float) (1.0 / effectiveScale);
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(d, d);
        float sf = (float) effectiveScale;
        int pl = Math.round(left * sf);
        int pr = Math.round(right * sf);
        int py = Math.round(y * sf);
        graphics.fill(pl, py, pr, py + 1, color);
        pose.popMatrix();
    }

    public void drawArrow(GuiGraphics graphics, int x, int y, float progress, int color) {
        var pose = graphics.pose();
        int w = font.width(">");
        int h = font.lineHeight;
        float cx = x + w / 2f;
        float cy = y + h / 2f;
        float eased = easeInOutCubic(progress);
        pose.pushMatrix();
        float angle = 90f * eased;
        float tx = -1f * (1f - eased);
        float ty = 3f * eased;
        if (angle != 0f) {
            pose.rotateAbout((float) Math.toRadians(angle), cx, cy);
        }
        pose.translate(tx, ty);
        graphics.drawString(font, ">", x, y, color, false);
        pose.popMatrix();
    }

    public String ellipsize(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String ellipsis = "...";
        int ellipsisW = font.width(ellipsis);
        if (maxWidth <= ellipsisW) return ellipsis;
        int available = maxWidth - ellipsisW;
        int end = text.length();
        while (end > 0 && font.width(text.substring(0, end)) > available) end--;
        return text.substring(0, end) + ellipsis;
    }

    public int textCursorFromMouse(double mx, int px, String text) {
        boolean isColorPicker = activeInput != null && activeInput.colorPickerRow >= 0;
        int inputX = px + (isColorPicker ? 1 : 2);
        int scroll = activeInput != null ? activeInput.scrollOffset : 0;
        int best = 0;
        double bestDist = Math.abs(mx - (inputX - scroll));
        for (int i = 1; i <= text.length(); i++) {
            double posX = inputX - scroll + font.width(text.substring(0, i));
            double dist = Math.abs(mx - posX);
            if (dist < bestDist) {
                best = i;
                bestDist = dist;
            }
        }
        return best;
    }

    public void confirmInput() {
        if (activeInput == null) return;
        if (activeInput.setting instanceof ColorSetting cs && activeInput.colorPickerRow >= 0) {
            for (Panel panel : modulesTab.panels) {
                for (ModuleEntry entry : panel.entries) {
                    if (entry.expandedColor == cs) {
                        entry.confirmColorPickerInput(activeInput.colorPickerRow, activeInput.text.toString());
                        break;
                    }
                }
            }
        } else if (activeInput.setting instanceof MapSetting<?, ?> ms && activeInput.colorPickerRow >= 0) {
            for (Panel panel : modulesTab.panels) {
                for (ModuleEntry entry : panel.entries) {
                    if (entry.expandedMapSetting == ms) {
                        entry.confirmMapColorPickerInput(ms, activeInput.colorPickerRow, activeInput.text.toString());
                        break;
                    }
                }
            }
        } else if (activeInput.setting instanceof NumberSetting<?> num) {
            try {
                double value = Double.parseDouble(activeInput.text.toString());
                num.setFromDouble(value);
            } catch (NumberFormatException ignored) {}
        } else if (activeInput.setting instanceof StringSetting str) {
            str.setValue(activeInput.text.toString());
        }
        activeInput = null;
    }

    public void cancelInput() {
        activeInput = null;
    }

    public void resetTransientUiState() {
        activePressX = -1;
        activePressY = -1;
        draggingPanel = null;
        dragged = false;

        activeInput = null;
        expandedEnum = null;
        listeningKeybind = null;
        tooltipTarget = null;
        tooltipText = null;
        lastTooltipTarget = null;
        tooltipHoverStartNanos = 0;
        tooltipFadeAlpha = 0f;
        searchFocused = false;
        searchQuery.setLength(0);
        selectedSearchIndex = 0;
        searchOverlayProgress = 0f;
        searchSelectionInitialized = false;
        clearSearchSpotlight();

        if (modulesTab != null) {
            closeAllColorPickers();
            for (Panel panel : modulesTab.panels) {
                panel.mouseReleased();
            }
        } else {
            activeMultiSelectEntry = null;
            activeListSettingEntry = null;
            activeStringListEntry = null;
            activeMapSettingEntry = null;
        }
    }

    public void closeAllColorPickers() {
        for (Panel panel : modulesTab.panels) {
            for (ModuleEntry entry : panel.entries) {
                entry.expandedColor = null;
                entry.colorPickerDrag = null;
                if (entry.expandedMultiSelect != null) {
                    entry.closeMultiSelect();
                }
                if (entry.expandedListSetting != null) {
                    entry.closeListSetting();
                }
                if (entry.expandedMapSetting != null) {
                    entry.closeMapSetting();
                }
            }
        }
        activeMultiSelectEntry = null;
        activeListSettingEntry = null;
        activeStringListEntry = null;
        activeMapSettingEntry = null;
    }
}
