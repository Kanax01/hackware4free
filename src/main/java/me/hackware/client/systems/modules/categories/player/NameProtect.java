package me.hackware.client.systems.modules.categories.player;

import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.settings.BooleanSetting;
import me.hackware.client.systems.modules.settings.StringSetting;
import net.minecraft.client.Minecraft;

public class NameProtect extends Module {
    private static NameProtect INSTANCE;
    public static NameProtect get() { return INSTANCE; }

    private static final Minecraft mc = Minecraft.getInstance();

    private final BooleanSetting nameProtect = addSettings(
        new BooleanSetting("NameProtect", "Hides your name client-side.", true));

    private final StringSetting name = addSettings(
        new StringSetting("Name", "Player")
            .description("Name to be replaced with.")
            .visible(nameProtect::get));

    private final BooleanSetting skinProtect = addSettings(
        new BooleanSetting("SkinProtect", "Make players become Steves.", true));

    private String username = "";

    public NameProtect() {
        super("NameProtect", "Hide player names and skins.", Category.PLAYER);
        INSTANCE = this;
    }

    @Override
    protected void onEnable() {
        username = mc.user.getName();
    }

    public String replaceName(String string) {
        if (string != null && isEnabled()) {
            return string.replace(username, name.get());
        }
        return string;
    }

    public String getName(String original) {
        if (!name.get().isEmpty() && isEnabled()) {
            return name.get();
        }
        return original;
    }

    public boolean skinProtect() {
        return isEnabled() && skinProtect.get();
    }
}
