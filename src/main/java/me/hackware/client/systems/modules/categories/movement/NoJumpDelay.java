package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.mixin.LivingEntityAccessor;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

public class NoJumpDelay extends Module {

    public NoJumpDelay() {
        super("NoJumpDelay", "Makes you spam jump.", Category.MOVEMENT);
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;

        ((LivingEntityAccessor) player).setNoJumpDelay(0);
    }
}
