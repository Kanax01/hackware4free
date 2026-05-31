package me.hackware.client.screen;

import java.util.List;

import org.lwjgl.glfw.GLFW;

import me.hackware.client.systems.config.MacroConfig;
import me.hackware.client.systems.config.MacroConfig.Macro;
import me.hackware.client.systems.modules.settings.KeybindSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Editor screen for a single macro. Uses native Minecraft UI elements
 * (EditBox, Button, ObjectSelectionList) following the same pattern as
 * {@link RelationsScreen}.
 *
 * <p>Layout:
 * <ul>
 *   <li>Top section: macro name field + keybind button</li>
 *   <li>Center: scrollable list of commands/messages</li>
 *   <li>Bottom: command input field + action buttons</li>
 * </ul>
 */
public class MacroEditScreen extends Screen {

    private static final int HEADER_HEIGHT = 64;
    private static final int FOOTER_HEIGHT = 56;
    private static final int ENTRY_HEIGHT = 18;

    private final Screen parentScreen;
    private final Macro macro;

    // Widgets
    private EditBox nameInput;
    private Button keybindButton;
    private CommandList commandList;
    private EditBox commandInput;
    private Button removeCommandButton;
    private Button moveUpButton;
    private Button moveDownButton;

    // Keybind capture state
    private boolean listeningForKey = false;

    public MacroEditScreen(Screen parentScreen, Macro macro) {
        super(Component.literal("Edit Macro"));
        this.parentScreen = parentScreen;
        this.macro = macro;
    }

    @Override
    protected void init() {
        super.init();

        int centerX = this.width / 2;

        // ─── Header: Name + Keybind ───
        // Name label + field
        int nameFieldWidth = 160;
        this.nameInput = new EditBox(this.font, centerX - nameFieldWidth / 2 - 50, 12, nameFieldWidth, 20, Component.literal("Name"));
        this.nameInput.setValue(macro.getName());
        this.nameInput.setMaxLength(32);
        this.nameInput.setResponder(text -> {
            macro.setName(text);
            MacroConfig.get().update(macro);
        });
        this.addRenderableWidget(this.nameInput);

        // Keybind button
        int kbWidth = 80;
        this.keybindButton = this.addRenderableWidget(
            Button.builder(Component.literal("[" + macro.getKeyName() + "]"), button -> startListening())
                .pos(centerX + nameFieldWidth / 2 - 50 + 4, 12)
                .size(kbWidth, 20)
                .build()
        );

        // ─── Title label for commands section ───
        // (Rendered in render() method)

        // ─── Command list ───
        this.commandList = new CommandList(this.minecraft, this.width, this.height, HEADER_HEIGHT, FOOTER_HEIGHT, ENTRY_HEIGHT);
        this.addRenderableWidget(this.commandList);
        rebuildCommandList();

        // ─── Footer: command input + buttons ───
        int inputWidth = 200;
        this.commandInput = new EditBox(this.font, centerX - inputWidth / 2, this.height - 52, inputWidth, 18, Component.literal("Command"));
        this.commandInput.setHint(Component.literal("Type message or /command..."));
        this.commandInput.setMaxLength(256);
        this.addRenderableWidget(this.commandInput);

        // Action buttons row
        int btnY = this.height - 28;
        int btnW = 46;
        int gap = 4;
        int totalBtnsW = btnW * 4 + gap * 3 + 4 + 60; // 4 small btns + done
        int startX = centerX - totalBtnsW / 2;

        this.addRenderableWidget(
            Button.builder(Component.literal("Add"), button -> addCommand())
                .pos(startX, btnY)
                .size(btnW, 20)
                .build()
        );

        this.removeCommandButton = this.addRenderableWidget(
            Button.builder(Component.literal("Del"), button -> removeCommand())
                .pos(startX + btnW + gap, btnY)
                .size(btnW, 20)
                .build()
        );
        this.removeCommandButton.active = false;

        this.moveUpButton = this.addRenderableWidget(
            Button.builder(Component.literal("\u25B2 Up"), button -> moveCommand(-1))
                .pos(startX + (btnW + gap) * 2, btnY)
                .size(btnW, 20)
                .build()
        );
        this.moveUpButton.active = false;

        this.moveDownButton = this.addRenderableWidget(
            Button.builder(Component.literal("\u25BC Dn"), button -> moveCommand(1))
                .pos(startX + (btnW + gap) * 3, btnY)
                .size(btnW, 20)
                .build()
        );
        this.moveDownButton.active = false;

        this.addRenderableWidget(
            Button.builder(Component.translatable("gui.done"), button -> this.onClose())
                .pos(startX + (btnW + gap) * 4, btnY)
                .size(60, 20)
                .build()
        );
    }

    private void rebuildCommandList() {
        this.commandList.clearEntries();
        for (int i = 0; i < macro.getCommands().size(); i++) {
            this.commandList.addEntry(new CommandList.Entry(macro.getCommands().get(i), i));
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        // Name label
        graphics.drawString(this.font, "Name:", this.nameInput.getX() - 35, this.nameInput.getY() + 6, 0xFFAAAAAA);

        // Section title
        graphics.drawCenteredString(this.font, "Commands", this.width / 2, HEADER_HEIGHT - 12, 0xFFFFFFFF);

        // Update button states
        CommandList.Entry selected = this.commandList.getSelected();
        boolean hasSelection = selected != null;
        this.removeCommandButton.active = hasSelection;
        this.moveUpButton.active = hasSelection && selected.getIndex() > 0;
        this.moveDownButton.active = hasSelection && selected.getIndex() < macro.getCommands().size() - 1;

        // Empty state
        if (this.commandList.children().isEmpty()) {
            graphics.drawCenteredString(this.font, "No commands — add one below",
                    this.width / 2, this.height / 2 - this.font.lineHeight / 2, 0xFF888888);
        }

        // Keybind button label (update dynamically)
        if (listeningForKey) {
            this.keybindButton.setMessage(Component.literal("> ... <").withStyle(s -> s.withColor(0xFFFF55)));
        } else {
            this.keybindButton.setMessage(Component.literal("[" + macro.getKeyName() + "]"));
        }
    }

    // ─── Keybind capture ───

    private void startListening() {
        listeningForKey = true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (listeningForKey) {
            int keyCode = event.key();
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                // Escape clears the keybind
                macro.setKeyCode(GLFW.GLFW_KEY_UNKNOWN);
            } else {
                macro.setKeyCode(keyCode);
            }
            listeningForKey = false;
            MacroConfig.get().update(macro);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean consumed) {
        if (listeningForKey) {
            int button = event.buttonInfo().button();
            macro.setKeyCode(KeybindSetting.fromMouseButton(button));
            listeningForKey = false;
            MacroConfig.get().update(macro);
            return true;
        }
        return super.mouseClicked(event, consumed);
    }

    // ─── Command actions ───

    private void addCommand() {
        String text = this.commandInput.getValue().trim();
        if (text.isEmpty()) return;
        macro.getCommands().add(text);
        MacroConfig.get().update(macro);
        this.commandInput.setValue("");
        rebuildCommandList();
        // Select the newly added entry
        if (!this.commandList.children().isEmpty()) {
            this.commandList.setSelected(this.commandList.children().get(this.commandList.children().size() - 1));
        }
    }

    private void removeCommand() {
        CommandList.Entry selected = this.commandList.getSelected();
        if (selected == null) return;
        int idx = selected.getIndex();
        if (idx >= 0 && idx < macro.getCommands().size()) {
            macro.getCommands().remove(idx);
            MacroConfig.get().update(macro);
            rebuildCommandList();
        }
    }

    private void moveCommand(int direction) {
        CommandList.Entry selected = this.commandList.getSelected();
        if (selected == null) return;
        int idx = selected.getIndex();
        int newIdx = idx + direction;
        if (newIdx < 0 || newIdx >= macro.getCommands().size()) return;

        List<String> cmds = macro.getCommands();
        String temp = cmds.get(idx);
        cmds.set(idx, cmds.get(newIdx));
        cmds.set(newIdx, temp);
        MacroConfig.get().update(macro);
        rebuildCommandList();
        // Re-select at new position
        if (newIdx >= 0 && newIdx < this.commandList.children().size()) {
            this.commandList.setSelected(this.commandList.children().get(newIdx));
        }
    }

    @Override
    public void onClose() {
        // Ensure name is saved
        macro.setName(this.nameInput.getValue().trim().isEmpty() ? "Unnamed" : this.nameInput.getValue().trim());
        MacroConfig.get().update(macro);
        this.minecraft.setScreen(new MacrosScreen(this.parentScreen));
    }

    // ─── Scrollable command list ───

    public static class CommandList extends ObjectSelectionList<CommandList.Entry> {

        public CommandList(Minecraft minecraft, int width, int height, int top, int bottom, int entryHeight) {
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

        public static class Entry extends ObjectSelectionList.Entry<Entry> {
            private final String command;
            private final int index;

            public Entry(String command, int index) {
                this.command = command;
                this.index = index;
            }

            public String getCommand() { return command; }
            public int getIndex() { return index; }

            @Override
            public Component getNarration() {
                return Component.literal(command);
            }

            @Override
            public void renderContent(GuiGraphics graphics, int mouseX, int mouseY, boolean hovered, float deltaTicks) {
                Minecraft mc = Minecraft.getInstance();
                int textY = this.getContentY() + (this.getContentHeight() - mc.font.lineHeight) / 2 + 1;

                // Index number
                String indexStr = (index + 1) + ". ";
                graphics.drawString(mc.font, indexStr, this.getContentX() + 2, textY, 0xFF888888);

                // Command text
                int indexWidth = mc.font.width(indexStr);
                boolean isSlashCmd = command.startsWith("/");
                int cmdColor = isSlashCmd ? 0xFFFFAA00 : 0xFFFFFFFF;
                String displayCmd = command;
                int maxWidth = this.getContentWidth() - indexWidth - 6;
                if (mc.font.width(displayCmd) > maxWidth) {
                    displayCmd = mc.font.plainSubstrByWidth(displayCmd, maxWidth - mc.font.width("...")) + "...";
                }
                graphics.drawString(mc.font, displayCmd, this.getContentX() + 2 + indexWidth, textY, cmdColor);
            }
        }
    }
}
