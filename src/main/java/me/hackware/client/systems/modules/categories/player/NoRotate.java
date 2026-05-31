package me.hackware.client.systems.modules.categories.player;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;

/**
 * Prevents the server from forcefully changing the player's rotation.
 * When enabled, any server-sent position packet that includes a yaw/pitch
 * change will have the rotation silently discarded.
 */
public class NoRotate extends Module {

    public NoRotate() {
        super("NoRotate", "Blocks server-forced rotation changes.", Category.PLAYER);
    }
}
