package me.hackware.api.event.impl.local;

import me.hackware.api.event.Event;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/**
 * Fired when the client level is about to play a sound.
 * Cancelling this event prevents the sound from being played.
 */
public class PlaySoundEvent extends Event {

    private final SoundEvent sound;
    private final SoundSource source;
    private final double x, y, z;
    private final float volume;
    private final float pitch;

    public PlaySoundEvent(SoundEvent sound, SoundSource source, double x, double y, double z, float volume, float pitch) {
        this.sound = sound;
        this.source = source;
        this.x = x;
        this.y = y;
        this.z = z;
        this.volume = volume;
        this.pitch = pitch;
    }

    public SoundEvent getSound()    { return sound; }
    public SoundSource getSource()  { return source; }
    public double getX()            { return x; }
    public double getY()            { return y; }
    public double getZ()            { return z; }
    public float getVolume()        { return volume; }
    public float getPitch()         { return pitch; }
}
