package me.hackware.client.mixin;

import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.BossHealthOverlay;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.world.BossEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.UUID;

/**
 * Hooks for {@link NoRender}: stacked boss bars mode.
 * When stacked, only the first boss bar is rendered at y=12 and a count
 * indicator is appended to its name (e.g. "Ender Dragon (+2 more)").
 */
@Mixin(BossHealthOverlay.class)
public abstract class BossHealthOverlayMixin {

    @Shadow @Final
    private Minecraft minecraft;

    @Shadow @Final
    Map<UUID, LerpingBossEvent> events;

    @Invoker("drawBar")
    public abstract void invokeDrawBar(GuiGraphics graphics, int x, int y, BossEvent event);

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void hackware$stackedBossBars(GuiGraphics graphics, CallbackInfo ci) {
        NoRender nr = NoRender.get();
        if (nr == null || events.isEmpty()) return;

        if (nr.shouldStackBossBars() && events.size() > 1) {
            ci.cancel();

            graphics.nextStratum();
            Profiler.get().push("bossHealth");

            int screenWidth = graphics.guiWidth();
            int x = screenWidth / 2 - 91;
            int y = 12;

            LerpingBossEvent first = events.values().iterator().next();
            invokeDrawBar(graphics, x, y, first);

            int extra = events.size();
            Component name = first.getName().copy()
                    .append(Component.literal(" (" + extra + "x)"));
            int textWidth = minecraft.font.width(name);
            int textX = screenWidth / 2 - textWidth / 2;
            int textY = y - 9;
            graphics.drawString(minecraft.font, name, textX, textY, -1);

            Profiler.get().pop();
        }
    }
}
