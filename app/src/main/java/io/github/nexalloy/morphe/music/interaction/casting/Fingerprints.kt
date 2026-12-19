/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * Runtime port of the upstream patcher fingerprints
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/music/interaction/casting/Fingerprints.kt).
 */

package io.github.nexalloy.morphe.music.interaction.casting

import io.github.nexalloy.morphe.Fingerprint

/**
 * The MDX Cast button click handler. With the Cast icon awareness of YouTube, it opens the
 * companion of the watch page instead.
 */
internal object MdxMediaRouteButtonPerformClickFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/libraries/youtube/mdx/mediaroute/MdxMediaRouteButton;",
    name = "performClick",
    returnType = "Z",
    parameters = listOf()
)
