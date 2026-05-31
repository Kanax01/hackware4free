package me.hackware.client.systems.modules.categories.utility;

import me.hackware.api.event.SubscribeEvent;
import me.hackware.api.event.impl.local.PlaySoundEvent;
import me.hackware.client.systems.modules.Category;
import me.hackware.client.systems.modules.Module;
import me.hackware.client.systems.modules.ModuleManager;
import me.hackware.client.systems.modules.settings.ListSetting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvent;

import java.util.ArrayList;

/**
 * Blocks selected sounds from being played on the client.
 * Uses a {@link ListSetting} populated from the sound event registry so the
 * user can pick exactly which sounds to suppress.
 */
public class SoundBlocker extends Module {

    public final ListSetting<SoundEvent> sounds = addSettings(
        new ListSetting<SoundEvent>("Sounds", "Which sounds to block")
            .options(new ArrayList<>(BuiltInRegistries.SOUND_EVENT.stream().toList()))
            .nameMapper(se -> BuiltInRegistries.SOUND_EVENT.getKey(se).getPath())
            .idMapper(se -> BuiltInRegistries.SOUND_EVENT.getKey(se).toString())
    );

    public SoundBlocker() {
        super("SoundBlocker", "Blocks selected sounds from being played", Category.UTILITY);
    }

    @SubscribeEvent
    private void onPlaySound(PlaySoundEvent event) {
        if (sounds.isSelected(event.getSound())) {
            event.cancel();
        }
    }

    /** Helper for mixin access. */
    public static SoundBlocker get() {
        return ModuleManager.get().getModule("SoundBlocker")
                .map(m -> (SoundBlocker) m)
                .orElse(null);
    }
}
