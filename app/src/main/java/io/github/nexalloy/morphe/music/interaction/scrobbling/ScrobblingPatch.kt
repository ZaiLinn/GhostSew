package io.github.nexalloy.morphe.music.interaction.scrobbling

import app.morphe.extension.music.patches.scrobbling.ScrobblePatch
import app.morphe.extension.music.settings.preference.LastFMTokenPreference
import app.morphe.extension.music.settings.preference.ListenBrainzTokenPreference
import app.morphe.extension.shared.settings.preference.SeekBarPreference
import io.github.nexalloy.morphe.music.misc.mediasession.addSetMetadataHook
import io.github.nexalloy.morphe.music.misc.mediasession.addSetPlaybackStateHook
import io.github.nexalloy.morphe.music.misc.mediasession.mediaSessionHookPatch
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.music.video.information.musicVideoInformationPatch
import io.github.nexalloy.morphe.shared.layout.returnyoutubedislike.LikeEndpointParserFingerprint
import io.github.nexalloy.morphe.shared.layout.returnyoutubedislike.endpointServiceNameField
import io.github.nexalloy.morphe.shared.layout.returnyoutubedislike.votePayloadPresenceField
import io.github.nexalloy.morphe.shared.layout.returnyoutubedislike.votePayloadTargetField
import io.github.nexalloy.morphe.shared.layout.returnyoutubedislike.votePayloadUnpackMethod
import io.github.nexalloy.morphe.shared.layout.returnyoutubedislike.voteTargetField
import io.github.nexalloy.morphe.shared.layout.returnyoutubedislike.voteVideoIdField
import io.github.nexalloy.morphe.shared.misc.settings.preference.NonInteractivePreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceCategory
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceScreenPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.TextPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.screenInfoPreferenceCategory
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

/**
 * The scrobbling settings screen of the music settings. The key, icon and sorting match the
 * upstream music settings patch, so the screen and its preferences keep their translations.
 */
private val scrobblingScreen = PreferenceScreen.Screen(
    key = "morphe_settings_music_screen_08_scrobbling",
    summaryKey = null,
    icon = "@drawable/morphe_settings_screen_13_scrobbling",
    iconBold = "@drawable/morphe_settings_screen_13_scrobbling_bold",
    layout = "@layout/morphe_preference_with_icon",
    sorting = PreferenceScreenPreference.Sorting.UNSORTED,
)

/**
 * Runtime port of the music scrobbling patch. Upstream rewrites the media session forwarding
 * methods to call the scrobble manager; the runtime module hooks the framework `setMetadata` /
 * `setPlaybackState` call sites through the shared media session hooks and forwards the like
 * clicks through the same endpoint parser fields the Return YouTube Dislike patch resolves.
 */
val scrobblingPatch = patch(
    name = "Scrobbling",
    description = "Adds options to add played tracks to Last.fm and ListenBrainz.",
) {
    dependsOn(musicVideoInformationPatch, mediaSessionHookPatch)

    scrobblingScreen.addPreferences(
        PreferenceCategory(
            key = "morphe_music_listenbrainz",
            preferences = setOf(
                SwitchPreference(
                    key = "morphe_music_listenbrainz_enabled",
                    titleKey = "morphe_music_scrobbling_enabled_title",
                ),
                NonInteractivePreference(
                    key = "morphe_music_listenbrainz_token",
                    titleKey = "morphe_music_listenbrainz_token_title",
                    summaryKey = null,
                    tag = ListenBrainzTokenPreference::class.java,
                    selectable = true,
                ),
                SwitchPreference(
                    key = "morphe_music_listenbrainz_now_playing",
                    titleKey = "morphe_music_scrobbling_now_playing_title",
                ),
                NonInteractivePreference(
                    key = "morphe_music_listenbrainz_min_song_duration",
                    titleKey = "morphe_music_scrobbling_min_song_duration_title",
                    summaryKey = "morphe_music_scrobbling_min_song_duration_summary",
                    tag = SeekBarPreference::class.java,
                    selectable = true,
                ),
                NonInteractivePreference(
                    key = "morphe_music_listenbrainz_delay_percent",
                    titleKey = "morphe_music_scrobbling_delay_percent_title",
                    summaryKey = "morphe_music_scrobbling_delay_percent_summary",
                    tag = SeekBarPreference::class.java,
                    selectable = true,
                ),
                NonInteractivePreference(
                    key = "morphe_music_listenbrainz_delay_seconds",
                    titleKey = "morphe_music_scrobbling_delay_seconds_title",
                    summaryKey = "morphe_music_scrobbling_delay_seconds_summary",
                    tag = SeekBarPreference::class.java,
                    selectable = true,
                ),
            ),
        ),
        PreferenceCategory(
            key = "morphe_music_lastfm",
            preferences = setOf(
                SwitchPreference(
                    key = "morphe_music_lastfm_enabled",
                    titleKey = "morphe_music_scrobbling_enabled_title",
                ),
                NonInteractivePreference(
                    key = "morphe_music_lastfm_session_key",
                    titleKey = "morphe_music_lastfm_token_title",
                    summaryKey = null,
                    tag = LastFMTokenPreference::class.java,
                    selectable = true,
                ),
                SwitchPreference("morphe_music_lastfm_love_on_like", summary = true),
                SwitchPreference(
                    key = "morphe_music_lastfm_now_playing",
                    titleKey = "morphe_music_scrobbling_now_playing_title",
                ),
                NonInteractivePreference(
                    key = "morphe_music_lastfm_min_song_duration",
                    titleKey = "morphe_music_scrobbling_min_song_duration_title",
                    summaryKey = "morphe_music_scrobbling_min_song_duration_summary",
                    tag = SeekBarPreference::class.java,
                    selectable = true,
                ),
                NonInteractivePreference(
                    key = "morphe_music_lastfm_delay_percent",
                    titleKey = "morphe_music_scrobbling_delay_percent_title",
                    summaryKey = "morphe_music_scrobbling_delay_percent_summary",
                    tag = SeekBarPreference::class.java,
                    selectable = true,
                ),
                NonInteractivePreference(
                    key = "morphe_music_lastfm_delay_seconds",
                    titleKey = "morphe_music_scrobbling_delay_seconds_title",
                    summaryKey = "morphe_music_scrobbling_delay_seconds_summary",
                    tag = SeekBarPreference::class.java,
                    selectable = true,
                ),
            ),
        ),
        PreferenceCategory(
            key = "morphe_settings_music_scrobbling_metadata",
            preferences = setOf(
                SwitchPreference("morphe_music_scrobbling_metadata_cleanup"),
                TextPreference("morphe_music_scrobbling_custom_regex"),
                SwitchPreference("morphe_music_scrobbling_parse_title", summary = true),
                SwitchPreference("morphe_music_scrobbling_guess_album", summary = true),
            ),
        ),
        screenInfoPreferenceCategory(
            key = "morphe_music_scrobbling_about",
            preferences = setOf(
                NonInteractivePreference(
                    key = "morphe_music_scrobbling_about",
                    summaryKey = "morphe_music_scrobbling_about_summary",
                ),
            ),
        ),
    )

    addSetMetadataHook(ScrobblePatch::onSetMetadata)
    addSetPlaybackStateHook(ScrobblePatch::onSetPlaybackState)

    // region Capture like clicks through the shared like/dislike endpoint parser.

    installOptionalCapability("scrobbling like hook") {
        val endpointField = ::endpointServiceNameField.field
        val videoIdField = ::voteVideoIdField.field
        val targetField = ::voteTargetField.field
        val presenceField = ::votePayloadPresenceField.field

        LikeEndpointParserFingerprint.hookMethod(scopedHook(::votePayloadUnpackMethod.method) {
            after {
                if (it.hasThrowable()) return@after
                val payload = it.result ?: return@after
                if (targetField.declaringClass.isInstance(payload) &&
                    presenceField.getInt(payload) and 2 != 0
                ) {
                    outerParam.setObjectExtra("scrobbleVoteTarget", targetField.get(payload))
                }
            }
        })

        LikeEndpointParserFingerprint.hookMethod {
            after {
                if (it.hasThrowable()) return@after
                val target = it.getObjectExtra("scrobbleVoteTarget") ?: return@after
                val endpoint = runCatching { endpointField.get(it.thisObject) as? String }.getOrNull()
                    ?: return@after
                val videoId = runCatching { videoIdField.get(target) as? String }.getOrNull()
                    ?: return@after
                ScrobblePatch.onLikeClicked(endpoint, videoId)
            }
        }
    }

    // endregion
}
