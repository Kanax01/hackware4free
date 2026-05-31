package me.hackware.client.screen.clickgui.hud.elements.impl;

import me.hackware.client.screen.clickgui.hud.elements.TextHudElement;
import me.hackware.client.systems.config.ConfigManager;

/**
 * HUD element showing the currently playing Spotify track.
 * Displays: ♪ <i>song name</i> — artist
 *
 * Configure via HUD settings:
 *   hud.spotify.clientId     — Spotify app Client ID
 *   hud.spotify.clientSecret — Spotify app Client Secret
 *   hud.spotify.refreshToken — OAuth2 refresh token
 */
public class SpotifyHud extends TextHudElement {

    private static final String MUSIC_NOTE = "\u266A";

    public SpotifyHud() {
        this("spotify", 4, 4);
    }

    public SpotifyHud(String id, int defaultX, int defaultY) {
        super(id, defaultX, defaultY);
        SpotifyService.get().start();
    }

    @Override
    protected String buildText() {
        SpotifyService.TrackInfo track = SpotifyService.get().getCurrentTrack();
        if (track == null || !track.isPlaying()) {
            return MUSIC_NOTE + " &7Not playing";
        }
        // ♪ italicized song — artist
        return MUSIC_NOTE + " &o" + track.name() + "&r &7\u2014 " + track.artist();
    }

    @Override
    protected int getColor() {
        SpotifyService.TrackInfo track = SpotifyService.get().getCurrentTrack();
        if (track == null || !track.isPlaying()) {
            return 0xFF888888;
        }
        // Spotify green
        return 0xFF1DB954;
    }
}
