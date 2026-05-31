package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.EventPriority;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.local.ItemUseSlowEvent;
import me.hackware.api.event.impl.network.PacketEvent;
import me.hackware.api.event.impl.tick.PreTickEvent;
import me.hackware.api.manager.RotationManager;
import me.hackware.client.mixin.MultiPlayerGameModeAccessor;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.categories.client.PacketLimits;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.SettingGroup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;

/**
 * Prevents item-use slowdown (eating, drinking, blocking, etc.) and
 * sends server-side bypass packets to avoid anti-cheat flags.
 * Also supports crawl speed bypass and cobweb slowdown bypass.
 */
public class NoSlow extends Module {

    private final BooleanSetting crawling = addSettings(new BooleanSetting("Crawling", "Whether or not crawling will not slow you down.", true));
    private final BooleanSetting disabler = addSettings(new BooleanSetting("Eating", "Sends server-side bypass packets to avoid anti-cheat flags.", true));
    private final BooleanSetting webs = addSettings(new BooleanSetting("Webs", "Whether or not cobwebs will not slow you down.", false));

    // ─── NCP bypasses (hidden unless PacketLimits is NCP) ────────
    private final SettingGroup ncpGroup = addSettings(
            new SettingGroup("NCP", "NCP-specific bypass packets.").toggleable().defaultValue(false)
                    .visible(PacketLimits::isNcp));
    private final BooleanSetting ncpStrict = ncpGroup.addSettings(
            new BooleanSetting("NCP Strict", "Send slot re-select on every movement packet while using items.", true));
    private final BooleanSetting ncpAirStrict = ncpGroup.addSettings(
            new BooleanSetting("Air Strict", "Send sneak packets while using items in air.", false));

    /** Re-entrancy guard so our own bypass sends don't get intercepted. */
    private static boolean bypassPacketIntercept = false;

    public NoSlow() {
        super("NoSlow", "Removes the slowdown when using items.", Category.MOVEMENT);
    }


    // ─── Public API ──────────────────────────────────────────────

    /**
     * Returns true when the cobweb noslow bypass is active.
     * Used by {@link me.hackware.client.mixin.WebBlockMixin} to cancel
     * the cobweb slowdown in {@code entityInside()}.
     */
    public boolean cobweb() {
        return isEnabled() && webs.get();
    }

    /**
     * Returns true when the crawling noslow bypass is active.
     * Used by {@link me.hackware.client.mixin.LocalPlayerMixin} to cancel
     * the crawl movement-speed penalty in {@code isMovingSlowly()}.
     */
    public boolean crawling() {
        return isEnabled() && crawling.get();
    }

    // ─── Cancel the client-side item-use slow ────────────────────

    @SubscribeEvent(priority = EventPriority.HIGH)
    private void onItemUseSlow(ItemUseSlowEvent event) {
        if (!disabler.get()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        if (!player.isUsingItem() || player.isFallFlying()
                || player.isHandsBusy()) return;
        if (player.isShiftKeyDown()) return;

        event.cancel();
    }

    // ─── Server-side desync: opposite-hand use packet ────────────

    @SubscribeEvent(priority = EventPriority.HIGH)
    private void onTick(PreTickEvent event) {
        if (!disabler.get()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null) return;
        if (!player.isUsingItem()) return;
        if (player.isFallFlying()) return;
        if (player.isShiftKeyDown()) return;

        if (player.getUsedItemHand() == InteractionHand.OFF_HAND) {
            float yRot = RotationManager.get().getServerYaw();
            float xRot = RotationManager.get().getServerPitch();

            // Use raw packet instead of mc.gameMode.startPrediction() to avoid
            // ensureHasSentCarriedItem() sending rogue slot packets that desync SwapManager.
            var handler = mc.level.getBlockStatePredictionHandler();
            int seq = handler.startPredicting().currentSequence();
            handler.close();
            mc.getConnection().send(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, seq, yRot, xRot));
        }
    }

    // ─── Server-side desync: slot swap on movement packets ───────

    @SubscribeEvent
    private void onPacketSend(PacketEvent event) {
        if (!disabler.get()) return;
        if (!event.isSend()) return;

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        if (!player.isUsingItem() || player.isFallFlying()
                || player.isHandsBusy()) return;
        if (player.isShiftKeyDown()) return;

        if (event.getPacket() instanceof ServerboundMovePlayerPacket packet) {
            if (!packet.hasPosition() || player.getTicksUsingItem() <= 2) return;

            int slot = player.getInventory().getSelectedSlot();
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(slot));
            if (mc.gameMode instanceof MultiPlayerGameModeAccessor accessor) {
                accessor.hackware$setCarriedIndex(slot);
            }
        }
    }

    /** Sends a packet through the connection, bypassing our own intercept. */
    private void sendBypass(Minecraft mc, Packet<?> packet) {
        bypassPacketIntercept = true;
        mc.getConnection().send(packet);
        bypassPacketIntercept = false;
    }

    // ─── NCP Strict: slot re-select on movement packets ──────────

    @SubscribeEvent
    private void onNcpPacketSend(PacketEvent event) {
        if (!ncpGroup.get() || !ncpStrict.get()) return;
        if (!event.isSend()) return;
        if (bypassPacketIntercept) return;

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.getConnection() == null) return;
        if (!player.isUsingItem()) return;

        if (event.getPacket() instanceof ServerboundMovePlayerPacket) {
            int slot = player.getInventory().getSelectedSlot();
            sendBypass(mc, new ServerboundSetCarriedItemPacket(slot));
        }
    }

    // ─── NCP Air Strict: inject shift into input packets while using items in air ──

    @SubscribeEvent(priority = EventPriority.NORMAL)
    private void onNcpInputPacket(PacketEvent event) {
        if (!ncpGroup.get() || !ncpAirStrict.get()) return;
        if (!event.isSend()) return;
        if (bypassPacketIntercept) return;
        if (!(event.getPacket() instanceof ServerboundPlayerInputPacket pkt)) return;

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.getConnection() == null) return;

        Input input = pkt.input();
        if (player.isUsingItem() && !input.shift() && !player.onGround()) {
            // Replace the packet with shift=true so the server thinks we're sneaking.
            event.cancel();
            sendBypass(mc, new ServerboundPlayerInputPacket(
                    new Input(input.forward(), input.backward(),
                            input.left(), input.right(),
                            input.jump(), true, input.sprint())));
        }
    }
}
