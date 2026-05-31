package me.hackware.api.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Supplier;

/**
 * Shared sound presets for notification modules.
 * <p>
 * Each preset wraps a {@link SoundEvent} supplier, including custom sounds
 * bundled in our assets folder.
 */
public enum NotificationSound {
    NONE(() -> null),
    ANVIL(() -> SoundEvents.ANVIL_LAND),
    BEACON(() -> SoundEvents.BEACON_POWER_SELECT),
    BELL(() -> SoundEvents.BELL_BLOCK),
    CHIME(() -> SoundEvents.NOTE_BLOCK_CHIME.value()),
    CHIRP(() -> HackwareSounds.CHIRP),
    CLICK(() -> SoundEvents.UI_BUTTON_CLICK.value()),
    COINS(() -> HackwareSounds.COINS),
    DOINK(() -> HackwareSounds.DOINK),
    EXPERIENCE(() -> SoundEvents.EXPERIENCE_ORB_PICKUP),
    FORTNITE(() -> HackwareSounds.FORTNITE),
    GW2(() -> HackwareSounds.GW2),
    HEADSHOT(() -> HackwareSounds.HEADSHOT),
    LEVELUP(() -> SoundEvents.PLAYER_LEVELUP),
    NOTE(() -> SoundEvents.NOTE_BLOCK_BIT.value()),
    PIPES(() -> HackwareSounds.PIPES),
    PLING(() -> SoundEvents.NOTE_BLOCK_PLING.value()),
    RING(() -> HackwareSounds.RING),
    TOTEM(() -> SoundEvents.TOTEM_USE),
    UHOH(() -> HackwareSounds.UHOH),
    UWU(() -> HackwareSounds.UWU);

    private static final Logger SOUND_LOG = LoggerFactory.getLogger("Hackware/Sound");

    private final Supplier<SoundEvent> supplier;

    NotificationSound(Supplier<SoundEvent> supplier) {
        this.supplier = supplier;
    }

    /** Returns the preset {@link SoundEvent}, or {@code null} for {@link #NONE} and {@link #Custom}. */
    public SoundEvent get() {
        return supplier.get();
    }

    /** HWID magic bytes appended by the auth server as a leak tracker. */
    private static final byte[] HWID_MAGIC = { 'H', 'W', 'I', 'D' };

    /** Play the preset sound at default volume/pitch. */
    public void play(Player player) {
        play(player, 1.0f, 1.0f);
    }

    /**
     * Play the preset sound with the given volume and pitch.
     * <p>
     * Vanilla sounds go through the normal SoundManager pipeline.
     * Custom hackware sounds are decoded and played via OpenAL directly
     * to bypass the SoundManager's OGG loading, which fails on files
     * with server-side HWID tracker bytes appended.
     */
    public void play(Player player, float volume, float pitch) {
        if (player == null || this == NONE) return;
        SoundEvent event = get();
        if (event == null) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) return;

        // Vanilla sounds — use the normal SoundManager pipeline
        if (!"hackware".equals(event.location().getNamespace())) {
            playSoundManager(mc, event, volume, pitch);
            return;
        }

        // Custom hackware sounds — direct OpenAL playback with HWID stripping
        try {
            net.minecraft.resources.Identifier oggId = net.minecraft.resources.Identifier.fromNamespaceAndPath(
                    event.location().getNamespace(), "sounds/" + event.location().getPath() + ".ogg");

            byte[] rawOgg;
            try (java.io.InputStream in = mc.getResourceManager().open(oggId)) {
                rawOgg = in.readAllBytes();
            }

            // Strip server-side HWID tracker if present
            rawOgg = stripHwidTracker(rawOgg);

            // Decode OGG → PCM
            net.minecraft.client.sounds.JOrbisAudioStream decoder =
                    new net.minecraft.client.sounds.JOrbisAudioStream(new java.io.ByteArrayInputStream(rawOgg));
            java.nio.ByteBuffer pcm = decoder.readAll();
            javax.sound.sampled.AudioFormat fmt = decoder.getFormat();
            decoder.close();

            // Upload to OpenAL and play
            int alBuffer = org.lwjgl.openal.AL10.alGenBuffers();
            int alFormat = fmt.getChannels() == 1
                    ? org.lwjgl.openal.AL10.AL_FORMAT_MONO16
                    : org.lwjgl.openal.AL10.AL_FORMAT_STEREO16;
            org.lwjgl.openal.AL10.alBufferData(alBuffer, alFormat, pcm, (int) fmt.getSampleRate());
            int alSource = org.lwjgl.openal.AL10.alGenSources();
            org.lwjgl.openal.AL10.alSourcei(alSource, org.lwjgl.openal.AL10.AL_BUFFER, alBuffer);
            org.lwjgl.openal.AL10.alSourcef(alSource, org.lwjgl.openal.AL10.AL_GAIN, volume);
            org.lwjgl.openal.AL10.alSourcef(alSource, org.lwjgl.openal.AL10.AL_PITCH, pitch);
            org.lwjgl.openal.AL10.alSourcePlay(alSource);
        } catch (Exception e) {
            SOUND_LOG.error("[NotificationSound] OpenAL playback failed for {}: {}", event.location(), e.getMessage());
            // Fall back to SoundManager (will likely fail too, but worth trying)
            playSoundManager(mc, event, volume, pitch);
        }
    }

    /** Play via the normal Minecraft SoundManager pipeline. */
    private void playSoundManager(Minecraft mc, SoundEvent event, float volume, float pitch) {
        SimpleSoundInstance instance = new SimpleSoundInstance(
                event.location(), SoundSource.MASTER, volume, pitch,
                SoundInstance.createUnseededRandom(), false, 0,
                SoundInstance.Attenuation.NONE, 0.0, 0.0, 0.0, true
        );
        if (!mc.isSameThread()) {
            mc.execute(() -> mc.getSoundManager().play(instance));
            return;
        }
        mc.getSoundManager().play(instance);
    }

    /**
     * Strip the server-side HWID leak tracker appended to OGG files.
     * Searches for the {@code HWID} magic bytes and truncates everything after.
     */
    private static byte[] stripHwidTracker(byte[] data) {
        for (int i = 0; i <= data.length - HWID_MAGIC.length; i++) {
            if (data[i] == HWID_MAGIC[0] && data[i + 1] == HWID_MAGIC[1]
                    && data[i + 2] == HWID_MAGIC[2] && data[i + 3] == HWID_MAGIC[3]) {
                return java.util.Arrays.copyOf(data, i);
            }
        }
        return data; // no tracker found, return as-is
    }

    /**
     * Registers all custom {@link SoundEvent}s in the sound registry.
     * Must be called during mod initialization (e.g. {@code onInitializeClient}).
     */
    public static void registerSounds() {
        HackwareSounds.registerAll();
    }
}
