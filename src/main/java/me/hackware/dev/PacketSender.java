package me.hackware.dev;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.entity.CommandBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Packet sender widget for the Debug tab.
 * Syntax: .PacketName ARG1 ARG2 ...
 * Autocompletes packet names and enum values.
 */
public final class PacketSender {

    private static final Minecraft mc = Minecraft.getInstance();

    // ─── Colors ───
    private static final int BG = 0xFF1E1E2E;
    private static final int BORDER = 0xFF3B3B4F;
    private static final int FOCUS_BORDER = 0xFF4FC3F7;
    private static final int TEXT_COLOR = 0xFFE0E0E0;
    private static final int PLACEHOLDER_COLOR = 0xFF666666;
    private static final int AUTOCOMPLETE_BG = 0xFF1A1A2A;
    private static final int AUTOCOMPLETE_SELECTED = 0xFF2E4058;
    private static final int AUTOCOMPLETE_TEXT = 0xFFCCCCCC;
    private static final int AUTOCOMPLETE_HIGHLIGHT = 0xFF4FC3F7;
    private static final int ERROR_COLOR = 0xFFFF4444;
    private static final int SUCCESS_COLOR = 0xFF44FF44;

    private static final int HEIGHT = 16;
    private static final int AUTOCOMPLETE_LINE_HEIGHT = 12;
    private static final int MAX_SUGGESTIONS = 8;

    // ─── Packet registry ───
    private static final List<PacketDef> PACKET_DEFS = new ArrayList<>();

    static {
        // Register all usable serverbound packets
        reg("ServerboundAcceptTeleportationPacket", "id", new String[]{"<int>"});
        reg("ServerboundBlockEntityTagQueryPacket", "transactionId pos", new String[]{"<int>"}, new String[]{"<x,y,z>"});
        reg("ServerboundChangeDifficultyPacket", "difficulty", new String[]{"PEACEFUL", "EASY", "NORMAL", "HARD"});
        reg("ServerboundChangeGameModePacket", "mode", new String[]{"SURVIVAL", "CREATIVE", "ADVENTURE", "SPECTATOR"});
        reg("ServerboundChatAckPacket", "offset", new String[]{"<int>"});
        reg("ServerboundChatCommandPacket", "command", new String[]{"<text>"});
        reg("ServerboundChatPacket", "message", new String[]{"<text>"});
        reg("ServerboundChunkBatchReceivedPacket", "desiredChunksPerTick", new String[]{"<float>"});
        reg("ServerboundClientCommandPacket", "action", enumVals(ServerboundClientCommandPacket.Action.class));
        reg("ServerboundClientTickEndPacket", "");
        reg("ServerboundCommandSuggestionPacket", "id text", new String[]{"<int>"}, new String[]{"<text>"});
        reg("ServerboundContainerButtonClickPacket", "containerId buttonId", new String[]{"<int>"}, new String[]{"<int>"});
        reg("ServerboundContainerClosePacket", "containerId", new String[]{"0"});
        reg("ServerboundContainerSlotStateChangedPacket", "slotId containerId newState",
                new String[]{"<int>"}, new String[]{"<int>"}, new String[]{"true", "false"});
        reg("ServerboundEntityTagQueryPacket", "transactionId entityId", new String[]{"<int>"}, new String[]{"<int>"});
        reg("ServerboundInteractPacket.Attack", "entityId sneaking", new String[]{"<int>"}, new String[]{"true", "false"});
        reg("ServerboundInteractPacket.Interact", "entityId hand sneaking",
                new String[]{"<int>"}, enumVals(InteractionHand.class), new String[]{"true", "false"});
        reg("ServerboundJigsawGeneratePacket", "pos levels keepJigsaws",
                new String[]{"<x,y,z>"}, new String[]{"<int>"}, new String[]{"true", "false"});
        reg("ServerboundLockDifficultyPacket", "locked", new String[]{"true", "false"});
        reg("ServerboundMovePlayerPacket.Pos", "x y z onGround",
                new String[]{"<double>"}, new String[]{"<double>"}, new String[]{"<double>"}, new String[]{"true", "false"});
        reg("ServerboundMovePlayerPacket.PosRot", "x y z yaw pitch onGround",
                new String[]{"<double>"}, new String[]{"<double>"}, new String[]{"<double>"},
                new String[]{"<float>"}, new String[]{"<float>"}, new String[]{"true", "false"});
        reg("ServerboundMovePlayerPacket.Rot", "yaw pitch onGround",
                new String[]{"<float>"}, new String[]{"<float>"}, new String[]{"true", "false"});
        reg("ServerboundMovePlayerPacket.StatusOnly", "onGround", new String[]{"true", "false"});
        reg("ServerboundMoveVehiclePacket", "x y z yaw pitch onGround",
                new String[]{"<double>"}, new String[]{"<double>"}, new String[]{"<double>"},
                new String[]{"<float>"}, new String[]{"<float>"}, new String[]{"true", "false"});
        reg("ServerboundPaddleBoatPacket", "left right", new String[]{"true", "false"}, new String[]{"true", "false"});
        reg("ServerboundPickItemFromBlockPacket", "pos includeData", new String[]{"<x,y,z>"}, new String[]{"true", "false"});
        reg("ServerboundPickItemFromEntityPacket", "entityId includeData", new String[]{"<int>"}, new String[]{"true", "false"});
        reg("ServerboundPlayerAbilitiesPacket", "flying", new String[]{"true", "false"});
        reg("ServerboundPlayerActionPacket", "action pos direction",
                enumVals(ServerboundPlayerActionPacket.Action.class), new String[]{"<x,y,z>"}, enumVals(Direction.class));
        reg("ServerboundPlayerCommandPacket", "action data",
                enumVals(ServerboundPlayerCommandPacket.Action.class), new String[]{"0"});
        reg("ServerboundPlayerInputPacket", "forward left right backward jump shift sprint",
                new String[]{"true", "false"}, new String[]{"true", "false"}, new String[]{"true", "false"},
                new String[]{"true", "false"}, new String[]{"true", "false"}, new String[]{"true", "false"},
                new String[]{"true", "false"});
        reg("ServerboundPlayerLoadedPacket", "");
        reg("ServerboundRecipeBookChangeSettingsPacket", "type open filtering",
                new String[]{"CRAFTING", "FURNACE", "BLAST_FURNACE", "SMOKER"},
                new String[]{"true", "false"}, new String[]{"true", "false"});
        reg("ServerboundRenameItemPacket", "name", new String[]{"<text>"});
        reg("ServerboundSelectBundleItemPacket", "slotId selectedItemIndex", new String[]{"<int>"}, new String[]{"<int>"});
        reg("ServerboundSelectTradePacket", "index", new String[]{"<int>"});
        reg("ServerboundSetCarriedItemPacket", "slot", new String[]{"0", "1", "2", "3", "4", "5", "6", "7", "8"});
        reg("ServerboundSetCommandBlockPacket", "pos command mode trackOutput conditional automatic",
                new String[]{"<x,y,z>"}, new String[]{"<text>"}, new String[]{"SEQUENCE", "AUTO", "REDSTONE"},
                new String[]{"true", "false"}, new String[]{"true", "false"}, new String[]{"true", "false"});
        reg("ServerboundSetCommandMinecartPacket", "entityId command trackOutput",
                new String[]{"<int>"}, new String[]{"<text>"}, new String[]{"true", "false"});
        reg("ServerboundSignUpdatePacket", "pos isFrontText line1 line2 line3 line4",
                new String[]{"<x,y,z>"}, new String[]{"true", "false"},
                new String[]{"<text>"}, new String[]{"<text>"}, new String[]{"<text>"}, new String[]{"<text>"});
        reg("ServerboundSwingPacket", "hand", enumVals(InteractionHand.class));
        reg("ServerboundTeleportToEntityPacket", "uuid", new String[]{"<uuid>"});
        reg("ServerboundUseItemOnPacket", "hand x y z direction",
                enumVals(InteractionHand.class), new String[]{"<int>"}, new String[]{"<int>"}, new String[]{"<int>"}, enumVals(Direction.class));
        reg("ServerboundUseItemPacket", "hand yaw pitch",
                enumVals(InteractionHand.class), new String[]{"<float>"}, new String[]{"<float>"});
    }

    // ─── State ───
    private String input = "";
    private boolean focused = false;
    private int cursorPos = 0;
    private List<String> suggestions = new ArrayList<>();
    private int selectedSuggestion = -1;
    private int scrollOffset = 0;
    private String statusMessage = null;
    private long statusExpireMs = 0;
    private int statusColor = TEXT_COLOR;

    // ─── Render ───

    public void render(GuiGraphics graphics, Font font, int x, int y, int w) {
        // Border
        int border = focused ? FOCUS_BORDER : BORDER;
        graphics.fill(x, y, x + w, y + HEIGHT, border);
        graphics.fill(x + 1, y + 1, x + w - 1, y + HEIGHT - 1, BG);

        // Prefix indicator
        String prefix = "\u25B6 ";
        graphics.drawString(font, prefix, x + 3, y + 3, FOCUS_BORDER, false);
        int textX = x + 3 + font.width(prefix);
        int textW = w - 6 - font.width(prefix);

        // Text or placeholder
        if (input.isEmpty() && !focused) {
            graphics.drawString(font, ".PacketName ARGS...", textX, y + 3, PLACEHOLDER_COLOR, false);
        } else {
            // Syntax highlighting
            renderHighlightedInput(graphics, font, textX, y + 3, textW);
        }

        // Cursor
        if (focused) {
            int cursorX = textX + font.width(input.substring(0, Math.min(cursorPos, input.length())));
            if ((System.currentTimeMillis() / 500) % 2 == 0) {
                graphics.fill(cursorX, y + 2, cursorX + 1, y + HEIGHT - 2, TEXT_COLOR);
            }
        }

        // Status message
        if (statusMessage != null && System.currentTimeMillis() < statusExpireMs) {
            int statusX = x + w - font.width(statusMessage) - 4;
            graphics.drawString(font, statusMessage, statusX, y + 3, statusColor, false);
        } else {
            statusMessage = null;
        }

        // Autocomplete popup (render ABOVE the input)
        if (focused && !suggestions.isEmpty()) {
            int shown = Math.min(suggestions.size(), MAX_SUGGESTIONS);
            int popupH = shown * AUTOCOMPLETE_LINE_HEIGHT + 4;
            int popupY = y - popupH;
            int popupW = Math.min(w, 250);

            // Background + border
            graphics.fill(x, popupY, x + popupW, y, AUTOCOMPLETE_BG);
            graphics.fill(x, popupY, x + popupW, popupY + 1, border);
            graphics.fill(x, y - 1, x + popupW, y, border);
            graphics.fill(x, popupY, x + 1, y, border);
            graphics.fill(x + popupW - 1, popupY, x + popupW, y, border);

            int lineY = popupY + 2;
            for (int i = 0; i < shown; i++) {
                int idx = i + scrollOffset;
                if (idx >= suggestions.size()) break;
                boolean selected = idx == selectedSuggestion;
                if (selected) {
                    graphics.fill(x + 1, lineY, x + popupW - 1, lineY + AUTOCOMPLETE_LINE_HEIGHT, AUTOCOMPLETE_SELECTED);
                }
                String sug = suggestions.get(idx);
                graphics.drawString(font, sug, x + 4, lineY + 2, selected ? AUTOCOMPLETE_HIGHLIGHT : AUTOCOMPLETE_TEXT, false);
                lineY += AUTOCOMPLETE_LINE_HEIGHT;
            }

            // Scroll indicators
            if (scrollOffset > 0) {
                graphics.drawString(font, "\u25B2", x + popupW - 10, popupY + 2, PLACEHOLDER_COLOR, false);
            }
            if (scrollOffset + shown < suggestions.size()) {
                graphics.drawString(font, "\u25BC", x + popupW - 10, y - AUTOCOMPLETE_LINE_HEIGHT, PLACEHOLDER_COLOR, false);
            }
        }
    }

    private void renderHighlightedInput(GuiGraphics graphics, Font font, int x, int y, int maxW) {
        String text = input;
        if (text.isEmpty()) return;

        // Color the dot prefix
        int drawX = x;
        if (text.startsWith(".")) {
            graphics.drawString(font, ".", drawX, y, AUTOCOMPLETE_HIGHLIGHT, false);
            drawX += font.width(".");
            text = text.substring(1);
        }

        // Split into tokens
        String[] tokens = text.split(" ", -1);
        int tokenIdx = 0;
        for (String token : tokens) {
            if (tokenIdx > 0) {
                graphics.drawString(font, " ", drawX, y, TEXT_COLOR, false);
                drawX += font.width(" ");
            }
            int color = tokenIdx == 0 ? AUTOCOMPLETE_HIGHLIGHT : 0xFFFFA726;
            graphics.drawString(font, token, drawX, y, color, false);
            drawX += font.width(token);
            tokenIdx++;
        }
    }

    // ─── Input handling ───

    public boolean handleClick(int mouseX, int mouseY, int x, int y, int w) {
        boolean inside = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + HEIGHT;
        if (inside) {
            focused = true;
            return true;
        }
        // Check autocomplete click
        if (focused && !suggestions.isEmpty()) {
            int popupH = Math.min(suggestions.size(), MAX_SUGGESTIONS) * AUTOCOMPLETE_LINE_HEIGHT + 4;
            int popupY = y - popupH;
            if (mouseX >= x && mouseX < x + 250 && mouseY >= popupY && mouseY < y) {
                int relY = mouseY - popupY - 2;
                int idx = relY / AUTOCOMPLETE_LINE_HEIGHT;
                if (idx >= 0 && idx < suggestions.size()) {
                    applySuggestion(idx);
                    return true;
                }
            }
        }
        focused = false;
        return false;
    }

    public boolean handleKeyPress(int key, int modifiers) {
        if (!focused) return false;

        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            focused = false;
            suggestions.clear();
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER) {
            if (selectedSuggestion >= 0 && selectedSuggestion < suggestions.size()) {
                applySuggestion(selectedSuggestion);
            } else {
                executePacket();
            }
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_TAB) {
            if (!suggestions.isEmpty()) {
                applySuggestion(Math.max(0, selectedSuggestion));
            }
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_UP) {
            if (!suggestions.isEmpty()) {
                selectedSuggestion = Math.max(0, selectedSuggestion - 1);
                if (selectedSuggestion < scrollOffset) {
                    scrollOffset = selectedSuggestion;
                }
            }
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN) {
            if (!suggestions.isEmpty()) {
                selectedSuggestion = Math.min(suggestions.size() - 1, selectedSuggestion + 1);
                if (selectedSuggestion >= scrollOffset + MAX_SUGGESTIONS) {
                    scrollOffset = selectedSuggestion - MAX_SUGGESTIONS + 1;
                }
            }
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE) {
            if (!input.isEmpty() && cursorPos > 0) {
                input = input.substring(0, cursorPos - 1) + input.substring(cursorPos);
                cursorPos--;
                updateSuggestions();
            }
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_DELETE) {
            if (cursorPos < input.length()) {
                input = input.substring(0, cursorPos) + input.substring(cursorPos + 1);
                updateSuggestions();
            }
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT) {
            cursorPos = Math.max(0, cursorPos - 1);
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT) {
            cursorPos = Math.min(input.length(), cursorPos + 1);
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_HOME) {
            cursorPos = 0;
            return true;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_END) {
            cursorPos = input.length();
            return true;
        }
        return true;
    }

    public boolean handleCharTyped(char chr) {
        if (!focused) return false;
        if (chr >= 32) {
            input = input.substring(0, cursorPos) + chr + input.substring(cursorPos);
            cursorPos++;
            updateSuggestions();
            return true;
        }
        return false;
    }

    public boolean isFocused() { return focused; }
    public void unfocus() { focused = false; suggestions.clear(); }

    // ─── Autocomplete logic ───

    private void updateSuggestions() {
        suggestions.clear();
        selectedSuggestion = -1;
        scrollOffset = 0;

        String text = input.startsWith(".") ? input.substring(1) : input;
        String[] tokens = text.split(" ", -1);

        if (tokens.length == 0) return;

        if (tokens.length == 1) {
            // Autocomplete packet name
            String partial = tokens[0].toLowerCase(Locale.ROOT);
            for (PacketDef def : PACKET_DEFS) {
                if (def.name.toLowerCase(Locale.ROOT).contains(partial)) {
                    suggestions.add(def.name);
                }
            }
        } else {
            // Find matching packet def
            String pktName = tokens[0];
            PacketDef def = findDef(pktName);
            if (def == null) return;

            int argIdx = tokens.length - 2; // which argument we're completing (0-based)
            if (argIdx >= 0 && argIdx < def.argOptions.length) {
                String partial = tokens[tokens.length - 1].toLowerCase(Locale.ROOT);
                for (String option : def.argOptions[argIdx]) {
                    if (option.toLowerCase(Locale.ROOT).startsWith(partial) || partial.isEmpty()) {
                        suggestions.add(option);
                    }
                }
            }
        }

        if (!suggestions.isEmpty()) {
            selectedSuggestion = 0;
        }
    }

    private void applySuggestion(int idx) {
        if (idx < 0 || idx >= suggestions.size()) return;
        String suggestion = suggestions.get(idx);

        String text = input.startsWith(".") ? input.substring(1) : input;
        String[] tokens = text.split(" ", -1);

        if (tokens.length <= 1) {
            // Replace packet name
            input = "." + suggestion + " ";
        } else {
            // Replace last token
            StringBuilder sb = new StringBuilder(".");
            for (int i = 0; i < tokens.length - 1; i++) {
                sb.append(tokens[i]).append(" ");
            }
            sb.append(suggestion);

            // Check if there are more args to fill
            PacketDef def = findDef(tokens[0]);
            int argIdx = tokens.length - 2;
            if (def != null && argIdx + 1 < def.argOptions.length) {
                sb.append(" ");
            }
            input = sb.toString();
        }
        cursorPos = input.length();
        suggestions.clear();
        selectedSuggestion = -1;
        updateSuggestions();
    }

    // ─── Packet execution ───

    private void executePacket() {
        if (mc.getConnection() == null) {
            setStatus("Not connected", ERROR_COLOR);
            return;
        }

        String text = input.startsWith(".") ? input.substring(1) : input;
        String[] tokens = text.trim().split("\\s+");
        if (tokens.length == 0 || tokens[0].isEmpty()) {
            setStatus("Empty input", ERROR_COLOR);
            return;
        }

        String pktName = tokens[0];
        String[] args = Arrays.copyOfRange(tokens, 1, tokens.length);

        try {
            Packet<?> packet = buildPacket(pktName, args);
            if (packet == null && !"ServerboundChatPacket".equalsIgnoreCase(pktName)) {
                setStatus("Unknown packet: " + pktName, ERROR_COLOR);
                return;
            }
            if (packet != null) {
                mc.getConnection().send(packet);
            }
            setStatus("Sent!", SUCCESS_COLOR);
            input = "";
            cursorPos = 0;
            suggestions.clear();
        } catch (Exception e) {
            setStatus(e.getMessage() != null ? e.getMessage() : "Error", ERROR_COLOR);
        }
    }

    @SuppressWarnings("unchecked")
    private Packet<?> buildPacket(String name, String[] args) {
        return switch (name) {
            case "ServerboundAcceptTeleportationPacket" -> {
                requireArgs(args, 1, "id");
                yield new ServerboundAcceptTeleportationPacket(Integer.parseInt(args[0]));
            }
            case "ServerboundBlockEntityTagQueryPacket" -> {
                requireArgs(args, 2, "transactionId pos");
                yield new ServerboundBlockEntityTagQueryPacket(Integer.parseInt(args[0]), parseBlockPos(args[1]));
            }
            case "ServerboundChangeDifficultyPacket" -> {
                requireArgs(args, 1, "difficulty");
                yield new ServerboundChangeDifficultyPacket(parseEnum(net.minecraft.world.Difficulty.class, args[0]));
            }
            case "ServerboundChangeGameModePacket" -> {
                requireArgs(args, 1, "mode");
                yield new ServerboundChangeGameModePacket(parseEnum(net.minecraft.world.level.GameType.class, args[0]));
            }
            case "ServerboundChatAckPacket" -> {
                requireArgs(args, 1, "offset");
                yield new ServerboundChatAckPacket(Integer.parseInt(args[0]));
            }
            case "ServerboundChatCommandPacket" -> {
                if (args.length == 0) throw new IllegalArgumentException("Need command");
                yield new ServerboundChatCommandPacket(String.join(" ", args));
            }
            case "ServerboundChatPacket" -> {
                if (args.length == 0) throw new IllegalArgumentException("Need message");
                mc.player.connection.sendChat(String.join(" ", args));
                yield null; // sent via sendChat
            }
            case "ServerboundChunkBatchReceivedPacket" -> {
                requireArgs(args, 1, "desiredChunksPerTick");
                yield new ServerboundChunkBatchReceivedPacket(Float.parseFloat(args[0]));
            }
            case "ServerboundClientCommandPacket" -> {
                requireArgs(args, 1, "action");
                yield new ServerboundClientCommandPacket(parseEnum(ServerboundClientCommandPacket.Action.class, args[0]));
            }
            case "ServerboundClientTickEndPacket" -> new ServerboundClientTickEndPacket();
            case "ServerboundCommandSuggestionPacket" -> {
                requireArgs(args, 2, "id text");
                yield new ServerboundCommandSuggestionPacket(Integer.parseInt(args[0]), String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
            }
            case "ServerboundContainerButtonClickPacket" -> {
                requireArgs(args, 2, "containerId buttonId");
                yield new ServerboundContainerButtonClickPacket(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
            }
            case "ServerboundContainerClosePacket" -> {
                requireArgs(args, 1, "containerId");
                yield new ServerboundContainerClosePacket(Integer.parseInt(args[0]));
            }
            case "ServerboundContainerSlotStateChangedPacket" -> {
                requireArgs(args, 3, "slotId containerId newState");
                yield new ServerboundContainerSlotStateChangedPacket(
                        Integer.parseInt(args[0]), Integer.parseInt(args[1]), Boolean.parseBoolean(args[2]));
            }
            case "ServerboundEntityTagQueryPacket" -> {
                requireArgs(args, 2, "transactionId entityId");
                yield new ServerboundEntityTagQueryPacket(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
            }
            case "ServerboundInteractPacket.Attack" -> {
                requireArgs(args, 2, "entityId sneaking");
                int entityId = Integer.parseInt(args[0]);
                var entity = mc.level.getEntity(entityId);
                if (entity == null) throw new IllegalArgumentException("Entity " + entityId + " not found");
                yield ServerboundInteractPacket.createAttackPacket(entity, Boolean.parseBoolean(args[1]));
            }
            case "ServerboundInteractPacket.Interact" -> {
                requireArgs(args, 3, "entityId hand sneaking");
                int entityId = Integer.parseInt(args[0]);
                var entity = mc.level.getEntity(entityId);
                if (entity == null) throw new IllegalArgumentException("Entity " + entityId + " not found");
                yield ServerboundInteractPacket.createInteractionPacket(entity, Boolean.parseBoolean(args[2]), parseEnum(InteractionHand.class, args[1]));
            }
            case "ServerboundJigsawGeneratePacket" -> {
                requireArgs(args, 3, "pos levels keepJigsaws");
                yield new ServerboundJigsawGeneratePacket(parseBlockPos(args[0]), Integer.parseInt(args[1]), Boolean.parseBoolean(args[2]));
            }
            case "ServerboundLockDifficultyPacket" -> {
                requireArgs(args, 1, "locked");
                yield new ServerboundLockDifficultyPacket(Boolean.parseBoolean(args[0]));
            }
            case "ServerboundMovePlayerPacket.Pos" -> {
                requireArgs(args, 4, "x y z onGround");
                yield new ServerboundMovePlayerPacket.Pos(
                        Double.parseDouble(args[0]), Double.parseDouble(args[1]), Double.parseDouble(args[2]),
                        Boolean.parseBoolean(args[3]), false);
            }
            case "ServerboundMovePlayerPacket.PosRot" -> {
                requireArgs(args, 6, "x y z yaw pitch onGround");
                yield new ServerboundMovePlayerPacket.PosRot(
                        Double.parseDouble(args[0]), Double.parseDouble(args[1]), Double.parseDouble(args[2]),
                        Float.parseFloat(args[3]), Float.parseFloat(args[4]), Boolean.parseBoolean(args[5]), false);
            }
            case "ServerboundMovePlayerPacket.Rot" -> {
                requireArgs(args, 3, "yaw pitch onGround");
                yield new ServerboundMovePlayerPacket.Rot(Float.parseFloat(args[0]), Float.parseFloat(args[1]), Boolean.parseBoolean(args[2]), false);
            }
            case "ServerboundMovePlayerPacket.StatusOnly" -> {
                requireArgs(args, 1, "onGround");
                yield new ServerboundMovePlayerPacket.StatusOnly(Boolean.parseBoolean(args[0]), false);
            }
            case "ServerboundMoveVehiclePacket" -> {
                requireArgs(args, 6, "x y z yaw pitch onGround");
                yield new ServerboundMoveVehiclePacket(
                        new Vec3(Double.parseDouble(args[0]), Double.parseDouble(args[1]), Double.parseDouble(args[2])),
                        Float.parseFloat(args[3]), Float.parseFloat(args[4]), Boolean.parseBoolean(args[5]));
            }
            case "ServerboundPaddleBoatPacket" -> {
                requireArgs(args, 2, "left right");
                yield new ServerboundPaddleBoatPacket(Boolean.parseBoolean(args[0]), Boolean.parseBoolean(args[1]));
            }
            case "ServerboundPickItemFromBlockPacket" -> {
                requireArgs(args, 2, "pos includeData");
                yield new ServerboundPickItemFromBlockPacket(parseBlockPos(args[0]), Boolean.parseBoolean(args[1]));
            }
            case "ServerboundPickItemFromEntityPacket" -> {
                requireArgs(args, 2, "entityId includeData");
                yield new ServerboundPickItemFromEntityPacket(Integer.parseInt(args[0]), Boolean.parseBoolean(args[1]));
            }
            case "ServerboundPlayerAbilitiesPacket" -> {
                requireArgs(args, 1, "flying");
                var abilities = mc.player.getAbilities();
                abilities.flying = Boolean.parseBoolean(args[0]);
                yield new ServerboundPlayerAbilitiesPacket(abilities);
            }
            case "ServerboundPlayerActionPacket" -> {
                requireArgs(args, 3, "action pos direction");
                yield new ServerboundPlayerActionPacket(
                        parseEnum(ServerboundPlayerActionPacket.Action.class, args[0]),
                        parseBlockPos(args[1]), parseEnum(Direction.class, args[2]));
            }
            case "ServerboundPlayerCommandPacket" -> {
                requireArgs(args, 1, "action");
                if (mc.player == null) throw new IllegalStateException("No player");
                var action = parseEnum(ServerboundPlayerCommandPacket.Action.class, args[0]);
                int data = args.length > 1 ? Integer.parseInt(args[1]) : 0;
                yield new ServerboundPlayerCommandPacket(mc.player, action, data);
            }
            case "ServerboundPlayerInputPacket" -> {
                requireArgs(args, 7, "forward left right backward jump shift sprint");
                yield new ServerboundPlayerInputPacket(new Input(
                        Boolean.parseBoolean(args[0]), Boolean.parseBoolean(args[3]),
                        Boolean.parseBoolean(args[1]), Boolean.parseBoolean(args[2]),
                        Boolean.parseBoolean(args[4]), Boolean.parseBoolean(args[5]),
                        Boolean.parseBoolean(args[6])));
            }
            case "ServerboundPlayerLoadedPacket" -> new ServerboundPlayerLoadedPacket();
            case "ServerboundRecipeBookChangeSettingsPacket" -> {
                requireArgs(args, 3, "type open filtering");
                yield new ServerboundRecipeBookChangeSettingsPacket(
                        parseEnum(net.minecraft.world.inventory.RecipeBookType.class, args[0]),
                        Boolean.parseBoolean(args[1]), Boolean.parseBoolean(args[2]));
            }
            case "ServerboundRenameItemPacket" -> {
                if (args.length == 0) throw new IllegalArgumentException("Need name");
                yield new ServerboundRenameItemPacket(String.join(" ", args));
            }
            case "ServerboundSelectBundleItemPacket" -> {
                requireArgs(args, 2, "slotId selectedItemIndex");
                yield new ServerboundSelectBundleItemPacket(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
            }
            case "ServerboundSelectTradePacket" -> {
                requireArgs(args, 1, "index");
                yield new ServerboundSelectTradePacket(Integer.parseInt(args[0]));
            }
            case "ServerboundSetCarriedItemPacket" -> {
                requireArgs(args, 1, "slot");
                yield new ServerboundSetCarriedItemPacket(Integer.parseInt(args[0]));
            }
            case "ServerboundSetCommandBlockPacket" -> {
                requireArgs(args, 6, "pos command mode trackOutput conditional automatic");
                yield new ServerboundSetCommandBlockPacket(parseBlockPos(args[0]), args[1],
                        parseEnum(net.minecraft.world.level.block.entity.CommandBlockEntity.Mode.class, args[2]),
                        Boolean.parseBoolean(args[3]), Boolean.parseBoolean(args[4]), Boolean.parseBoolean(args[5]));
            }
            case "ServerboundSetCommandMinecartPacket" -> {
                requireArgs(args, 3, "entityId command trackOutput");
                yield new ServerboundSetCommandMinecartPacket(Integer.parseInt(args[0]), args[1], Boolean.parseBoolean(args[2]));
            }
            case "ServerboundSignUpdatePacket" -> {
                requireArgs(args, 6, "pos isFrontText line1 line2 line3 line4");
                yield new ServerboundSignUpdatePacket(parseBlockPos(args[0]), Boolean.parseBoolean(args[1]),
                        args[2], args[3], args[4], args[5]);
            }
            case "ServerboundSwingPacket" -> {
                requireArgs(args, 1, "hand");
                yield new ServerboundSwingPacket(parseEnum(InteractionHand.class, args[0]));
            }
            case "ServerboundTeleportToEntityPacket" -> {
                requireArgs(args, 1, "uuid");
                yield new ServerboundTeleportToEntityPacket(java.util.UUID.fromString(args[0]));
            }
            case "ServerboundUseItemOnPacket" -> {
                requireArgs(args, 5, "hand x y z direction");
                InteractionHand hand = parseEnum(InteractionHand.class, args[0]);
                BlockPos pos = new BlockPos(Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]));
                Direction dir = parseEnum(Direction.class, args[4]);
                BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), dir, pos, false);
                yield new ServerboundUseItemOnPacket(hand, hit, 0);
            }
            case "ServerboundUseItemPacket" -> {
                requireArgs(args, 3, "hand yaw pitch");
                yield new ServerboundUseItemPacket(parseEnum(InteractionHand.class, args[0]), 0,
                        Float.parseFloat(args[1]), Float.parseFloat(args[2]));
            }
            default -> null;
        };
    }

    // ─── Parse helpers ───

    private static <E extends Enum<E>> E parseEnum(Class<E> clazz, String value) {
        for (E e : clazz.getEnumConstants()) {
            if (e.name().equalsIgnoreCase(value)) return e;
        }
        throw new IllegalArgumentException("Invalid " + clazz.getSimpleName() + ": " + value
                + " (options: " + Arrays.stream(clazz.getEnumConstants()).map(Enum::name).collect(Collectors.joining(", ")) + ")");
    }

    private static BlockPos parseBlockPos(String s) {
        // Accept "x,y,z" or "x y z" (already split would be separate args)
        String[] parts = s.split(",");
        if (parts.length == 3) {
            return new BlockPos(Integer.parseInt(parts[0].trim()),
                    Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()));
        }
        throw new IllegalArgumentException("Invalid pos (use x,y,z): " + s);
    }

    private static void requireArgs(String[] args, int n, String usage) {
        if (args.length < n) {
            throw new IllegalArgumentException("Need " + n + " args: " + usage);
        }
    }

    private void setStatus(String msg, int color) {
        statusMessage = msg;
        statusColor = color;
        statusExpireMs = System.currentTimeMillis() + 3000;
    }

    // ─── Packet registry helpers ───

    private static void reg(String name, String argNames, String[]... argOptions) {
        PACKET_DEFS.add(new PacketDef(name, argNames, argOptions));
    }

    private static String[] enumVals(Class<? extends Enum<?>> clazz) {
        return Arrays.stream(clazz.getEnumConstants()).map(Enum::name).toArray(String[]::new);
    }

    private static PacketDef findDef(String name) {
        for (PacketDef def : PACKET_DEFS) {
            if (def.name.equalsIgnoreCase(name)) return def;
        }
        return null;
    }

    private record PacketDef(String name, String argNames, String[][] argOptions) {}
}
