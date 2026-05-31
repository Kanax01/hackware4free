package me.hackware.client.systems.modules.categories.movement;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.tick.TickEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import net.minecraft.client.Minecraft;

public class AutoWalk extends Module {

    private static final Minecraft mc = Minecraft.getInstance();

    private final BooleanSetting jump = addSettings(new BooleanSetting("Jump", "Also hold jump while autowalking.", false));

    public AutoWalk() {
        super("AutoWalk", "Automatically holds forward.", Category.MOVEMENT);
    }

    @SubscribeEvent
    private void onTick(TickEvent event) {
        if (mc.player == null) return;
        mc.options.keyUp.setDown(true);
        if (jump.get()) mc.options.keyJump.setDown(true);
    }

    @Override
    protected void onDisable() {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
    }
}
