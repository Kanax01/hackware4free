package me.hackware.client.mixin;

import me.hackware.api.event.EventBus;
import me.hackware.api.event.impl.input.KeyPressEvent;
import me.hackware.api.util.command.CommandHandler;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link KeyPressEvent} for every key press, release, and repeat.
 * Also intercepts character input to open the chat prompt when the
 * command prefix character is typed with no screen open.
 */
@Mixin(KeyboardHandler.class)
public class KeyboardHandlerMixin {

    @Unique
    private int hackware$lastKeyCode = -1;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void hackware$onKeyPress(long window, int action, KeyEvent keyEvent, CallbackInfo ci) {
        hackware$lastKeyCode = keyEvent.key();
        KeyPressEvent.Action eventAction = KeyPressEvent.fromGlfw(action);
        KeyPressEvent event = EventBus.get().post(new KeyPressEvent(
                keyEvent.key(), keyEvent.scancode(), eventAction, keyEvent.modifiers()
        ));
        if (event.isCancelled()) {
            ci.cancel();
        }
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true)
    private void hackware$onCharTyped(long window, CharacterEvent charEvent, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null) return;

        // Ignore numpad decimal — only the period key should open command chat
        if (hackware$lastKeyCode == GLFW.GLFW_KEY_KP_DECIMAL) return;

        String prefix = CommandHandler.get().getPrefix();
        String typed = charEvent.codepointAsString();
        if (typed.equals(prefix)) {
            mc.execute(() -> mc.setScreen(new ChatScreen(prefix, false)));
            ci.cancel();
        }
    }
}
