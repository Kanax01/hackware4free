package me.hackware.api.manager;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.network.GameLeftEvent;
import me.hackware.client.BuildConstants;
import me.hackware.dev.ManagerDebugFeed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Centralized interaction manager — item use, entity attacks, use-action lifecycle.
 * <p>
 * Block placement and block interaction are handled by {@link BlockPlacementManager}.
 * This manager covers:
 * <ul>
 *   <li>Item use (pearls, potions, food, fireworks, XP bottles, etc.)</li>
 *   <li>Entity attacks (crystals, players, mobs)</li>
 *   <li>Use-action control (stop/release using item)</li>
 * </ul>
 */
public final class InteractionManager {

    // ─── Singleton ───────────────────────────────────────────────

    private static final InteractionManager INSTANCE = new InteractionManager();
    private static final Minecraft mc = Minecraft.getInstance();

    public static InteractionManager get() { return INSTANCE; }

    private InteractionManager() {}

    /** Register event handlers. Call once during mod init. */
    public void init() {
        EventBus.get().register(this);
    }

    // ─── Item Use API ────────────────────────────────────────────

    /**
     * Uses the item currently in the given hand via {@code gameMode.useItem}.
     * Handles prediction internally.
     *
     * @param caller descriptive source (module name)
     * @param hand   which hand to use
     * @return the interaction result
     */
    public InteractionResult useItem(String caller, InteractionHand hand) {
        LocalPlayer player = mc.player;
        if (player == null || mc.gameMode == null) return InteractionResult.FAIL;

        ItemStack stack = player.getItemInHand(hand);
        InteractionResult result = mc.gameMode.useItem(player, hand);

        if (BuildConstants.DEV_BUILD) {
            List<String> details = new ArrayList<>();
            details.add("caller: " + caller);
            details.add("hand: " + hand.name());
            details.add("item: " + stack.getItem().toString());
            details.add("result: " + result.toString());
            ManagerDebugFeed.get().logInteraction("useItem", caller, details);
        }
        return result;
    }

    /**
     * Sends a raw {@link ServerboundUseItemPacket} via startPrediction.
     * Use this when you need packet-level control (e.g. pearl throws with
     * custom rotation).
     *
     * @param caller descriptive source
     * @param hand   which hand
     * @param yaw    look yaw for the packet
     * @param pitch  look pitch for the packet
     */
    public void sendUseItemPacket(String caller, InteractionHand hand, float yaw, float pitch) {
        LocalPlayer player = mc.player;
        if (player == null || mc.gameMode == null || mc.level == null) return;

        ItemStack stack = player.getItemInHand(hand);
        mc.gameMode.startPrediction(mc.level, id ->
                new ServerboundUseItemPacket(hand, id, yaw, pitch));

        if (BuildConstants.DEV_BUILD) {
            List<String> details = new ArrayList<>();
            details.add("caller: " + caller);
            details.add("hand: " + hand.name());
            details.add("item: " + stack.getItem().toString());
            details.add(String.format(Locale.US, "yaw: %.2f, pitch: %.2f", yaw, pitch));
            ManagerDebugFeed.get().logInteraction("useItemPacket", caller, details);
        }
    }

    // ─── Entity Attack API ───────────────────────────────────────

    /**
     * Attacks an entity via {@code gameMode.attack}.
     * This is the standard vanilla attack path (includes swing, sounds, knockback).
     *
     * @param caller descriptive source
     * @param target the entity to attack
     */
    public void attack(String caller, Entity target) {
        LocalPlayer player = mc.player;
        if (player == null || mc.gameMode == null) return;

        mc.gameMode.attack(player, target);

        if (BuildConstants.DEV_BUILD) {
            List<String> details = new ArrayList<>();
            details.add("caller: " + caller);
            details.add("target: " + target.getType().toShortString());
            details.add(String.format(Locale.US, "targetId: %d", target.getId()));
            details.add(String.format(Locale.US, "dist: %.2f", player.distanceTo(target)));
            ManagerDebugFeed.get().logInteraction("attack", caller, details);
        }
    }

    /**
     * Sends a raw attack packet without going through gameMode.attack.
     * Useful for silent attacks that bypass vanilla's attack cooldown/swing.
     *
     * @param caller descriptive source
     * @param target the entity to attack
     */
    public void sendAttackPacket(String caller, Entity target) {
        LocalPlayer player = mc.player;
        if (player == null || mc.getConnection() == null) return;

        mc.getConnection().send(ServerboundInteractPacket.createAttackPacket(target, player.isShiftKeyDown()));

        if (BuildConstants.DEV_BUILD) {
            List<String> details = new ArrayList<>();
            details.add("caller: " + caller);
            details.add("target: " + target.getType().toShortString());
            details.add(String.format(Locale.US, "targetId: %d", target.getId()));
            details.add("raw: true");
            ManagerDebugFeed.get().logInteraction("attackPacket", caller, details);
        }
    }

    // ─── Use-action lifecycle ────────────────────────────────────

    /**
     * Stops the player's current item use action (e.g. interrupts eating, bow draw).
     */
    public void stopUsingItem(String caller) {
        LocalPlayer player = mc.player;
        if (player == null) return;
        if (!player.isUsingItem()) return;

        ItemStack usingStack = player.getUseItem();
        player.stopUsingItem();

        if (BuildConstants.DEV_BUILD) {
            List<String> details = new ArrayList<>();
            details.add("caller: " + caller);
            details.add("item: " + usingStack.getItem().toString());
            ManagerDebugFeed.get().logInteraction("stopUsingItem", caller, details);
        }
    }

    /**
     * Releases the item being used (e.g. fires bow, throws trident).
     * Different from {@link #stopUsingItem} — this triggers the release action.
     */
    public void releaseUsingItem(String caller) {
        LocalPlayer player = mc.player;
        if (player == null || mc.gameMode == null) return;
        if (!player.isUsingItem()) return;

        ItemStack usingStack = player.getUseItem();
        mc.gameMode.releaseUsingItem(player);

        if (BuildConstants.DEV_BUILD) {
            List<String> details = new ArrayList<>();
            details.add("caller: " + caller);
            details.add("item: " + usingStack.getItem().toString());
            ManagerDebugFeed.get().logInteraction("releaseUsingItem", caller, details);
        }
    }

    // ─── Event handlers ──────────────────────────────────────────

    @SubscribeEvent
    private void onGameLeft(GameLeftEvent event) {
        // No persistent state to reset currently.
    }

    // ─── Internal ────────────────────────────────────────────────

    /**
     * Infers the calling module from the stack trace.
     */
    @SuppressWarnings("unused")
    private static String inferCaller() {
        return StackWalker.getInstance().walk(frames -> frames
                .map(StackWalker.StackFrame::getClassName)
                .filter(name -> name.startsWith("me.hackware.client.systems.modules.")
                        || name.startsWith("me.hackware.api.manager."))
                .filter(name -> !name.equals(InteractionManager.class.getName()))
                .findFirst()
                .map(name -> {
                    int last = name.lastIndexOf('.');
                    return last >= 0 ? name.substring(last + 1) : name;
                })
                .orElse("unknown"));
    }
}
