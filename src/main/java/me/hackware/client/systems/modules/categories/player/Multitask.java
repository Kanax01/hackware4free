package me.hackware.client.systems.modules.categories.player;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;

/**
 * Allows performing actions (attacking, interacting) while using items
 * (eating, drinking, blocking, etc.).
 * <p>
 * Works by redirecting {@code player.isUsingItem()} checks inside
 * {@code Minecraft.handleKeybinds()} and {@code Minecraft.continueAttack()}
 * to return {@code false}, so vanilla no longer swallows attack/use clicks
 * while the player is using an item.
 */
public class Multitask extends Module {

    private static Multitask INSTANCE;

    public static Multitask get() { return INSTANCE; }

    public Multitask() {
        super("Multitask", "Allows actions while using items.", Category.PLAYER);
        INSTANCE = this;
    }
}
