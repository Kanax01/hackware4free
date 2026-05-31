package me.hackware.dev;

import me.hackware.api.manager.RotationManager;
import me.hackware.api.manager.SwapManager;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.Category;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.*;

/**
 * Debug tab for the ClickGUI — visible only in dev builds.
 * <p>
 * Three-panel layout:
 * <ul>
 *   <li>Left (45%): Wireshark-like packet feed with filtering, category tabs, right-click detail</li>
 *   <li>Center (25%): Module debug tree with Debuggable entries per module</li>
 *   <li>Right (30%): Manager state, stats, selected packet detail inspector</li>
 * </ul>
 * All panels are independently scrollable.
 */
public final class DebugTab {

    // ─── Colors ───
    private static final int PAGE_BG = 0x26000000;
    private static final int PANEL_BG = 0xD0111111;
    private static final int PANEL_HEADER_BG = 0xFF1A1A1A;
    private static final int HEADER_TEXT = 0xFFFFFFFF;
    private static final int BODY_TEXT = 0xFFCCCCCC;
    private static final int DIM_TEXT = 0xFF888888;
    private static final int SEND_COLOR = 0xFF4FC3F7;
    private static final int RECV_COLOR = 0xFFFFA726;
    private static final int ACCENT = 0xFFFF0080;
    private static final int SELECTED_BG = 0x40FF0080;
    private static final int HOVER_BG = 0x20FFFFFF;
    private static final int SEARCH_BG = 0xFF0A0A0A;
    private static final int SEARCH_BORDER = 0xFF333333;
    private static final int SEARCH_FOCUS_BORDER = 0xFF4FC3F7;
    private static final int SCROLLBAR_BG = 0x40FFFFFF;
    private static final int SCROLLBAR_THUMB = 0x80FFFFFF;
    private static final int CATEGORY_TAB_BG = 0xFF1E1E1E;
    private static final int CATEGORY_TAB_ACTIVE = 0xFF333333;
    private static final int DETAIL_KEY_COLOR = 0xFF80CCFF;
    private static final int DETAIL_VAL_COLOR = 0xFFE0E0E0;

    // ─── Layout ───
    private static final int PANEL_PAD = 4;
    private static final int PANEL_GAP = 3;
    private static final int HEADER_HEIGHT = 14;
    private static final int LINE_HEIGHT = 10;
    private static final int SEARCH_HEIGHT = 13;
    private static final int FILTER_TAB_HEIGHT = 12;

    // ─── State ───
    public final ClickGUIScreen screen;

    // Packet sender
    private final PacketSender packetSender = new PacketSender();

    // Packet feed
    private float feedScrollOffset = 0f;
    private float feedScrollTarget = 0f;
    private String feedFilter = "";
    private boolean feedFilterFocused = false;
    private boolean feedPaused = false;
    private String activeCategoryFilter = "All"; // "All", "Manager", "Movement", etc.
    private PacketDebugFeed.PacketEntry selectedPacket = null;
    private ManagerDebugFeed.ManagerEntry selectedManagerEntry = null;
    private List<PacketDebugFeed.PacketEntry> pauseSnapshot = null;
    private List<ManagerDebugFeed.ManagerEntry> managerPauseSnapshot = null;

    // Module tree
    private float treeScrollOffset = 0f;
    private float treeScrollTarget = 0f;
    private final Set<String> expandedModules = new HashSet<>();

    // Right panel (info/detail)
    private float infoScrollOffset = 0f;
    private float infoScrollTarget = 0f;

    private static final String[] CATEGORIES = {"All", "Manager", "Movement", "Combat", "Action", "Inventory", "Entity", "World", "Chat", "Keepalive", "Other"};

    public DebugTab(ClickGUIScreen screen) {
        this.screen = screen;
    }

    // ─── Render ───

    public void render(GuiGraphics graphics, int mouseX, int mouseY) {
        Font font = screen.getFont();
        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();
        int top = screen.getTabBarHeight();

        graphics.fill(0, top, sw, sh, PAGE_BG);

        // Three-panel layout: 45% | 25% | 30%
        int contentW = sw - PANEL_PAD * 2 - PANEL_GAP * 2;
        int leftW = (int) (contentW * 0.45f);
        int centerW = (int) (contentW * 0.25f);
        int rightW = contentW - leftW - centerW;

        int panelTop = top + PANEL_PAD;
        int panelBottom = sh - PANEL_PAD;
        int panelH = panelBottom - panelTop;

        int leftX = PANEL_PAD;
        int centerX = leftX + leftW + PANEL_GAP;
        int rightX = centerX + centerW + PANEL_GAP;

        renderPacketFeed(graphics, font, leftX, panelTop, leftW, panelH, mouseX, mouseY);
        renderModuleTree(graphics, font, centerX, panelTop, centerW, panelH, mouseX, mouseY);
        renderInfoPanel(graphics, font, rightX, panelTop, rightW, panelH, mouseX, mouseY);
    }

    // ═══════════════════════════════════════════════════════════════
    //  LEFT PANEL: Wireshark-like Packet Feed
    // ═══════════════════════════════════════════════════════════════

    private static final int MANAGER_COLOR = 0xFF80FF80;

    private static final int SENDER_HEIGHT = 16;
    private static final int SENDER_PAD = 2;

    private void renderPacketFeed(GuiGraphics graphics, Font font, int x, int y, int w, int h, int mx, int my) {
        graphics.fill(x, y, x + w, y + h, PANEL_BG);

        // Packet sender at bottom of left panel
        int senderY = y + h - SENDER_HEIGHT - SENDER_PAD;
        packetSender.render(graphics, font, x + 2, senderY, w - 4);
        // Reduce available feed height
        h = h - SENDER_HEIGHT - SENDER_PAD * 2;

        // Header with rate info
        graphics.fill(x, y, x + w, y + HEADER_HEIGHT, PANEL_HEADER_BG);
        String title = feedPaused ? "\u00A7cPACKET FEED [PAUSED]" : "PACKET FEED";
        graphics.drawString(font, title, x + 3, y + 3, HEADER_TEXT, false);

        String rateStr = PacketDebugFeed.get().getSendRate() + "\u2191 " + PacketDebugFeed.get().getRecvRate() + "\u2193";
        int rateW = font.width(rateStr);
        graphics.drawString(font, rateStr, x + w - rateW - 18, y + 3, DIM_TEXT, false);

        // Pause button
        String pauseBtn = feedPaused ? "\u25B6" : "\u23F8";
        int pauseX = x + w - font.width(pauseBtn) - 4;
        graphics.drawString(font, pauseBtn, pauseX, y + 3, ACCENT, false);

        int bodyTop = y + HEADER_HEIGHT;

        // Category filter tabs
        graphics.fill(x, bodyTop, x + w, bodyTop + FILTER_TAB_HEIGHT, CATEGORY_TAB_BG);
        int tabX = x + 2;
        for (String cat : CATEGORIES) {
            boolean active = cat.equals(activeCategoryFilter);
            int tw = font.width(cat) + 6;
            if (tabX + tw > x + w - 2) break;
            if (active) graphics.fill(tabX, bodyTop, tabX + tw, bodyTop + FILTER_TAB_HEIGHT, CATEGORY_TAB_ACTIVE);
            graphics.drawString(font, cat, tabX + 3, bodyTop + 2, active ? HEADER_TEXT : DIM_TEXT, false);
            tabX += tw + 1;
        }
        bodyTop += FILTER_TAB_HEIGHT;

        // Search bar
        int searchBorder = feedFilterFocused ? SEARCH_FOCUS_BORDER : SEARCH_BORDER;
        graphics.fill(x + 1, bodyTop, x + w - 1, bodyTop + SEARCH_HEIGHT, SEARCH_BG);
        graphics.fill(x + 1, bodyTop, x + w - 1, bodyTop + 1, searchBorder);
        graphics.fill(x + 1, bodyTop + SEARCH_HEIGHT - 1, x + w - 1, bodyTop + SEARCH_HEIGHT, searchBorder);
        String searchDisplay = feedFilter.isEmpty() ? "\u00A78\u2315 Filter..." : feedFilter + (feedFilterFocused ? "_" : "");
        graphics.drawString(font, searchDisplay, x + 4, bodyTop + 3, feedFilter.isEmpty() ? DIM_TEXT : BODY_TEXT, false);
        bodyTop += SEARCH_HEIGHT + 1;

        // Column headers
        graphics.drawString(font, "Time", x + 3, bodyTop, DIM_TEXT, false);
        graphics.drawString(font, "Type", x + 58, bodyTop, DIM_TEXT, false);
        graphics.drawString(font, "Info", x + 80, bodyTop, DIM_TEXT, false);
        graphics.drawString(font, "Cat", x + w - 50, bodyTop, DIM_TEXT, false);
        bodyTop += LINE_HEIGHT;

        int feedH = y + h - bodyTop;
        int visibleLines = feedH / LINE_HEIGHT;

        // Build unified feed lines
        List<FeedLine> feedLines = buildFeedLines();

        // Scroll
        int totalLines = feedLines.size();
        int maxScroll = Math.max(0, totalLines - visibleLines);
        feedScrollTarget = Math.max(0, Math.min(feedScrollTarget, maxScroll));
        feedScrollOffset += (feedScrollTarget - feedScrollOffset) * 0.35f;
        if (Math.abs(feedScrollOffset - feedScrollTarget) < 0.5f) feedScrollOffset = feedScrollTarget;
        int scrollStart = (int) feedScrollOffset;

        // Render lines
        graphics.enableScissor(x, bodyTop, x + w, y + h);
        for (int i = scrollStart; i < Math.min(totalLines, scrollStart + visibleLines + 1); i++) {
            FeedLine line = feedLines.get(i);
            int ly = bodyTop + (i - scrollStart) * LINE_HEIGHT;
            if (ly + LINE_HEIGHT < bodyTop || ly > y + h) continue;

            // Selection/hover highlight
            boolean isSelected = isLineSelected(line);
            boolean isHovered = mx >= x && mx < x + w && my >= ly && my < ly + LINE_HEIGHT;
            if (isSelected) graphics.fill(x + 1, ly, x + w - 1, ly + LINE_HEIGHT, SELECTED_BG);
            else if (isHovered) graphics.fill(x + 1, ly, x + w - 1, ly + LINE_HEIGHT, HOVER_BG);

            // Time
            graphics.drawString(font, line.timeStr.substring(0, Math.min(8, line.timeStr.length())), x + 3, ly + 1, DIM_TEXT, false);
            // Direction/type
            graphics.drawString(font, line.dirOrType, x + 58, ly + 1, line.color, false);
            // Name/info (shortened)
            String shortName = line.name;
            if (font.width(shortName) > w - 135) {
                shortName = font.plainSubstrByWidth(shortName, w - 138) + "..";
            }
            graphics.drawString(font, shortName, x + 80, ly + 1, line.color, false);
            // Category
            graphics.drawString(font, line.category.substring(0, Math.min(5, line.category.length())), x + w - 50, ly + 1, DIM_TEXT, false);
        }
        graphics.disableScissor();

        // Scrollbar
        if (totalLines > visibleLines) {
            renderScrollbar(graphics, x + w - 3, bodyTop, 2, feedH, feedScrollOffset, totalLines, visibleLines);
        }
    }

    private boolean isLineSelected(FeedLine line) {
        if (line.isManager) {
            return selectedManagerEntry != null && selectedManagerEntry.getId() == line.id;
        }
        return selectedPacket != null && selectedPacket.getId() == line.id;
    }

    private List<FeedLine> buildFeedLines() {
        boolean showManager = "All".equals(activeCategoryFilter) || "Manager".equals(activeCategoryFilter);
        boolean showPackets = !"Manager".equals(activeCategoryFilter);

        List<FeedLine> lines = new ArrayList<>();

        // Add packet entries
        if (showPackets) {
            List<PacketDebugFeed.PacketEntry> pktEntries = feedPaused && pauseSnapshot != null
                    ? pauseSnapshot : PacketDebugFeed.get().getRecentEntries(1024);
            for (PacketDebugFeed.PacketEntry e : pktEntries) {
                if (!"All".equals(activeCategoryFilter) && !e.category.equals(activeCategoryFilter)) continue;
                if (!matchesFilter(e.name, e.category)) continue;
                lines.add(new FeedLine(e.timestampMs, e.getTimeString(), e.getDirectionArrow(),
                        e.getShortName(), e.category, e.send ? SEND_COLOR : RECV_COLOR, e.getId(), false));
            }
        }

        // Add manager entries
        if (showManager) {
            List<ManagerDebugFeed.ManagerEntry> mgrEntries = feedPaused && managerPauseSnapshot != null
                    ? managerPauseSnapshot : ManagerDebugFeed.get().getRecentEntries(512);
            for (ManagerDebugFeed.ManagerEntry e : mgrEntries) {
                if (!matchesFilter(e.getSummary(), "Manager")) continue;
                String typeLabel = switch (e.type) {
                    case "Rotation" -> "ROT";
                    case "Swap" -> "SWP";
                    case "Place" -> "BPM";
                    default -> "MGR";
                };
                lines.add(new FeedLine(e.timestampMs, e.getTimeString(), typeLabel,
                        e.action + " [" + e.moduleId + "]", "Manager", MANAGER_COLOR, e.getId(), true));
            }
        }

        // Sort by timestamp descending (newest first)
        if (showManager && showPackets) {
            lines.sort((a, b) -> Long.compare(b.timestampMs, a.timestampMs));
        }

        return lines;
    }

    private boolean matchesFilter(String name, String category) {
        if (feedFilter.isEmpty()) return true;
        String lower = feedFilter.toLowerCase(Locale.ROOT);
        return name.toLowerCase(Locale.ROOT).contains(lower)
                || category.toLowerCase(Locale.ROOT).contains(lower);
    }

    private PacketDebugFeed.PacketEntry findPacketEntry(int id) {
        for (PacketDebugFeed.PacketEntry e : PacketDebugFeed.get().getRecentEntries(1024)) {
            if (e.getId() == id) return e;
        }
        return null;
    }

    private ManagerDebugFeed.ManagerEntry findManagerEntry(int id) {
        for (ManagerDebugFeed.ManagerEntry e : ManagerDebugFeed.get().getRecentEntries(512)) {
            if (e.getId() == id) return e;
        }
        return null;
    }

    // ═══════════════════════════════════════════════════════════════
    //  CENTER PANEL: Module Debug Tree
    // ═══════════════════════════════════════════════════════════════

    private void renderModuleTree(GuiGraphics graphics, Font font, int x, int y, int w, int h, int mx, int my) {
        graphics.fill(x, y, x + w, y + h, PANEL_BG);

        graphics.fill(x, y, x + w, y + HEADER_HEIGHT, PANEL_HEADER_BG);
        graphics.drawString(font, "MODULE DEBUG", x + 3, y + 3, HEADER_TEXT, false);

        int bodyTop = y + HEADER_HEIGHT + 2;
        int bodyH = h - HEADER_HEIGHT - 2;
        int visibleLines = bodyH / LINE_HEIGHT;

        // Build content
        List<TreeLine> lines = buildModuleTreeLines(font, w - 12);

        // Scroll
        int totalLines = lines.size();
        int maxScroll = Math.max(0, totalLines - visibleLines);
        treeScrollTarget = Math.max(0, Math.min(treeScrollTarget, maxScroll));
        treeScrollOffset += (treeScrollTarget - treeScrollOffset) * 0.35f;
        if (Math.abs(treeScrollOffset - treeScrollTarget) < 0.5f) treeScrollOffset = treeScrollTarget;
        int scrollStart = (int) treeScrollOffset;

        graphics.enableScissor(x, bodyTop, x + w, y + h);
        for (int i = scrollStart; i < Math.min(totalLines, scrollStart + visibleLines + 1); i++) {
            TreeLine line = lines.get(i);
            int ly = bodyTop + (i - scrollStart) * LINE_HEIGHT;
            if (ly > y + h) break;

            int textX = x + 4 + line.indent * 6;
            graphics.drawString(font, line.text, textX, ly, line.color, false);
        }
        graphics.disableScissor();

        if (totalLines > visibleLines) {
            renderScrollbar(graphics, x + w - 3, bodyTop, 2, bodyH, treeScrollOffset, totalLines, visibleLines);
        }
    }

    private List<TreeLine> buildModuleTreeLines(Font font, int maxW) {
        List<TreeLine> lines = new ArrayList<>();

        // Managers section
        lines.add(new TreeLine("\u25BC Managers", 0, ACCENT));
        RotationManager rm = RotationManager.get();
        String rotId = rm.getActiveId();
        lines.add(new TreeLine("Rotation: " + (rotId != null ? rotId : "idle"), 1,
                rotId != null ? 0xFF00FF80 : DIM_TEXT));
        if (rotId != null) {
            lines.add(new TreeLine("  pri=" + String.format(Locale.US, "%.1f", rm.getActivePriority())
                    + " yaw=" + String.format(Locale.US, "%.1f", rm.getYaw())
                    + " pitch=" + String.format(Locale.US, "%.1f", rm.getPitch()), 2, DIM_TEXT));
            lines.add(new TreeLine("  mode=" + (rm.isSilentActive() ? "SILENT" : "MOTION"), 2, DIM_TEXT));
        }
        lines.add(new TreeLine("  server: yaw=" + String.format(Locale.US, "%.1f", rm.getServerYaw())
                + " pitch=" + String.format(Locale.US, "%.1f", rm.getServerPitch()), 2, DIM_TEXT));

        SwapManager sm = SwapManager.get();
        lines.add(new TreeLine("Swap: " + (sm.isSilentSwapActive() ? "\u00A7aACTIVE" : "idle")
                + " mode=" + sm.getSwapMode().name(), 1, sm.isSilentSwapActive() ? 0xFFFFA726 : DIM_TEXT));

        lines.add(new TreeLine("", 0, 0));

        // Enabled modules with Debuggable info
        lines.add(new TreeLine("\u25BC Enabled Modules (" + ModuleManager.get().getModules().stream().filter(Module::isEnabled).count() + ")", 0, ACCENT));

        List<Module> enabled = ModuleManager.get().getModules().stream()
                .filter(Module::isEnabled)
                .sorted(Comparator.comparing(m -> m.getCategory().ordinal()))
                .toList();

        for (Module m : enabled) {
            boolean hasDebug = hasDebugEntries(m);
            boolean expanded = expandedModules.contains(m.getName());
            String prefix = hasDebug ? (expanded ? "\u25BC " : "\u25B6 ") : "  ";
            String info = m.getInfoString();
            String label = prefix + m.getName();
            if (info != null && !info.isEmpty()) label += " \u00A78[" + info + "]";
            lines.add(new TreeLine(label, 1, getCategoryColor(m.getCategory())));

            if (expanded && hasDebug) {
                @SuppressWarnings("unchecked")
                List<Debuggable.DebugEntry> entries = invokeGetDebugEntries(m);
                if (entries != null) {
                    for (Debuggable.DebugEntry entry : entries) {
                        lines.add(new TreeLine(entry.key() + ": " + entry.value(), 2, entry.color()));
                    }
                }
            }
        }

        return lines;
    }

    private int getCategoryColor(Category cat) {
        return switch (cat) {
            case COMBAT -> 0xFFFF4444;
            case MOVEMENT -> 0xFF44FF44;
            case PLAYER -> 0xFF44AAFF;
            case RENDER -> 0xFFFF44FF;
            case WORLD -> 0xFFFFAA00;
            case CLIENT -> 0xFFAAAAFF;
            case UTILITY -> 0xFFFFFF44;
            default -> BODY_TEXT;
        };
    }

    private static boolean hasDebugEntries(Module m) {
        try {
            m.getClass().getMethod("getDebugEntries");
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Debuggable.DebugEntry> invokeGetDebugEntries(Module m) {
        try {
            return (List<Debuggable.DebugEntry>) m.getClass().getMethod("getDebugEntries").invoke(m);
        } catch (Exception e) {
            return null;
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  RIGHT PANEL: Stats + Packet Detail Inspector
    // ═══════════════════════════════════════════════════════════════

    private void renderInfoPanel(GuiGraphics graphics, Font font, int x, int y, int w, int h, int mx, int my) {
        graphics.fill(x, y, x + w, y + h, PANEL_BG);

        graphics.fill(x, y, x + w, y + HEADER_HEIGHT, PANEL_HEADER_BG);
        boolean hasSelection = selectedPacket != null || selectedManagerEntry != null;
        String headerTitle = selectedPacket != null ? "PACKET DETAIL"
                : selectedManagerEntry != null ? "MANAGER DETAIL" : "STATS & INFO";
        graphics.drawString(font, headerTitle, x + 3, y + 3, HEADER_TEXT, false);

        // Clear selection button when something is selected
        if (hasSelection) {
            String closeBtn = "\u2716";
            int closeX = x + w - font.width(closeBtn) - 4;
            graphics.drawString(font, closeBtn, closeX, y + 3, ACCENT, false);
        }

        int bodyTop = y + HEADER_HEIGHT + 2;
        int bodyH = h - HEADER_HEIGHT - 2;
        int visibleLines = bodyH / LINE_HEIGHT;

        List<TreeLine> lines = selectedPacket != null ? buildPacketDetailLines()
                : selectedManagerEntry != null ? buildManagerDetailLines()
                : buildStatsLines();

        int totalLines = lines.size();
        int maxScroll = Math.max(0, totalLines - visibleLines);
        infoScrollTarget = Math.max(0, Math.min(infoScrollTarget, maxScroll));
        infoScrollOffset += (infoScrollTarget - infoScrollOffset) * 0.35f;
        if (Math.abs(infoScrollOffset - infoScrollTarget) < 0.5f) infoScrollOffset = infoScrollTarget;
        int scrollStart = (int) infoScrollOffset;

        graphics.enableScissor(x, bodyTop, x + w, y + h);
        for (int i = scrollStart; i < Math.min(totalLines, scrollStart + visibleLines + 1); i++) {
            TreeLine line = lines.get(i);
            int ly = bodyTop + (i - scrollStart) * LINE_HEIGHT;
            if (ly > y + h) break;
            int textX = x + 4 + line.indent * 6;
            graphics.drawString(font, line.text, textX, ly, line.color, false);
        }
        graphics.disableScissor();

        if (totalLines > visibleLines) {
            renderScrollbar(graphics, x + w - 3, bodyTop, 2, bodyH, infoScrollOffset, totalLines, visibleLines);
        }
    }

    private List<TreeLine> buildPacketDetailLines() {
        List<TreeLine> lines = new ArrayList<>();
        PacketDebugFeed.PacketEntry pkt = selectedPacket;
        if (pkt == null) return lines;

        lines.add(new TreeLine("Name:", 0, DETAIL_KEY_COLOR));
        lines.add(new TreeLine("  " + pkt.name, 0, DETAIL_VAL_COLOR));
        lines.add(new TreeLine("", 0, 0));
        lines.add(new TreeLine("Direction: " + pkt.getDirectionArrow(), 0, pkt.send ? SEND_COLOR : RECV_COLOR));
        lines.add(new TreeLine("Time: " + pkt.getTimeString(), 0, DETAIL_VAL_COLOR));
        lines.add(new TreeLine("Category: " + pkt.category, 0, DETAIL_VAL_COLOR));
        lines.add(new TreeLine("ID: #" + pkt.getId(), 0, DIM_TEXT));
        lines.add(new TreeLine("", 0, 0));

        if (!pkt.details.isEmpty()) {
            lines.add(new TreeLine("\u25BC Fields:", 0, DETAIL_KEY_COLOR));
            for (String detail : pkt.details) {
                int colonIdx = detail.indexOf(':');
                if (colonIdx > 0) {
                    String key = detail.substring(0, colonIdx);
                    String val = detail.substring(colonIdx + 1).trim();
                    lines.add(new TreeLine("  " + key + ": " + val, 1, DETAIL_VAL_COLOR));
                } else {
                    lines.add(new TreeLine("  " + detail, 1, DETAIL_VAL_COLOR));
                }
            }
        } else {
            lines.add(new TreeLine("\u00A78(no field data)", 0, DIM_TEXT));
        }

        return lines;
    }

    private List<TreeLine> buildManagerDetailLines() {
        List<TreeLine> lines = new ArrayList<>();
        ManagerDebugFeed.ManagerEntry mgr = selectedManagerEntry;
        if (mgr == null) return lines;

        lines.add(new TreeLine("Type:", 0, DETAIL_KEY_COLOR));
        lines.add(new TreeLine("  " + mgr.type, 0, MANAGER_COLOR));
        lines.add(new TreeLine("", 0, 0));
        lines.add(new TreeLine("Action: " + mgr.action, 0, DETAIL_VAL_COLOR));
        lines.add(new TreeLine("Module: " + mgr.moduleId, 0, DETAIL_VAL_COLOR));
        lines.add(new TreeLine("Time: " + mgr.getTimeString(), 0, DETAIL_VAL_COLOR));
        lines.add(new TreeLine("ID: #" + mgr.getId(), 0, DIM_TEXT));
        lines.add(new TreeLine("", 0, 0));

        if (!mgr.details.isEmpty()) {
            lines.add(new TreeLine("\u25BC Details:", 0, DETAIL_KEY_COLOR));
            for (String detail : mgr.details) {
                int colonIdx = detail.indexOf(':');
                if (colonIdx > 0) {
                    String key = detail.substring(0, colonIdx);
                    String val = detail.substring(colonIdx + 1).trim();
                    lines.add(new TreeLine("  " + key + ": " + val, 1, DETAIL_VAL_COLOR));
                } else {
                    lines.add(new TreeLine("  " + detail, 1, DETAIL_VAL_COLOR));
                }
            }
        }

        return lines;
    }

    private List<TreeLine> buildStatsLines() {
        List<TreeLine> lines = new ArrayList<>();

        // Packet rates
        lines.add(new TreeLine("\u25BC Network", 0, ACCENT));
        lines.add(new TreeLine("Send Rate: " + PacketDebugFeed.get().getSendRate() + "/s", 1, SEND_COLOR));
        lines.add(new TreeLine("Recv Rate: " + PacketDebugFeed.get().getRecvRate() + "/s", 1, RECV_COLOR));
        lines.add(new TreeLine("Total Sent: " + PacketDebugFeed.get().getTotalSent(), 1, BODY_TEXT));
        lines.add(new TreeLine("Total Recv: " + PacketDebugFeed.get().getTotalReceived(), 1, BODY_TEXT));
        lines.add(new TreeLine("Queue: " + PacketDebugFeed.get().getQueueSize(), 1, DIM_TEXT));
        lines.add(new TreeLine("", 0, 0));

        // Render
        lines.add(new TreeLine("\u25BC Render", 0, ACCENT));
        lines.add(new TreeLine("FPS: " + screen.getMinecraft().getFps(), 1, BODY_TEXT));
        lines.add(new TreeLine("Frame: " + String.format(Locale.US, "%.1fms", screen.frameDeltaMs), 1, BODY_TEXT));
        lines.add(new TreeLine("", 0, 0));

        // Module counts
        lines.add(new TreeLine("\u25BC Modules", 0, ACCENT));
        List<Module> allModules = ModuleManager.get().getModules();
        int total = allModules.size();
        int enabled = (int) allModules.stream().filter(Module::isEnabled).count();
        lines.add(new TreeLine("Active: " + enabled + "/" + total, 1, BODY_TEXT));
        for (Category cat : Category.values()) {
            if (!cat.isUnlocked()) continue;
            long catEnabled = ModuleManager.get().getModulesByCategory(cat).stream().filter(Module::isEnabled).count();
            if (catEnabled > 0) {
                lines.add(new TreeLine(cat.getDisplayName() + ": " + catEnabled, 1, getCategoryColor(cat)));
            }
        }
        lines.add(new TreeLine("", 0, 0));

        // Top packets by count
        lines.add(new TreeLine("\u25BC Top Packets", 0, ACCENT));
        Map<String, int[]> counts = PacketDebugFeed.get().getPacketCounts();
        counts.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue()[0] + b.getValue()[1], a.getValue()[0] + a.getValue()[1]))
                .limit(12)
                .forEach(entry -> {
                    int[] c = entry.getValue();
                    String shortName = entry.getKey();
                    if (shortName.startsWith("Serverbound")) shortName = shortName.substring(11);
                    else if (shortName.startsWith("Clientbound")) shortName = shortName.substring(11);
                    if (shortName.endsWith("Packet")) shortName = shortName.substring(0, shortName.length() - 6);
                    lines.add(new TreeLine(shortName + " " + c[0] + "\u2191" + c[1] + "\u2193", 1, DIM_TEXT));
                });

        return lines;
    }

    // ─── Scrollbar helper ───

    private void renderScrollbar(GuiGraphics graphics, int x, int y, int w, int h, float offset, int total, int visible) {
        int maxScroll = Math.max(1, total - visible);
        int thumbH = Math.max(8, (int) ((float) visible / total * h));
        int thumbY = y + (int) ((offset / maxScroll) * (h - thumbH));
        graphics.fill(x, y, x + w, y + h, SCROLLBAR_BG);
        graphics.fill(x, thumbY, x + w, thumbY + thumbH, SCROLLBAR_THUMB);
    }

    // ─── Input handling ───

    public boolean handleClick(int mouseX, int mouseY, int button) {
        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();
        int top = screen.getTabBarHeight();

        int contentW = sw - PANEL_PAD * 2 - PANEL_GAP * 2;
        int leftW = (int) (contentW * 0.45f);
        int centerW = (int) (contentW * 0.25f);
        int rightW = contentW - leftW - centerW;

        int panelTop = top + PANEL_PAD;
        int panelBottom = sh - PANEL_PAD;
        int panelH = panelBottom - panelTop;

        int leftX = PANEL_PAD;
        int centerX = leftX + leftW + PANEL_GAP;
        int rightX = centerX + centerW + PANEL_GAP;

        Font font = screen.getFont();

        // ─── LEFT PANEL clicks ───
        if (mouseX >= leftX && mouseX < leftX + leftW) {
            // Packet sender at bottom
            int senderY = panelTop + panelH - SENDER_HEIGHT - SENDER_PAD;
            if (packetSender.handleClick(mouseX, mouseY, leftX + 2, senderY, leftW - 4)) {
                feedFilterFocused = false;
                return true;
            }

            // Pause button
            String pauseBtn = feedPaused ? "\u25B6" : "\u23F8";
            int pauseBtnX = leftX + leftW - font.width(pauseBtn) - 4;
            if (mouseY >= panelTop && mouseY < panelTop + HEADER_HEIGHT && mouseX >= pauseBtnX) {
                feedPaused = !feedPaused;
                if (feedPaused) {
                    pauseSnapshot = PacketDebugFeed.get().getRecentEntries(1024);
                    managerPauseSnapshot = ManagerDebugFeed.get().getRecentEntries(512);
                } else {
                    pauseSnapshot = null;
                    managerPauseSnapshot = null;
                }
                return true;
            }

            int bodyTop = panelTop + HEADER_HEIGHT;

            // Category tab click
            if (mouseY >= bodyTop && mouseY < bodyTop + FILTER_TAB_HEIGHT) {
                int tabX = leftX + 2;
                for (String cat : CATEGORIES) {
                    int tw = font.width(cat) + 6;
                    if (mouseX >= tabX && mouseX < tabX + tw) {
                        activeCategoryFilter = cat;
                        feedScrollTarget = 0;
                        return true;
                    }
                    tabX += tw + 1;
                }
                return true;
            }
            bodyTop += FILTER_TAB_HEIGHT;

            // Search bar focus
            if (mouseY >= bodyTop && mouseY < bodyTop + SEARCH_HEIGHT) {
                feedFilterFocused = true;
                return true;
            }
            bodyTop += SEARCH_HEIGHT + 1 + LINE_HEIGHT; // skip column headers

            // Feed line click (right-click = select for detail)
            if (mouseY >= bodyTop && mouseY < panelBottom) {
                feedFilterFocused = false;
                int relLine = (mouseY - bodyTop) / LINE_HEIGHT + (int) feedScrollOffset;
                List<FeedLine> lines = buildFeedLines();
                if (relLine >= 0 && relLine < lines.size()) {
                    if (button == 1) { // Right click = inspect
                        FeedLine clicked = lines.get(relLine);
                        if (clicked.isManager) {
                            selectedManagerEntry = findManagerEntry(clicked.id);
                            selectedPacket = null;
                        } else {
                            selectedPacket = findPacketEntry(clicked.id);
                            selectedManagerEntry = null;
                        }
                        infoScrollTarget = 0;
                        return true;
                    }
                }
                return true;
            }
        }

        // ─── CENTER PANEL clicks ───
        if (mouseX >= centerX && mouseX < centerX + centerW) {
            int bodyTop = panelTop + HEADER_HEIGHT + 2;
            if (mouseY >= bodyTop && mouseY < panelBottom) {
                int relLine = (mouseY - bodyTop) / LINE_HEIGHT + (int) treeScrollOffset;
                List<TreeLine> lines = buildModuleTreeLines(font, centerW - 12);
                if (relLine >= 0 && relLine < lines.size()) {
                    TreeLine clicked = lines.get(relLine);
                    // Check if it's a module header line (has ▶ or ▼ prefix)
                    String text = clicked.text;
                    if (text.startsWith("\u25B6 ") || text.startsWith("\u25BC ")) {
                        // Extract module name
                        String remainder = text.substring(2);
                        int bracketIdx = remainder.indexOf(" \u00A78[");
                        String moduleName = bracketIdx >= 0 ? remainder.substring(0, bracketIdx) : remainder;
                        // Also check it's at indent level 1 (module level, not manager)
                        if (clicked.indent == 1) {
                            if (expandedModules.contains(moduleName)) expandedModules.remove(moduleName);
                            else expandedModules.add(moduleName);
                            return true;
                        }
                    }
                }
            }
        }

        // ─── RIGHT PANEL clicks ───
        if (mouseX >= rightX && mouseX < rightX + rightW) {
            // Close detail button
            if ((selectedPacket != null || selectedManagerEntry != null)
                    && mouseY >= panelTop && mouseY < panelTop + HEADER_HEIGHT) {
                String closeBtn = "\u2716";
                int closeX = rightX + rightW - font.width(closeBtn) - 4;
                if (mouseX >= closeX) {
                    selectedPacket = null;
                    selectedManagerEntry = null;
                    infoScrollTarget = 0;
                    return true;
                }
            }
        }

        // Unfocus search if clicking elsewhere
        feedFilterFocused = false;
        return false;
    }

    public boolean handleScroll(double mouseX, double mouseY, double amount) {
        int sw = screen.getScreenWidth();
        int sh = screen.getScreenHeight();
        int top = screen.getTabBarHeight();

        int contentW = sw - PANEL_PAD * 2 - PANEL_GAP * 2;
        int leftW = (int) (contentW * 0.45f);
        int centerW = (int) (contentW * 0.25f);

        int leftX = PANEL_PAD;
        int centerX = leftX + leftW + PANEL_GAP;
        int rightX = centerX + centerW + PANEL_GAP;

        if (mouseY < top) return false;

        // Left panel scroll
        if (mouseX >= leftX && mouseX < leftX + leftW) {
            feedScrollTarget -= (float) (amount * 3);
            feedScrollTarget = Math.max(0, feedScrollTarget);
            return true;
        }
        // Center panel scroll
        if (mouseX >= centerX && mouseX < centerX + centerW) {
            treeScrollTarget -= (float) (amount * 3);
            treeScrollTarget = Math.max(0, treeScrollTarget);
            return true;
        }
        // Right panel scroll
        if (mouseX >= rightX) {
            infoScrollTarget -= (float) (amount * 3);
            infoScrollTarget = Math.max(0, infoScrollTarget);
            return true;
        }
        return false;
    }

    public boolean handleKeyPress(int key, int scanCode, int modifiers) {
        // Let Escape pass through to close the GUI
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            if (packetSender.isFocused()) {
                packetSender.unfocus();
                return true;
            }
            if (feedFilterFocused) {
                feedFilterFocused = false;
                return true;
            }
            return false;
        }
        // Packet sender takes priority when focused
        if (packetSender.isFocused()) {
            return packetSender.handleKeyPress(key, modifiers);
        }
        if (feedFilterFocused) {
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE) {
                if (!feedFilter.isEmpty()) {
                    feedFilter = feedFilter.substring(0, feedFilter.length() - 1);
                    feedScrollTarget = 0;
                }
                return true;
            }
            // Ctrl+A select all
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_A && (modifiers & org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL) != 0) {
                return true;
            }
        }
        // Consume all keys (except Escape) while debug tab is active to prevent closing
        return true;
    }

    public boolean handleCharTyped(char chr, int modifiers) {
        if (packetSender.isFocused()) {
            return packetSender.handleCharTyped(chr);
        }
        if (!feedFilterFocused) return false;
        if (chr >= 32) {
            feedFilter += chr;
            feedScrollTarget = 0;
            return true;
        }
        return false;
    }

    // ─── Helper records ───

    private record TreeLine(String text, int indent, int color) {}

    /** Unified display entry for the left panel feed (packets + manager entries). */
    private record FeedLine(long timestampMs, String timeStr, String dirOrType, String name, String category,
                            int color, int id, boolean isManager) {}
}
