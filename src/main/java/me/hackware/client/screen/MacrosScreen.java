package me.hackware.client.screen;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.screen.clickgui.tabs.TabBarSystem;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.MacroConfig;
import me.hackware.client.systems.config.MacroConfig.Macro;

import static me.hackware.client.screen.clickgui.GuiConstants.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

import static me.hackware.client.screen.clickgui.GuiUtils.animateTowardTimed;

/**
 * Macro management screen with header/tab bar, scrollable list, and footer buttons.
 * Follows the same native-UI pattern as {@link RelationsScreen}.
 */
public class MacrosScreen extends Screen {

    private static final int FOOTER_HEIGHT = 64;
    private static final int ENTRY_HEIGHT = 24;

    private final Screen parentScreen;
    private MacroList macroList;
    private Button editButton;
    private Button deleteButton;
    private int tabBarActiveTab = TAB_MACROS;
    private float tabIndicatorLeft = -1f;
    private float tabIndicatorRight = -1f;
    private long lastTabRenderNanos = 0L;

    public MacrosScreen(Screen parentScreen) {
        super(Component.empty());
        this.parentScreen = parentScreen;
    }

    public Screen getParentScreen() {
        return parentScreen;
    }

    private int getRenderedTabBarHeight() {
        return getTabBarHeight(this.minecraft);
    }

    private int getHeaderHeight() {
        return getRenderedTabBarHeight() + 4;
    }

    @Override
    protected void init() {
        super.init();
        ClickGUIScreen.ensureTabsRegistered();
        tabBarActiveTab = TAB_MACROS;

        // --- Scrollable macro list ---
        this.macroList = new MacroList(this.minecraft, this.width, this.height, getHeaderHeight(), FOOTER_HEIGHT, ENTRY_HEIGHT);
        this.addRenderableWidget(this.macroList);
        rebuildList();

        // --- Footer buttons ---
        // Row 1: Edit / Delete
        this.editButton = this.addRenderableWidget(
            Button.builder(Component.literal("Edit"), button -> editSelected())
                .pos(this.width / 2 - 102, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.editButton.active = false;

        this.deleteButton = this.addRenderableWidget(
            Button.builder(Component.literal("Delete"), button -> deleteSelected())
                .pos(this.width / 2 + 2, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.deleteButton.active = false;

        // Row 2: Add / Done
        this.addRenderableWidget(
            Button.builder(Component.literal("Add Macro"), button -> addMacro())
                .pos(this.width / 2 - 102, this.height - 28)
                .size(100, 20)
                .build()
        );

        this.addRenderableWidget(
            Button.builder(Component.translatable("gui.done"), button -> this.onClose())
                .pos(this.width / 2 + 2, this.height - 28)
                .size(100, 20)
                .build()
        );
    }

    private void rebuildList() {
        this.macroList.clearEntries();
        List<Macro> macros = MacroConfig.get().getAll();
        for (Macro macro : macros) {
            this.macroList.addEntry(new MacroList.Entry(macro));
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        // ─── Tab bar ───
        float tabAnimSpeed = getTabAnimationSpeed();
        float tabScale = getFixedUiScale(this.minecraft);
        int logicalMouseX = (int) Math.floor(mouseX / tabScale);
        int logicalMouseY = (int) Math.floor(mouseY / tabScale);
        int logicalScreenWidth = Math.max(1, (int) Math.ceil(this.width / (double) tabScale));
        int tabStripWidth = getTotalTabWidth();
        int tabStripLeft = Math.max(0, (logicalScreenWidth - tabStripWidth) / 2);
        int tabStripRight = tabStripLeft + tabStripWidth;
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.scale(tabScale, tabScale);

        graphics.fill(tabStripLeft, 0, tabStripRight, TAB_HEIGHT, TAB_BAR_BG);

        int activeLeft = -1;
        int activeRight = -1;
        int tabX = tabStripLeft;
        for (TabBarSystem.RegisteredTab tab : TabBarSystem.getTabs()) {
            int tabWidth = font.width(tab.label()) + TAB_PADDING_H * 2;
            boolean isActive = tab.id() == tabBarActiveTab;
            boolean isHovered = logicalMouseX >= tabX && logicalMouseX < tabX + tabWidth
                    && logicalMouseY >= 0 && logicalMouseY < TAB_HEIGHT;
            if (isHovered) {
                graphics.fill(tabX, 0, tabX + tabWidth, TAB_HEIGHT, TAB_HOVER_BG);
            }
            if (isActive) {
                activeLeft = tabX;
                activeRight = tabX + tabWidth;
            }
            int textColor = isActive ? TEXT_WHITE : TEXT_GRAY;
            int textY = (TAB_HEIGHT - font.lineHeight) / 2 + 1;
            graphics.drawString(font, tab.label(), tabX + TAB_PADDING_H, textY, textColor, true);
            tabX += tabWidth;
        }

        if (activeLeft >= 0 && activeRight > activeLeft) {
            Integer seedTabId = tabIndicatorLeft < 0f || tabIndicatorRight < 0f
                    ? TabBarSystem.consumeIndicatorSeedTabId(tabBarActiveTab)
                    : null;
            if (tabIndicatorLeft < 0f || tabIndicatorRight < 0f) {
                int[] seedBounds = seedTabId != null
                        ? TabBarSystem.getTabBounds(font, logicalScreenWidth, seedTabId, false)
                        : null;
                tabIndicatorLeft = seedBounds != null ? seedBounds[0] : activeLeft;
                tabIndicatorRight = seedBounds != null ? seedBounds[1] : activeRight;
            } else {
                float durationMs = getTabAnimationDurationMs();
                tabIndicatorLeft = animateTowardTimed(tabIndicatorLeft, activeLeft, tabAnimSpeed, durationMs);
                tabIndicatorRight = animateTowardTimed(tabIndicatorRight, activeRight, tabAnimSpeed, durationMs);
            }

            int indicatorLeft = Math.round(tabIndicatorLeft);
            int indicatorRight = Math.round(tabIndicatorRight);
            if (indicatorRight > indicatorLeft) {
                graphics.fill(indicatorLeft, TAB_HEIGHT - 1, indicatorRight, TAB_HEIGHT, TAB_ACCENT);
            }
        }

        pose.popMatrix();

        // ─── Update button states ───
        MacroList.Entry selected = this.macroList.getSelected();
        boolean hasSelection = selected != null;
        this.editButton.active = hasSelection;
        this.deleteButton.active = hasSelection;

        // ─── Empty state ───
        if (this.macroList.children().isEmpty()) {
            graphics.drawCenteredString(this.font, "No macros", this.width / 2,
                    this.height / 2 - this.font.lineHeight / 2, 0xAAAAAA);
        }
    }

    // ─── Tab bar click handling ───

    private boolean handleTabBarClick(double mouseX, double mouseY, int button) {
        ClickGUIScreen.ensureTabsRegistered();
        float tabScale = getFixedUiScale(this.minecraft);
        double logicalMouseX = mouseX / tabScale;
        double logicalMouseY = mouseY / tabScale;
        if (button != 0 || mouseY < 0 || mouseY >= getRenderedTabBarHeight() || logicalMouseY >= TAB_HEIGHT) return false;
        int tabX = Math.max(0, (Math.max(1, (int) Math.ceil(this.width / (double) tabScale)) - getTotalTabWidth()) / 2);
        for (TabBarSystem.RegisteredTab tab : TabBarSystem.getTabs()) {
            int tabWidth = font.width(tab.label()) + TAB_PADDING_H * 2;
            if (logicalMouseX >= tabX && logicalMouseX < tabX + tabWidth) {
                TabBarSystem.prepareIndicatorTransition(tabBarActiveTab, tab.id());
                tabBarActiveTab = tab.id();
                if (tab.id() == TAB_MACROS) return true; // already here
                ClickGUIScreen.openTab(ClickGUIScreen.resolveClickGuiParent(this), tab.id());
                return true;
            }
            tabX += tabWidth;
        }
        return false;
    }

    private int getTotalTabWidth() {
        int totalWidth = 0;
        for (TabBarSystem.RegisteredTab tab : TabBarSystem.getTabs()) {
            totalWidth += font.width(tab.label()) + TAB_PADDING_H * 2;
        }
        return totalWidth;
    }

    private float getTabAnimationSpeed() {
        long now = System.nanoTime();
        if (lastTabRenderNanos == 0L) {
            lastTabRenderNanos = now;
            return 0f;
        }
        float deltaMs = (now - lastTabRenderNanos) / 1_000_000f;
        lastTabRenderNanos = now;
        return deltaMs;
    }

    private float getTabAnimationDurationMs() {
        Object value = ConfigManager.get().getClientSetting("animation-duration", 180);
        return value instanceof Number number ? Math.max(1, number.floatValue()) : 180f;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean consumed) {
        if (handleTabBarClick(event.x(), event.y(), event.buttonInfo().button())) return true;
        return super.mouseClicked(event, consumed);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(null);
    }

    // ─── Actions ───

    private void addMacro() {
        Macro macro = new Macro("New Macro");
        MacroConfig.get().add(macro);
        this.minecraft.setScreen(new MacroEditScreen(this, macro));
    }

    private void editSelected() {
        MacroList.Entry selected = this.macroList.getSelected();
        if (selected == null) return;
        this.minecraft.setScreen(new MacroEditScreen(this, selected.getMacro()));
    }

    private void deleteSelected() {
        MacroList.Entry selected = this.macroList.getSelected();
        if (selected == null) return;

        Macro macro = selected.getMacro();
        this.minecraft.setScreen(new ConfirmScreen(
            confirmed -> {
                if (confirmed) {
                    MacroConfig.get().remove(macro);
                }
                this.minecraft.setScreen(new MacrosScreen(this.parentScreen));
            },
            Component.literal("Delete Macro"),
            Component.literal("Are you sure you want to delete \"" + macro.getName() + "\"?")
        ));
    }

    // ─── Scrollable list widget ───

    public static class MacroList extends ObjectSelectionList<MacroList.Entry> {

        public MacroList(Minecraft minecraft, int width, int height, int top, int bottom, int entryHeight) {
            super(minecraft, width, height - top - bottom, top, entryHeight);
        }

        public void clearEntries() {
            super.clearEntries();
        }

        @Override
        public int addEntry(Entry entry) {
            return super.addEntry(entry);
        }

        @Override
        public int getRowWidth() {
            return 300;
        }

        @Override
        protected void renderSelection(GuiGraphics graphics, Entry entry, int color) {
            int x = entry.getX();
            int y = entry.getY();
            int r = x + entry.getWidth();
            int b = y + entry.getHeight();
            graphics.fill(x, y, r, b, color);
            graphics.fill(x + 1, y + 1, r - 1, b - 1, 0xFF000000);
        }

        // ─── List entry ───

        public static class Entry extends ObjectSelectionList.Entry<Entry> {
            private final Macro macro;

            public Entry(Macro macro) {
                this.macro = macro;
            }

            public Macro getMacro() { return macro; }

            @Override
            public Component getNarration() {
                return Component.literal(macro.getName());
            }

            @Override
            public void renderContent(GuiGraphics graphics, int mouseX, int mouseY, boolean hovered, float deltaTicks) {
                Minecraft mc = Minecraft.getInstance();
                int textY = this.getContentY() + (this.getContentHeight() - mc.font.lineHeight) / 2 + 1;

                // Macro name
                graphics.drawString(mc.font, macro.getName(), this.getContentX() + 4, textY, 0xFFFFFFFF);

                // Right-aligned: keybind + command count
                String keyLabel = "[" + macro.getKeyName() + "]";
                String countLabel = macro.getCommands().size() + " cmd" + (macro.getCommands().size() != 1 ? "s" : "");
                String rightText = keyLabel + "  " + countLabel;
                int rightWidth = mc.font.width(rightText);
                graphics.drawString(mc.font, rightText, this.getContentRight() - rightWidth - 4, textY, 0xFFAAAAAA);
            }
        }
    }
}
