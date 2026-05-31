package me.hackware.client.mixin;

import me.hackware.client.screen.clickgui.ClickGUIScreen;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.categories.movement.InventoryMove;
import me.hackware.client.systems.modules.categories.render.NoRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.input.KeyEvent;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Screen.class)
public class ScreenMixin {

	@Inject(at = @At("HEAD"), method = "keyPressed", cancellable = true)
	private void onKeyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
		// InventoryMove: handle Escape / Inventory key to close screens when keep-open is active
		InventoryMove invMove = (InventoryMove) ModuleManager.get()
			.getModule("InventoryMove").orElse(null);
		if (invMove != null && invMove.isEnabled()) {
			if (invMove.handleScreenKeyPress(event.key(), event.scancode())) {
				cir.setReturnValue(true);
				return;
			}
		}

		if (!((Object) this instanceof ClickGUIScreen) && !((Object) this instanceof ChatScreen)) {
			me.hackware.client.systems.modules.categories.client.ClickGui clickGuiModule =
				me.hackware.client.systems.modules.categories.client.ClickGui.get();
			int openCode = (clickGuiModule != null && clickGuiModule.openKey.isBound())
				? clickGuiModule.openKey.get()
				: GLFW.GLFW_KEY_RIGHT_SHIFT;
			if (event.key() == openCode) {
				ClickGUIScreen.openFromScreenShift((Screen) (Object) this);
				cir.setReturnValue(true);
			}
		}

		// Close book screens with the inventory key (E)
		if ((Object) this instanceof BookViewScreen || (Object) this instanceof BookEditScreen) {
			Minecraft mc = Minecraft.getInstance();
			if (mc.options.keyInventory.key.getValue() == event.key()) {
				mc.setScreen(null);
				cir.setReturnValue(true);
			}
		}

	}

	@Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
	private void hackware$noGuiBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
		if (!((Object) this instanceof AbstractContainerScreen<?>)) return;
		NoRender nr = NoRender.get();
		if (nr != null && nr.noGuiBackground()) ci.cancel();
	}

	@Inject(method = "renderTransparentBackground", at = @At("HEAD"), cancellable = true)
	private void hackware$noTransparentBg(GuiGraphics graphics, CallbackInfo ci) {
		if (!((Object) this instanceof AbstractContainerScreen<?>)) return;
		NoRender nr = NoRender.get();
		if (nr != null && nr.noGuiBackground()) ci.cancel();
	}
}
