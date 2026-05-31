package me.hackware.client.systems.modules.categories.render;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;

/**
 * ClientTime — overrides the visual day/night cycle on the client.
 * <p>
 * Intercepts the server's time-update packet so the real time can be
 * restored when the module is disabled.  Typical values:
 * <ul>
 *   <li>0 = dawn</li>
 *   <li>6000 = noon</li>
 *   <li>12000 = dusk</li>
 *   <li>18000 = midnight</li>
 * </ul>
 */
public class ClientTime extends Module {

    /* ─── singleton accessor ─── */
    private static ClientTime INSTANCE;

    public static ClientTime get() {
        return INSTANCE;
    }

    /* ─── settings ─── */

    public final NumberSetting<Double> time = addSettings(
            new NumberSetting<Double>("Time", "The custom time of day to display.", 6000.0)
                    .range(-20000.0, 45000.0).step(100.0));

    /* ─── internal state ─── */

    private static final Minecraft mc = Minecraft.getInstance();
    private long serverTime;
    private long serverTimeOfDay;
    private boolean hasServerTime;

    /* ─── constructor ─── */

    public ClientTime() {
        super("ClientTime", "Overrides the visual time of day.", Category.RENDER);
        INSTANCE = this;
    }

    /* ─── lifecycle ─── */

    @Override
    protected void onDisable() {
        // Restore the real server time when turned off
        ClientLevel level = mc.level;
        if (level != null && hasServerTime) {
            level.setTimeFromServer(serverTime, serverTimeOfDay, true);
        }
    }

    /* ─── tick handler ─── */

    @SubscribeEvent
    private void onTick(TickEvent event) {
        ClientLevel level = mc.level;
        if (level == null) return;

        // Apply the custom time every tick
        long t = (long) time.get().doubleValue();
        level.setTimeFromServer(t, t, false);

        // Keep the server-time cache roughly in sync
        if (hasServerTime) {
            serverTime++;
            serverTimeOfDay++;
        }
    }

    /* ─── packet handler ─── */

    @SubscribeEvent
    private void onPacket(PacketEvent event) {
        if (!event.isReceive()) return;

        if (event.getPacket() instanceof ClientboundSetTimePacket packet) {
            serverTime = packet.gameTime();
            serverTimeOfDay = packet.dayTime();
            hasServerTime = true;

            // Prevent the server packet from overwriting our custom time
            event.cancel();
        }
    }
}
