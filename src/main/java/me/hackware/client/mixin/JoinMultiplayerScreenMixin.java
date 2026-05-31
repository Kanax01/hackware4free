package me.hackware.client.mixin;

import me.hackware.api.network.ViaFabricInfo;
import me.hackware.client.screen.AccountScreen;
import me.hackware.client.systems.cache.SkinCache;
import me.hackware.client.ui.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Supplier;

@Mixin(JoinMultiplayerScreen.class)
public abstract class JoinMultiplayerScreenMixin extends Screen {

	protected JoinMultiplayerScreenMixin(Component title) {
		super(title);
	}

	@Inject(at = @At("HEAD"), method = "init")
	private void onInitHead(CallbackInfo ci) {
		this.title = Component.empty();
	}

	@Inject(at = @At("TAIL"), method = "init")
	private void onInit(CallbackInfo ci) {
		this.addRenderableWidget(
			Button.builder(Component.literal("Switch Account"), button -> {
				this.minecraft.setScreen(new AccountScreen((Screen)(Object)this));
			})
			.bounds(5, 5, 100, 20)
			.build()
		);

		this.addRenderableOnly((graphics, mouseX, mouseY, partialTick) -> {
			String username = this.minecraft.getUser().getName();
			Supplier<PlayerSkin> skinSupplier = SkinCache.get().lookup(this.minecraft.getUser().getProfileId(), username);

			Box screenHeader = new Box()
                .top(6)
                .left(0)
                .position(Position.ABSOLUTE)
				.gap(2)
				.direction(FlexDirection.COLUMN)
				.justify(JustifyContent.CENTER)
				.alignItems(AlignItems.CENTER)
				.child(new Text("Play Multiplayer"));

            Box accountHud = new Box()
                .gap(2)
                .child(new Text("Logged in as: ").color(0xAAAAAA))
                .child(new PlayerHead(skinSupplier).faceSize(8))
                .child(new Text(username).underline());

            if(ViaFabricInfo.isPresent()) {
                if(ViaFabricInfo.isTranslating()) {
                    String viaTargetVersion = ViaFabricInfo.getTargetVersionName();
                    boolean isTranslatingTo1205OrBelow = ViaFabricInfo.isTargetVersionAtMost(1, 20, 5);
                    Box viaInfo = new Box()
                        .child(new Text(" Via: ").color(0xAAAAAA))
                        .child(new Text(viaTargetVersion).color(isTranslatingTo1205OrBelow ? 0x55FFFF : 0xFFFF55).underline());
                    accountHud.child(viaInfo);
                } else {
                    Box viaInfo = new Box()
                        .child(new Text(" Via: ").color(0xAAAAAA))
                        .child(new Text("Not active").color(0xFF5555).underline());
                    accountHud.child(viaInfo);
                }

            }

			screenHeader.child(accountHud);
			screenHeader.width(this.width);
			UIRenderer.render(screenHeader, graphics, this.font, this.width, this.height);
		});

    }
}
