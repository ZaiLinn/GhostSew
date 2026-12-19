/*
 * Adapted from Morphe, https://github.com/MorpheApp/morphe-patches/pull/3446
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */
package io.github.nexalloy.morphe.music.interaction.playlisttracktap

import app.morphe.extension.music.patches.PlaylistTrackTapPatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.music.misc.album.CommandResolverFingerprint
import io.github.nexalloy.morphe.music.misc.album.albumCommandDefaultInstanceField
import io.github.nexalloy.morphe.music.misc.album.albumMessageClass
import io.github.nexalloy.morphe.music.misc.musiclinks.commandCreateBuilderMethod
import io.github.nexalloy.morphe.music.misc.musiclinks.commandSetExtensionMethod
import io.github.nexalloy.morphe.music.misc.musiclinks.queueAddEndpointDefaultInstanceField
import io.github.nexalloy.morphe.music.misc.musiclinks.queueAddEndpointExtensionField
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.patch

/**
 * Runtime port of YouTube Music "Playlist track tap action".
 *
 * Wraps the host command passed to [CommandResolverFingerprint] in a runtime proxy implementing
 * [PlaylistTrackTapPatch.Command] so tapping a track inside a playlist or album can either
 * play only that track or append it to the queue.
 */
val playlistTrackTapPatch = patch(
    name = "Playlist track tap action",
    description = "Adds an option to play only the tapped track of a playlist or album, " +
        "or to add it to the queue, instead of replacing the queue with the whole playlist.",
) {
    PreferenceScreen.PLAYER.addPreferences(
        ListPreference("morphe_music_playlist_track_tap_action"),
    )

    val messageClass = ::albumMessageClass.clazz
    val createBuilder = ::commandCreateBuilderMethod.method
    val messageBuilderClass = createBuilder.returnType

    val toBuilder = messageClass.getMethod("toBuilder")
    val toByteArray = messageClass.getMethod("toByteArray")
    val parseFrom = messageClass.getDeclaredMethod("parseFrom", messageClass, ByteArray::class.java)
        .apply { isAccessible = true }
    val copyOnWrite = messageBuilderClass.getMethod("copyOnWrite")
    val build = messageBuilderClass.getMethod("build")
    val instanceField = messageBuilderClass.getDeclaredField("instance")
        .apply { isAccessible = true }

    val watchEndpointDefaultInstance = ::watchEndpointDefaultInstanceField.field
        .apply { isAccessible = true }.get(null)
    val playlistIdField = ::watchEndpointPlaylistIdField.field.apply { isAccessible = true }
    val presenceBitsField = ::watchEndpointPresenceBitsField.field.apply { isAccessible = true }
    val playlistIndexField = ::watchEndpointPlaylistIndexField.field.apply { isAccessible = true }

    val commandDefaultInstance = ::albumCommandDefaultInstanceField.field
        .apply { isAccessible = true }.get(null)
    val watchEndpointExtension = ::watchEndpointExtensionField.field
        .apply { isAccessible = true }.get(null)
    val setExtension = ::commandSetExtensionMethod.method
    val getExtension = CommandBuilderGetExtensionFingerprint.method

    val queueAddEndpointExtension = ::queueAddEndpointExtensionField.field
        .apply { isAccessible = true }.get(null)
    val queueAddEndpointDefaultInstance = ::queueAddEndpointDefaultInstanceField.field
        .apply { isAccessible = true }.get(null)

    CommandResolverFingerprint.hookMethod {
        before { param ->
            val command = param.args[0] ?: return@before

            val proxy = object : PlaylistTrackTapPatch.Command {
                override fun patch_getWatchEndpoint(): Any? {
                    val builder = toBuilder.invoke(command) ?: return null
                    val endpoint = getExtension.invoke(builder, watchEndpointExtension)
                    return if (endpoint === watchEndpointDefaultInstance) null else endpoint
                }

                override fun patch_serializeWatchEndpoint(watchEndpoint: Any): ByteArray =
                    toByteArray.invoke(watchEndpoint) as ByteArray

                override fun patch_createSingleTrackCommand(watchEndpoint: Any): Any {
                    val endpointBuilder = toBuilder.invoke(watchEndpoint)!!
                    copyOnWrite.invoke(endpointBuilder)
                    val instance = instanceField.get(endpointBuilder)!!
                    playlistIdField.set(instance, "")
                    playlistIndexField.setInt(instance, 0)
                    // Clear presence bits of playlist id (0x2) and playlist index (0x4).
                    val bits = presenceBitsField.getInt(instance)
                    presenceBitsField.setInt(instance, bits and -7)
                    val newEndpoint = build.invoke(endpointBuilder)!!

                    val commandBuilder = toBuilder.invoke(command)!!
                    setExtension.invoke(commandBuilder, watchEndpointExtension, newEndpoint)
                    return build.invoke(commandBuilder)!!
                }

                override fun patch_createQueueAddCommand(queueAddEndpoint: ByteArray): Any {
                    val endpoint = parseFrom.invoke(null, queueAddEndpointDefaultInstance, queueAddEndpoint)!!
                    val commandBuilder = createBuilder.invoke(commandDefaultInstance)!!
                    setExtension.invoke(commandBuilder, queueAddEndpointExtension, endpoint)
                    return build.invoke(commandBuilder)!!
                }
            }

            val override = PlaylistTrackTapPatch.overrideCommand(proxy)
            if (override != null && override !== proxy) {
                param.args[0] = override
            }
        }
    }
}
