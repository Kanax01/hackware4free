package me.hackware.client.systems.modules.categories.utility;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.api.event.impl.player.PlayerDeathEvent;
import me.hackware.api.event.impl.player.PlayerJoinEvent;
import me.hackware.api.event.impl.player.PlayerLeaveEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.api.util.NotificationSound;
import me.hackware.api.util.fakeplayer.FakePlayerEntity;
import me.hackware.client.systems.config.ConfigManager;
import me.hackware.client.systems.config.RelationsConfig;
import me.hackware.client.systems.config.RelationsConfig.RelationEntry;
import me.hackware.client.systems.config.RelationsConfig.RelationType;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.entity.player.Player;

/**
 * Notifies you about visual-range events, deaths, and server join/leave
 * activity. Totem pop notifications have been moved to {@code PopEffects}.
 */
public class Notifier extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    // ═══════════════════════════════════════════════════════════
    //  Visual Range
    // ═══════════════════════════════════════════════════════════

    private final SettingGroup sgVisualRange = addSettings(new SettingGroup("Visual Range", "Visual range notifications")
        .toggleable());

    private final EnumSetting<NotificationDestination> enteringDestination = sgVisualRange.addSettings(
        new EnumSetting<NotificationDestination>("Entering Range", "Where to display notifications when someone enters your visual range.")
            .defaultValue(NotificationDestination.CHAT));

    private final EnumSetting<NotificationDestination> leavingDestination = sgVisualRange.addSettings(
        new EnumSetting<NotificationDestination>("Leaving Range", "Where to display notifications when someone leaves your visual range.")
            .defaultValue(NotificationDestination.NONE));

    private final EnumSetting<NotificationSound> visualRangeSoundPreset = sgVisualRange.addSettings(
        new EnumSetting<NotificationSound>("Sound", "Sound to play when someone enters your visual range.")
            .defaultValue(NotificationSound.BELL));

    private final BooleanSetting includeFriends = sgVisualRange.addSettings(
        new BooleanSetting("Include Friends", "Includes friends in notifications.", false));

    private final BooleanSetting includeNakeds = sgVisualRange.addSettings(
        new BooleanSetting("Include Nakeds", "Includes players without armor.", false));

    private final BooleanSetting includeOthers = sgVisualRange.addSettings(
        new BooleanSetting("Include Others", "Includes everyone else (enemies or neutral players).", true));

    private final SettingGroup sgDistance = sgVisualRange.addSettings(
        new SettingGroup("Show Distance", "Shows the distance to the player when they enter range.")
            .toggleable());

    private final EnumSetting<DirectionMode> directionMode = sgDistance.addSettings(
        new EnumSetting<DirectionMode>("Show Direction", "Controls whether direction hints are hidden, absolute, or relative to your facing.")
            .defaultValue(DirectionMode.Relative));

    // ═══════════════════════════════════════════════════════════
    //  Deaths
    // ═══════════════════════════════════════════════════════════

    private final SettingGroup sgDeaths = addSettings(new SettingGroup("Deaths", "Death notifications")
        .toggleable());

    private final EnumSetting<NotificationDestination> deathDestination = sgDeaths.addSettings(
        new EnumSetting<NotificationDestination>("Notification", "Where to display death notifications (only for players in visual range).")
            .defaultValue(NotificationDestination.CHAT));

    private final EnumSetting<NotificationSound> deathSoundPreset = sgDeaths.addSettings(
        new EnumSetting<NotificationSound>("Sound", "Sound to play when someone dies after popping while in visual range.")
            .defaultValue(NotificationSound.NONE));

    // ═══════════════════════════════════════════════════════════
    //  Join / Leave Messages
    // ═══════════════════════════════════════════════════════════

    private final SettingGroup sgJoinLeave = addSettings(new SettingGroup("Join/Leave", "Join/leave chat messages")
        .toggleable());

    private final BooleanSetting joinLeaveEveryone = sgJoinLeave.addSettings(
        new BooleanSetting("Everyone", "Don't filter join/leave messages.", false));

    private final BooleanSetting joinLeaveFriends = sgJoinLeave.addSettings(
        new BooleanSetting("Friends", "Highlights and notifies you when friends join/leave.", true)
            .visible(() -> !joinLeaveEveryone.get()));

    private final BooleanSetting joinLeaveEnemies = sgJoinLeave.addSettings(
        new BooleanSetting("Enemies", "Highlights and notifies you when enemies join/leave.", true)
            .visible(() -> !joinLeaveEveryone.get()));

    // ═══════════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════════

    private final Set<UUID> trackedPlayers = new HashSet<>();
    private final Map<UUID, Integer> trackedPlayerColors = new HashMap<>();
    private final Set<UUID> deathNotifiedPlayers = new HashSet<>();
    private boolean skipNotificationsOnce;

    // ═══════════════════════════════════════════════════════════
    //  Constructor
    // ═══════════════════════════════════════════════════════════

    public Notifier() {
        super("Notifier", "Notifies you about visual range events, deaths, and join/leave.", Category.UTILITY);
    }

    // ═══════════════════════════════════════════════════════════
    //  Lifecycle
    // ═══════════════════════════════════════════════════════════

    @Override
    protected void onEnable() {
        trackedPlayers.clear();
        trackedPlayerColors.clear();
        deathNotifiedPlayers.clear();
        skipNotificationsOnce = true;
    }

    @Override
    protected void onDisable() {
        trackedPlayers.clear();
        trackedPlayerColors.clear();
        deathNotifiedPlayers.clear();
        skipNotificationsOnce = true;
    }

    @SubscribeEvent
    private void onGameJoin(GameJoinEvent event) {
        // Clear tracking so the tick handler re-discovers all players
        // in render distance and fires notifications (no suppress).
        trackedPlayers.clear();
        trackedPlayerColors.clear();
        deathNotifiedPlayers.clear();
        skipNotificationsOnce = false;
    }

    // ═══════════════════════════════════════════════════════════
    //  Visual Range — tick tracking
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (mc.level == null || mc.player == null) return;

        boolean suppressNotifications = skipNotificationsOnce;
        if (skipNotificationsOnce) skipNotificationsOnce = false;

        Set<UUID> visibleThisTick = new HashSet<>();
        for (Player player : mc.level.players()) {
            if (player == mc.player) continue;
            UUID uuid = player.getUUID();

            boolean isFriend = RelationsConfig.get().isFriend(player);
            boolean isNaked = player.getArmorValue() <= 0;

            boolean shouldInclude;
            if (isNaked) {
                shouldInclude = includeNakeds.get();
            } else {
                shouldInclude = (includeFriends.get() && isFriend)
                    || (includeOthers.get() && !isFriend);
            }

            if (!shouldInclude) {
                trackedPlayers.remove(uuid);
                trackedPlayerColors.remove(uuid);
                continue;
            }

            visibleThisTick.add(uuid);
            int relationColor = resolvePlayerColor(player);
            trackedPlayerColors.put(uuid, relationColor);

            if (!trackedPlayers.contains(uuid)) {
                sendVisualRangeNotification(player.getDisplayName().copy(), player, true, suppressNotifications, relationColor);
                trackedPlayers.add(uuid);
            }
        }

        Iterator<UUID> iterator = trackedPlayers.iterator();
        while (iterator.hasNext()) {
            UUID uuid = iterator.next();
            if (!visibleThisTick.contains(uuid)) {
                Player player = mc.level.getPlayerByUUID(uuid);
                boolean isOnline = mc.getConnection() != null && mc.getConnection().getPlayerInfo(uuid) != null;
                int relationColor = trackedPlayerColors.getOrDefault(uuid, 0xFFFFFF);
                if (isOnline) {
                    sendVisualRangeNotification(resolveDisplayName(uuid), player, false, suppressNotifications, relationColor);
                }
                iterator.remove();
                trackedPlayerColors.remove(uuid);
            }
        }

        // Prune death-notified entries for players no longer in the level
        Set<UUID> levelPlayers = new HashSet<>();
        for (Player p : mc.level.players()) levelPlayers.add(p.getUUID());
        deathNotifiedPlayers.removeIf(uuid -> !levelPlayers.contains(uuid));
    }

    // ═══════════════════════════════════════════════════════════
    //  Visual Range — notifications
    // ═══════════════════════════════════════════════════════════

    private void sendVisualRangeNotification(Component playerName, Player player, boolean entering, boolean suppress, int nameColor) {
        if (suppress || !sgVisualRange.get()) return;

        NotificationDestination destination = entering ? enteringDestination.get() : leavingDestination.get();
        if (destination == NotificationDestination.NONE) return;

        MutableComponent coloredName = playerName.copy()
            .withStyle(style -> style.withColor(TextColor.fromRgb(nameColor & 0xFFFFFF)));
        if (player instanceof FakePlayerEntity) {
            coloredName.withStyle(style -> style.withItalic(true));
        }

        String icon = entering ? "⚠" : "ℹ";
        ChatFormatting iconColor = entering ? ChatFormatting.YELLOW : ChatFormatting.AQUA;

        MutableComponent message = Component.empty()
            .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(icon).withStyle(iconColor))
            .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY))
            .append(coloredName)
            .append(Component.literal(entering ? " entered visual range." : " left visual range.").withStyle(ChatFormatting.GRAY));

        DirectionMode mode = directionMode.get();
        if (entering && mode != DirectionMode.Off && player != null) {
            double deltaX = player.getX() - mc.player.getX();
            double deltaZ = player.getZ() - mc.player.getZ();
            double angleToPlayer = Math.toDegrees(Math.atan2(-deltaX, deltaZ));
            double referenceYaw = mode == DirectionMode.Relative ? mc.player.getYRot() : 0.0;
            double relativeAngle = (angleToPlayer - referenceYaw + 360) % 360;

            String direction;
            if (relativeAngle >= 337.5 || relativeAngle < 22.5) direction = "North";
            else if (relativeAngle < 67.5) direction = "North East";
            else if (relativeAngle < 112.5) direction = "East";
            else if (relativeAngle < 157.5) direction = "South East";
            else if (relativeAngle < 202.5) direction = "South";
            else if (relativeAngle < 247.5) direction = "South West";
            else if (relativeAngle < 292.5) direction = "West";
            else direction = "North West";

            message.append(Component.literal(" "));
            message.append(Component.literal((mode == DirectionMode.Relative ? "~" : "") + direction).withStyle(ChatFormatting.AQUA));
        }

        if (entering && sgDistance.get() && player != null) {
            double distance = Math.sqrt(mc.player.distanceToSqr(player));
            String distanceStr = String.format("%.0fm", distance);
            message.append(Component.literal(" "));
            message.append(Component.literal("(" + distanceStr + ")").withStyle(ChatFormatting.YELLOW));
        }

        dispatchNotification(destination, message);

        if (entering) {
            playNotificationSound(visualRangeSoundPreset.get());
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Deaths
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onDeath(PlayerDeathEvent event) {
        Player player = event.getPlayer();
        if (!sgDeaths.get() || player == null || player == mc.player) return;
        if (mc.level == null || !mc.level.players().contains(player)) return;

        UUID uuid = player.getUUID();
        if (!deathNotifiedPlayers.add(uuid)) return; // already notified

        // Broadcast death over IRC
        int pops = me.hackware.client.systems.TotemPopTracker.get().getPops(uuid);
        me.hackware.client.systems.modules.categories.client.IRC irc =
            me.hackware.client.systems.modules.categories.client.IRC.get();
        if (irc != null && irc.isEnabled()) {
            String dim = "overworld";
            if (net.minecraft.world.level.Level.NETHER.equals(mc.level.dimension())) dim = "nether";
            else if (net.minecraft.world.level.Level.END.equals(mc.level.dimension())) dim = "end";
            irc.broadcastDeath(
                player.getName().getString(),
                uuid.toString(),
                player.getX(), player.getY(), player.getZ(),
                dim, pops
            );
        }

        NotificationDestination destination = deathDestination.get();

        MutableComponent message = Component.empty()
            .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal("☠").withStyle(ChatFormatting.RED))
            .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY))
            .append(formatRelationName(player))
            .append(Component.literal(" died.").withStyle(ChatFormatting.GRAY));

        if (destination != NotificationDestination.NONE) dispatchNotification(destination, message);

        playNotificationSound(deathSoundPreset.get());
    }

    /**
     * Called by the IRC module when a death payload is received from a peer.
     * Clears the death-notified guard and dispatches a notification if configured.
     */
    public void handleIrcDeath(String name, UUID uuid, int pops) {
        if (!sgDeaths.get()) return;
        // Skip if we already showed this death from visual range
        if (!deathNotifiedPlayers.add(uuid)) return;

        NotificationDestination destination = deathDestination.get();

        String popSuffix = pops > 0
            ? " after popping " + pops + (pops == 1 ? " totem." : " totems.")
            : " died.";

        MutableComponent message = Component.empty()
            .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal("☠").withStyle(ChatFormatting.RED))
            .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY))
            .append(resolveDisplayName(uuid).copy().withStyle(ChatFormatting.WHITE))
            .append(Component.literal(popSuffix).withStyle(ChatFormatting.GRAY))
            .append(Component.literal(" (IRC)").withStyle(ChatFormatting.DARK_GRAY));

        if (destination != NotificationDestination.NONE) dispatchNotification(destination, message);

        playNotificationSound(deathSoundPreset.get());
    }

    // ═══════════════════════════════════════════════════════════
    //  Join / Leave
    // ═══════════════════════════════════════════════════════════

    @SubscribeEvent
    private void onPlayerJoin(PlayerJoinEvent event) {
        if (!sgJoinLeave.get() || mc.player == null) return;

        String name = event.getName();
        if (name == null) return;

        UUID uuid = event.getUuid();
        PlayerInfo tabEntry = getTabEntry(uuid);

        if (!filterJoinLeave(tabEntry, name)) return;

        MutableComponent nameText = buildNameText(tabEntry, name);
        applyRelationColor(nameText, tabEntry, name);
        sendJoinLeaveMessage("+", 0x55FF55, nameText);
    }

    @SubscribeEvent
    private void onPlayerLeave(PlayerLeaveEvent event) {
        if (!sgJoinLeave.get() || mc.player == null) return;

        String name = event.getName();
        if (name == null) return;

        UUID uuid = event.getUuid();
        PlayerInfo tabEntry = getTabEntry(uuid);

        if (!filterJoinLeave(tabEntry, name)) return;

        MutableComponent nameText = buildNameText(tabEntry, name);
        applyRelationColor(nameText, tabEntry, name);
        sendJoinLeaveMessage("-", 0xFF5555, nameText);
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers — Name resolution
    // ═══════════════════════════════════════════════════════════

    private Component resolveDisplayName(UUID uuid) {
        if (mc.level != null) {
            Player player = mc.level.getPlayerByUUID(uuid);
            if (player != null) return player.getDisplayName().copy();
        }

        if (mc.getConnection() != null) {
            PlayerInfo ple = mc.getConnection().getPlayerInfo(uuid);
            if (ple != null) {
                Component displayName = ple.getTabListDisplayName();
                if (displayName != null) return displayName.copy();
                if (ple.getProfile() != null && ple.getProfile().name() != null) {
                    return Component.literal(ple.getProfile().name());
                }
            }
        }

        return Component.literal(uuid.toString());
    }

    private MutableComponent formatRelationName(Player player) {
        MutableComponent baseText = player != null ? player.getDisplayName().copy() : Component.literal("Unknown");
        int color = player != null ? resolvePlayerColor(player) : 0xFFFFFF;
        boolean italic = player instanceof FakePlayerEntity;
        return baseText.withStyle(style -> style.withColor(TextColor.fromRgb(color & 0xFFFFFF)).withItalic(italic ? true : null));
    }

    private int resolvePlayerColor(Player player) {
        if (player == mc.player) return 0xFFFFFF;

        RelationsConfig rc = RelationsConfig.get();
        ConfigManager cfg = ConfigManager.get();

        if (rc.isFriend(player)) return cfg.getFriendColor() & 0xFFFFFF;
        if (rc.isEnemy(player)) return cfg.getEnemyColor() & 0xFFFFFF;
        return 0xFFFFFF;
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers — Join/Leave
    // ═══════════════════════════════════════════════════════════

    private PlayerInfo getTabEntry(UUID playerId) {
        if (mc.getConnection() == null || playerId == null) return null;
        return mc.getConnection().getPlayerInfo(playerId);
    }

    private MutableComponent buildNameText(PlayerInfo entry, String fallbackName) {
        Component base = null;
        if (entry != null) base = entry.getTabListDisplayName();
        if (base == null) base = Component.literal(fallbackName);
        return base.copy();
    }

    private void applyRelationColor(MutableComponent text, PlayerInfo entry, String name) {
        int rgb = getRelationColor(entry, name);
        text.setStyle(text.getStyle().withColor(TextColor.fromRgb(rgb & 0xFFFFFF)));
    }

    private int getRelationColor(PlayerInfo entry, String name) {
        ConfigManager cfg = ConfigManager.get();

        if (mc.player != null && entry != null && entry.getProfile() != null
            && entry.getProfile().id() != null
            && entry.getProfile().id().equals(mc.player.getUUID())) {
            return 0xFFFFFF;
        }

        if (isFriend(entry, name)) return cfg.getFriendColor() & 0xFFFFFF;
        if (isEnemy(entry, name)) return cfg.getEnemyColor() & 0xFFFFFF;
        return 0xFFFFFF;
    }

    private boolean filterJoinLeave(PlayerInfo entry, String name) {
        if (joinLeaveEveryone.get()) return true;
        if (joinLeaveFriends.get() && isFriend(entry, name)) return true;
        if (joinLeaveEnemies.get() && isEnemy(entry, name)) return true;
        return false;
    }

    private boolean isFriend(PlayerInfo entry, String name) {
        RelationsConfig rc = RelationsConfig.get();
        if (entry != null) {
            RelationEntry re = rc.get(entry);
            if (re != null && re.getType() == RelationType.FRIEND) return true;
        }
        if (name != null) {
            RelationEntry re = rc.get(name);
            if (re != null && re.getType() == RelationType.FRIEND) return true;
        }
        return false;
    }

    private boolean isEnemy(PlayerInfo entry, String name) {
        RelationsConfig rc = RelationsConfig.get();
        if (entry != null) {
            RelationEntry re = rc.get(entry);
            if (re != null && re.getType() == RelationType.ENEMY) return true;
        }
        if (name != null) {
            RelationEntry re = rc.get(name);
            if (re != null && re.getType() == RelationType.ENEMY) return true;
        }
        return false;
    }

    private void sendJoinLeaveMessage(String symbol, int symbolColor, MutableComponent nameText) {
        if (mc.player == null) return;

        MutableComponent message = Component.literal("")
            .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(symbol).withStyle(style -> style.withColor(TextColor.fromRgb(symbolColor))))
            .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY))
            .append(nameText);

        mc.player.displayClientMessage(message, false);
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers — Notification dispatch
    // ═══════════════════════════════════════════════════════════

    private void dispatchNotification(NotificationDestination destination, MutableComponent message) {
        if (destination.sendsChat() && mc.player != null) {
            mc.player.displayClientMessage(message, false);
        }
        if (destination.sendsHotbar() && mc.gui != null) {
            mc.gui.setOverlayMessage(message, false);
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  Helpers — Sound
    // ═══════════════════════════════════════════════════════════

    /** Plays a notification sound from the enum preset. */
    private void playNotificationSound(NotificationSound preset) {
        if (mc.player == null) return;
        preset.play(mc.player);
    }

    // ═══════════════════════════════════════════════════════════
    //  Enums
    // ═══════════════════════════════════════════════════════════

    public enum NotificationDestination {
        NONE(false, false),
        CHAT(true, false),
        HOTBAR(false, true),
        BOTH(true, true);

        private final boolean chat;
        private final boolean hotbar;

        NotificationDestination(boolean chat, boolean hotbar) {
            this.chat = chat;
            this.hotbar = hotbar;
        }

        public boolean sendsChat() { return chat; }
        public boolean sendsHotbar() { return hotbar; }
    }

    public enum DirectionMode {
        Off,
        Absolute,
        Relative
    }
}
