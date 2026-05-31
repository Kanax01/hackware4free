package me.hackware.client.systems.modules.categories.client;

import me.hackware.api.manager.PacketManager;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.EnumSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.entity.player.Player;

/**
 * Global packet rate-limit configuration.
 * All modules that send interaction packets should respect these limits.
 */
public class PacketLimits extends Module {

    private static PacketLimits INSTANCE;
    public static PacketLimits get() { return INSTANCE; }

    public enum AntiCheatMode { GRIM, NCP }

    public final EnumSetting<AntiCheatMode> antiCheat =
            addSettings(new EnumSetting<>("AntiCheat", "Target anticheat — controls NCP-specific bypasses in other modules", AntiCheatMode.GRIM));

    /** Returns true when the global anticheat target is NCP. */
    public static boolean isNcp() {
        PacketLimits self = INSTANCE;
        return self != null && self.antiCheat.get() == AntiCheatMode.NCP;
    }

    // ─── Interaction ───
    private final SettingGroup interaction = addSettings(new SettingGroup("Interaction", "Block and entity interaction limits"));
    private final NumberSetting<Integer> interactionWindowDuration = interaction.addSettings(new NumberSetting<>("Duration", "Rate limit window ms", 300).min(50).max(1000).step(25));
    private final NumberSetting<Integer> interactionWindowLimit = interaction.addSettings(new NumberSetting<>("Limit", "Maximum interaction packets per window", 9).max(20));
    private final SettingGroup interactionTpsSync = interaction.addSettings(new SettingGroup("TPS Sync", "Sync limits with the servers TPS").toggleable());
    private final NumberSetting<Integer> interactionTpsSyncDuration = interactionTpsSync.addSettings(new NumberSetting<>("Duration", "Window duration in ticks for TPS sync", 6).max(20));
    private final NumberSetting<Double> interactionTpsSyncThreshold = interactionTpsSync.addSettings(new NumberSetting<>("Threshold", "Start syncing when TPS drops below this value", 18d).max(20d).step(0.5d));

    /** Limiter instance for interaction packets. Modules should use this to check/consume budget. */
    public final PacketManager interactionLimiter = new PacketManager()
        .windowDuration(interactionWindowDuration)
        .limit(interactionWindowLimit)
        .tpsSyncGroup(interactionTpsSync)
        .tpsSyncDuration(interactionTpsSyncDuration)
        .tpsSyncThreshold(interactionTpsSyncThreshold);

    // ─── ClickSlot ───
    private final SettingGroup clickSlot = addSettings(new SettingGroup("ClickSlot", "Limits outgoing inventory click packets."));
    private final NumberSetting<Integer> clickSlotWindowDuration = clickSlot.addSettings(new NumberSetting<>("Duration", "Rate limit window ms", 4200).min(50).max(10000).step(25));
    private final NumberSetting<Integer> clickSlotWindowLimit = clickSlot.addSettings(new NumberSetting<>("Limit", "Maximum click slot packets per window", 79).min(1).max(500).step(1));

    public final PacketManager clickSlotLimiter = new PacketManager()
        .windowDuration(clickSlotWindowDuration)
        .limit(clickSlotWindowLimit);

    // ─── Offhand ───
    private final SettingGroup offhand = addSettings(new SettingGroup("Offhand", "Limits outgoing offhand swap action packets."));
    private final NumberSetting<Integer> offhandWindowDuration = offhand.addSettings(new NumberSetting<>("Duration", "Rate limit window ms", 500).min(50).max(5000).step(25));
    private final NumberSetting<Integer> offhandWindowLimit = offhand.addSettings(new NumberSetting<>("Limit", "Maximum offhand swap packets per window", 151).min(1).max(500).step(1));

    public final PacketManager offhandLimiter = new PacketManager()
        .windowDuration(offhandWindowDuration)
        .limit(offhandWindowLimit);

    public PacketLimits() {
        super("PacketLimits", "Global packet rate-limit configuration", Category.CLIENT);
        INSTANCE = this;
    }

    @Override
    public boolean isAlwaysEnabled() { return true; }

    /**
     * Called directly from {@link me.hackware.client.mixin.MultiPlayerGameModeMixin}
     * before vanilla mutates the local menu state and sends a click packet.
     * Returns {@code true} if the click should be blocked (over-limit).
     */
    public static boolean limitClickSlot(Player player, int containerId) {
        PacketLimits self = INSTANCE;
        if (self == null || player == null || player.containerMenu == null) return false;
        if (player.containerMenu.containerId != containerId) return false;
        return !self.clickSlotLimiter.tryConsume();
    }

    /**
     * Returns whether a click-slot packet could be sent right now for the
     * given container without consuming budget. Queued producers can use this
     * to defer clicks until the next window instead of dropping them.
     */
    public static boolean canClickSlot(Player player, int containerId) {
        PacketLimits self = INSTANCE;
        if (self == null || player == null || player.containerMenu == null) return true;
        if (player.containerMenu.containerId != containerId) return false;
        return self.clickSlotLimiter.canConsume();
    }

    /**
     * Called directly from {@link me.hackware.client.mixin.ConnectionMixin} for
     * outgoing packets that are not counted elsewhere. Returns {@code true}
     * if the packet should be
     * blocked (over-limit), {@code false} to allow it through.
     */
    public static boolean limitOutgoing(Packet<?> packet) {
        PacketLimits self = INSTANCE;
        if (self == null) return false;

        // Offhand — swap-with-offhand action only
        if (packet instanceof ServerboundPlayerActionPacket action
                && action.getAction() == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) {
            boolean allowed = self.offhandLimiter.tryConsume();
            return !allowed;
        }

        return false;
    }


}
