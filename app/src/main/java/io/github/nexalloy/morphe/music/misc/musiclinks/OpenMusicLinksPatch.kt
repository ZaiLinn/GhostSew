package io.github.nexalloy.morphe.music.misc.musiclinks

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.morphe.extension.music.patches.musiclinks.MusicLinks
import app.morphe.extension.music.patches.musiclinks.MusicLinksQueue
import app.morphe.extension.shared.Logger
import io.github.nexalloy.callMethod
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.music.misc.album.AlbumGeneratedRegistryFingerprint
import io.github.nexalloy.morphe.music.misc.album.CommandResolverFingerprint
import io.github.nexalloy.morphe.music.misc.album.albumCommandDefaultInstanceField
import io.github.nexalloy.morphe.music.misc.album.albumMessageParser
import io.github.nexalloy.patch
import java.util.Collections

internal const val MUSIC_PACKAGE = "com.google.android.apps.youtube.music"

// The share and app-link entry points live in GhostSew's manifest, in the module process.
// Inside YouTube Music, this patch captures the command resolver so playlist links with more than
// 25 songs can append their remaining tracks to the host queue.
val OpenMusicLinks = patch(
    name = "Open other music player links",
    description = "Open shared Spotify, Apple Music, and Deezer tracks, albums, artists, and playlists in YouTube Music.",
    use = false,
) {
    runCatching {
        val resolveMethod = CommandResolverFingerprint.method.apply { isAccessible = true }
        val parser = ::albumMessageParser.method.apply { isAccessible = true }
        val registry = AlbumGeneratedRegistryFingerprint.method.invoke(null)
        val queueAddEndpointDefault = ::queueAddEndpointDefaultInstanceField.field.apply { isAccessible = true }.get(null)
        val queueAddEndpointExtension = ::queueAddEndpointExtensionField.field.apply { isAccessible = true }.get(null)
        val commandDefault = ::albumCommandDefaultInstanceField.field.apply { isAccessible = true }.get(null)
        val createBuilder = ::commandCreateBuilderMethod.method.apply { isAccessible = true }
        val setExtension = ::commandSetExtensionMethod.method.apply { isAccessible = true }

        CommandResolverFingerprint.hookMethod {
            before { param ->
                val resolver = param.thisObject ?: return@before
                MusicLinksQueue.setCommandResolver { endpointBytes ->
                    val endpoint = parser.invoke(null, queueAddEndpointDefault, endpointBytes, registry)
                    val builder = createBuilder.invoke(commandDefault) ?: return@setCommandResolver
                    setExtension.invoke(builder, queueAddEndpointExtension, endpoint)
                    val command = builder.callMethod("build")
                    resolveMethod.invoke(resolver, command, Collections.emptyMap<Any, Any>())
                }
            }
        }

        Activity::class.java.getDeclaredMethod("onCreate", Bundle::class.java).hookMethod {
            after { param ->
                val activity = param.thisObject as? Activity ?: return@after
                MusicLinks.handlePlaylistIntent(activity.intent)
            }
        }

        Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java).hookMethod {
            after { param ->
                val intent = param.args[0] as? Intent ?: return@after
                MusicLinks.handlePlaylistIntent(intent)
            }
        }
    }.onFailure {
        Logger.printException({ "OpenMusicLinks playlist queue hook failed" }, it)
    }
}
