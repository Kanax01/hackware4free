package me.hackware.client.mixin;

import me.hackware.client.BuildConstants;
import me.hackware.client.ui.*;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.Person;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.fabricmc.loader.api.ModContainer;

import java.util.List;
import java.util.stream.Collectors;

@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {

	@Unique
	private Box hackwareHud;

	protected TitleScreenMixin(Component title) {
		super(title);
	}

	@Unique
	private Box buildHud() {

        // Authors come from BuildConstants (baked from gradle.properties at build time)
        // rather than FabricLoader metadata, because the hackware-loader pipeline
        // rewrites/replaces the inner mod's fabric.mod.json id at runtime, which makes
        // the loader-side getModContainer lookup miss and fall back to "Unknown".
        List<String> names;
        String authorsRaw = BuildConstants.AUTHORS;
        if (authorsRaw != null && !authorsRaw.isBlank()) {
            names = java.util.Arrays.stream(authorsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
        } else {
            ModContainer modContainer = FabricLoader.getInstance().getModContainer(BuildConstants.NAME).orElse(null);
            names = modContainer != null
                ? modContainer.getMetadata().getAuthors().stream().map(Person::getName).collect(Collectors.toList())
                : List.of("Unknown");
        }

		Box box = new Box()
            .top(2)
            .right(2)
            .position(Position.ABSOLUTE)
            .child(new Text(BuildConstants.ARCHIVES_BASE_NAME).color(0xFF0080))
            .child(new Text(" v" + BuildConstants.MOD_VERSION))
            .child(new Text(" by ").color(0xAAAAAA));

        for (int i = 0; i < names.size(); i++) {
            if (i == 0) {
                box.child(new Text(names.get(i)).underline());
            } else if (i == names.size() - 1) {
                box.child(new Text(" & ").color(0xAAAAAA));
                box.child(new Text(names.get(i)).underline());
            } else {
                box.child(new Text(", ").color(0xAAAAAA));
                box.child(new Text(names.get(i)).underline());
            }
        }

        return box;

	}

	@Inject(at = @At("TAIL"), method = "render")
	private void onRender(GuiGraphics graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (hackwareHud == null) hackwareHud = buildHud();
		UIRenderer.render(hackwareHud, graphics, this.font, this.width, this.height);
	}

}
