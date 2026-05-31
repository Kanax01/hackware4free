package me.hackware.api.event.impl.network;

import me.hackware.api.event.Event;
import net.minecraft.network.chat.Component;

/**
 * Fired when a chat message is received (system messages, player chat,
 * disguised chat). Cancellable — cancelling suppresses the message from
 * appearing in the chat HUD.
 */
public class ChatReceiveEvent extends Event {

    private final Component message;

    public ChatReceiveEvent(Component message) {
        this.message = message;
    }

    /** The formatted message component. */
    public Component getMessage() {
        return message;
    }

    /** The plain-text content of the message. */
    public String getText() {
        return message.getString();
    }
}
