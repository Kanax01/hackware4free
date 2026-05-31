package me.hackware.api.util;

import net.minecraft.network.chat.Component;

/**
 * Duck interface for {@link net.minecraft.client.gui.components.ChatComponent} —
 * exposes addMessage with an id for keyed message replacement.
 */
public interface IChatComponent {
    void hackware$addMessage(Component message, int id);
}
