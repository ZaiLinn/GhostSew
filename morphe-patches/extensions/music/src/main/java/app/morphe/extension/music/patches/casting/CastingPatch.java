/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Runtime adapter for the music casting patch.
 *
 * NOTE: The upstream Sonos / UPnP speaker stack (SpeakerManager, SpeakerBottomSheet,
 * LocalStreamServer, SonosDevice, SonosDiscovery, SonosSoapClient, Speaker, CastSpeaker,
 * PcmConverter, TrackInfo, and the shared cast connection/channel classes) is not vendored
 * in this runtime port yet. The entry points below keep the upstream signatures and fall
 * back to the unmodified host behavior so the module never breaks playback. Wiring the
 * speaker stack in here is the remaining integration step; see the port notes in the
 * final handoff report.
 */

package app.morphe.extension.music.patches.casting;

import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.view.View;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class CastingPatch {

    private CastingPatch() {
    }

    /**
     * Injection point.
     *
     * @param isAvailable If Cast devices are available.
     * @return If the Cast buttons are shown.
     */
    public static boolean isCastButtonAvailable(boolean isAvailable) {
        return isAvailable || Settings.CASTING.get();
    }

    /**
     * Injection point.
     *
     * @return If the click was handled and the Cast dialog of the app must not open.
     */
    public static boolean onCastButtonClick(View castButton) {
        try {
            // The speaker sheet is not wired up yet: let the host open its own Cast dialog.
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "onCastButtonClick failure", ex);
            return false;
        }
    }

    /**
     * Injection point. Replaces the AudioTrack write of the ExoPlayer audio sink.
     * The speaker copy is a no-op until the speaker stack is vendored.
     */
    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        return track.write(buffer, sizeInBytes, writeMode);
    }

    /**
     * Injection point. Replaces the AudioTrack volume change of the ExoPlayer audio sink.
     */
    public static int setVolume(AudioTrack track, float volume) {
        return track.setVolume(volume);
    }

    /**
     * Injection point.
     *
     * @return If the change is deferred and the app must not handle it now.
     */
    public static boolean deferAudioFocusChange(AudioManager.OnAudioFocusChangeListener listener, int focusChange) {
        return false;
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(MediaSession session, @Nullable MediaMetadata metadata) {
        // Track/cover tracking for the speaker stack is not wired up yet.
    }

    /**
     * Injection point.
     */
    public static void onSetPlaybackState(PlaybackState state) {
        // Seek detection for the speaker stream is not wired up yet.
    }
}
