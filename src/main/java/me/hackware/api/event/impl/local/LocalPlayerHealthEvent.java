package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;

/**
 * Fired when the local player's health changes.
 */
public class LocalPlayerHealthEvent extends Event {

    private final float previousHealth;
    private final float currentHealth;

    public LocalPlayerHealthEvent(float previousHealth, float currentHealth) {
        this.previousHealth = previousHealth;
        this.currentHealth = currentHealth;
    }

    public float getPreviousHealth() { return previousHealth; }
    public float getCurrentHealth() { return currentHealth; }
    public float getDelta() { return currentHealth - previousHealth; }

    /** Whether the player took damage (health decreased). */
    public boolean isDamage() { return currentHealth < previousHealth; }

    /** Whether the player healed (health increased). */
    public boolean isHeal() { return currentHealth > previousHealth; }
}
