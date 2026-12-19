package io.github.nexalloy

import io.github.nexalloy.revanced.facebook.FacebookPatches
import io.github.nexalloy.revanced.gmail.GmailPatches
import io.github.nexalloy.revanced.linkedin.LinkedInPatches
import io.github.nexalloy.revanced.medium.MediumPatches
import io.github.nexalloy.morphe.music.YTMusicPatches
import io.github.nexalloy.morphe.reddit.RedditPatches
import io.github.nexalloy.revanced.scpreader.SCPReaderPatches
import io.github.nexalloy.revanced.tumblr.TumblrPatches
import io.github.nexalloy.revanced.twitch.TwitchPatches
import io.github.nexalloy.revanced.pinterest.PinterestPatches
import io.github.nexalloy.revanced.twitter.XPatches
import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.revanced.googlephotos.GooglePhotosPatches
import io.github.nexalloy.revanced.meta.MetaPatches
import io.github.nexalloy.revanced.meta.ThreadsPatches
import io.github.nexalloy.revanced.pixiv.ad.PixivPatches
import io.github.nexalloy.revanced.imdb.ImdbPatches
import io.github.nexalloy.revanced.wikipedia.WikipediaPatches
import io.github.nexalloy.revanced.quora.QuoraPatches
import io.github.nexalloy.revanced.sudoku.SudokuPatches

class AppPatchInfo(val appName: String, val packageName: String, loadPatches: () -> Array<Patch>) {
    val patches by lazy(loadPatches)
}

val appPatchConfigurations = listOf(
    AppPatchInfo("YouTube", "com.google.android.youtube") { YouTubePatches },
    AppPatchInfo("YT Music", "com.google.android.apps.youtube.music") { YTMusicPatches },
    AppPatchInfo("Reddit", "com.reddit.frontpage") { RedditPatches },
    AppPatchInfo("Google Photos", "com.google.android.apps.photos") { GooglePhotosPatches },
    AppPatchInfo("Gmail", "com.google.android.gm") { GmailPatches },
    AppPatchInfo("Instagram", "com.instagram.android") { MetaPatches },
    AppPatchInfo("Threads", "com.instagram.barcelona") { ThreadsPatches },
    AppPatchInfo("Tumblr", "com.tumblr") { TumblrPatches },
    AppPatchInfo("Twitch", "tv.twitch.android.app") { TwitchPatches },
    AppPatchInfo("Pinterest", "com.pinterest") { PinterestPatches },
    AppPatchInfo("X", "com.twitter.android") { XPatches },
    AppPatchInfo("Facebook", "com.facebook.katana") { FacebookPatches },
    AppPatchInfo("LinkedIn", "com.linkedin.android") { LinkedInPatches },
    AppPatchInfo("Pixiv", "jp.pxv.android") { PixivPatches },
    AppPatchInfo("SCP Reader", "ca.vsong.scpreader") { SCPReaderPatches },
    AppPatchInfo("IMDb", "com.imdb.mobile") { ImdbPatches },
    AppPatchInfo("Wikipedia", "org.wikipedia") { WikipediaPatches },
    AppPatchInfo("Quora", "com.quora.android") { QuoraPatches },
    AppPatchInfo("Easy Sudoku", "easy.sudoku.puzzle.solver.free") { SudokuPatches },
    AppPatchInfo("Medium", "com.medium.reader") { MediumPatches },
)

internal val configurationsByPackage = appPatchConfigurations.associateBy { it.packageName }
