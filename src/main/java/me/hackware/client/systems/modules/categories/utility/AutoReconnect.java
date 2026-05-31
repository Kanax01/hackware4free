package me.hackware.client.systems.modules.categories.utility;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameJoinEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.NumberSetting;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

/**
 * Automatically reconnects when disconnected from a server.
 * Ported from master branch (Meteor) and adapted to Hackware's API.
 *
 * The reconnect UI is driven by {@link me.hackware.client.mixin.DisconnectedScreenMixin}.
 */
public class AutoReconnect extends Module {

    public final NumberSetting<Double> delay = addSettings(new NumberSetting<>("Delay", "Seconds to wait before reconnecting", 3.0).min(0.0).max(30.0).step(0.5));
    public final BooleanSetting showButtons = addSettings(new BooleanSetting("Show Controls", "Shows reconnect controls on the disconnected screen", true));

    private static final Minecraft mc = Minecraft.getInstance();
    public ServerAddress lastServerAddress;
    public ServerData lastServerData;

    public AutoReconnect() {
        super("AutoReconnect", "Automatically reconnects when disconnected from a server", Category.UTILITY);
        EventBus.get().register(new GlobalListener());
    }

    /**
     * Always-registered listener that tracks the last server we connected to.
     * This uses {@link GameJoinEvent} as a proxy: when we successfully join a
     * world, we snapshot the current server info from Minecraft's state.
     */
    private class GlobalListener {
        @SubscribeEvent
        private void onGameJoin(GameJoinEvent event) {
            if (mc.getCurrentServer() != null) {
                lastServerData = mc.getCurrentServer();
                lastServerAddress = ServerAddress.parseString(lastServerData.ip);
            }
        }
    }
}
