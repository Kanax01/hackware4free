package me.hackware.api.event.impl.network;

import me.hackware.api.event.Event;

/**
 * Fired when the local player sends a chat message.
 * Cancellable — cancelling prevents the message from being sent.
 * The message text can be modified by handlers.
 */
public class ChatSendEvent extends Event {

    private String message;

    public ChatSendEvent(String message) {
        this.message = message;
    }

    /** The message text being sent. */
    public String getMessage() {
        return message;
    }

    /** Replace the message text. */
    public void setMessage(String message) {
        this.message = message;
    }
}
