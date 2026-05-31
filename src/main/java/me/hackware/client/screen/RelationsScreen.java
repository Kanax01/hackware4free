package me.hackware.client.screen;

import static me.hackware.client.screen.clickgui.GuiConstants.TAB_ACCENT;
import static me.hackware.client.screen.clickgui.GuiConstants.TAB_BAR_BG;
import static me.hackware.client.screen.clickgui.GuiConstants.TAB_HEIGHT;
import static me.hackware.client.screen.clickgui.GuiConstants.TAB_HOVER_BG;
import static me.hackware.client.screen.clickgui.GuiConstants.TAB_PADDING_H;
import static me.hackware.client.screen.clickgui.GuiConstants.TAB_RELATIONS;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_GRAY;
import static me.hackware.client.screen.clickgui.GuiConstants.TEXT_WHITE;
import static me.hackware.client.screen.clickgui.GuiConstants.getFixedUiScale;
import static me.hackware.client.screen.clickgui.GuiConstants.getTabBarHeight;
import static me.hackware.client.screen.clickgui.GuiUtils.animateTowardTimed;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.util.UndashedUuid;

import me.hackware.client.HackwareClient;
import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.screen.clickgui.tabs.TabBarSystem;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.config.RelationsConfig.RelationEntry;
import me.hackware.client.systems.config.RelationsConfig.RelationType;
import me.hackware.client.systems.modules.categories.utility.Chat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;

/**
 * Relations management screen with header, centered search bar, scrollable list, and footer.
 * Supports filtering existing relations, searching online players, and Mojang API lookup.
 */
public class RelationsScreen extends Screen {

    private static final ExecutorService LOOKUP_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hackware-uuid-lookup");
        t.setDaemon(true);
        return t;
    });

    private static final int FOOTER_HEIGHT = 64;
    private static final int ENTRY_HEIGHT = 24;
    private static final long LOOKUP_DEBOUNCE_MS = 300;

    private final Screen parentScreen;
    private RelationList relationList;
    private EditBox searchInput;
    private Button switchTypeButton;
    private Button removeButton;
    private Button addFriendButton;
    private Button addEnemyButton;

    // Mojang API lookup state
    private static final Map<String, UUID> lookupCache = new ConcurrentHashMap<>();
    private static final Map<String, Long> lookupMissing = new ConcurrentHashMap<>();
    private static final Set<String> relationLookupInFlight = ConcurrentHashMap.newKeySet();
    private static final long LOOKUP_MISSING_TTL_MS = 30_000;
    private String lastLookupQuery = "";
    private long lastInputChangeTime = 0;
    private boolean lookupInFlight = false;
    private int tabBarActiveTab = TAB_RELATIONS;
    private float tabIndicatorLeft = -1f;
    private float tabIndicatorRight = -1f;
    private long lastTabRenderNanos = 0L;

    public RelationsScreen(Screen parentScreen) {
        super(Component.empty());
        this.parentScreen = parentScreen;
    }

    public Screen getParentScreen() {
        return parentScreen;
    }

    private int getRenderedTabBarHeight() {
        return getTabBarHeight(this.minecraft);
    }

    private int getSearchRowY() {
        return getRenderedTabBarHeight();
    }

    private int getHeaderHeight() {
        return getRenderedTabBarHeight() + 24 + 2;
    }

    @Override
    protected void init() {
        super.init();
        ClickGUIScreen.ensureTabsRegistered();
        tabBarActiveTab = TAB_RELATIONS;

        // --- Centered search bar (on its own row below tab bar + title) ---
        int searchWidth = 200;
        this.searchInput = new EditBox(this.font, this.width / 2 - searchWidth / 2, getSearchRowY() + 2, searchWidth, 20, Component.literal("Search"));
        this.searchInput.setHint(Component.literal("Search or add player..."));
        this.searchInput.setMaxLength(16);
        this.searchInput.setResponder(text -> {
            lastInputChangeTime = System.currentTimeMillis();
            rebuildList();
        });
        this.addRenderableWidget(this.searchInput);

        // --- Scrollable content list ---
    this.relationList = new RelationList(this.minecraft, this.width, this.height, getHeaderHeight(), FOOTER_HEIGHT, ENTRY_HEIGHT);
        this.addRenderableWidget(this.relationList);

        rebuildList();

        // --- Footer buttons ---
        // Row 1a: Switch Type / Remove (for saved relations)
        this.switchTypeButton = this.addRenderableWidget(
            Button.builder(Component.literal("Switch Type"), button -> switchTypeSelected())
                .pos(this.width / 2 - 102, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.switchTypeButton.active = false;

        this.removeButton = this.addRenderableWidget(
            Button.builder(Component.literal("Remove"), button -> removeSelected())
                .pos(this.width / 2 + 2, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.removeButton.active = false;

        // Row 1b: + Friend / + Enemy (for search result entries), colored
        int friendRgb = ConfigManager.get().getFriendColor() & 0x00FFFFFF;
        int enemyRgb  = ConfigManager.get().getEnemyColor()  & 0x00FFFFFF;

        this.addFriendButton = this.addRenderableWidget(
            Button.builder(Component.literal("Friend").withStyle(s -> s.withColor(friendRgb)),
                    button -> addSelectedAsRelation(RelationType.FRIEND))
                .pos(this.width / 2 - 102, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.addFriendButton.visible = false;

        this.addEnemyButton = this.addRenderableWidget(
            Button.builder(Component.literal("Enemy").withStyle(s -> s.withColor(enemyRgb)),
                    button -> addSelectedAsRelation(RelationType.ENEMY))
                .pos(this.width / 2 + 2, this.height - 52)
                .size(100, 20)
                .build()
        );
        this.addEnemyButton.visible = false;

        // Row 2: Done
        this.addRenderableWidget(
            Button.builder(Component.translatable("gui.done"), button -> this.onClose())
                .pos(this.width / 2 - 102, this.height - 28)
                .size(204, 20)
                .build()
        );
    }

    /**
     * Rebuilds the list based on search input. Three tiers:
     * 1. Existing relations matching the filter (contains, case-insensitive)
     * 2. Online players matching the filter (not already in relations)
     * 3. Mojang API lookup result for the exact filter text
     */
    private void rebuildList() {
        this.relationList.clearEntries();
        String raw = searchInput != null ? searchInput.getValue().trim() : "";
        String filter = raw.toLowerCase(Locale.ROOT);

        Set<String> addedNames = new HashSet<>();

        // Tier 1: Existing relations
        RelationsConfig.get().getAll().stream()
            .filter(e -> filter.isEmpty() || e.getName().toLowerCase(Locale.ROOT).contains(filter))
            .sorted(Comparator.comparing(e -> e.getName().toLowerCase(Locale.ROOT)))
            .forEach(e -> {
                hydrateRelationUuid(e);
                addedNames.add(e.getName().toLowerCase(Locale.ROOT));
                this.relationList.addEntry(new RelationList.Entry(e, false));
            });

        // Only search online/API when filter is non-empty
        if (!filter.isEmpty()) {
            // Tier 2: Online players (not already in relations)
            ClientPacketListener connection = this.minecraft.getConnection();
            if (connection != null) {
                List<PlayerInfo> onlinePlayers = new ArrayList<>(connection.getOnlinePlayers());
                onlinePlayers.stream()
                    .filter(p -> p.getProfile().name() != null)
                    .filter(p -> p.getProfile().name().toLowerCase(Locale.ROOT).contains(filter))
                    .filter(p -> !addedNames.contains(p.getProfile().name().toLowerCase(Locale.ROOT)))
                    .sorted(Comparator.comparing(p -> p.getProfile().name().toLowerCase(Locale.ROOT)))
                    .forEach(p -> {
                        addedNames.add(p.getProfile().name().toLowerCase(Locale.ROOT));
                        this.relationList.addEntry(new RelationList.Entry(
                            p.getProfile().name(), p.getProfile().id(), true
                        ));
                    });
            }

            // Tier 3: Mojang API lookup (debounced)
            boolean validUsername = raw.matches("^[A-Za-z0-9_]{3,16}$");
            if (validUsername && !addedNames.contains(filter)) {
                if (lookupCache.containsKey(filter)) {
                    UUID uuid = lookupCache.get(filter);
                    String cachedName = raw; // use original casing
                    this.relationList.addEntry(new RelationList.Entry(cachedName, uuid, true));
                } else if (lookupMissing.containsKey(filter)
                           && System.currentTimeMillis() - lookupMissing.get(filter) < LOOKUP_MISSING_TTL_MS) {
                    // Known not to exist (within TTL) — don't show
                } else if (lookupInFlight && filter.equals(lastLookupQuery)) {
                    // Still loading — show placeholder
                    this.relationList.addEntry(RelationList.Entry.loading());
                }
                // else: debounce timer will trigger lookup in tick()
            }
        }
    }

    @Override
    public void tick() {
        super.tick();

        // Debounced Mojang API lookup
        String raw = searchInput != null ? searchInput.getValue().trim() : "";
        String filter = raw.toLowerCase(Locale.ROOT);
        boolean validUsername = raw.matches("^[A-Za-z0-9_]{3,16}$");

        if (validUsername && !filter.isEmpty()
                && !lookupCache.containsKey(filter)
                && !(lookupMissing.containsKey(filter)
                     && System.currentTimeMillis() - lookupMissing.get(filter) < LOOKUP_MISSING_TTL_MS)
                && !lookupInFlight
                && !filter.equals(lastLookupQuery)
                && System.currentTimeMillis() - lastInputChangeTime >= LOOKUP_DEBOUNCE_MS) {

            lastLookupQuery = filter;
            lookupInFlight = true;
            rebuildList(); // show "Loading..." placeholder immediately
            String queryName = raw;

            CompletableFuture.supplyAsync(() -> lookupUuid(queryName), LOOKUP_EXECUTOR)
                .thenAcceptAsync(uuid -> {
                    String key = queryName.toLowerCase(Locale.ROOT);
                    if (uuid != null) {
                        lookupCache.put(key, uuid);
                    } else {
                        lookupMissing.put(key, System.currentTimeMillis());
                    }
                    lookupInFlight = false;
                    rebuildList();
                }, this.minecraft);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        // ─── Tab bar (transparent background in Relations) ───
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

        // ─── Footer button visibility ───
        RelationList.Entry selected = this.relationList.getSelected();
        boolean isSavedRelation = selected != null && !selected.isSearchResult() && !selected.isLoading();
        boolean isSearchResult = selected != null && selected.isSearchResult() && !selected.isLoading();

        // Saved relation buttons
        this.switchTypeButton.visible = !isSearchResult;
        this.removeButton.visible = !isSearchResult;
        this.switchTypeButton.active = isSavedRelation;
        this.removeButton.active = isSavedRelation;

        // Search result add buttons
        this.addFriendButton.visible = isSearchResult;
        this.addEnemyButton.visible = isSearchResult;
        this.addFriendButton.active = isSearchResult;
        this.addEnemyButton.active = isSearchResult;

        // Update switch type button label
        if (isSavedRelation) {
            RelationType currentType = selected.getRelation().getType();
            String label = currentType == RelationType.FRIEND ? "Make Enemy" : "Make Friend";
            this.switchTypeButton.setMessage(Component.literal(label));
        } else {
            this.switchTypeButton.setMessage(Component.literal("Switch Type"));
        }

        if (this.relationList.children().isEmpty()) {
            String msg = searchInput != null && !searchInput.getValue().trim().isEmpty()
                ? "No results" : "No relations";
            graphics.drawCenteredString(this.font, msg, this.width / 2, this.height / 2 - this.font.lineHeight / 2, 0xAAAAAA);
        }
    }

    /**
     * Handles tab bar clicks — clicking another tab navigates to ClickGUIScreen with that tab.
     */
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
                if (tab.id() == TAB_RELATIONS) return true; // already on Relations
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

    /**
     * Adds the currently selected search result entry as a relation.
     */
    private void addSelectedAsRelation(RelationType type) {
        RelationList.Entry selected = this.relationList.getSelected();
        if (selected == null || !selected.isSearchResult() || selected.isLoading()) return;
        addRelation(selected.getName(), selected.getUuid(), type);
    }

    /**
     * Adds a relation with the given type. If UUID is already known (from lookup cache
     * or online players), uses it directly. Otherwise does an async lookup.
     */
    private void addRelation(String name, UUID knownUuid, RelationType type) {
        RelationEntry entry;
        if (knownUuid != null) {
            entry = new RelationEntry(name, knownUuid, type);
        } else {
            entry = new RelationEntry(name, type);
        }
        RelationsConfig.get().add(entry);
        if (type == RelationType.FRIEND) {
            Chat.notifyFriendAdded(name);
        }
        searchInput.setValue("");
        this.minecraft.setScreen(new RelationsScreen(parentScreen));
    }

    /**
     * Switches the selected relation between Friend and Enemy.
     */
    private void switchTypeSelected() {
        RelationList.Entry selected = this.relationList.getSelected();
        if (selected == null || selected.isSearchResult()) return;

        RelationEntry entry = selected.getRelation();
        RelationType newType = entry.getType() == RelationType.FRIEND ? RelationType.ENEMY : RelationType.FRIEND;
        entry.setType(newType);
        RelationsConfig.get().save();

        this.minecraft.setScreen(new RelationsScreen(parentScreen));
    }

    /**
     * Shows a confirmation dialog, then removes the selected relation.
     */
    private void removeSelected() {
        RelationList.Entry selected = this.relationList.getSelected();
        if (selected == null || selected.isSearchResult()) return;

        RelationEntry entry = selected.getRelation();
        String typeLabel = entry.getType() == RelationType.FRIEND ? "friend" : "enemy";
        this.minecraft.setScreen(new ConfirmScreen(
            confirmed -> {
                if (confirmed) {
                    RelationsConfig.get().remove(entry);
                }
                this.minecraft.setScreen(new RelationsScreen(this.parentScreen));
            },
            Component.literal("Remove Relation"),
            Component.literal("Are you sure you want to remove " + entry.getName() + " (" + typeLabel + ")?")
        ));
    }

    /**
     * Looks up a player UUID from the Mojang API by username.
     */
    private static UUID lookupUuid(String username) {
        try {
            String url = "https://api.mojang.com/users/profiles/minecraft/" + username;
            HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5_000);
            conn.setReadTimeout(5_000);
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code == 200) {
                String body;
                try (InputStream is = conn.getInputStream()) {
                    body = new String(is.readAllBytes());
                }
                conn.disconnect();

                JsonObject json = JsonParser.parseString(body).getAsJsonObject();
                String id = json.get("id").getAsString();
                return UndashedUuid.fromStringLenient(id);
            } else {
                conn.disconnect();
                if (code != 404) {
                    HackwareClient.LOGGER.warn("Mojang UUID lookup returned HTTP {} for {}", code, username);
                }
            }
        } catch (Exception e) {
            HackwareClient.LOGGER.warn("Failed to lookup UUID for {}", username, e);
        }
        return null;
    }

    private void hydrateRelationUuid(RelationEntry entry) {
        if (entry == null || entry.getId() != null) return;

        UUID onlineUuid = resolveOnlineUuid(entry);
        if (onlineUuid != null) {
            entry.setId(onlineUuid);
            RelationsConfig.get().save();
            return;
        }

        String lookupName = pickLookupName(entry);
        if (lookupName == null || !lookupName.matches("^[A-Za-z0-9_]{3,16}$")) return;

        String key = lookupName.toLowerCase(Locale.ROOT);
        UUID cached = lookupCache.get(key);
        if (cached != null) {
            entry.setId(cached);
            RelationsConfig.get().save();
            return;
        }

        Long missingAt = lookupMissing.get(key);
        if (missingAt != null && System.currentTimeMillis() - missingAt < LOOKUP_MISSING_TTL_MS) {
            return;
        }

        if (!relationLookupInFlight.add(key)) return;

        CompletableFuture.supplyAsync(() -> lookupUuid(lookupName), LOOKUP_EXECUTOR)
            .thenAcceptAsync(uuid -> {
                relationLookupInFlight.remove(key);
                if (uuid != null) {
                    lookupCache.put(key, uuid);
                    entry.setId(uuid);
                    RelationsConfig.get().save();
                } else {
                    lookupMissing.put(key, System.currentTimeMillis());
                }
                rebuildList();
            }, this.minecraft);
    }

    private UUID resolveOnlineUuid(RelationEntry entry) {
        ClientPacketListener connection = this.minecraft.getConnection();
        if (connection == null || entry == null) return null;

        Set<String> names = new LinkedHashSet<>();
        if (entry.getName() != null && !entry.getName().isBlank()) {
            names.add(entry.getName().toLowerCase(Locale.ROOT));
        }
        for (String username : entry.getUsernames()) {
            if (username != null && !username.isBlank()) {
                names.add(username.toLowerCase(Locale.ROOT));
            }
        }

        for (PlayerInfo info : connection.getOnlinePlayers()) {
            String onlineName = info.getProfile().name();
            UUID onlineId = info.getProfile().id();
            if (onlineName == null || onlineId == null) continue;
            if (names.contains(onlineName.toLowerCase(Locale.ROOT))) {
                return onlineId;
            }
        }

        return null;
    }

    private static String pickLookupName(RelationEntry entry) {
        if (entry.getName() != null && !entry.getName().isBlank()) {
            return entry.getName();
        }
        for (String username : entry.getUsernames()) {
            if (username != null && !username.isBlank()) {
                return username;
            }
        }
        return null;
    }

    // ─── Scrollable list widget ───

    public static class RelationList extends ObjectSelectionList<RelationList.Entry> {

        public RelationList(Minecraft minecraft, int width, int height, int top, int bottom, int entryHeight) {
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
        protected void renderSelection(GuiGraphics graphics, RelationList.Entry entry, int color) {
            int x = entry.getX();
            int y = entry.getY();
            int r = x + entry.getWidth();
            int b = y + entry.getHeight();
            graphics.fill(x, y, r, b, color);
            graphics.fill(x + 1, y + 1, r - 1, b - 1, 0xFF000000);
        }

        // ─── List entry ───

        public static class Entry extends ObjectSelectionList.Entry<Entry> {
            private final RelationEntry relation;     // non-null for saved relations
            private final String name;                 // display name
            private final UUID uuid;                   // may be null
            private final boolean searchResult;        // true for online/API results
            private final boolean loading;             // true for "Loading..." placeholder

            /** Entry for an existing saved relation. */
            public Entry(RelationEntry relation, boolean searchResult) {
                this.relation = relation;
                this.name = relation.getName();
                this.uuid = relation.getId();
                this.searchResult = searchResult;
                this.loading = false;
            }

            /** Entry for an online player or API lookup result (not yet saved). */
            public Entry(String name, UUID uuid, boolean searchResult) {
                this.relation = null;
                this.name = name;
                this.uuid = uuid;
                this.searchResult = searchResult;
                this.loading = false;
            }

            /** Returns the entry's name (for button callbacks). */
            public String getName() { return name; }
            /** Returns the entry's UUID (for button callbacks). */
            public UUID getUuid() { return uuid; }

            /** Loading placeholder entry. */
            private Entry(boolean loadingFlag) {
                this.relation = null;
                this.name = "Loading...";
                this.uuid = null;
                this.searchResult = false;
                this.loading = true;
            }

            public static Entry loading() {
                return new Entry(true);
            }

            private PlayerSkin resolveSkin() {
                if (uuid == null) {
                    return DefaultPlayerSkin.get(new UUID(0, 0));
                }

                Minecraft mc = Minecraft.getInstance();
                PlayerSkin onlineSkin = null;

                if (mc.player != null && mc.player.connection != null) {
                    PlayerInfo info = mc.player.connection.getPlayerInfo(uuid);
                    if (info == null && relation != null) {
                        for (String username : relation.getUsernames()) {
                            if (username == null || username.isBlank()) continue;
                            for (PlayerInfo candidate : mc.player.connection.getOnlinePlayers()) {
                                String onlineName = candidate.getProfile().name();
                                if (onlineName != null && onlineName.equalsIgnoreCase(username)) {
                                    info = candidate;
                                    break;
                                }
                            }
                            if (info != null) break;
                        }
                    }

                    if (info != null) {
                        onlineSkin = info.getSkin();
                        if (onlineSkin != null && onlineSkin.body() instanceof ClientAsset.DownloadedTexture) {
                            return onlineSkin;
                        }
                    }
                }

                PlayerSkin cached = SkinCache.get().getCached(uuid);
                if (cached != null) return cached;

                if (name != null && !name.isBlank()) {
                    return SkinCache.get().lookup(uuid, name).get();
                }

                return onlineSkin != null ? onlineSkin : DefaultPlayerSkin.get(uuid);
            }

            public RelationEntry getRelation() { return relation; }
            public boolean isSearchResult() { return searchResult; }
            public boolean isLoading() { return loading; }

            @Override
            public Component getNarration() {
                return Component.literal(name);
            }

            @Override
            public void renderContent(GuiGraphics graphics, int mouseX, int mouseY, boolean hovered, float deltaTicks) {
                Minecraft mc = Minecraft.getInstance();
                int faceSize = 16;
                int textY = this.getContentY() + (this.getContentHeight() - mc.font.lineHeight) / 2 + 1;
                int headY = this.getContentY() + (this.getContentHeight() - faceSize) / 2;

                if (loading) {
                    graphics.drawCenteredString(mc.font, "Loading...", this.getContentX() + this.getContentWidth() / 2, textY, 0xFF888888);
                    return;
                }

                // Player head
                PlayerFaceRenderer.draw(graphics, resolveSkin(), this.getContentX() + 2, headY, faceSize);

                // Username colored by relation type (or white for search results)
                int nameColor;
                if (relation != null) {
                    nameColor = ConfigManager.get().getRelationColor(relation.getType());
                } else {
                    nameColor = 0xFFFFFFFF;
                }
                graphics.drawString(mc.font, name, this.getContentX() + 2 + faceSize + 4, textY, nameColor);

                // Right-aligned label
                if (relation != null) {
                    String typeLabel = relation.getType() == RelationType.FRIEND ? "Friend" : "Enemy";
                    int typeWidth = mc.font.width(typeLabel);
                    graphics.drawString(mc.font, typeLabel, this.getContentRight() - typeWidth - 4, textY, 0xFFAAAAAA);
                }
            }


        }
    }
}
